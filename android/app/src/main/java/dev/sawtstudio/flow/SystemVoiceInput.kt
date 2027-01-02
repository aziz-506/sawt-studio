package dev.sawtstudio.flow

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Ahmad round 7: register Sawt Flow with the system as a voice-input
 * provider, two ways:
 *  (a) [SawtRecognitionService] — official android.speech.RecognitionService,
 *      so apps using on-device speech recognition (SpeechRecognizer) can use
 *      Sawt when it is the system default recognition service.
 *  (b) [SawtVoiceInputMethodService] — a voice-only IME (no full keyboard),
 *      so it can appear in Samsung's keyboard / voice-input lists and be
 *      chosen for the keyboard microphone button.
 * Both reuse the exact bubble pipeline: AudioRecorder16k (noise isolation +
 * call simulation settings) -> native model -> TextPostProcessor -> fixed
 * notice rules. The floating bubble behaviour is untouched.
 */
object SawtDictationPipeline {
    /** Transcribe recorded PCM with the active model; null on failure/blank. */
    suspend fun transcribe(context: Context, pcmFloat: FloatArray): String? {
        if (pcmFloat.size < 2000) return null
        val activeModel = DictationVault.getActiveModel(context)
        val modelFile = ModelManager.modelFile(context, activeModel) ?: return null
        if (!modelFile.isFile) return null
        if (SawtNativeEngine.loadedModelId != activeModel) {
            val loadRes = SawtNativeEngine.loadModel(activeModel, modelFile.absolutePath)
            if (loadRes.isFailure) {
                Log.w("SawtVoiceSvc", "model load failed: ${loadRes.exceptionOrNull()?.message}")
                return null
            }
        }
        val t0 = System.currentTimeMillis()
        val res = SawtNativeEngine.transcribe(
            pcmFloat,
            DictationVault.getLanguage(context),
            DictationVault.isCleanStyle(context)
        )
        val rawText = res.getOrNull()?.trim().orEmpty()
        if (rawText.isBlank()) return null
        val text = TextPostProcessor.apply(
            rawText = rawText,
            cleanStyle = DictationVault.getCleanStyleMode(context),
            dictionary = DictationVault.dictionary.value,
            snippets = DictationVault.snippets.value
        ).ifBlank { rawText }
        try {
            DictationVault.addEntry(
                context = context,
                text = text,
                durationSec = pcmFloat.size / 16_000.0,
                elapsedSec = (System.currentTimeMillis() - t0) / 1000.0,
                modelId = activeModel,
                audioPath = null
            )
        } catch (_: Throwable) {}
        return text
    }

