package dev.sawtstudio.flow

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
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
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Wispr-Flow-grade Floating Liquid Glass Bubble & Capsule for Android.
 *
 * Features:
 * - Magnetic 6-slot edge docking (3 Left + 3 Right) with translucent drag-guide overlay
 *   and bottom-center dismiss zone — NEVER gets stranded in the middle of the screen.
 * - Real Liquid Glass surface (layered specular top sheen, directional glass rim border,
 *   and hardware WindowManager cross-window blur on Android 12+).
 * - Smooth spring morph animations (OvershootInterpolator) between Idle Bubble ->
 *   Recording Capsule (× Cancel · 60fps Fluid Equalizer · ✓ Confirm Checkmark) ->
 *   In-place Transcribing Shimmer -> Smart Outcome:
 *     - Inserted into focused text box -> compact 3.8s Confirmed + Undo pill.
 *     - Not in a text box -> auto-copied 7.5s Floating Liquid Glass Copy Card with countdown bar.
 * - Crisp synthesized Wispr-style audio chimes & tactile haptics via SoundCuePlayer.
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

    private enum class PillMode { IDLE, RECORDING, TRANSCRIBING, INSERTED_TOAST, COPY_CARD }

    private lateinit var windowManager: WindowManager
    private lateinit var layoutParams: WindowManager.LayoutParams
    private var rootFrame: FrameLayout? = null
    private var guideOverlay: DockGuideOverlayView? = null
    private var guideParams: WindowManager.LayoutParams? = null

    private var equalizerView: FluidEqualizerView? = null
    private var countdownAnimator: ValueAnimator? = null
    private var moveAnimator: ValueAnimator? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val recorder = AudioRecorder16k()

    private var mode: PillMode = PillMode.IDLE
    private var currentSlot: DockSlot = DockSlot.RIGHT_MID
    private var lastText: String = ""
    private var lastInserted: Boolean = false
    private val collapseRunnable = Runnable { transitionToMode(PillMode.IDLE) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        DictationVault.init(this)
        currentSlot = DictationVault.getDockSlot(this)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        startForegroundCompat()
        attachFloatingWindow()
        _running.value = true

        // Sync live if user taps a dock slot in MainActivity
        serviceScope.launch {
            DictationVault.dockSlot.collect { newSlot ->
                if (newSlot != currentSlot) {
                    currentSlot = newSlot
                    if (mode == PillMode.IDLE) {
                        val (tx, ty) = slotCoordinates(newSlot, dp(54), dp(54))
                        animateWindowPosition(tx, ty, 260L)
                    }
                }
            }
        }

        // Preload downloaded GGUF model in background for sub-second first dictation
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
        countdownAnimator?.cancel()
        moveAnimator?.cancel()
        recorder.cancel()
        hideDockGuides(immediate = true)
        rootFrame?.let {
            try { windowManager.removeView(it) } catch (_: Exception) {}
        }
        rootFrame = null
        serviceScope.cancel()
    }

    private fun startForegroundCompat() {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "صَوت فلو — الفقاعة العائمة",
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
            .setContentTitle("صَوت فلو جاهز")
            .setContentText("اضغط الفقاعة العائمة على طرف الشاشة للتحدث")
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

    private fun dpF(v: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        v,
        resources.displayMetrics
    )

    private fun screenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = windowManager.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun slotCoordinates(slot: DockSlot, viewW: Int, viewH: Int): Pair<Int, Int> {
        val (sw, sh) = screenSize()
        val edgeInset = dp(10)
        val x = if (slot.isRightEdge) (sw - viewW - edgeInset) else edgeInset
        val y = ((sh * slot.verticalFraction).toInt() - viewH / 2).coerceIn(dp(72), sh - viewH - dp(96))
        return x to y
    }

    private fun centerBottomCoordinates(viewW: Int, viewH: Int): Pair<Int, Int> {
        val (sw, sh) = screenSize()
        val x = ((sw - viewW) / 2).coerceAtLeast(dp(12))
        val y = (sh - viewH - dp(104)).coerceAtLeast(dp(80))
        return x to y
    }

    private fun overlayWindowType(): Int = if (Build.VERSION.SDK_INT >= 26) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }

    private fun attachFloatingWindow() {
        val idleSize = dp(54)
        val (sx, sy) = slotCoordinates(currentSlot, idleSize, idleSize)

        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        val supportsBlur = Build.VERSION.SDK_INT >= 31 && try {
            windowManager.isCrossWindowBlurEnabled
        } catch (_: Exception) {
            false
        }
        if (supportsBlur) {
            flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
        }

        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = sx
            y = sy
            if (Build.VERSION.SDK_INT >= 31 && supportsBlur) {
                blurBehindRadius = dp(22)
            }
        }

        val frame = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        rootFrame = frame
        windowManager.addView(frame, layoutParams)
        renderCurrentMode(animateEntrance = true)
    }

    private fun transitionToMode(next: PillMode) {
        mainHandler.removeCallbacks(collapseRunnable)
        countdownAnimator?.cancel()
        countdownAnimator = null

        val prev = mode
        mode = next

        // Smooth in-place switch from RECORDING -> TRANSCRIBING without rebuilding the capsule!
        if (prev == PillMode.RECORDING && next == PillMode.TRANSCRIBING) {
            equalizerView?.setProcessingMode(true)
            rootFrame?.let { root ->
                root.findViewWithTag<View>("btn_cancel")?.animate()?.alpha(0.28f)?.scaleX(0.86f)?.scaleY(0.86f)?.setDuration(180)?.start()
                root.findViewWithTag<View>("btn_confirm")?.animate()?.alpha(0.28f)?.scaleX(0.86f)?.scaleY(0.86f)?.setDuration(180)?.start()
            }
            return
        }

        renderCurrentMode(animateEntrance = true)

        when (next) {
            PillMode.INSERTED_TOAST -> mainHandler.postDelayed(collapseRunnable, 3800L)
            PillMode.COPY_CARD -> mainHandler.postDelayed(collapseRunnable, 7600L)
            else -> {}
        }
    }

    private fun renderCurrentMode(animateEntrance: Boolean) {
        val root = rootFrame ?: return
        root.removeAllViews()
        equalizerView = null

        val isAr = DictationVault.getUiLang(this) == "ar"
        val (sw, _) = screenSize()

        when (mode) {
            PillMode.IDLE -> {
                val size = dp(54)
                val pill = FrameLayout(this).apply {
                    layoutParams = FrameLayout.LayoutParams(size, size)
                    background = LiquidGlassDrawable(
                        cornerRadiusPx = dpF(20f),
                        accentColor = Color.argb(60, 110, 145, 255),
                        rimHighlightAlpha = 115
                    )
                    elevation = dpF(12f)
                }

                val emblem = SawtGlassMarkView(this).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER)
                }
                pill.addView(emblem)
                installMagneticEdgeDragAndTap(pill) { onTapIdleBubble() }
                root.addView(pill)

                val (tx, ty) = slotCoordinates(currentSlot, size, size)
                animateWindowPosition(tx, ty, if (animateEntrance) 260L else 0L)

                if (animateEntrance) {
                    pill.scaleX = 0.72f
                    pill.scaleY = 0.72f
                    pill.alpha = 0f
                    pill.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setDuration(260L)
                        .setInterpolator(OvershootInterpolator(1.1f))
                        .start()
                }
            }

            PillMode.RECORDING, PillMode.TRANSCRIBING -> {
                val pillW = dp(264).coerceAtMost(sw - dp(28))
                val pillH = dp(58)

                val capsule = LinearLayout(this).apply {
                    layoutParams = FrameLayout.LayoutParams(pillW, pillH)
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    background = LiquidGlassDrawable(
                        cornerRadiusPx = pillH / 2f,
                        accentColor = Color.argb(72, 232, 102, 62),
                        rimHighlightAlpha = 135
                    )
                    elevation = dpF(16f)
                }

                val cancelBtn = CircleVectorButton(
                    context = this,
                    kind = VectorIconKind.CLOSE,
                    fillColor = Color.argb(42, 255, 255, 255),
                    strokeColor = Color.argb(80, 255, 255, 255),
                    iconColor = Color.argb(235, 255, 255, 255)
                ).apply {
                    tag = "btn_cancel"
                    layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
                    setOnClickListener {
                        SoundCuePlayer.playCancel(this@FloatingPillService)
                        recorder.cancel()
                        transitionToMode(PillMode.IDLE)
                    }
                }

                val eq = FluidEqualizerView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                        marginStart = dp(10)
                        marginEnd = dp(10)
                    }
                    setProcessingMode(mode == PillMode.TRANSCRIBING)
                }
                equalizerView = eq

                val confirmBtn = CircleVectorButton(
                    context = this,
                    kind = VectorIconKind.CHECK,
                    fillColor = Color.rgb(248, 249, 252),
                    strokeColor = Color.argb(180, 255, 255, 255),
                    iconColor = Color.rgb(15, 18, 24)
                ).apply {
                    tag = "btn_confirm"
                    layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                    setOnClickListener {
                        if (mode == PillMode.RECORDING) {
                            SoundCuePlayer.playConfirm(this@FloatingPillService)
                            finishRecordingAndProcess()
                        }
                    }
                }

                capsule.addView(cancelBtn)
                capsule.addView(eq)
                capsule.addView(confirmBtn)
                root.addView(capsule)

                val (cx, cy) = centerBottomCoordinates(pillW, pillH)
                animateWindowPosition(cx, cy, 240L)

                if (animateEntrance) {
                    capsule.scaleX = 0.78f
                    capsule.scaleY = 0.84f
                    capsule.alpha = 0f
                    capsule.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setDuration(250L)
                        .setInterpolator(OvershootInterpolator(0.95f))
                        .start()
                }
            }

            PillMode.INSERTED_TOAST -> {
                val pillW = dp(248).coerceAtMost(sw - dp(32))
                val pillH = dp(52)

                val wrapper = FrameLayout(this).apply {
                    layoutParams = FrameLayout.LayoutParams(pillW, pillH)
                    background = LiquidGlassDrawable(
                        cornerRadiusPx = pillH / 2f,
                        accentColor = Color.argb(72, 34, 197, 138),
                        rimHighlightAlpha = 130
                    )
                    elevation = dpF(14f)
                }

                val row = LinearLayout(this).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutDirection = if (isAr) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                    setPadding(dp(14), dp(6), dp(10), dp(8))
                }

                val checkDot = CircleVectorButton(
                    context = this,
                    kind = VectorIconKind.CHECK,
                    fillColor = Color.rgb(34, 197, 138),
                    strokeColor = Color.argb(120, 255, 255, 255),
                    iconColor = Color.rgb(10, 14, 18)
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
                    isClickable = false
                }

                val label = TextView(this).apply {
                    text = if (isAr) "تم الإدراج" else "Inserted"
                    setTextColor(Color.rgb(245, 247, 250))
                    textSize = 13.5f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(10)
                        marginEnd = dp(8)
                    }
                }

                val undoPill = makeGlassPillButton(
                    label = if (isAr) "تراجع ↩" else "Undo ↩",
                    fillColor = Color.argb(46, 255, 255, 255),
                    textColor = Color.WHITE
                ) {
                    SoundCuePlayer.playCancel(this)
                    val ok = SawtAccessibilityService.undoLastInsertion()
                    if (!ok) {
                        Toast.makeText(this, if (isAr) "تعذر التراجع التلقائي" else "Undo unavailable", Toast.LENGTH_SHORT).show()
                    }
                    transitionToMode(PillMode.IDLE)
                }

                row.addView(checkDot)
                row.addView(label)
                row.addView(undoPill)
                wrapper.addView(row)

                val progressBar = CountdownLineView(this, Color.rgb(52, 211, 153)).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        pillW - dp(36),
                        dp(2),
                        Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    ).apply { bottomMargin = dp(3) }
                }
                wrapper.addView(progressBar)
                startCountdown(progressBar, 3800L)

                root.addView(wrapper)
                val (cx, cy) = centerBottomCoordinates(pillW, pillH)
                animateWindowPosition(cx, cy, 200L)
                animateCardPopIn(wrapper)
            }

            PillMode.COPY_CARD -> {
                val cardW = (sw - dp(32)).coerceAtMost(dp(380))
                val card = LinearLayout(this).apply {
                    layoutParams = FrameLayout.LayoutParams(cardW, FrameLayout.LayoutParams.WRAP_CONTENT)
                    orientation = LinearLayout.VERTICAL
                    layoutDirection = if (isAr) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                    setPadding(dp(16), dp(14), dp(16), dp(12))
                    background = LiquidGlassDrawable(
                        cornerRadiusPx = dpF(24f),
                        accentColor = Color.argb(66, 99, 132, 255),
                        rimHighlightAlpha = 140
                    )
                    elevation = dpF(18f)
                }

                val hasAcc = SawtAccessibilityService.isEnabled(this)

                // Header row: status badge + close button
                val header = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }

                val badge = TextView(this).apply {
                    text = if (isAr) {
                        if (hasAcc) "تم النسخ · لم يُحدّد حقل كتابة" else "تم النسخ للحافظة"
                    } else {
                        if (hasAcc) "Copied · No text field active" else "Copied to clipboard"
                    }
                    setTextColor(Color.argb(195, 198, 216, 255))
                    textSize = 11.5f
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }

                val closeCircle = CircleVectorButton(
                    context = this,
                    kind = VectorIconKind.CLOSE,
                    fillColor = Color.argb(34, 255, 255, 255),
                    strokeColor = Color.argb(60, 255, 255, 255),
                    iconColor = Color.argb(215, 255, 255, 255)
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                    setOnClickListener {
                        SoundCuePlayer.playCancel(this@FloatingPillService)
                        transitionToMode(PillMode.IDLE)
                    }
                }
                header.addView(badge)
                header.addView(closeCircle)

                // Transcribed text body (crisp, selectable/tappable to copy)
                val body = TextView(this).apply {
                    text = lastText
                    setTextColor(Color.rgb(248, 249, 252))
                    textSize = 15f
                    maxLines = 4
                    ellipsize = TextUtils.TruncateAt.END
                    setLineSpacing(dpF(3f), 1.0f)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(8)
                        bottomMargin = dp(12)
                    }
                    setOnClickListener {
                        SawtAccessibilityService.copyToClipboard(this@FloatingPillService, lastText)
                        SoundCuePlayer.playInserted(this@FloatingPillService)
                        Toast.makeText(this@FloatingPillService, if (isAr) "تم النسخ ✓" else "Copied ✓", Toast.LENGTH_SHORT).show()
                        transitionToMode(PillMode.IDLE)
                    }
                }

                // Action row
                val actions = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }

                val copyBtn = makeGlassPillButton(
                    label = if (isAr) "نسخ النص" else "Copy Text",
                    fillColor = Color.rgb(245, 247, 252),
                    textColor = Color.rgb(14, 17, 24)
                ) {
                    SawtAccessibilityService.copyToClipboard(this, lastText)
                    SoundCuePlayer.playInserted(this)
                    Toast.makeText(this, if (isAr) "تم نسخ النص ✓" else "Copied ✓", Toast.LENGTH_SHORT).show()
                    transitionToMode(PillMode.IDLE)
                }

                val shareBtn = makeGlassPillButton(
                    label = if (isAr) "مشاركة" else "Share",
                    fillColor = Color.argb(40, 255, 255, 255),
                    textColor = Color.WHITE
                ) {
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, lastText)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(Intent.createChooser(sendIntent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    transitionToMode(PillMode.IDLE)
                }

                actions.addView(copyBtn)
                actions.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), 1) })
                actions.addView(shareBtn)

                val progressBar = CountdownLineView(this, Color.argb(210, 140, 178, 255)).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(3)
                    ).apply { topMargin = dp(12) }
                }
                startCountdown(progressBar, 7600L)

                card.addView(header)
                card.addView(body)
                card.addView(actions)
                card.addView(progressBar)

                root.addView(card)

                card.measure(
                    View.MeasureSpec.makeMeasureSpec(cardW, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                val estH = card.measuredHeight.coerceAtLeast(dp(132))
                val (cx, cy) = centerBottomCoordinates(cardW, estH)
                animateWindowPosition(cx, cy, 220L)
                animateCardPopIn(card)
            }
        }

        try {
            windowManager.updateViewLayout(root, layoutParams)
        } catch (_: Exception) {}
    }

    private fun animateCardPopIn(v: View) {
        v.scaleX = 0.88f
        v.scaleY = 0.88f
        v.alpha = 0f
        v.animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(230L)
            .setInterpolator(OvershootInterpolator(0.85f))
            .start()
    }

    private fun startCountdown(bar: CountdownLineView, durationMs: Long) {
        countdownAnimator?.cancel()
        countdownAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = durationMs
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                bar.progress = anim.animatedValue as Float
            }
            start()
        }
    }

    private fun animateWindowPosition(targetX: Int, targetY: Int, durationMs: Long) {
        moveAnimator?.cancel()
        val root = rootFrame ?: return
        if (durationMs <= 0L) {
            layoutParams.x = targetX
            layoutParams.y = targetY
            try { windowManager.updateViewLayout(root, layoutParams) } catch (_: Exception) {}
            return
        }
        val startX = layoutParams.x
        val startY = layoutParams.y
        moveAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = OvershootInterpolator(0.9f)
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                layoutParams.x = (startX + (targetX - startX) * t).toInt()
                layoutParams.y = (startY + (targetY - startY) * t).toInt()
                try { windowManager.updateViewLayout(root, layoutParams) } catch (_: Exception) {}
            }
            start()
        }
    }

    private fun showDockGuides(initialSlot: DockSlot) {
        if (guideOverlay != null) return
        val overlay = DockGuideOverlayView(this).apply {
            highlightedSlot = initialSlot
            alpha = 0f
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        guideOverlay = overlay
        guideParams = params
        try {
            windowManager.addView(overlay, params)
            overlay.animate().alpha(1f).setDuration(160L).setInterpolator(DecelerateInterpolator()).start()
        } catch (_: Exception) {
            guideOverlay = null
        }
    }

    private fun hideDockGuides(immediate: Boolean = false) {
        val overlay = guideOverlay ?: return
        guideOverlay = null
        guideParams = null
        if (immediate) {
            try { windowManager.removeView(overlay) } catch (_: Exception) {}
            return
        }
        overlay.animate()
            .alpha(0f)
            .setDuration(150L)
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    try { windowManager.removeView(overlay) } catch (_: Exception) {}
                }
            })
            .start()
    }

    private fun findNearestSlot(centerX: Float, centerY: Float): DockSlot {
        val (sw, sh) = screenSize()
        val isRight = centerX >= sw / 2f
        val candidates = DockSlot.entries.filter { it.isRightEdge == isRight }
        return candidates.minByOrNull { slot ->
            val sy = sh * slot.verticalFraction
            abs(centerY - sy)
        } ?: currentSlot
    }

    private fun isOverDismissZone(centerX: Float, centerY: Float): Boolean {
        val (sw, sh) = screenSize()
        val dx = centerX - (sw / 2f)
        val dy = centerY - (sh - dp(92).toFloat())
        return hypot(dx, dy) < dp(62).toFloat()
    }

    private fun installMagneticEdgeDragAndTap(view: View, onTap: () -> Unit) {
        var initX = 0
        var initY = 0
        var downX = 0f
        var downY = 0f
        var moved = false
        var lastSnappedSlot: DockSlot? = null
        var lastDismissHover = false

        view.setOnTouchListener { v, event ->
            val root = rootFrame ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    moveAnimator?.cancel()
                    initX = layoutParams.x
                    initY = layoutParams.y
                    downX = event.rawX
                    downY = event.rawY
                    moved = false
                    lastSnappedSlot = currentSlot
                    lastDismissHover = false
                    v.animate().scaleX(0.90f).scaleY(0.90f).setDuration(90L).start()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (!moved && (abs(dx) > dp(7) || abs(dy) > dp(7))) {
                        moved = true
                        showDockGuides(currentSlot)
                        v.animate().scaleX(1.06f).scaleY(1.06f).setDuration(120L).start()
                    }
                    if (moved) {
                        layoutParams.x = initX + dx
                        layoutParams.y = initY + dy
                        try { windowManager.updateViewLayout(root, layoutParams) } catch (_: Exception) {}

                        val cx = layoutParams.x + v.width / 2f
                        val cy = layoutParams.y + v.height / 2f
                        val dismissHover = isOverDismissZone(cx, cy)
                        if (dismissHover) {
                            if (!lastDismissHover) {
                                SoundCuePlayer.playSnapTick(this)
                                lastDismissHover = true
                            }
                            guideOverlay?.updateTarget(null, dismissActive = true)
                        } else {
                            lastDismissHover = false
                            val nearest = findNearestSlot(cx, cy)
                            if (nearest != lastSnappedSlot) {
                                SoundCuePlayer.playSnapTick(this)
                                lastSnappedSlot = nearest
                            }
                            guideOverlay?.updateTarget(nearest, dismissActive = false)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(140L).setInterpolator(OvershootInterpolator()).start()
                    if (!moved) {
                        onTap()
                    } else {
                        hideDockGuides()
                        val cx = layoutParams.x + v.width / 2f
                        val cy = layoutParams.y + v.height / 2f
                        if (isOverDismissZone(cx, cy)) {
                            SoundCuePlayer.playCancel(this)
                            stopSelf()
                        } else {
                            val chosen = findNearestSlot(cx, cy)
                            currentSlot = chosen
                            DictationVault.setDockSlot(this, chosen)
                            val (tx, ty) = slotCoordinates(chosen, v.width.coerceAtLeast(dp(54)), v.height.coerceAtLeast(dp(54)))
                            animateWindowPosition(tx, ty, 280L)
                        }
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun makeGlassPillButton(
        label: String,
        fillColor: Int,
        textColor: Int,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(textColor)
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = PillSolidDrawable(fillColor, dpF(16f))
            setPadding(dp(13), dp(7), dp(13), dp(7))
            setOnClickListener { v ->
                v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(60L).withEndAction {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(90L).start()
                    onClick()
                }.start()
            }
        }
    }

    private fun onTapIdleBubble() {
        val activeModel = DictationVault.getActiveModel(this)
        if (!ModelManager.isDownloaded(this, activeModel)) {
            SoundCuePlayer.playCancel(this)
            val isAr = DictationVault.getUiLang(this) == "ar"
            Toast.makeText(
                this,
                if (isAr) "حمّل نموذج Nano (335 MB) من التطبيق أولاً" else "Download Nano (335 MB) inside Sawt Flow first",
                Toast.LENGTH_LONG
            ).show()
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }

        SoundCuePlayer.playStart(this)
        transitionToMode(PillMode.RECORDING)

        val started = recorder.start { level, _ ->
            mainHandler.post {
                equalizerView?.pushAmplitude(level)
            }
        }
        if (!started) {
            SoundCuePlayer.playCancel(this)
            Toast.makeText(this, "تعذر فتح المايكروفون", Toast.LENGTH_SHORT).show()
            transitionToMode(PillMode.IDLE)
        }
    }

    private fun finishRecordingAndProcess() {
        val (pcmFloat, pcmShort) = recorder.stop()
        if (pcmFloat.size < 2800) {
            SoundCuePlayer.playCancel(this)
            transitionToMode(PillMode.IDLE)
            return
        }
        transitionToMode(PillMode.TRANSCRIBING)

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
                transitionToMode(PillMode.IDLE)
                return@launch
            }

            if (SawtNativeEngine.loadedModelId != activeModel) {
                val loadRes = SawtNativeEngine.loadModel(activeModel, modelFile.absolutePath)
                if (loadRes.isFailure) {
                    SoundCuePlayer.playCancel(this@FloatingPillService)
                    Toast.makeText(
                        this@FloatingPillService,
                        loadRes.exceptionOrNull()?.message ?: "Load failed",
                        Toast.LENGTH_LONG
                    ).show()
                    transitionToMode(PillMode.IDLE)
                    return@launch
                }
            }

            val t0 = System.currentTimeMillis()
            val res = SawtNativeEngine.transcribe(pcmFloat, language, cleanStyle)
            val elapsedSec = (System.currentTimeMillis() - t0) / 1000.0

            val text = res.getOrNull()?.trim().orEmpty()
            if (text.isBlank()) {
                SoundCuePlayer.playCancel(this@FloatingPillService)
                val err = res.exceptionOrNull()?.message
                if (!err.isNullOrBlank()) {
                    Toast.makeText(this@FloatingPillService, err, Toast.LENGTH_SHORT).show()
                }
                transitionToMode(PillMode.IDLE)
                return@launch
            }

            // 1. Always protect transcript + 16kHz WAV inside local Vault FIRST
            DictationVault.addEntry(
                context = this@FloatingPillService,
                text = text,
                durationSec = durationSec,
                elapsedSec = elapsedSec,
                modelId = activeModel,
                audioPath = if (wavFile.isFile) wavFile.absolutePath else null
            )

            // 2. Smart Wispr Outcome:
            //    - Focused text field & Accessibility active -> insert immediately + 3.8s Undo pill!
            //    - Otherwise -> auto-copy + 7.5s Floating Liquid Glass Copy Card!
            val inserted = SawtAccessibilityService.insertTextIntoActiveField(this@FloatingPillService, text)
            lastText = text
            lastInserted = inserted
            SoundCuePlayer.playInserted(this@FloatingPillService)
            transitionToMode(if (inserted) PillMode.INSERTED_TOAST else PillMode.COPY_CARD)
        }
    }

    // =========================================================================
    // Custom Liquid Glass Drawables & 60fps Fluid Visualizers
    // =========================================================================

    /**
     * Multi-layer Liquid Glass drawable: deep obsidian frosted body + subtle radial accent bloom
     * + top specular reflection lip + directional refraction border rim.
     */
    private class LiquidGlassDrawable(
        private val cornerRadiusPx: Float,
        private val accentColor: Int,
        private val rimHighlightAlpha: Int
    ) : Drawable() {

        private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bloomPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.6f
        }
        private val rect = RectF()
        private val sheenRect = RectF()
        private val clipPath = Path()

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            rect.set(b.left + 1.5f, b.top + 1.5f, b.right - 1.5f, b.bottom - 1.5f)
            val r = cornerRadiusPx.coerceAtMost(rect.height() / 2f)

            // 1. Frosted obsidian glass core
            bodyPaint.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.bottom,
                intArrayOf(
                    Color.argb(226, 22, 26, 36),
                    Color.argb(238, 12, 15, 22)
                ),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rect, r, r, bodyPaint)

            // 2. Soft internal ambient accent bloom clipped to pill
            clipPath.reset()
            clipPath.addRoundRect(rect, r, r, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)

            bloomPaint.shader = RadialGradient(
                rect.centerX(),
                rect.top,
                rect.width().coerceAtLeast(rect.height()) * 0.85f,
                accentColor,
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(rect, bloomPaint)

            // 3. Top glass specular highlight reflection band
            sheenRect.set(rect.left, rect.top, rect.right, rect.top + rect.height() * 0.44f)
            sheenPaint.shader = LinearGradient(
                sheenRect.left, sheenRect.top, sheenRect.left, sheenRect.bottom,
                Color.argb(46, 255, 255, 255),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(sheenRect, sheenPaint)
            canvas.restore()

            // 4. Directional glass rim refraction stroke
            rimPaint.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.bottom,
                intArrayOf(
                    Color.argb(rimHighlightAlpha, 255, 255, 255),
                    Color.argb(26, 255, 255, 255),
                    Color.argb((rimHighlightAlpha * 0.48f).toInt(), 255, 255, 255)
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rect, r, r, rimPaint)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class PillSolidDrawable(private val color: Int, private val radiusPx: Float) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = this@PillSolidDrawable.color }
        private val rect = RectF()
        override fun draw(canvas: Canvas) {
            rect.set(bounds)
            canvas.drawRoundRect(rect, radiusPx, radiusPx, paint)
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private enum class VectorIconKind { CLOSE, CHECK }

    /** Crisp custom-drawn circular vector button for Cancel (×) and Confirm Checkmark (✓). */
    private class CircleVectorButton(
        context: Context,
        private val kind: VectorIconKind,
        fillColor: Int,
        strokeColor: Int,
        iconColor: Int
    ) : View(context) {

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fillColor
            style = Paint.Style.FILL
        }
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strokeColor
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
        }
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = iconColor
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (isClickable) {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> animate().scaleX(0.88f).scaleY(0.88f).setDuration(75L).start()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        animate().scaleX(1f).scaleY(1f).setDuration(120L).setInterpolator(OvershootInterpolator()).start()
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = (width.coerceAtMost(height) / 2f) - 2f
            canvas.drawCircle(cx, cy, r, fillPaint)
            canvas.drawCircle(cx, cy, r, rimPaint)

            iconPaint.strokeWidth = (r * 0.165f).coerceAtLeast(4.2f)
            when (kind) {
                VectorIconKind.CLOSE -> {
                    val d = r * 0.34f
                    canvas.drawLine(cx - d, cy - d, cx + d, cy + d, iconPaint)
                    canvas.drawLine(cx + d, cy - d, cx - d, cy + d, iconPaint)
                }
                VectorIconKind.CHECK -> {
                    path.reset()
                    path.moveTo(cx - r * 0.38f, cy + r * 0.02f)
                    path.lineTo(cx - r * 0.10f, cy + r * 0.30f)
                    path.lineTo(cx + r * 0.40f, cy - r * 0.26f)
                    canvas.drawPath(path, iconPaint)
                }
            }
        }
    }

    /** Clean minimal geometric acoustic glyph inside the idle frosted glass bubble. */
    private class SawtGlassMarkView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(248, 250, 255)
            style = Paint.Style.FILL
        }
        private val heights = floatArrayOf(0.28f, 0.58f, 0.90f, 0.58f, 0.28f)
        private val rect = RectF()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val bw = (w * 0.115f).coerceAtLeast(4f)
            val step = w / (heights.size + 1)
            for (i in heights.indices) {
                val cx = step * (i + 1)
                val bh = (h * heights[i]).coerceAtLeast(bw)
                val top = (h - bh) / 2f
                rect.set(cx - bw / 2f, top, cx + bw / 2f, top + bh)
                canvas.drawRoundRect(rect, bw / 2f, bw / 2f, paint)
            }
        }
    }

    /**
     * Smooth 60fps symmetrical glowing voice equalizer (Wispr Flow style).
     * Morphs seamlessly into a flowing luminous shimmer wave while transcribing.
     */
    private class FluidEqualizerView(context: Context) : View(context) {
        private val barCount = 17
        private val displayed = FloatArray(barCount) { 0.18f }
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rect = RectF()

        @Volatile private var targetAmp = 0.18f
        @Volatile private var processing = false
        private var phase = 0f

        private val tick = object : Runnable {
            override fun run() {
                phase += if (processing) 0.24f else 0.18f
                val mid = (barCount - 1) / 2f
                for (i in 0 until barCount) {
                    val dist = abs(i - mid) / mid // 0 at center, 1 at edge
                    val envelope = (1f - dist * 0.72f).coerceIn(0.22f, 1f)
                    val desired = if (processing) {
                        0.22f + 0.56f * ((sin(phase - i * 0.48f) + 1f) * 0.5f) * envelope
                    } else {
                        val organic = (sin(phase * 1.15f + i * 0.75f) * 0.5f + 0.5f)
                        val live = (0.14f + targetAmp * 0.86f * (0.45f + 0.55f * organic)) * envelope
                        live.coerceIn(0.14f, 0.98f)
                    }
                    // Silky exponential spring smoothing
                    displayed[i] += (desired - displayed[i]) * 0.32f
                }
                // Gentle decay between mic callbacks
                targetAmp = (targetAmp * 0.92f).coerceAtLeast(0.15f)
                invalidate()
                postOnAnimation(this)
            }
        }

        fun pushAmplitude(amp: Float) {
            targetAmp = amp.coerceIn(0.15f, 1.0f)
        }

        fun setProcessingMode(isProcessing: Boolean) {
            processing = isProcessing
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            postOnAnimation(tick)
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(tick)
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val step = w / barCount
            val bw = (step * 0.44f).coerceIn(4f, 7f)

            for (i in 0 until barCount) {
                val cx = step * (i + 0.5f)
                val level = displayed[i]
                val bh = (h * level).coerceAtLeast(bw)
                val top = (h - bh) / 2f
                barPaint.color = if (processing) {
                    val a = (135 + 120 * level).toInt().coerceIn(120, 255)
                    Color.argb(a, 145, 195, 255)
                } else {
                    val a = (160 + 95 * level).toInt().coerceIn(150, 255)
                    Color.argb(a, 255, 255, 255)
                }
                rect.set(cx - bw / 2f, top, cx + bw / 2f, top + bh)
                canvas.drawRoundRect(rect, bw / 2f, bw / 2f, barPaint)
            }
        }
    }

    /** Hairline smooth countdown bar at the bottom of the Confirmed Pill & Copy Card. */
    private class CountdownLineView(context: Context, barColor: Int) : View(context) {
        var progress: Float = 1f
            set(value) {
                field = value.coerceIn(0f, 1f)
                invalidate()
            }
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(36, 255, 255, 255) }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = barColor }
        private val rect = RectF()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val r = height / 2f
            rect.set(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawRoundRect(rect, r, r, trackPaint)
            rect.set(0f, 0f, width * progress, height.toFloat())
            canvas.drawRoundRect(rect, r, r, fillPaint)
        }
    }

    /**
     * Full-screen magnetic snap-guide overlay visible ONLY while dragging the floating bubble.
     * Shows 6 clean edge dock targets (3 Left + 3 Right) + bottom-center Hide (×) drop zone.
     */
    private class DockGuideOverlayView(context: Context) : View(context) {
        var highlightedSlot: DockSlot? = null
        private var dismissHighlighted = false

        private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(72, 6, 8, 14)
        }
        private val slotIdleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(46, 255, 255, 255)
        }
        private val slotIdleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(95, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }
        private val slotActiveFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(128, 120, 175, 255)
        }
        private val slotActiveStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(235, 235, 245, 255)
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        private val dismissFill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dismissStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 6f
            strokeCap = Paint.Cap.ROUND
        }
        private val rect = RectF()

        private fun dp(v: Float): Float = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics
        )

        fun updateTarget(slot: DockSlot?, dismissActive: Boolean) {
            if (highlightedSlot != slot || dismissHighlighted != dismissActive) {
                highlightedSlot = slot
                dismissHighlighted = dismissActive
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            canvas.drawRect(0f, 0f, w, h, scrimPaint)

            val slotW = dp(58f)
            val slotH = dp(58f)
            val inset = dp(8f)
            val rad = dp(20f)

            for (slot in DockSlot.entries) {
                val active = slot == highlightedSlot && !dismissHighlighted
                val sx = if (slot.isRightEdge) (w - slotW - inset) else inset
                val sy = (h * slot.verticalFraction - slotH / 2f).coerceIn(dp(72f), h - slotH - dp(96f))
                val grow = if (active) dp(4f) else 0f
                rect.set(sx - grow, sy - grow, sx + slotW + grow, sy + slotH + grow)
                canvas.drawRoundRect(rect, rad, rad, if (active) slotActiveFill else slotIdleFill)
                canvas.drawRoundRect(rect, rad, rad, if (active) slotActiveStroke else slotIdleStroke)
            }

            // Bottom-center Hide/Dismiss target
            val cx = w / 2f
            val cy = h - dp(92f)
            val r = if (dismissHighlighted) dp(34f) else dp(28f)
            dismissFill.color = if (dismissHighlighted) Color.argb(205, 230, 72, 72) else Color.argb(145, 26, 28, 36)
            dismissStroke.color = if (dismissHighlighted) Color.argb(240, 255, 220, 220) else Color.argb(120, 255, 255, 255)
            canvas.drawCircle(cx, cy, r, dismissFill)
            canvas.drawCircle(cx, cy, r, dismissStroke)
            val d = dp(9f)
            canvas.drawLine(cx - d, cy - d, cx + d, cy + d, crossPaint)
            canvas.drawLine(cx + d, cy - d, cx - d, cy + d, crossPaint)
        }
    }
}
