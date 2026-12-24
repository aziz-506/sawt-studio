package dev.sawtstudio.flow

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import kotlin.math.abs

/**
 * Wispr-Flow-style Floating Square/Pill hovering over every Android app.
 * - Idle: compact draggable frosted terracotta square with Sawt 5-bar wave emblem.
 * - Tap once: expands into a live recording pill with real-time waveform + timer + Cancel/Insert.
 * - Tap again: transcribes locally on-device with Cohere Transcribe 2.0 Nano (335 MB GGUF),
 *   auto-inserts into the focused app, and displays a 6.5s Safety Bar (Undo · Copy · Re-Insert).
 */
class FloatingPillService : Service() {

    companion object {
        private const val CHANNEL_ID = "sawt_flow_overlay"
        private const val NOTIF_ID = 7860

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running

        fun start(context: Context) {
            val intent = Intent(context, FloatingPillService::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingPillService::class.java))
        }
    }

    private enum class PillMode { IDLE, RECORDING, TRANSCRIBING, SAFETY_BAR }

    private lateinit var windowManager: WindowManager
    private lateinit var layoutParams: WindowManager.LayoutParams
    private var rootContainer: LinearLayout? = null
    private var waveView: MiniWaveView? = null
    private var statusText: TextView? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val recorder = AudioRecorder16k()

    private var mode: PillMode = PillMode.IDLE
    private var lastText: String = ""
    private val collapseRunnable = Runnable { setMode(PillMode.IDLE) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        DictationVault.init(this)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        startForegroundCompat()
        attachFloatingView()
        _running.value = true

        // Warm-load active GGUF model in background if already downloaded
        val activeModel = DictationVault.getActiveModel(this)
        val modelFile = ModelManager.modelFile(this, activeModel)
        if (modelFile != null && ModelManager.isDownloaded(this, activeModel)) {
            serviceScope.launch {
                SawtNativeEngine.loadModel(activeModel, modelFile.absolutePath)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        _running.value = false
        mainHandler.removeCallbacks(collapseRunnable)
        recorder.cancel()
        rootContainer?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {}
        }
        rootContainer = null
        serviceScope.cancel()
    }

    private fun startForegroundCompat() {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "صَوت فلو — المربع العائم",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(ch)
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notif = builder
            .setContentTitle("صَوت فلو نشط")
            .setContentText("اضغط المربع العائم فوق أي تطبيق للتحدث والإملاء الفوري")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(openPending)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        v.toFloat(),
        resources.displayMetrics
    ).toInt()

    private fun attachFloatingView() {
        val type = if (Build.VERSION.SDK_INT >= 26) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(260)
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            elevation = dp(10).toFloat()
        }
        rootContainer = container
        windowManager.addView(container, layoutParams)
        renderCurrentMode()
    }

    private fun setMode(next: PillMode) {
        mainHandler.removeCallbacks(collapseRunnable)
        mode = next
        renderCurrentMode()
        if (next == PillMode.SAFETY_BAR) {
            mainHandler.postDelayed(collapseRunnable, 6500L)
        }
    }

    private fun renderCurrentMode() {
        val container = rootContainer ?: return
        container.removeAllViews()
        val isAr = DictationVault.getUiLang(this) == "ar"

        when (mode) {
            PillMode.IDLE -> {
                // Wispr-Flow compact rounded frosted terracotta square (56dp x 56dp)
                val bg = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(18).toFloat()
                    setColor(Color.argb(238, 196, 77, 35))
                    setStroke(dp(1), Color.argb(120, 255, 255, 255))
                }
                container.background = bg
                container.setPadding(dp(12), dp(12), dp(12), dp(12))

                val icon = SawtWaveEmblemView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
                }
                container.addView(icon)
                installDragAndTap(container) { onTapIdleSquare() }
            }

            PillMode.RECORDING -> {
                val bg = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(24).toFloat()
                    setColor(Color.argb(242, 22, 26, 31))
                    setStroke(dp(1), Color.argb(110, 240, 130, 90))
                }
                container.background = bg
                container.setPadding(dp(12), dp(10), dp(12), dp(10))

                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }

                val cancelBtn = makePillButton("×", Color.argb(45, 255, 255, 255), Color.WHITE) {
                    recorder.cancel()
                    setMode(PillMode.IDLE)
                }

                val wave = MiniWaveView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(92), dp(30)).apply {
                        marginStart = dp(8)
                        marginEnd = dp(8)
                    }
                }
                waveView = wave

                val timerTv = TextView(this).apply {
                    text = "00:00"
                    setTextColor(Color.WHITE)
                    textSize = 12f
                    setPadding(dp(4), 0, dp(8), 0)
                }
                statusText = timerTv

                val insertBtn = makePillButton(
                    if (isAr) "إدراج ✓" else "Insert ✓",
                    Color.rgb(196, 77, 35),
                    Color.WHITE
                ) {
                    finishRecordingAndInsert()
                }

                row.addView(cancelBtn)
                row.addView(wave)
                row.addView(timerTv)
                row.addView(insertBtn)
                container.addView(row)
                installDragOnly(container)
            }

            PillMode.TRANSCRIBING -> {
                val bg = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(24).toFloat()
                    setColor(Color.argb(242, 22, 26, 31))
                    setStroke(dp(1), Color.argb(110, 46, 168, 128))
                }
                container.background = bg
                container.setPadding(dp(16), dp(12), dp(16), dp(12))

                val tv = TextView(this).apply {
                    text = if (isAr) "جاري التحويل محلياً…" else "Transcribing locally…"
                    setTextColor(Color.WHITE)
                    textSize = 13f
                }
                container.addView(tv)
                installDragOnly(container)
            }

            PillMode.SAFETY_BAR -> {
                val bg = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(22).toFloat()
                    setColor(Color.argb(245, 22, 26, 31))
                    setStroke(dp(1), Color.argb(95, 255, 255, 255))
                }
                container.background = bg
                container.setPadding(dp(12), dp(10), dp(12), dp(10))

                val preview = TextView(this).apply {
                    text = lastText.take(64) + if (lastText.length > 64) "…" else ""
                    setTextColor(Color.argb(235, 244, 241, 234))
                    textSize = 12.5f
                    maxLines = 1
                    setPadding(dp(4), 0, dp(4), dp(8))
                }

                val actions = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }

                val undoBtn = makePillButton(
                    if (isAr) "تراجع" else "Undo",
                    Color.argb(55, 255, 255, 255),
                    Color.WHITE
                ) {
                    val ok = SawtAccessibilityService.undoLastInsertion()
                    Toast.makeText(
                        this,
                        if (ok) (if (isAr) "تم التراجع" else "Undone") else (if (isAr) "فعّل خدمة الإدراج للتراجع التلقائي" else "Enable Accessibility for field undo"),
                        Toast.LENGTH_SHORT
                    ).show()
                    setMode(PillMode.IDLE)
                }

                val copyBtn = makePillButton(
                    if (isAr) "نسخ" else "Copy",
                    Color.argb(55, 255, 255, 255),
                    Color.WHITE
                ) {
                    SawtAccessibilityService.copyToClipboard(this, lastText)
                    Toast.makeText(this, if (isAr) "تم نسخ النص" else "Copied", Toast.LENGTH_SHORT).show()
                }

                val pasteBtn = makePillButton(
                    if (isAr) "إعادة لصق" else "Re-Insert",
                    Color.rgb(22, 121, 90),
                    Color.WHITE
                ) {
                    SawtAccessibilityService.insertTextIntoActiveField(this, lastText)
                }

                val closeBtn = makePillButton("×", Color.argb(35, 255, 255, 255), Color.WHITE) {
                    setMode(PillMode.IDLE)
                }

                actions.addView(undoBtn)
                actions.addView(spaceView(dp(6)))
                actions.addView(copyBtn)
                actions.addView(spaceView(dp(6)))
                actions.addView(pasteBtn)
                actions.addView(spaceView(dp(6)))
                actions.addView(closeBtn)

                container.addView(preview)
                container.addView(actions)
                installDragOnly(container)
            }
        }

        try {
            windowManager.updateViewLayout(container, layoutParams)
        } catch (_: Exception) {}
    }

    private fun spaceView(widthPx: Int) = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(widthPx, 1)
    }

    private fun makePillButton(label: String, bgColor: Int, textColor: Int, onClick: () -> Unit): TextView {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(bgColor)
        }
        return TextView(this).apply {
            text = label
            setTextColor(textColor)
            textSize = 12f
            background = bg
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { onClick() }
        }
    }

    private fun installDragAndTap(view: View, onTap: () -> Unit) {
        var initX = 0
        var initY = 0
        var downX = 0f
        var downY = 0f
        var moved = false

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = layoutParams.x
                    initY = layoutParams.y
                    downX = event.rawX
                    downY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) moved = true
                    layoutParams.x = initX + dx
                    layoutParams.y = initY + dy
                    try {
                        windowManager.updateViewLayout(view, layoutParams)
                    } catch (_: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) onTap()
                    true
                }
                else -> false
            }
        }
    }

    private fun installDragOnly(view: View) {
        var initX = 0
        var initY = 0
        var downX = 0f
        var downY = 0f
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = layoutParams.x
                    initY = layoutParams.y
                    downX = event.rawX
                    downY = event.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (abs(dx) > 12 || abs(dy) > 12) {
                        layoutParams.x = initX + dx
                        layoutParams.y = initY + dy
                        try {
                            windowManager.updateViewLayout(view, layoutParams)
                        } catch (_: Exception) {}
                        true
                    } else false
                }
                else -> false
            }
        }
    }

    private fun onTapIdleSquare() {
        val activeModel = DictationVault.getActiveModel(this)
        if (!ModelManager.isDownloaded(this, activeModel)) {
            val isAr = DictationVault.getUiLang(this) == "ar"
            Toast.makeText(
                this,
                if (isAr) "افتح تطبيق صَوت فلو لتحميل نموذج Nano (335 MB) أولاً" else "Open Sawt Flow to download Nano (335 MB) first",
                Toast.LENGTH_LONG
            ).show()
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }

        setMode(PillMode.RECORDING)
        val started = recorder.start { level, elapsedSec ->
            mainHandler.post {
                waveView?.pushLevel(level)
                val sec = elapsedSec.toInt()
                statusText?.text = String.format("%02d:%02d", sec / 60, sec % 60)
            }
        }
        if (!started) {
            Toast.makeText(this, "تعذر فتح المايكروفون", Toast.LENGTH_SHORT).show()
            setMode(PillMode.IDLE)
        }
    }

    private fun finishRecordingAndInsert() {
        val (pcmFloat, pcmShort) = recorder.stop()
        if (pcmFloat.size < 3200) {
            setMode(PillMode.IDLE)
            return
        }
        setMode(PillMode.TRANSCRIBING)

        val activeModel = DictationVault.getActiveModel(this)
        val modelFile = ModelManager.modelFile(this, activeModel)
        val language = DictationVault.getLanguage(this)
        val cleanStyle = DictationVault.isCleanStyle(this)

        serviceScope.launch {
            val durationSec = pcmFloat.size / 16_000.0
            val wavFile = File(DictationVault.recordingsDir(this@FloatingPillService), "rec_${UUID.randomUUID()}.wav")
            try {
                AudioRecorder16k.writeWav16k(wavFile, pcmShort)
            } catch (_: Exception) {}

            if (modelFile == null || !modelFile.isFile) {
                setMode(PillMode.IDLE)
                return@launch
            }

            if (SawtNativeEngine.loadedModelId != activeModel) {
                val loadRes = SawtNativeEngine.loadModel(activeModel, modelFile.absolutePath)
                if (loadRes.isFailure) {
                    Toast.makeText(this@FloatingPillService, loadRes.exceptionOrNull()?.message ?: "Load failed", Toast.LENGTH_LONG).show()
                    setMode(PillMode.IDLE)
                    return@launch
                }
            }

            val t0 = System.currentTimeMillis()
            val res = SawtNativeEngine.transcribe(pcmFloat, language, cleanStyle)
            val elapsedSec = (System.currentTimeMillis() - t0) / 1000.0

            val text = res.getOrNull()?.trim().orEmpty()
            if (text.isBlank()) {
                val err = res.exceptionOrNull()?.message
                if (!err.isNullOrBlank()) {
                    Toast.makeText(this@FloatingPillService, err, Toast.LENGTH_SHORT).show()
                }
                setMode(PillMode.IDLE)
                return@launch
            }

            // 1. Save safely into local Vault BEFORE inserting
            DictationVault.addEntry(
                context = this@FloatingPillService,
                text = text,
                durationSec = durationSec,
                elapsedSec = elapsedSec,
                modelId = activeModel,
                audioPath = if (wavFile.isFile) wavFile.absolutePath else null
            )

            // 2. Insert directly into the active Android app's text field (or copy cleanly)
            SawtAccessibilityService.insertTextIntoActiveField(this@FloatingPillService, text)
            lastText = text
            setMode(PillMode.SAFETY_BAR)
        }
    }

    /** Crisp 5-bar Sawt emblem drawn natively inside the floating square. */
    private class SawtWaveEmblemView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(255, 253, 249)
            style = Paint.Style.FILL
        }
        private val bars = floatArrayOf(0.28f, 0.56f, 0.82f, 0.56f, 0.30f)

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val bw = w * 0.11f
            val step = w / (bars.size + 1)
            for (i in bars.indices) {
                val cx = step * (i + 1)
                val bh = h * bars[i]
                val top = (h - bh) / 2f
                val rect = RectF(cx - bw / 2f, top, cx + bw / 2f, top + bh)
                canvas.drawRoundRect(rect, bw / 2f, bw / 2f, paint)
            }
        }
    }

    /** Smooth reactive waveform bars inside the expanded recording pill. */
    private class MiniWaveView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(240, 130, 90)
            style = Paint.Style.FILL
        }
        private val levels = FloatArray(14) { 0.22f }

        fun pushLevel(v: Float) {
            for (i in 0 until levels.size - 1) levels[i] = levels[i + 1]
            levels[levels.lastIndex] = v.coerceIn(0.15f, 1f)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val gap = w / levels.size
            val bw = (gap * 0.52f).coerceAtLeast(3f)
            for (i in levels.indices) {
                val cx = gap * (i + 0.5f)
                val bh = (h * levels[i]).coerceAtLeast(bw)
                val top = (h - bh) / 2f
                canvas.drawRoundRect(RectF(cx - bw / 2f, top, cx + bw / 2f, top + bh), bw / 2f, bw / 2f, paint)
            }
        }
    }
}