    fun ready(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED &&
            ModelManager.isDownloaded(context, DictationVault.getActiveModel(context))
}

/**
 * One recording session with silence auto-stop, shared by both services.
 * Callbacks are delivered on the main thread.
 */
class SawtVoiceSession(
    private val context: Context,
    private val onState: (String) -> Unit,
    private val onResult: (String?) -> Unit,
    private val onLevel: (Float) -> Unit = {}
) {
    private val recorder = AudioRecorder16k()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    @Volatile private var running = false
    @Volatile private var finishing = false
    @Volatile private var heardSpeech = false
    @Volatile private var lastLoudMs = 0L
    @Volatile private var startedMs = 0L

    val isRunning: Boolean get() = running

    fun start() {
        if (running) return
        if (!SawtDictationPipeline.ready(context)) {
            onState("not_ready")
            onResult(null)
            return
        }
        running = true
        finishing = false
        heardSpeech = false
        startedMs = System.currentTimeMillis()
        lastLoudMs = startedMs
        scope.launch {
            val started = withContext(Dispatchers.IO) {
                recorder.start(
                    onLevel = { level, _ ->
                        mainHandler.post { onLevel(level) }
                        val now = System.currentTimeMillis()
                        if (level > 0.12f) {
                            heardSpeech = true
                            lastLoudMs = now
                        } else if (running && !finishing) {
                            val silentFor = now - lastLoudMs
                            val totalFor = now - startedMs
                            // Auto-stop: 1.8s silence after speech, 8s with no
                            // speech at all, hard cap 120s.
                            if ((heardSpeech && silentFor > 1800) ||
                                (!heardSpeech && totalFor > 8000) || totalFor > 120_000
                            ) {
                                mainHandler.post { finish() }
                            }
                        }
                    },
                    onError = { err -> Log.w("SawtVoiceSvc", "recorder error: $err") },
                    noiseIsolationEnabled = DictationVault.isNoiseIsolationEnabled(context),
                    context = context,
                    callSimulationEnabled = DictationVault.isCallSimulationEnabled(context)
                )
            }
            if (!started) {
                running = false
                onState("mic_error")
                onResult(null)
            } else {
                onState("listening")
            }
        }
    }

    fun finish() {
        if (!running || finishing) return
        finishing = true
        onState("processing")
        scope.launch {
            val (pcmFloat, _) = withContext(Dispatchers.IO) { recorder.stop() }
            val text = SawtDictationPipeline.transcribe(context, pcmFloat)
            running = false
            finishing = false
            onResult(text)
        }
    }

    fun cancel() {
        if (!running) return
        running = false
        finishing = false
        scope.launch { withContext(Dispatchers.IO) { recorder.cancel() } }
    }
}

/** (a) Official speech recognition service for on-device apps. */
class SawtRecognitionService : RecognitionService() {
    private var session: SawtVoiceSession? = null
    private var callback: Callback? = null

    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        callback = listener
        val cb = listener ?: return
        if (!SawtDictationPipeline.ready(this)) {
            try { cb.error(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) } catch (_: Throwable) {}
            return
        }
        session?.cancel()
        session = SawtVoiceSession(
            context = this,
            onState = { state ->
                try {
                    when (state) {
                        "listening" -> {
                            cb.readyForSpeech(Bundle())
                            cb.beginningOfSpeech()
                        }
                        "processing" -> cb.endOfSpeech()
                    }
                } catch (_: Throwable) {}
            },
            onResult = { text ->
                try {
                    if (text.isNullOrBlank()) {
                        cb.error(SpeechRecognizer.ERROR_NO_MATCH)
                    } else {
                        // Notice rules: target app is unknown here, so the
                        // copy/manual rule decides, same as copy output.
                        val out = DictationVault.applyNotice(this, text, targetPackage = null, isCopy = true)
                        val bundle = Bundle().apply {
                            putStringArrayList(
                                SpeechRecognizer.RESULTS_RECOGNITION,
                                arrayListOf(out)
                            )
                            putFloatArray(
                                SpeechRecognizer.CONFIDENCE_SCORES,
                                floatArrayOf(1.0f)
                            )
                        }
                        cb.results(bundle)
                    }
                } catch (_: Throwable) {}
            }
        )
        session?.start()
    }

    override fun onStopListening(listener: Callback?) {
        session?.finish()
    }

    override fun onCancel(listener: Callback?) {
        session?.cancel()
        session = null
    }

    override fun onDestroy() {
        session?.cancel()
        super.onDestroy()
    }
}

/** (b) Voice-only input method (no keyboard) for Samsung's keyboard list.
 *  Round 8: redesigned as a compact frosted-glass pill card in the bubble's
 *  design language (mascot, live dot waveform, circular vermilion button),
 *  auto-starts on open and returns to the previous keyboard after inserting.
 *  Samsung's Voice input picker does not offer third-party services (proven
 *  on Ahmad's phone), so switching to Sawt Flow Voice via the keyboard
 *  switcher is the route. */
class SawtVoiceInputMethodService : InputMethodService() {
    private var session: SawtVoiceSession? = null
    private var statusView: TextView? = null
    private var waveView: SawtWaveformView? = null
    private var actionButton: SawtCircleButtonView? = null
    private var mascotView: SawtMascotNativeView? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var state = "idle" // idle | listening | processing | done | error

