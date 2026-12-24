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
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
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
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Sawt Flow Wispr-Style Floating Mascot Bubble & Dictation Capsule (Vermilion #FF421C + Pure White + Obsidian).
 *
 * - Idle: Living 60fps blinking/breathing Sawt Mascot inside a bold #FF421C squircle docked cleanly
 *   to one of 6 magnetic screen-edge slots (3 Left + 3 Right) with drag guides & bottom-center × dismiss.
 * - Tap: Plays crisp Wispr start chime -> smoothly springs open into a razor-clean #120E0D capsule:
 *   [ × Cancel ] · [ Live Voice-Reactive Mascot + 60fps Equalizer ] · [ ✓ Vermilion Checkmark ].
 * - Confirm (✓): Mascot switches smoothly in-place to THINKING animation while transcribe.cpp runs locally.
 * - Outcome:
 *   - Inside a text field -> instant insertion + 3.8s Happy Mascot Confirmed + Undo pill.
 *   - Outside a text field -> auto-copied 7.5s Floating Result Card with countdown bar + Copy button.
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

    private var activeMascot: SawtMascotNativeView? = null
    private var equalizerView: CrispEqualizerView? = null
    private var countdownAnimator: ValueAnimator? = null
    private var moveAnimator: ValueAnimator? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val recorder = AudioRecorder16k()

    private var mode: PillMode = PillMode.IDLE
    private var currentSlot: DockSlot = DockSlot.RIGHT_MID
    private var lastText: String = ""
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

        serviceScope.launch {
            DictationVault.dockSlot.collect { newSlot ->
                if (newSlot != currentSlot) {
                    currentSlot = newSlot
                    if (mode == PillMode.IDLE) {
                        val (tx, ty) = slotCoordinates(newSlot, dp(56), dp(56))
                        animateWindowPosition(tx, ty, 250L)
                    }
                }
            }
        }

        // Wispr Flow Auto-Appear: show automatically whenever ANY search bar or keyboard opens,
        // hide cleanly when not typing, and keep bubble/capsule strictly ABOVE the open keyboard!
        serviceScope.launch {
            SawtAccessibilityService.isInputSessionActive.collect {
                syncWisprVisibility()
            }
        }
        serviceScope.launch {
            SawtAccessibilityService.serviceConnected.collect {
                syncWisprVisibility()
            }
        }
        serviceScope.launch {
            DictationVault.autoShowOnInput.collect {
                syncWisprVisibility()
            }
        }
        serviceScope.launch {
            SawtAccessibilityService.keyboardTopPx.collect {
                if (mode == PillMode.IDLE && rootFrame?.visibility == View.VISIBLE) {
                    val (tx, ty) = slotCoordinates(currentSlot, dp(56), dp(56))
                    animateWindowPosition(tx, ty, 180L)
                } else if (mode == PillMode.RECORDING || mode == PillMode.TRANSCRIBING) {
                    val (sw, _) = screenSize()
                    val pillW = dp(276).coerceAtMost(sw - dp(24))
                    val (cx, cy) = centerBottomCoordinates(pillW, dp(62))
                    animateWindowPosition(cx, cy, 180L)
                }
            }
        }

        // Preload downloaded model in background
        val activeModel = DictationVault.getActiveModel(this)
        val modelFile = ModelManager.modelFile(this, activeModel)
        if (modelFile != null && ModelManager.isDownloaded(this, activeModel)) {
            serviceScope.launch {
                SawtNativeEngine.loadModel(activeModel, modelFile.absolutePath)
            }
        }
    }

    private fun syncWisprVisibility() {
        val root = rootFrame ?: return
        // NEVER hide while actively recording, transcribing, or displaying the Inserted/Copy card!
        if (mode != PillMode.IDLE) {
            if (root.visibility != View.VISIBLE) {
                root.visibility = View.VISIBLE
                root.alpha = 1f
            }
            return
        }
        val autoMode = DictationVault.autoShowOnInput.value
        val accActive = SawtAccessibilityService.serviceConnected.value
        val shouldShow = if (autoMode && accActive) {
            SawtAccessibilityService.isInputSessionActive.value
        } else {
            true
        }

        if (shouldShow) {
            val (tx, ty) = slotCoordinates(currentSlot, dp(56), dp(56))
            if (root.visibility != View.VISIBLE) {
                layoutParams.x = tx
                layoutParams.y = ty
                root.visibility = View.VISIBLE
                try { windowManager.updateViewLayout(root, layoutParams) } catch (_: Exception) {}
                root.alpha = 0f
                root.scaleX = 0.72f
                root.scaleY = 0.72f
                root.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(200L)
                    .setInterpolator(OvershootInterpolator(1.05f))
                    .start()
            }
        } else if (root.visibility == View.VISIBLE) {
            root.animate()
                .alpha(0f)
                .scaleX(0.75f)
                .scaleY(0.75f)
                .setDuration(140L)
                .withEndAction {
                    if (mode == PillMode.IDLE) {
                        root.visibility = View.GONE
                    }
                }
                .start()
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
            .setContentText("اضغط شخصية صَوت العائمة على طرف الشاشة للتحدث")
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
        val imeTop = SawtAccessibilityService.keyboardTopPx.value
        val maxVisibleY = if (imeTop > 160) {
            (imeTop - viewH - dp(14)).coerceAtLeast(dp(84))
        } else {
            sh - viewH - dp(96)
        }
        val y = ((sh * slot.verticalFraction).toInt() - viewH / 2).coerceIn(dp(72), maxVisibleY)
        return x to y
    }

    /**
     * ALWAYS places the expanded Recording Capsule, Confirmed Toast, and Copy Card CLEANLY ABOVE
     * the open keyboard (never behind Samsung Keyboard / Gboard!).
     */
    private fun centerBottomCoordinates(viewW: Int, viewH: Int): Pair<Int, Int> {
        val (sw, sh) = screenSize()
        val x = ((sw - viewW) / 2).coerceAtLeast(dp(12))
        val imeTop = SawtAccessibilityService.keyboardTopPx.value
        val y = if (imeTop > 160) {
            // Exact pixel position cleanly above the open keyboard!
            (imeTop - viewH - dp(16)).coerceIn(dp(84), (sh * 0.54f).toInt())
        } else {
            // Fallback safe zone in upper-middle screen — guaranteed NEVER hidden behind any keyboard!
            ((sh * 0.42f).toInt() - viewH / 2).coerceIn(dp(84), (sh * 0.45f).toInt())
        }
        return x to y
    }

    private fun overlayWindowType(): Int = if (Build.VERSION.SDK_INT >= 26) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }

    private fun attachFloatingWindow() {
        val idleSize = dp(56)
        val (sx, sy) = slotCoordinates(currentSlot, idleSize, idleSize)

        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = sx
            y = sy
        }

        val frame = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        rootFrame = frame
        windowManager.addView(frame, layoutParams)
        renderCurrentMode(animateEntrance = true)
        syncWisprVisibility()
    }

    private fun transitionToMode(next: PillMode) {
        mainHandler.removeCallbacks(collapseRunnable)
        countdownAnimator?.cancel()
        countdownAnimator = null

        val prev = mode
        mode = next

        rootFrame?.let { root ->
            root.animate().cancel()
            if (next != PillMode.IDLE) {
                root.visibility = View.VISIBLE
                root.alpha = 1f
                root.scaleX = 1f
                root.scaleY = 1f
            }
        }

        // Seamless in-place transition RECORDING -> TRANSCRIBING (zero capsule flicker!)
        if (prev == PillMode.RECORDING && next == PillMode.TRANSCRIBING) {
            activeMascot?.mood = MascotMood.THINKING
            equalizerView?.setProcessingMode(true)
            rootFrame?.let { root ->
                root.findViewWithTag<View>("btn_cancel")?.animate()?.alpha(0.30f)?.scaleX(0.88f)?.scaleY(0.88f)?.setDuration(160)?.start()
                root.findViewWithTag<View>("btn_confirm")?.animate()?.alpha(0.30f)?.scaleX(0.88f)?.scaleY(0.88f)?.setDuration(160)?.start()
            }
            return
        }

        renderCurrentMode(animateEntrance = true)

        when (next) {
            PillMode.IDLE -> syncWisprVisibility()
            PillMode.INSERTED_TOAST -> mainHandler.postDelayed(collapseRunnable, 3800L)
            PillMode.COPY_CARD -> mainHandler.postDelayed(collapseRunnable, 7600L)
            else -> {}
        }
    }

    private fun renderCurrentMode(animateEntrance: Boolean) {
        val root = rootFrame ?: return
        root.removeAllViews()
        activeMascot = null
        equalizerView = null

        val isAr = DictationVault.getUiLang(this) == "ar"
        val (sw, _) = screenSize()

        when (mode) {
            PillMode.IDLE -> {
                val size = dp(56)
                val card = FrameLayout(this).apply {
                    layoutParams = FrameLayout.LayoutParams(size, size)
                    background = SolidCardDrawable(
                        fillColor = SawtBrand.VERMILION_INT,
                        strokeColor = Color.argb(120, 255, 255, 255),
                        strokeWidthPx = dpF(1.5f),
                        radiusPx = dpF(18f)
                    )
                    elevation = dpF(12f)
                }

                val mascot = SawtMascotNativeView(
                    context = this,
                    drawVermilionBg = true,
                    cornerRadiusPx = dpF(17f)
                ).apply {
                    mood = MascotMood.IDLE
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    ).apply {
                        setMargins(dp(1), dp(1), dp(1), dp(1))
                    }
                }
                activeMascot = mascot
                card.addView(mascot)
                installMagneticEdgeDragAndTap(card) { onTapIdleBubble() }
                root.addView(card)

                val (tx, ty) = slotCoordinates(currentSlot, size, size)
                animateWindowPosition(tx, ty, if (animateEntrance) 240L else 0L)

                if (animateEntrance) {
                    card.scaleX = 0.78f
                    card.scaleY = 0.78f
                    card.alpha = 0f
                    card.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setDuration(230L)
                        .setInterpolator(OvershootInterpolator(1.05f))
                        .start()
                }
            }

            PillMode.RECORDING, PillMode.TRANSCRIBING -> {
                val pillW = dp(276).coerceAtMost(sw - dp(24))
                val pillH = dp(62)

                val capsule = LinearLayout(this).apply {
                    layoutParams = FrameLayout.LayoutParams(pillW, pillH)
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    background = SolidCardDrawable(
                        fillColor = SawtBrand.BG_DARK_INT,
                        strokeColor = Color.argb(190, 255, 66, 28),
                        strokeWidthPx = dpF(1.6f),
                        radiusPx = pillH / 2f
                    )
                    elevation = dpF(16f)
                }

                val cancelBtn = CircleVectorButton(
                    context = this,
                    kind = VectorIconKind.CLOSE,
                    fillColor = Color.rgb(36, 29, 27),
                    strokeColor = Color.rgb(66, 54, 50),
                    iconColor = Color.rgb(235, 228, 224)
                ).apply {
                    tag = "btn_cancel"
                    layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                    setOnClickListener {
                        SoundCuePlayer.playCancel(this@FloatingPillService)
                        recorder.cancel()
                        transitionToMode(PillMode.IDLE)
                    }
                }

                // Living Voice-Reactive Sawt Mascot inside crisp Vermilion pill tile!
                val mascot = SawtMascotNativeView(
                    context = this,
                    drawVermilionBg = true,
                    cornerRadiusPx = dpF(13f)
                ).apply {
                    mood = if (mode == PillMode.TRANSCRIBING) MascotMood.THINKING else MascotMood.LISTENING
                    layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                        marginStart = dp(10)
                    }
                }
                activeMascot = mascot

                val eq = CrispEqualizerView(this).apply {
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
                    fillColor = SawtBrand.VERMILION_INT,
                    strokeColor = Color.argb(140, 255, 255, 255),
                    iconColor = Color.WHITE
                ).apply {
                    tag = "btn_confirm"
                    layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
                    setOnClickListener {
                        if (mode == PillMode.RECORDING) {
                            SoundCuePlayer.playConfirm(this@FloatingPillService)
                            finishRecordingAndProcess()
                        }
                    }
                }

                capsule.addView(cancelBtn)
                capsule.addView(mascot)
                capsule.addView(eq)
                capsule.addView(confirmBtn)
                root.addView(capsule)

                val (cx, cy) = centerBottomCoordinates(pillW, pillH)
                animateWindowPosition(cx, cy, 220L)

                if (animateEntrance) {
                    capsule.scaleX = 0.82f
                    capsule.scaleY = 0.86f
                    capsule.alpha = 0f
                    capsule.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setDuration(230L)
                        .setInterpolator(OvershootInterpolator(0.9f))
                        .start()
                }
            }

            PillMode.INSERTED_TOAST -> {
                val pillW = dp(264).coerceAtMost(sw - dp(28))
                val pillH = dp(56)

                val wrapper = FrameLayout(this).apply {
                    layoutParams = FrameLayout.LayoutParams(pillW, pillH)
                    background = SolidCardDrawable(
                        fillColor = SawtBrand.BG_DARK_INT,
                        strokeColor = SawtBrand.VERMILION_INT,
                        strokeWidthPx = dpF(1.5f),
                        radiusPx = pillH / 2f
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
                    setPadding(dp(10), dp(6), dp(10), dp(8))
                }

                val happyMascot = SawtMascotNativeView(
                    context = this,
                    drawVermilionBg = true,
                    cornerRadiusPx = dpF(12f)
                ).apply {
                    mood = MascotMood.HAPPY
                    layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
                }
                activeMascot = happyMascot

                val label = TextView(this).apply {
                    text = if (isAr) "تم الإدراج ✓" else "Inserted ✓"
                    setTextColor(Color.WHITE)
                    textSize = 13.5f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(10)
                        marginEnd = dp(8)
                    }
                }

                val undoPill = makeCrispPillButton(
                    label = if (isAr) "تراجع ↩" else "Undo ↩",
                    fillColor = Color.rgb(38, 30, 28),
                    textColor = Color.WHITE
                ) {
                    SoundCuePlayer.playCancel(this)
                    val ok = SawtAccessibilityService.undoLastInsertion()
                    if (!ok) {
                        Toast.makeText(this, if (isAr) "تعذر التراجع التلقائي" else "Undo unavailable", Toast.LENGTH_SHORT).show()
                    }
                    transitionToMode(PillMode.IDLE)
                }

                row.addView(happyMascot)
                row.addView(label)
                row.addView(undoPill)
                wrapper.addView(row)

                val progressBar = CountdownLineView(this, SawtBrand.VERMILION_INT).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        pillW - dp(38),
                        dp(3),
                        Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    ).apply { bottomMargin = dp(3) }
                }
                wrapper.addView(progressBar)
                startCountdown(progressBar, 3800L)

                root.addView(wrapper)
                val (cx, cy) = centerBottomCoordinates(pillW, pillH)
                animateWindowPosition(cx, cy, 190L)
                animateCardPopIn(wrapper)
            }

            PillMode.COPY_CARD -> {
                val cardW = (sw - dp(28)).coerceAtMost(dp(384))
                val card = LinearLayout(this).apply {
                    layoutParams = FrameLayout.LayoutParams(cardW, FrameLayout.LayoutParams.WRAP_CONTENT)
                    orientation = LinearLayout.VERTICAL
                    layoutDirection = if (isAr) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                    setPadding(dp(16), dp(14), dp(16), dp(12))
                    background = SolidCardDrawable(
                        fillColor = SawtBrand.SURFACE_DARK_INT,
                        strokeColor = SawtBrand.VERMILION_INT,
                        strokeWidthPx = dpF(1.6f),
                        radiusPx = dpF(22f)
                    )
                    elevation = dpF(18f)
                }

                val hasAcc = SawtAccessibilityService.isEnabled(this)

                val header = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }

                val miniMascot = SawtMascotNativeView(
                    context = this,
                    drawVermilionBg = true,
                    cornerRadiusPx = dpF(9f)
                ).apply {
                    mood = MascotMood.HAPPY
                    layoutParams = LinearLayout.LayoutParams(dp(26), dp(26))
                }
                activeMascot = miniMascot

                val badge = TextView(this).apply {
                    text = if (isAr) {
                        if (hasAcc) "تم النسخ · خارج حقل كتابة" else "تم النسخ للحافظة"
                    } else {
                        if (hasAcc) "Copied · No text field active" else "Copied to clipboard"
                    }
                    setTextColor(Color.rgb(255, 160, 138))
                    textSize = 12f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(8)
                        marginEnd = dp(8)
                    }
                }

                val closeCircle = CircleVectorButton(
                    context = this,
                    kind = VectorIconKind.CLOSE,
                    fillColor = Color.rgb(42, 34, 32),
                    strokeColor = Color.rgb(72, 58, 54),
                    iconColor = Color.WHITE
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                    setOnClickListener {
                        SoundCuePlayer.playCancel(this@FloatingPillService)
                        transitionToMode(PillMode.IDLE)
                    }
                }
                header.addView(miniMascot)
                header.addView(badge)
                header.addView(closeCircle)

                val body = TextView(this).apply {
                    text = lastText
                    setTextColor(Color.WHITE)
                    textSize = 15.5f
                    maxLines = 4
                    ellipsize = TextUtils.TruncateAt.END
                    setLineSpacing(dpF(3f), 1.0f)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(10)
                        bottomMargin = dp(12)
                    }
                    setOnClickListener {
                        SawtAccessibilityService.copyToClipboard(this@FloatingPillService, lastText)
                        SoundCuePlayer.playInserted(this@FloatingPillService)
                        Toast.makeText(this@FloatingPillService, if (isAr) "تم النسخ ✓" else "Copied ✓", Toast.LENGTH_SHORT).show()
                        transitionToMode(PillMode.IDLE)
                    }
                }

                val actions = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }

                val copyBtn = makeCrispPillButton(
                    label = if (isAr) "نسخ النص" else "Copy Text",
                    fillColor = SawtBrand.VERMILION_INT,
                    textColor = Color.WHITE
                ) {
                    SawtAccessibilityService.copyToClipboard(this, lastText)
                    SoundCuePlayer.playInserted(this)
                    Toast.makeText(this, if (isAr) "تم نسخ النص ✓" else "Copied ✓", Toast.LENGTH_SHORT).show()
                    transitionToMode(PillMode.IDLE)
                }

                val shareBtn = makeCrispPillButton(
                    label = if (isAr) "مشاركة" else "Share",
                    fillColor = Color.rgb(42, 34, 32),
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

                val progressBar = CountdownLineView(this, SawtBrand.VERMILION_INT).apply {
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
                val estH = card.measuredHeight.coerceAtLeast(dp(136))
                val (cx, cy) = centerBottomCoordinates(cardW, estH)
                animateWindowPosition(cx, cy, 210L)
                animateCardPopIn(card)
            }
        }

        try {
            windowManager.updateViewLayout(root, layoutParams)
        } catch (_: Exception) {}
    }

    private fun animateCardPopIn(v: View) {
        v.scaleX = 0.90f
        v.scaleY = 0.90f
        v.alpha = 0f
        v.animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(210L)
            .setInterpolator(OvershootInterpolator(0.8f))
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
            interpolator = OvershootInterpolator(0.85f)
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
        try {
            windowManager.addView(overlay, params)
            overlay.animate().alpha(1f).setDuration(150L).setInterpolator(DecelerateInterpolator()).start()
        } catch (_: Exception) {
            guideOverlay = null
        }
    }

    private fun hideDockGuides(immediate: Boolean = false) {
        val overlay = guideOverlay ?: return
        guideOverlay = null
        if (immediate) {
            try { windowManager.removeView(overlay) } catch (_: Exception) {}
            return
        }
        overlay.animate()
            .alpha(0f)
            .setDuration(140L)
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
        return candidates.minByOrNull { slot -> abs(centerY - sh * slot.verticalFraction) } ?: currentSlot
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
                    v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80L).start()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (!moved && (abs(dx) > dp(7) || abs(dy) > dp(7))) {
                        moved = true
                        showDockGuides(currentSlot)
                        v.animate().scaleX(1.06f).scaleY(1.06f).setDuration(110L).start()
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
                    v.animate().scaleX(1f).scaleY(1f).setDuration(130L).setInterpolator(OvershootInterpolator()).start()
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
                            val (tx, ty) = slotCoordinates(chosen, v.width.coerceAtLeast(dp(56)), v.height.coerceAtLeast(dp(56)))
                            animateWindowPosition(tx, ty, 260L)
                        }
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun makeCrispPillButton(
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
            background = SolidCardDrawable(fillColor, Color.TRANSPARENT, 0f, dpF(16f))
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { onClick() }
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
                activeMascot?.pushVoiceAmplitude(level)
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
            try { AudioRecorder16k.writeWav16k(wavFile, pcmShort) } catch (_: Exception) {}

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

            DictationVault.addEntry(
                context = this@FloatingPillService,
                text = text,
                durationSec = durationSec,
                elapsedSec = elapsedSec,
                modelId = activeModel,
                audioPath = if (wavFile.isFile) wavFile.absolutePath else null
            )

            val inserted = SawtAccessibilityService.insertTextIntoActiveField(this@FloatingPillService, text)
            lastText = text
            SoundCuePlayer.playInserted(this@FloatingPillService)
            transitionToMode(if (inserted) PillMode.INSERTED_TOAST else PillMode.COPY_CARD)
        }
    }

    // =========================================================================
    // Crisp Vermilion + Obsidian Solid Surface Drawables & Equalizer
    // =========================================================================

    private class SolidCardDrawable(
        fillColor: Int,
        strokeColor: Int,
        private val strokeWidthPx: Float,
        private val radiusPx: Float
    ) : Drawable() {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fillColor
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strokeColor
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx
        }
        private val rect = RectF()

        override fun draw(canvas: Canvas) {
            val inset = strokeWidthPx / 2f
            rect.set(bounds.left + inset, bounds.top + inset, bounds.right - inset, bounds.bottom - inset)
            val r = radiusPx.coerceAtMost(rect.height() / 2f)
            canvas.drawRoundRect(rect, r, r, fillPaint)
            if (strokeWidthPx > 0f) {
                canvas.drawRoundRect(rect, r, r, strokePaint)
            }
        }
        override fun setAlpha(alpha: Int) { fillPaint.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { fillPaint.colorFilter = colorFilter }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private enum class VectorIconKind { CLOSE, CHECK }

    private class CircleVectorButton(
        context: Context,
        private val kind: VectorIconKind,
        fillColor: Int,
        strokeColor: Int,
        iconColor: Int
    ) : View(context) {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor; style = Paint.Style.FILL }
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = strokeColor; style = Paint.Style.STROKE; strokeWidth = 2f }
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = iconColor; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = (width.coerceAtMost(height) / 2f) - 2f
            canvas.drawCircle(cx, cy, r, fillPaint)
            canvas.drawCircle(cx, cy, r, rimPaint)
            iconPaint.strokeWidth = (r * 0.17f).coerceAtLeast(4.2f)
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

    /** Crisp 60fps Vermilion + White audio equalizer paired beside the living Sawt Mascot. */
    private class CrispEqualizerView(context: Context) : View(context) {
        private val barCount = 11
        private val displayed = FloatArray(barCount) { 0.20f }
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rect = RectF()

        @Volatile private var targetAmp = 0.18f
        @Volatile private var processing = false
        private var phase = 0f

        private val tick = object : Runnable {
            override fun run() {
                phase += if (processing) 0.25f else 0.19f
                val mid = (barCount - 1) / 2f
                for (i in 0 until barCount) {
                    val dist = abs(i - mid) / mid
                    val env = (1f - dist * 0.65f).coerceIn(0.26f, 1f)
                    val desired = if (processing) {
                        0.22f + 0.56f * ((sin(phase - i * 0.55f) + 1f) * 0.5f) * env
                    } else {
                        val organic = sin(phase * 1.1f + i * 0.85f) * 0.5f + 0.5f
                        (0.15f + targetAmp * 0.85f * (0.45f + 0.55f * organic)) * env
                    }.coerceIn(0.15f, 0.98f)
                    displayed[i] += (desired - displayed[i]) * 0.34f
                }
                targetAmp = (targetAmp * 0.91f).coerceAtLeast(0.15f)
                invalidate()
                postOnAnimation(this)
            }
        }

        fun pushAmplitude(amp: Float) { targetAmp = amp.coerceIn(0.15f, 1f) }
        fun setProcessingMode(isProcessing: Boolean) { processing = isProcessing }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); postOnAnimation(tick) }
        override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val step = w / barCount
            val bw = (step * 0.46f).coerceIn(4f, 7f)
            for (i in 0 until barCount) {
                val cx = step * (i + 0.5f)
                val level = displayed[i]
                val bh = (h * level).coerceAtLeast(bw)
                val top = (h - bh) / 2f
                barPaint.color = if (processing) {
                    Color.argb((140 + 115 * level).toInt().coerceIn(130, 255), 255, 110, 74)
                } else {
                    if (level > 0.55f) SawtBrand.VERMILION_INT else Color.argb((170 + 85 * level).toInt().coerceIn(160, 255), 255, 255, 255)
                }
                rect.set(cx - bw / 2f, top, cx + bw / 2f, top + bh)
                canvas.drawRoundRect(rect, bw / 2f, bw / 2f, barPaint)
            }
        }
    }

    private class CountdownLineView(context: Context, barColor: Int) : View(context) {
        var progress: Float = 1f
            set(value) { field = value.coerceIn(0f, 1f); invalidate() }
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(40, 255, 255, 255) }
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

    private class DockGuideOverlayView(context: Context) : View(context) {
        var highlightedSlot: DockSlot? = null
        private var dismissHighlighted = false

        private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(84, 10, 7, 6) }
        private val slotIdleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(46, 255, 255, 255) }
        private val slotIdleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(110, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 2.5f }
        private val slotActiveFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 255, 66, 28) }
        private val slotActiveStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 4f }
        private val dismissFill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dismissStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f }
        private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 6f; strokeCap = Paint.Cap.ROUND }
        private val rect = RectF()

        private fun dp(v: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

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
            val inset = dp(9f)
            val rad = dp(18f)

            for (slot in DockSlot.entries) {
                val active = slot == highlightedSlot && !dismissHighlighted
                val sx = if (slot.isRightEdge) (w - slotW - inset) else inset
                val sy = (h * slot.verticalFraction - slotH / 2f).coerceIn(dp(72f), h - slotH - dp(96f))
                val grow = if (active) dp(4f) else 0f
                rect.set(sx - grow, sy - grow, sx + slotW + grow, sy + slotH + grow)
                canvas.drawRoundRect(rect, rad, rad, if (active) slotActiveFill else slotIdleFill)
                canvas.drawRoundRect(rect, rad, rad, if (active) slotActiveStroke else slotIdleStroke)
            }

            val cx = w / 2f
            val cy = h - dp(92f)
            val r = if (dismissHighlighted) dp(34f) else dp(28f)
            dismissFill.color = if (dismissHighlighted) SawtBrand.VERMILION_INT else Color.argb(180, 24, 19, 18)
            dismissStroke.color = if (dismissHighlighted) Color.WHITE else Color.argb(140, 255, 255, 255)
            canvas.drawCircle(cx, cy, r, dismissFill)
            canvas.drawCircle(cx, cy, r, dismissStroke)
            val d = dp(9f)
            canvas.drawLine(cx - d, cy - d, cx + d, cy + d, crossPaint)
            canvas.drawLine(cx + d, cy - d, cx - d, cy + d, crossPaint)
        }
    }
}