    private fun isAr(): Boolean = DictationVault.getUiLang(this) == "ar"
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun glassCard(radiusDp: Int, fill: Int, stroke: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fill)
            setStroke(dp(1), stroke)
        }

    override fun onCreateInputView(): View {
        val ar = isAr()
        // Transparent stage; the floating pill card is the whole UI.
        val root = FrameLayout(this).apply {
            setPadding(dp(14), dp(10), dp(14), dp(12))
            layoutDirection = if (ar) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(12), dp(10))
            background = glassCard(28, Color.argb(242, 24, 19, 18), Color.argb(64, 255, 255, 255))
            elevation = dp(10).toFloat()
        }
        mascotView = SawtMascotNativeView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
        }
        val middle = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(10), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        statusView = TextView(this).apply {
            setTextColor(Color.parseColor("#FAF8F6"))
            textSize = 15f
            gravity = if (ar) Gravity.RIGHT else Gravity.LEFT
            maxLines = 1
        }
        waveView = SawtWaveformView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(26)
            ).apply { topMargin = dp(4) }
        }
        middle.addView(statusView)
        middle.addView(waveView)

        // Small unobtrusive back-to-keyboard ghost button.
        val backButton = TextView(this).apply {
            text = "⌨"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#A69B97"))
            background = glassCard(20, Color.argb(28, 255, 255, 255), Color.argb(36, 255, 255, 255))
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                marginEnd = dp(8)
            }
            contentDescription = if (ar) "رجوع للكيبورد" else "Back to keyboard"
            setOnClickListener { returnToKeyboard() }
        }
        actionButton = SawtCircleButtonView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(54), dp(54))
            contentDescription = if (ar) "إنهاء الإملاء" else "Finish dictation"
            setOnClickListener { onActionTap() }
        }
        card.addView(mascotView)
        card.addView(middle)
        card.addView(backButton)
        card.addView(actionButton)
        root.addView(
            card,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        render()
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (!restarting && session?.isRunning != true) startDictation()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        session?.cancel()
        session = null
        state = "idle"
        super.onFinishInputView(finishingInput)
    }

    private fun onActionTap() {
        val s = session
        if (s != null && s.isRunning) s.finish() else startDictation()
    }

    private fun returnToKeyboard() {
        session?.cancel()
        session = null
        try {
            @Suppress("DEPRECATION")
            switchToPreviousInputMethod()
        } catch (_: Throwable) {
            try { requestHideSelf(0) } catch (_: Throwable) {}
        }
    }

    private fun render() {
        val ar = isAr()
        statusView?.text = when (state) {
            "listening" -> if (ar) "عم بسمعك…" else "Listening…"
            "processing" -> if (ar) "عم فرّغ النص…" else "Transcribing…"
            "done" -> if (ar) "تم ✓" else "Done ✓"
            "error" -> if (ar) "ما سمعت نص واضح، كبسة للمحاولة" else "No clear speech, tap to retry"
            "not_ready" -> if (ar) "افتح Sawt Flow: إذن المايك والنموذج" else "Open Sawt Flow: mic + model"
            "mic_error" -> if (ar) "تعذر فتح المايكروفون" else "Microphone unavailable"
            else -> if (ar) "كبسة على المايك وبلّش احكي" else "Tap the mic and speak"
        }
        actionButton?.mode = when (state) {
            "listening" -> SawtCircleButtonView.Mode.STOP
            "processing" -> SawtCircleButtonView.Mode.BUSY
            "done" -> SawtCircleButtonView.Mode.DONE
            else -> SawtCircleButtonView.Mode.MIC
        }
        waveView?.setProcessingMode(state == "processing")
        mascotView?.mood = when (state) {
            "listening" -> MascotMood.LISTENING
            "processing" -> MascotMood.THINKING
            "done" -> MascotMood.HAPPY
            else -> MascotMood.IDLE
        }
    }

    private fun startDictation() {
        if (session?.isRunning == true) return
        state = "listening"
        render()
        session = SawtVoiceSession(
            context = this,
            onState = { st ->
                state = when (st) {
                    "listening", "processing", "not_ready", "mic_error" -> st
                    else -> state
                }
                render()
            },
            onResult = { text ->
                if (text.isNullOrBlank()) {
                    if (state != "not_ready" && state != "mic_error") state = "error"
                    render()
                    return@SawtVoiceSession
                }
                commitDictation(text)
                state = "done"
                render()
                // Brief success beat, then hand back to the previous keyboard.
                mainHandler.postDelayed({ returnToKeyboard() }, 650)
            },
            onLevel = { level -> waveView?.pushAmplitude(level) }
        )
        session?.start()
    }

    private fun commitDictation(text: String) {
        val ic = currentInputConnection ?: return
        val targetPkg = currentInputEditorInfo?.packageName
        // Dedupe: read existing field text around the cursor when allowed.
        val before = try { ic.getTextBeforeCursor(20_000, 0)?.toString() } catch (_: Throwable) { null }
        val after = try { ic.getTextAfterCursor(20_000, 0)?.toString() } catch (_: Throwable) { null }
        val existing = if (before != null || after != null) (before.orEmpty() + after.orEmpty()) else null
        val (out, deduped) = DictationVault.applyNoticeForInsert(
            this, text, targetPackage = targetPkg, isCopy = false, existingFieldText = existing
        )
        val toCommit = if (deduped && !before.isNullOrEmpty() &&
            !before.endsWith("\n\n")
        ) {
            if (before.endsWith("\n")) "\n$out" else "\n\n$out"
        } else {
            out
        }
        try {
            ic.beginBatchEdit()
            ic.commitText(toCommit, 1)
            ic.endBatchEdit()
        } catch (_: Throwable) {}
    }
}

/** Live dot waveform, same language as the bubble's AcousticDotWaveformView. */
class SawtWaveformView(context: Context) : View(context) {
    private val dotCount = 13
    private val displayed = FloatArray(dotCount) { 0.16f }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rect = RectF()
    @Volatile private var targetAmp = 0.14f
    @Volatile private var processing = false
    private var phase = 0f
    private var running = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            phase += if (processing) 0.26f else 0.18f
            val mid = (dotCount - 1) / 2f
            for (i in 0 until dotCount) {
                val dist = abs(i - mid) / mid
                val env = (1f - dist * 0.58f).coerceIn(0.30f, 1f)
                val desired = if (processing) {
                    0.18f + 0.52f * ((sin(phase - i * 0.62f) + 1f) * 0.5f) * env
                } else {
                    val organic = sin(phase * 1.15f + i * 0.92f) * 0.5f + 0.5f
                    (0.14f + targetAmp * 0.86f * (0.42f + 0.58f * organic)) * env
                }.coerceIn(0.14f, 0.96f)
                displayed[i] += (desired - displayed[i]) * 0.35f
            }
            targetAmp = (targetAmp * 0.90f).coerceAtLeast(0.14f)
            invalidate()
            postOnAnimation(this)
        }
    }

    fun pushAmplitude(amp: Float) { targetAmp = amp.coerceIn(0.14f, 1f) }
    fun setProcessingMode(p: Boolean) { processing = p }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!running) { running = true; postOnAnimation(tick) }
    }

    override fun onDetachedFromWindow() {
        running = false
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val step = w / dotCount
        val dotW = (step * 0.42f).coerceIn(2.3f * density, 3.4f * density)
        for (i in 0 until dotCount) {
            val cx = step * (i + 0.5f)
            val level = displayed[i]
            val bh = (h * level).coerceAtLeast(dotW)
            val top = (h - bh) / 2f
            val alpha = (165 + 90 * level).roundToInt().coerceIn(150, 255)
            barPaint.color = Color.argb(alpha, 255, 255, 255)
            rect.set(cx - dotW / 2f, top, cx + dotW / 2f, top + bh)
            canvas.drawRoundRect(rect, dotW / 2f, dotW / 2f, barPaint)
        }
    }
}

/** Circular vermilion action button with a canvas-drawn mic/stop/check glyph. */
class SawtCircleButtonView(context: Context) : View(context) {
    enum class Mode { MIC, STOP, BUSY, DONE }
    var mode: Mode = Mode.MIC
        set(value) { field = value; invalidate() }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        fill.color = if (mode == Mode.BUSY) Color.argb(150, 255, 66, 28) else SawtBrand.VERMILION_INT
        canvas.drawCircle(cx, cy, r, fill)
        glyph.strokeWidth = 2.4f * density
        when (mode) {
            Mode.MIC -> {
                val mw = 5.5f * density
                val mh = 10f * density
                rect.set(cx - mw, cy - mh, cx + mw, cy + mh * 0.35f)
                glyph.style = Paint.Style.FILL
                canvas.drawRoundRect(rect, mw, mw, glyph)
                glyph.style = Paint.Style.STROKE
                val aw = 9.5f * density
                rect.set(cx - aw, cy - aw * 0.75f, cx + aw, cy + aw * 1.05f)
                canvas.drawArc(rect, 15f, 150f, false, glyph)
                canvas.drawLine(cx, cy + aw * 1.02f, cx, cy + 13.5f * density, glyph)
            }
            Mode.STOP -> {
                glyph.style = Paint.Style.FILL
                val s = 6.5f * density
                rect.set(cx - s, cy - s, cx + s, cy + s)
                canvas.drawRoundRect(rect, 2.5f * density, 2.5f * density, glyph)
                glyph.style = Paint.Style.STROKE
            }
            Mode.BUSY -> {
                val s = 8f * density
                rect.set(cx - s, cy - s, cx + s, cy + s)
                canvas.drawArc(rect, -60f, 260f, false, glyph)
            }
            Mode.DONE -> {
                val s = 8f * density
                canvas.drawLine(cx - s, cy + density, cx - s * 0.25f, cy + s * 0.75f, glyph)
                canvas.drawLine(cx - s * 0.25f, cy + s * 0.75f, cx + s, cy - s * 0.7f, glyph)
            }
        }
    }
}
