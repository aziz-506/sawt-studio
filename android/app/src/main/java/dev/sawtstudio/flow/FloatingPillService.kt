package dev.sawtstudio.flow

import android.Manifest
import android.annotation.SuppressLint
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.AlarmManager
import android.app.Dialog
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.function.Consumer
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Sawt Flow — Compact Wispr-Flow Floating Overlay Engine with Genuine Android Liquid Glass:
 *
 * Production Invariants:
 * 1. Android 15 FGS startup order: `attachFloatingWindowSafe()` ALWAYS runs BEFORE `promoteForegroundSafe()`.
 * 2. Returns `START_NOT_STICKY` and preserves `specialUse|microphone` FGS + `MicActivatorActivity` trampoline.
 * 3. Genuine API 31+ per-shape hardware blur via floating translucent `Dialog` `window.setBackgroundBlurRadius(px)`
 *    (strictly clipped to the rounded window outline, never fullscreen behind-window blur), `isCrossWindowBlurEnabled` adaptive fallback,
 *    and API 33+ cached AGSL `RuntimeShader` Fresnel/refraction shell.
 * 4. Compact `42dp` default translucent resting bubble (36/42/48/54dp stops, 5s auto-shrink, search-field shrink,
 *    idle auto-dim) morphing smoothly into a compact `~172×40dp` 3-piece Wispr-Flow active recording cluster
 *    inside a persistent `OverlayRootLayout` (supporting Tap hands-free + Hold >280ms push-to-talk with slide-to-×).
 * 5. Zero boxy drag guides: continuous `SpringAnimation` edge-snap with `VelocityTracker` fling preserving Y.
 * 6. Downward drag to single minimal bottom-center translucent 15-minute Sleep/Snooze target + haptic confirmation,
 *    silent hide without `stopSelf()`, triple-safeguard wake, accelerometer double-shake wake (only while snoozed),
 *    and notification Sleep / Wake Now actions.
 */
class FloatingPillService : Service() {

    companion object {
        private const val CHANNEL_ID = "sawt_flow_overlay"
        private const val NOTIF_ID = 7860
        private const val REQ_SNOOZE = 7861
        private const val REQ_WAKE_NOW = 7862

        private const val ACTION_START_FROM_APP = "dev.sawtstudio.flow.START_FROM_APP"
        private const val ACTION_START_OVERLAY_ONLY = "dev.sawtstudio.flow.START_OVERLAY_ONLY"
        private const val ACTION_UPGRADE_MIC_AND_RECORD = "dev.sawtstudio.flow.UPGRADE_MIC_AND_RECORD"
        private const val ACTION_SNOOZE = "dev.sawtstudio.flow.SNOOZE"
        private const val ACTION_WAKE_NOW = "dev.sawtstudio.flow.WAKE_NOW"
        private const val EXTRA_SNOOZE_MINUTES = "extra_snooze_minutes"

        private const val HOLD_TO_TALK_MS = 550L
        private const val IDLE_SHRINK_DELAY_MS = 5_000L
        private const val TOAST_DISMISS_MS = 4_500L
        private const val COPY_CARD_DISMISS_MS = 6_500L
        private const val SETUP_PROMPT_DISMISS_MS = 6_500L
        private const val SNOOZE_NOTIF_TICK_MS = 60_000L

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running

        @Volatile
        private var _micFgsActive: Boolean = false
        fun isMicFgsActive(): Boolean = _micFgsActive

        fun start(context: Context) {
            startInternal(context, ACTION_START_FROM_APP)
        }

        fun startOverlayOnly(context: Context) {
            startInternal(context, ACTION_START_OVERLAY_ONLY)
        }

        fun requestUpgradeAndRecord(context: Context) {
            startInternal(context, ACTION_UPGRADE_MIC_AND_RECORD)
        }

        fun snooze(context: Context, minutes: Int? = null) {
            val intent = Intent(context, FloatingPillService::class.java).setAction(ACTION_SNOOZE).apply {
                if (minutes != null) putExtra(EXTRA_SNOOZE_MINUTES, minutes)
            }
            startIntentSafe(context, intent)
        }

        fun wakeNow(context: Context) {
            val intent = Intent(context, FloatingPillService::class.java).setAction(ACTION_WAKE_NOW)
            startIntentSafe(context, intent)
        }

        private fun startInternal(context: Context, action: String) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, FloatingPillService::class.java).setAction(action)
            startIntentSafe(context, intent)
        }

        private fun startIntentSafe(context: Context, intent: Intent) {
            if (!Settings.canDrawOverlays(context)) return
            if (_running.value) {
                try {
                    context.startService(intent)
                    return
                } catch (_: Throwable) {}
            }
            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (t: Throwable) {
                CrashGuard.record(context, "FloatingPillService.start(${intent.action})", t)
                try {
                    context.startService(intent)
                } catch (_: Throwable) {}
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, FloatingPillService::class.java))
            } catch (_: Throwable) {}
        }
    }

    private enum class PillMode { IDLE, RECORDING, TRANSCRIBING, INSERTED_TOAST, COPY_CARD, SETUP_PROMPT }

    private data class GlassPalette(
        val tintRgb: Int,
        val isLightSurface: Boolean,
        val warmBounce: Float,
        val textColor: Int,
        val secondaryTextColor: Int,
        val mascotOutlineColor: Int,
        val mascotOutlineWidthDp: Float,
        val drawVermilionMascotBg: Boolean
    )

    private lateinit var windowManager: WindowManager
    private lateinit var layoutParams: WindowManager.LayoutParams

    // Primary floating overlay host (API 31+ translucent Dialog with safe WindowManager fallback)
    private var overlayDialog: Dialog? = null
    private var usingDialogHost: Boolean = false
    private var windowAttached: Boolean = false
    private var startupAborted: Boolean = false
    @Volatile private var serviceDestroyed: Boolean = false
    private var windowBgDrawable: GradientDrawable? = null
    private var lastAppliedBlurPx: Int = -1
    private var lastAppliedBlurCornerPx: Float = -1f
    private var lastAppliedBlurAllow: Boolean = false
    private var rootFrame: OverlayRootLayout? = null
    private var overlayVisible: Boolean = false
    private var lastAppearanceKey: Int = Int.MIN_VALUE
    private var hideAnimGeneration: Long = 0L

    // Persistent child views inside rootFrame (never detached mid-touch!)
    private lateinit var idleContainer: FrameLayout
    private lateinit var idleGlassDrawable: LiquidGlassSurfaceDrawable
    private lateinit var idleMascot: SawtMascotNativeView
    private lateinit var idleEdgeDotIndicator: View

    private lateinit var recordingClusterContainer: LinearLayout
    private lateinit var confirmBtn: LiquidGlassCircleButton
    private lateinit var centerWavePill: LinearLayout
    private lateinit var centerWaveGlassDrawable: LiquidGlassSurfaceDrawable
    private lateinit var recordingMascot: SawtMascotNativeView
    private lateinit var waveformView: AcousticDotWaveformView
    private lateinit var cancelBtn: LiquidGlassCircleButton

    private lateinit var toastContainer: FrameLayout
    private lateinit var toastGlassDrawable: LiquidGlassSurfaceDrawable
    private lateinit var toastMascot: SawtMascotNativeView
    private lateinit var toastLabel: TextView
    private lateinit var toastUndoBtn: TextView
    private lateinit var toastCountdown: CountdownLineView

    private lateinit var copyCardContainer: LinearLayout
    private lateinit var copyCardGlassDrawable: LiquidGlassSurfaceDrawable
    private lateinit var copyCardMascot: SawtMascotNativeView
    private lateinit var copyCardHeaderText: TextView
    private lateinit var copyCardBodyText: TextView
    private lateinit var copyCardCopyBtn: TextView
    private lateinit var copyCardShareBtn: TextView
    private lateinit var copyCardCountdown: CountdownLineView

    private lateinit var setupPromptContainer: LinearLayout
    private lateinit var setupPromptGlassDrawable: LiquidGlassSurfaceDrawable
    private lateinit var setupPromptMascot: SawtMascotNativeView
    private lateinit var setupPromptMsgText: TextView
    private lateinit var setupPromptCtaBtn: TextView

    // Minimal bottom-center 15-min Sleep/Snooze target overlay (shown ONLY when dragging downward!)
    private var snoozeTargetView: SnoozeTargetPillView? = null
    private var snoozeTargetParams: WindowManager.LayoutParams? = null
    private var snoozeTargetAttached: Boolean = false
    private val animatingOutSnoozeViews = mutableSetOf<SnoozeTargetPillView>()

    // Cross-window blur listener (API 31+)
    private var crossWindowBlurEnabled: Boolean = false
    private var blurEnabledListener: Consumer<Boolean>? = null

    // Snooze & double-shake wake components
    private val shakeDetector = DoubleShakeDetector()
    private var sensorManager: SensorManager? = null
    private var shakeListenerRegistered: Boolean = false
    private var screenReceiverRegistered: Boolean = false
    private var isSnoozeUiActive: Boolean = false

    // Active animations
    private var springX: SpringAnimation? = null
    private var springY: SpringAnimation? = null
    private var countdownAnimator: ValueAnimator? = null
    private var moveAnimator: ValueAnimator? = null

    // Runtime state
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val recorder = AudioRecorder16k()

    private var mode: PillMode = PillMode.IDLE
    private var currentAppearance: OverlayAppearance = OverlayAppearance.Default
    private var currentEdgePosition: FreeEdgePosition = FreeEdgePosition.Default
    private var isIdleShrunken: Boolean = false
    private var isIdleDimmed: Boolean = false
    private var lastText: String = ""
    private var setupPromptTitle: String = ""
    private var setupPromptCta: String = ""
    private var hasMicFgs: Boolean = false
    private var lastTapMs: Long = 0L
    private var lastActiveClusterY: Int? = null
    @Volatile private var recordingSessionGen: Long = 0L

    // Unified gesture state (survives IDLE -> RECORDING PTT morph without view detachment!)
    private var isPointerDown: Boolean = false
    private var isDraggingIdle: Boolean = false
    private var isPushToTalkActive: Boolean = false
    private var pttCancelHover: Boolean = false
    private var snoozeHoverActive: Boolean = false
    private var dragInitX: Int = 0
    private var dragInitY: Int = 0
    private var dragDownRawX: Float = 0f
    private var dragDownRawY: Float = 0f
    private var velocityTracker: VelocityTracker? = null

    private val collapseRunnable = Runnable { transitionToMode(PillMode.IDLE) }

    private val idleShrinkRunnable = Runnable {
        if (mode == PillMode.IDLE && overlayVisible && !isPointerDown && !isDraggingIdle && !isSnoozeUiActive) {
            if (currentAppearance.autoShrinkEnabled && !isIdleShrunken) {
                applyIdleShrinkState(shrunken = true, animate = true)
            }
            applyIdleDimState(dimmed = true, animate = true)
        }
    }

    private val holdToTalkRunnable = Runnable {
        if (isPointerDown && !isDraggingIdle && mode == PillMode.IDLE && !isSnoozeUiActive) {
            startPushToTalkFromHold()
        }
    }

    private val snoozeWakeRunnable = Runnable {
        if (!DictationVault.isSnoozed(this)) {
            wakeFromSnooze(byShake = false, showToast = true)
        } else {
            scheduleSnoozeWakeCallbacks()
        }
    }

    private val snoozeNotifTickRunnable = object : Runnable {
        override fun run() {
            if (!isSnoozeUiActive) return
            if (!DictationVault.isSnoozed(this@FloatingPillService)) {
                wakeFromSnooze(byShake = false, showToast = true)
                return
            }
            updateNotificationSafe()
            mainHandler.postDelayed(this, SNOOZE_NOTIF_TICK_MS)
        }
    }

    private val accelerometerListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            if (event == null || !isSnoozeUiActive) return
            val km = getSystemService(KeyguardManager::class.java)
            val screenLocked = try { km?.isKeyguardLocked == true } catch (_: Throwable) { false }
            val inRestricted = SawtAccessibilityService.isInRestrictedBankingApp.value ||
                SawtAccessibilityService.isSensitiveContext.value

            val triggered = shakeDetector.onAcceleration(
                ax = event.values[0],
                ay = event.values[1],
                az = event.values[2],
                timestampMs = SystemClock.elapsedRealtime(),
                isScreenLocked = screenLocked,
                isRestrictedBankingApp = inRestricted
            )
            if (triggered) {
                mainHandler.post {
                    if (!serviceDestroyed && isSnoozeUiActive) {
                        wakeFromSnooze(byShake = true, showToast = true)
                    }
                }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val screenWakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (serviceDestroyed || !isSnoozeUiActive) return
            if (!DictationVault.isSnoozed(this@FloatingPillService)) {
                mainHandler.post {
                    if (!serviceDestroyed && isSnoozeUiActive) {
                        wakeFromSnooze(byShake = false, showToast = true)
                    }
                }
            } else {
                mainHandler.post {
                    if (!serviceDestroyed && isSnoozeUiActive) {
                        updateNotificationSafe()
                        scheduleSnoozeWakeCallbacks()
                    }
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        CrashGuard.install(this)
        DictationVault.init(this)

        currentAppearance = DictationVault.getAppearance(this)
        currentEdgePosition = DictationVault.getFreeEdgePosition(this)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        sensorManager = getSystemService(SENSOR_SERVICE) as? SensorManager

        if (!Settings.canDrawOverlays(this)) {
            startupAborted = true
            stopSelf()
            return
        }

        registerCrossWindowBlurListenerIfSupported()

        // SACRED ANDROID 15 INVARIANT:
        // Attach visible TYPE_APPLICATION_OVERLAY window FIRST, THEN promote Foreground Service!
        val attached = attachFloatingWindowSafe()
        if (!attached) {
            startupAborted = true
            stopSelf()
            return
        }

        val fgsOk = promoteForegroundSafe(wantMicrophone = hasMicPermission())
        if (!fgsOk) {
            startupAborted = true
            stopSelf()
            return
        }

        _running.value = true

        // Sync initial snooze state if persisted across restart
        if (DictationVault.isSnoozed(this)) {
            enterSnoozeMode(
                durationMinutes = DictationVault.remainingSnoozeMinutesCeil(this).coerceAtLeast(1),
                fromExternalSync = true,
                playFeedback = false
            )
        } else {
            syncWisprVisibility()
        }

        observeStateFlows()
        // Round 2 speed fix: sound preload (SoundPool + file synthesis) used to run
        // BEFORE the overlay window attached, delaying bubble appearance.
        Thread({ try { SoundCuePlayer.preload(this) } catch (_: Throwable) {} }, "SawtCuePreload").start()
        warmUpActiveModel()
    }

    private fun observeStateFlows() {
        serviceScope.launch {
            DictationVault.appearance.collect { updated ->
                val clean = updated.sanitized()
                val sizeChanged = clean.bubbleSizeDp != currentAppearance.bubbleSizeDp ||
                    clean.autoShrinkMode != currentAppearance.autoShrinkMode ||
                    clean.autoShrinkEnabled != currentAppearance.autoShrinkEnabled
                currentAppearance = clean
                if (!clean.autoShrinkEnabled && isIdleShrunken) {
                    applyIdleShrinkState(shrunken = false, animate = true)
                }
                applyAppearanceLive(sizeChanged = sizeChanged)
                syncWisprVisibility()
                if (!isSnoozeUiActive) {
                    updateNotificationSafe()
                }
            }
        }

        serviceScope.launch {
            DictationVault.freeEdgePosition.collect { pos ->
                val clean = pos.sanitized()
                if (clean != currentEdgePosition) {
                    currentEdgePosition = clean
                    if (mode == PillMode.IDLE && !isDraggingIdle && overlayVisible) {
                        val target = computeIdlePositionPx(shrunken = isIdleShrunken)
                        springSnapWindowTo(target.x, target.y, velocityX = 0f)
                    }
                }
            }
        }

        serviceScope.launch {
            DictationVault.snoozeUntilMs.collect { untilMs ->
                val now = System.currentTimeMillis()
                val shouldBeSnoozed = untilMs > now
                if (shouldBeSnoozed && !isSnoozeUiActive) {
                    enterSnoozeMode(
                        durationMinutes = DictationVault.remainingSnoozeMinutesCeil(this@FloatingPillService, now).coerceAtLeast(1),
                        fromExternalSync = true,
                        playFeedback = false
                    )
                } else if (!shouldBeSnoozed && isSnoozeUiActive) {
                    wakeFromSnooze(byShake = false, showToast = false, fromExternalSync = true)
                }
            }
        }

        serviceScope.launch {
            SawtAccessibilityService.isInputSessionActive.collect {
                syncWisprVisibility()
            }
        }

        serviceScope.launch {
            SawtAccessibilityService.serviceConnected.collect {
                // Accessibility disconnect safeguard: if snooze expired while disconnected or auto-show falls back, sync immediately
                if (isSnoozeUiActive && !DictationVault.isSnoozed(this@FloatingPillService)) {
                    wakeFromSnooze(byShake = false, showToast = false)
                } else {
                    syncWisprVisibility()
                }
            }
        }

        serviceScope.launch {
            SawtAccessibilityService.isSensitiveContext.collect { sensitive ->
                if (sensitive && mode == PillMode.IDLE) {
                    syncWisprVisibility()
                } else if (!sensitive) {
                    syncWisprVisibility()
                }
            }
        }

        serviceScope.launch {
            SawtAccessibilityService.isSearchFieldFocused.collect { inSearch ->
                if (mode == PillMode.IDLE && overlayVisible && !isPointerDown && !isDraggingIdle && !isSnoozeUiActive) {
                    if (inSearch && currentAppearance.autoShrinkEnabled && currentAppearance.shrinkInSearchFields) {
                        mainHandler.removeCallbacks(idleShrinkRunnable)
                        applyIdleShrinkState(shrunken = true, animate = true)
                    } else if (!inSearch && isIdleShrunken) {
                        applyIdleShrinkState(shrunken = false, animate = true)
                        scheduleIdleShrinkTimer()
                    }
                }
            }
        }

        serviceScope.launch {
            SawtAccessibilityService.keyboardTopPx.collect {
                if (!overlayVisible || isDraggingIdle || isSnoozeUiActive) return@collect
                when (mode) {
                    PillMode.IDLE -> {
                        val target = computeIdlePositionPx(shrunken = isIdleShrunken)
                        animateWindowPosition(target.x, target.y, 170L)
                    }
                    PillMode.RECORDING -> {
                        val layout = computeClusterLayout(isPushToTalk = isPushToTalkActive)
                        animateWindowPosition(layout.windowOrigin.x, layout.windowOrigin.y, 170L)
                    }
                    PillMode.TRANSCRIBING -> {
                        val pillW = dp(OverlayGeometry.THINKING_PILL_WIDTH_DP.toInt())
                        val pillH = dp(OverlayGeometry.CLUSTER_HEIGHT_DP.toInt())
                        val pos = OverlayGeometry.computeEdgeUndoOrigin(
                            currentEdgePosition, pillW, pillH, currentScreenBounds(), lastActiveClusterY
                        )
                        animateWindowPosition(pos.x, pos.y, 150L)
                    }
                    PillMode.INSERTED_TOAST -> {
                        val pos = OverlayGeometry.computeEdgeUndoOrigin(
                            currentEdgePosition, dp(106), dp(38), currentScreenBounds(), lastActiveClusterY
                        )
                        animateWindowPosition(pos.x, pos.y, 150L)
                    }
                    else -> {}
                }
            }
        }
    }

    private fun warmUpActiveModel() {
        val activeModel = DictationVault.getActiveModel(this)
        val modelFile = ModelManager.modelFile(this, activeModel)
        if (modelFile != null && ModelManager.isDownloaded(this, activeModel)) {
            serviceScope.launch {
                try {
                    SawtNativeEngine.loadModel(activeModel, modelFile.absolutePath)
                } catch (t: Throwable) {
                    CrashGuard.record(this@FloatingPillService, "PreloadModel", t)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // SACRED ANDROID 15 INVARIANT: never promote FGS if onCreate() aborted or window failed to attach!
        if (serviceDestroyed || startupAborted || !windowAttached || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        val action = intent?.action ?: ACTION_START_FROM_APP
        when (action) {
            ACTION_START_FROM_APP -> {
                if (isSnoozeUiActive || DictationVault.isSnoozed(this)) {
                    wakeFromSnooze(byShake = false, showToast = false)
                }
                promoteForegroundSafe(wantMicrophone = hasMicPermission())
                syncWisprVisibility()
            }
            ACTION_START_OVERLAY_ONLY -> {
                if (DictationVault.isSnoozed(this)) {
                    if (!isSnoozeUiActive) {
                        enterSnoozeMode(
                            durationMinutes = DictationVault.remainingSnoozeMinutesCeil(this).coerceAtLeast(1),
                            fromExternalSync = true,
                            playFeedback = false
                        )
                    }
                    promoteForegroundSafe(wantMicrophone = hasMicFgs)
                } else {
                    // Active AccessibilityService qualifies for Android 14/15 FGS exemption; safely falls back to SPECIAL_USE if denied
                    promoteForegroundSafe(wantMicrophone = hasMicPermission())
                    syncWisprVisibility()
                }
            }
            ACTION_UPGRADE_MIC_AND_RECORD -> {
                if (isSnoozeUiActive || DictationVault.isSnoozed(this)) {
                    wakeFromSnooze(byShake = false, showToast = false)
                }
                promoteForegroundSafe(wantMicrophone = hasMicPermission())
                mainHandler.postDelayed({
                    if (!serviceDestroyed && mode == PillMode.IDLE) {
                        beginRecordingNow(fromHold = false)
                    }
                }, 80L)
            }
            ACTION_SNOOZE -> {
                val mins = intent?.getIntExtra(EXTRA_SNOOZE_MINUTES, currentAppearance.snoozeMinutes)
                    ?: currentAppearance.snoozeMinutes
                enterSnoozeMode(durationMinutes = mins, fromExternalSync = false, playFeedback = true)
                // Satisfies PendingIntent.getForegroundService & API 26-27 warm FGS without requesting bg mic!
                promoteForegroundSafe(wantMicrophone = hasMicFgs)
            }
            ACTION_WAKE_NOW -> {
                wakeFromSnooze(byShake = false, showToast = true)
                // Satisfies PendingIntent.getForegroundService (AlarmManager / Notification) & API 26-27 warm FGS!
                promoteForegroundSafe(wantMicrophone = hasMicFgs)
            }
        }
        // START_NOT_STICKY prevents Android 15 background-restart SecurityException crash loops!
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (serviceDestroyed || !windowAttached) return
        applyAppearanceLive(sizeChanged = false)
        if (mode == PillMode.IDLE && overlayVisible && !isDraggingIdle && !isSnoozeUiActive) {
            val target = computeIdlePositionPx(shrunken = isIdleShrunken)
            updateWindowPositionSafe(target.x, target.y)
        }
    }

    override fun onDestroy() {
        serviceDestroyed = true
        hideAnimGeneration++
        _running.value = false
        hasMicFgs = false
        _micFgsActive = false
        windowAttached = false
        isSnoozeUiActive = false
        isPointerDown = false
        isDraggingIdle = false
        isPushToTalkActive = false
        pttCancelHover = false
        snoozeHoverActive = false

        mainHandler.removeCallbacksAndMessages(null)
        cancelSpringsAndAnimators()
        cancelAllViewPropertyAnimators()
        countdownAnimator?.cancel()
        countdownAnimator = null
        recycleVelocityTracker()
        recorder.cancel()

        unregisterShakeListener()
        unregisterScreenWakeReceiver()
        cancelSnoozeAlarm()
        unregisterCrossWindowBlurListener()
        hideSnoozeTarget(immediate = true)

        if (usingDialogHost) {
            try {
                if (Build.VERSION.SDK_INT >= 31) {
                    overlayDialog?.window?.setBackgroundBlurRadius(0)
                }
                overlayDialog?.dismiss()
            } catch (_: Throwable) {}
            overlayDialog = null
        } else {
            rootFrame?.let {
                try { windowManager.removeView(it) } catch (_: Throwable) {}
            }
        }
        windowBgDrawable = null
        rootFrame = null
        serviceScope.cancel()
        super.onDestroy()
    }

    // =========================================================================
    // Foreground Service Promotion & Snooze / Wake Notification Actions
    // =========================================================================

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun buildNotification(): Notification {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Sawt Flow",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(ch)
        }
        val isAr = DictationVault.getUiLang(this) == "ar"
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

        val snoozed = isSnoozeUiActive || DictationVault.isSnoozed(this)
        if (snoozed) {
            val remMin = DictationVault.remainingSnoozeMinutesCeil(this).coerceAtLeast(1)
            val title = if (isAr) "Sawt Flow في وضع النوم ($remMin د)" else "Sawt Flow sleeping (${remMin}m left)"
            val subtitle = if (isAr) "هز الجهاز مرتين أو اضغط استيقاظ" else "Double-shake phone or tap Wake"
            val wakeLabel = if (isAr) "استيقاظ" else "Wake"
            val wakePi = createWakePendingIntent()
            val wakeAction = Notification.Action.Builder(null, wakeLabel, wakePi).build()
            return builder
                .setContentTitle(title)
                .setContentText(subtitle)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(openPending)
                .addAction(wakeAction)
                .setOngoing(true)
                .build()
        } else {
            val snoozeMin = currentAppearance.snoozeMinutes
            val title = if (isAr) "Sawt Flow جاهز" else "Sawt Flow ready"
            val subtitle = if (isAr) "اضغط على الفقاعة العائمة للتحدث" else "Tap the floating bubble to dictate"
            val sleepLabel = if (isAr) "نوم ${snoozeMin}د" else "Sleep ${snoozeMin}m"
            val sleepIntent = Intent(this, FloatingPillService::class.java)
                .setAction(ACTION_SNOOZE)
                .putExtra(EXTRA_SNOOZE_MINUTES, snoozeMin)
            val sleepPi = if (Build.VERSION.SDK_INT >= 26) {
                PendingIntent.getForegroundService(
                    this,
                    REQ_SNOOZE,
                    sleepIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                PendingIntent.getService(
                    this,
                    REQ_SNOOZE,
                    sleepIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            val sleepAction = Notification.Action.Builder(null, sleepLabel, sleepPi).build()
            return builder
                .setContentTitle(title)
                .setContentText(subtitle)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(openPending)
                .addAction(sleepAction)
                .setOngoing(true)
                .build()
        }
    }

    private fun updateNotificationSafe() {
        if (serviceDestroyed) return
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIF_ID, buildNotification())
        } catch (_: Throwable) {}
    }

    private fun createWakePendingIntent(): PendingIntent {
        val wakeIntent = Intent(this, FloatingPillService::class.java).setAction(ACTION_WAKE_NOW)
        return if (Build.VERSION.SDK_INT >= 26) {
            PendingIntent.getForegroundService(
                this,
                REQ_WAKE_NOW,
                wakeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                this,
                REQ_WAKE_NOW,
                wakeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    /**
     * Android 14/15 rock-solid Foreground Service promotion:
     * - Attempts FOREGROUND_SERVICE_TYPE_MICROPHONE only when mic is permitted & wanted.
     * - If Android 14/15 denies background mic FGS, falls back seamlessly to SPECIAL_USE (zero crash!).
     */
    private fun promoteForegroundSafe(wantMicrophone: Boolean): Boolean {
        val notif = try {
            buildNotification()
        } catch (t: Throwable) {
            CrashGuard.record(this, "buildNotification", t)
            return false
        }

        if (Build.VERSION.SDK_INT >= 34) {
            if (wantMicrophone && hasMicPermission()) {
                try {
                    startForeground(
                        NOTIF_ID,
                        notif,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    )
                    hasMicFgs = true
                    _micFgsActive = true
                    return true
                } catch (t: Throwable) {
                    CrashGuard.record(this, "FGS.micUpgradeFallback", t)
                    hasMicFgs = false
                    _micFgsActive = false
                }
            }
            return try {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                true
            } catch (t: Throwable) {
                CrashGuard.record(this, "FGS.specialUse", t)
                false
            }
        } else if (Build.VERSION.SDK_INT >= 30) {
            if (wantMicrophone && hasMicPermission()) {
                try {
                    startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                    hasMicFgs = true
                    _micFgsActive = true
                    return true
                } catch (t: Throwable) {
                    CrashGuard.record(this, "FGS.api30Mic", t)
                    hasMicFgs = false
                    _micFgsActive = false
                }
            }
            return try {
                startForeground(NOTIF_ID, notif)
                true
            } catch (t: Throwable) {
                CrashGuard.record(this, "FGS.api30Fallback", t)
                false
            }
        } else {
            return try {
                startForeground(NOTIF_ID, notif)
                hasMicFgs = hasMicPermission()
                _micFgsActive = hasMicFgs
                true
            } catch (t: Throwable) {
                CrashGuard.record(this, "FGS.legacy", t)
                false
            }
        }
    }

    // =========================================================================
    // Floating Overlay Window Host (API 31+ Hardware Blur Dialog + WM Fallback)
    // =========================================================================

    private fun overlayWindowType(): Int = if (Build.VERSION.SDK_INT >= 26) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }

    private fun registerCrossWindowBlurListenerIfSupported() {
        if (Build.VERSION.SDK_INT < 31) {
            crossWindowBlurEnabled = false
            return
        }
        crossWindowBlurEnabled = try {
            windowManager.isCrossWindowBlurEnabled
        } catch (_: Throwable) {
            false
        }
        val listener = Consumer<Boolean> { enabled ->
            mainHandler.post {
                if (serviceDestroyed) return@post
                if (crossWindowBlurEnabled != enabled) {
                    crossWindowBlurEnabled = enabled
                    applyAppearanceLive(sizeChanged = false)
                }
            }
        }
        blurEnabledListener = listener
        try {
            windowManager.addCrossWindowBlurEnabledListener(mainExecutor, listener)
        } catch (_: Throwable) {
            blurEnabledListener = null
        }
    }

    private fun unregisterCrossWindowBlurListener() {
        if (Build.VERSION.SDK_INT >= 31) {
            blurEnabledListener?.let { listener ->
                try {
                    windowManager.removeCrossWindowBlurEnabledListener(listener)
                } catch (_: Throwable) {}
            }
        }
        blurEnabledListener = null
    }

    private fun computeEffectiveBlurPx(allowForCurrentMode: Boolean = true): Int {
        if (!allowForCurrentMode || Build.VERSION.SDK_INT < 31 || !usingDialogHost || !crossWindowBlurEnabled) {
            return 0
        }
        return currentAppearance.blurRadiusPx()
    }

    private fun updateWindowBackdropBlur(cornerRadiusPx: Float, allowBlurForMode: Boolean) {
        if (!usingDialogHost || serviceDestroyed) return
        val window = overlayDialog?.window ?: return
        val clampedRadius = cornerRadiusPx.coerceAtLeast(0f)
        val effectiveBlur = if (overlayVisible) computeEffectiveBlurPx(allowBlurForMode) else 0

        val blurChanged = effectiveBlur != lastAppliedBlurPx
        val cornerChanged = abs(clampedRadius - lastAppliedBlurCornerPx) > 0.5f
        val allowChanged = allowBlurForMode != lastAppliedBlurAllow
        if (!blurChanged && !cornerChanged && !allowChanged && windowBgDrawable != null) {
            return
        }

        // Instantiate a FRESH GradientDrawable so AOSP PhoneWindow.setBackgroundDrawable()
        // never identity-short-circuits DecorView.updateBackgroundBlurCorners().
        val freshBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = clampedRadius
            // Minimal 2/255 alpha guarantees OEM SurfaceFlinger clips BackgroundBlurDrawable strictly to rounded outline
            setColor(if (effectiveBlur > 0) Color.argb(2, 255, 255, 255) else Color.TRANSPARENT)
        }
        windowBgDrawable = freshBg
        lastAppliedBlurPx = effectiveBlur
        lastAppliedBlurCornerPx = clampedRadius
        lastAppliedBlurAllow = allowBlurForMode
        try {
            window.setBackgroundDrawable(freshBg)
            if (Build.VERSION.SDK_INT >= 31) {
                window.setBackgroundBlurRadius(effectiveBlur)
            }
        } catch (_: Throwable) {}
    }

    @SuppressLint("RtlHardcoded")
    private fun attachFloatingWindowSafe(): Boolean {
        val frame = OverlayRootLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        rootFrame = frame
        windowAttached = false
        buildPersistentOverlayHierarchy(frame)
        applyAppearanceLive(sizeChanged = true)

        val initialPos = computeIdlePositionPx(shrunken = false)
        var dialog: Dialog? = null

        // Primary Path: Translucent non-focusable floating Dialog (enables genuine API 31+ setBackgroundBlurRadius!)
        try {
            val themedCtx = ContextThemeWrapper(this, android.R.style.Theme_Translucent_NoTitleBar)
            val createdDialog = Dialog(themedCtx, android.R.style.Theme_Translucent_NoTitleBar).apply {
                requestWindowFeature(Window.FEATURE_NO_TITLE)
                setCancelable(false)
                setCanceledOnTouchOutside(false)
            }
            dialog = createdDialog
            val w = createdDialog.window ?: error("Dialog window null")
            w.setType(overlayWindowType())
            w.setFormat(PixelFormat.TRANSLUCENT)
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(0f)
            w.setWindowAnimations(0)
            WindowCompat.setDecorFitsSystemWindows(w, false)
            w.decorView.setPadding(0, 0, 0, 0)

            val initialRadius = dpF(currentAppearance.bubbleCornerRadiusDp())
            windowBgDrawable = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = initialRadius
                setColor(Color.TRANSPARENT)
            }
            w.setBackgroundDrawable(windowBgDrawable)
            // ALWAYS use Gravity.LEFT (physical screen coordinates) so Arabic RTL never mirrors X or inverts drag!
            w.setGravity(Gravity.TOP or Gravity.LEFT)
            w.setLayout(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            w.attributes = w.attributes.apply {
                width = WindowManager.LayoutParams.WRAP_CONTENT
                height = WindowManager.LayoutParams.WRAP_CONTENT
                gravity = Gravity.TOP or Gravity.LEFT
                x = initialPos.x
                y = initialPos.y
                format = PixelFormat.TRANSLUCENT
                flags = (flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND.inv()) or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            }

            createdDialog.setContentView(frame)
            createdDialog.show()

            overlayDialog = createdDialog
            usingDialogHost = true
            windowAttached = true
            layoutParams = w.attributes
            overlayVisible = true
            // Force fresh drawable + blur registration post-show
            lastAppliedBlurPx = -1
            lastAppliedBlurCornerPx = -1f
            lastAppliedBlurAllow = false
            updateWindowBackdropBlur(initialRadius, allowBlurForMode = true)
            applyAppearanceLive(sizeChanged = false)
            return true
        } catch (t: Throwable) {
            CrashGuard.record(this, "attachFloatingWindow.dialogFallback", t)
            try { dialog?.dismiss() } catch (_: Throwable) {}
            try { overlayDialog?.dismiss() } catch (_: Throwable) {}
            overlayDialog = null
            usingDialogHost = false
            windowBgDrawable = null
            // CRITICAL: detach frame from Dialog's DecorView before adding to WindowManager!
            try { (frame.parent as? ViewGroup)?.removeView(frame) } catch (_: Throwable) {}
        }

        // Automatic Fallback Path: Raw WindowManager.addView (API 26–35 universal fallback)
        return try {
            try { (frame.parent as? ViewGroup)?.removeView(frame) } catch (_: Throwable) {}
            layoutParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                x = initialPos.x
                y = initialPos.y
            }
            windowManager.addView(frame, layoutParams)
            windowAttached = true
            overlayVisible = true
            applyAppearanceLive(sizeChanged = false)
            true
        } catch (t: Throwable) {
            CrashGuard.record(this, "attachFloatingWindow.wmFallback", t)
            rootFrame = null
            windowAttached = false
            overlayVisible = false
            false
        }
    }

    private fun updateWindowPositionSafe(nx: Int, ny: Int) {
        if (serviceDestroyed || !windowAttached || !::layoutParams.isInitialized) return
        layoutParams.x = nx
        layoutParams.y = ny
        if (usingDialogHost) {
            try {
                overlayDialog?.window?.attributes = layoutParams
            } catch (_: Throwable) {}
        } else {
            val root = rootFrame ?: return
            try {
                windowManager.updateViewLayout(root, layoutParams)
            } catch (_: Throwable) {}
        }
    }

    /**
     * Hides/shows BOTH content root AND Dialog DecorView while clearing/restoring
     * setBackgroundBlurRadius so SurfaceFlinger NEVER leaves a ghost blur box on screen.
     */
    private fun setOverlayVisibleSafe(visible: Boolean) {
        if (serviceDestroyed) return
        overlayVisible = visible
        val root = rootFrame ?: return
        if (!visible) {
            root.animate().cancel()
            root.visibility = View.GONE
            if (usingDialogHost) {
                try {
                    val w = overlayDialog?.window
                    if (Build.VERSION.SDK_INT >= 31) {
                        w?.setBackgroundBlurRadius(0)
                    }
                    val clearBg = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        setColor(Color.TRANSPARENT)
                    }
                    windowBgDrawable = clearBg
                    w?.setBackgroundDrawable(clearBg)
                    lastAppliedBlurPx = 0
                    lastAppliedBlurCornerPx = -1f
                    lastAppliedBlurAllow = false
                    w?.decorView?.visibility = View.GONE
                } catch (_: Throwable) {}
            }
        } else {
            if (usingDialogHost) {
                try {
                    overlayDialog?.window?.decorView?.visibility = View.VISIBLE
                } catch (_: Throwable) {}
            }
            root.visibility = View.VISIBLE
            refreshBackdropBlurForCurrentMode()
        }
    }

    private fun refreshBackdropBlurForCurrentMode() {
        when (mode) {
            PillMode.IDLE -> {
                val radius = computeCurrentIdleCornerRadiusPx()
                updateWindowBackdropBlur(radius, allowBlurForMode = true)
            }
            PillMode.RECORDING -> {
                // 3 detached pieces with 6dp transparent gaps: keep window gaps 100% clear!
                updateWindowBackdropBlur(0f, allowBlurForMode = false)
            }
            PillMode.TRANSCRIBING -> {
                updateWindowBackdropBlur(dpF(OverlayGeometry.CLUSTER_HEIGHT_DP / 2f), allowBlurForMode = true)
            }
            PillMode.INSERTED_TOAST -> {
                updateWindowBackdropBlur(dpF(19f), allowBlurForMode = true)
            }
            PillMode.COPY_CARD, PillMode.SETUP_PROMPT -> {
                updateWindowBackdropBlur(dpF(20f), allowBlurForMode = true)
            }
        }
    }

    // =========================================================================
    // Persistent UI Hierarchy (Compact Resting Bubble + 3-Piece Wispr HUD)
    // =========================================================================

    private fun buildPersistentOverlayHierarchy(root: OverlayRootLayout) {
        // 1. IDLE Translucent Resting Bubble (42dp default, 36/42/48/54dp stops)
        idleGlassDrawable = LiquidGlassSurfaceDrawable(dpF(13f))
        idleContainer = FrameLayout(this).apply {
            val sizePx = dp(OverlayAppearance.DEFAULT_BUBBLE_SIZE_DP)
            layoutParams = FrameLayout.LayoutParams(sizePx, sizePx)
            background = idleGlassDrawable
            elevation = 0f
            outlineProvider = null
            clipChildren = true
            clipToPadding = true
        }

        idleMascot = SawtMascotNativeView(
            context = this,
            drawVermilionBg = false,
            cornerRadiusPx = dpF(13f)
        ).apply {
            mood = MascotMood.IDLE
            horizontalInsetFraction = 0.11f
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        idleContainer.addView(idleMascot)

        idleEdgeDotIndicator = View(this).apply {
            val dotSize = dp(5)
            layoutParams = FrameLayout.LayoutParams(dotSize, dotSize, Gravity.CENTER)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(SawtBrand.VERMILION_INT)
            }
            visibility = View.GONE
        }
        idleContainer.addView(idleEdgeDotIndicator)
        root.addView(idleContainer)

        // 2. Exact Wispr Flow Android Recording Cluster: ( × )  [ · ı | ı | ı · ]  ( ✓ )  (174dp × 40dp)
        recordingClusterContainer = LinearLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            visibility = View.GONE
        }

        cancelBtn = LiquidGlassCircleButton(
            context = this,
            kind = VectorIconKind.CLOSE,
            isVermilionAccent = false
        ).apply {
            tag = "btn_cancel"
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            elevation = 0f
            outlineProvider = null
            setOnClickListener {
                if (mode == PillMode.RECORDING && !isPushToTalkActive) {
                    SoundCuePlayer.playCancel(this@FloatingPillService)
                    recorder.cancelAsync()
                    transitionToMode(PillMode.IDLE)
                }
            }
        }

        centerWaveGlassDrawable = LiquidGlassSurfaceDrawable(dpF(20f))
        centerWavePill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(82), dp(40)).apply {
                marginStart = dp(6)
                marginEnd = dp(6)
            }
            setPadding(dp(11), dp(6), dp(11), dp(6))
            background = centerWaveGlassDrawable
            elevation = 0f
            outlineProvider = null
        }

        // Keep initialized but GONE so center capsule stays a pure, centered 9-bar Wispr waveform
        recordingMascot = SawtMascotNativeView(
            context = this,
            drawVermilionBg = false,
            cornerRadiusPx = dpF(6f)
        ).apply {
            mood = MascotMood.LISTENING
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(1, 1)
        }

        waveformView = AcousticDotWaveformView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(22)
            )
        }

        centerWavePill.addView(recordingMascot)
        centerWavePill.addView(waveformView)
        installActivePillDragListener(centerWavePill)

        confirmBtn = LiquidGlassCircleButton(
            context = this,
            kind = VectorIconKind.CHECK,
            isVermilionAccent = true
        ).apply {
            tag = "btn_confirm"
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            elevation = 0f
            outlineProvider = null
            setOnClickListener {
                if (mode == PillMode.RECORDING && !isPushToTalkActive) {
                    SoundCuePlayer.playConfirm(this@FloatingPillService)
                    finishRecordingAndProcess()
                }
            }
        }

        // Exact Wispr Flow order: Cancel (×) LEFT, Pure Waveform CENTER, Confirm (✓) RIGHT under right thumb
        recordingClusterContainer.addView(cancelBtn)
        recordingClusterContainer.addView(centerWavePill)
        recordingClusterContainer.addView(confirmBtn)
        root.addView(recordingClusterContainer)

        // 3. Minimal In-Place Frosted Glass Undo Pill (106dp × 38dp — zero mascot clutter, zero red bar!)
        toastGlassDrawable = LiquidGlassSurfaceDrawable(dpF(19f))
        toastContainer = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(106), dp(38))
            background = toastGlassDrawable
            elevation = 0f
            outlineProvider = null
            visibility = View.GONE
            setOnClickListener {
                SoundCuePlayer.playCancel(this@FloatingPillService)
                val ok = SawtAccessibilityService.undoLastInsertion()
                if (!ok) {
                    val isAr = DictationVault.getUiLang(this@FloatingPillService) == "ar"
                    Toast.makeText(
                        this@FloatingPillService,
                        if (isAr) "تعذر التراجع التلقائي" else "Undo unavailable",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                transitionToMode(PillMode.IDLE)
            }
        }

        toastMascot = SawtMascotNativeView(this, drawVermilionBg = false, cornerRadiusPx = dpF(6f)).apply {
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(1, 1)
        }
        toastLabel = TextView(this).apply {
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(1, 1)
        }
        toastCountdown = CountdownLineView(this, SawtBrand.VERMILION_INT).apply {
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(1, 1)
        }

        toastUndoBtn = TextView(this).apply {
            textSize = 13f
            maxLines = 1
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
            setPadding(dp(12), 0, dp(12), 0)
        }

        toastContainer.addView(toastUndoBtn)
        root.addView(toastContainer)

        // 4. Compact Copy/Share Fallback Card (max 286dp, 6.5s)
        copyCardGlassDrawable = LiquidGlassSurfaceDrawable(dpF(20f))
        copyCardContainer = LinearLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(286), FrameLayout.LayoutParams.WRAP_CONTENT)
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), dp(11), dp(13), dp(10))
            background = copyCardGlassDrawable
            elevation = 0f
            outlineProvider = null
            visibility = View.GONE
        }

        val copyHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        copyCardMascot = SawtMascotNativeView(this, drawVermilionBg = false, cornerRadiusPx = dpF(7f)).apply {
            mood = MascotMood.HAPPY
            horizontalInsetFraction = 0.06f
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
        }
        copyCardHeaderText = TextView(this).apply {
            textSize = 11.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(7)
                marginEnd = dp(6)
            }
        }
        val copyCloseBtn = LiquidGlassCircleButton(this, VectorIconKind.CLOSE, isVermilionAccent = false).apply {
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
            elevation = 0f
            outlineProvider = null
            setOnClickListener {
                SoundCuePlayer.playCancel(this@FloatingPillService)
                transitionToMode(PillMode.IDLE)
            }
        }
        copyHeader.addView(copyCardMascot)
        copyHeader.addView(copyCardHeaderText)
        copyHeader.addView(copyCloseBtn)

        copyCardBodyText = TextView(this).apply {
            textSize = 14f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(dpF(2f), 1.0f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(7)
                bottomMargin = dp(9)
            }
            setOnClickListener {
                SawtAccessibilityService.copyToClipboard(this@FloatingPillService, lastText)
                SoundCuePlayer.playInserted(this@FloatingPillService)
                val isAr = DictationVault.getUiLang(this@FloatingPillService) == "ar"
                Toast.makeText(this@FloatingPillService, if (isAr) "تم النسخ ✓" else "Copied ✓", Toast.LENGTH_SHORT).show()
                transitionToMode(PillMode.IDLE)
            }
        }

        val copyActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        copyCardCopyBtn = makeCompactActionButton(isPrimary = true) {
            SawtAccessibilityService.copyToClipboard(this, lastText)
            SoundCuePlayer.playInserted(this)
            val isAr = DictationVault.getUiLang(this) == "ar"
            Toast.makeText(this, if (isAr) "تم نسخ النص ✓" else "Copied ✓", Toast.LENGTH_SHORT).show()
            transitionToMode(PillMode.IDLE)
        }
        copyCardShareBtn = makeCompactActionButton(isPrimary = false) {
            try {
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, lastText)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(Intent.createChooser(sendIntent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Throwable) {}
            transitionToMode(PillMode.IDLE)
        }
        copyActions.addView(copyCardCopyBtn)
        copyActions.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), 1) })
        copyActions.addView(copyCardShareBtn)

        copyCardCountdown = CountdownLineView(this, SawtBrand.VERMILION_INT).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(2)
            ).apply { topMargin = dp(9) }
        }

        copyCardContainer.addView(copyHeader)
        copyCardContainer.addView(copyCardBodyText)
        copyCardContainer.addView(copyActions)
        copyCardContainer.addView(copyCardCountdown)
        root.addView(copyCardContainer)

        // 5. Compact Setup Prompt Card (mic permission / Nano model download)
        setupPromptGlassDrawable = LiquidGlassSurfaceDrawable(dpF(20f))
        setupPromptContainer = LinearLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(286), FrameLayout.LayoutParams.WRAP_CONTENT)
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), dp(11), dp(13), dp(11))
            background = setupPromptGlassDrawable
            elevation = 0f
            outlineProvider = null
            visibility = View.GONE
        }

        val setupTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        setupPromptMascot = SawtMascotNativeView(this, drawVermilionBg = false, cornerRadiusPx = dpF(8f)).apply {
            mood = MascotMood.IDLE
            horizontalInsetFraction = 0.06f
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(26))
        }
        setupPromptMsgText = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(6)
            }
        }
        val setupClose = LiquidGlassCircleButton(this, VectorIconKind.CLOSE, isVermilionAccent = false).apply {
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
            setOnClickListener { transitionToMode(PillMode.IDLE) }
        }
        setupTop.addView(setupPromptMascot)
        setupTop.addView(setupPromptMsgText)
        setupTop.addView(setupClose)

        setupPromptCtaBtn = makeCompactActionButton(isPrimary = true) {
            try {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Throwable) {}
            transitionToMode(PillMode.IDLE)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        setupPromptContainer.addView(setupTop)
        setupPromptContainer.addView(setupPromptCtaBtn)
        root.addView(setupPromptContainer)

        // Separate pure intercept predicate (zero state mutation) from single-dispatch touch handler in onTouchEvent
        root.shouldInterceptTouch = { mode == PillMode.IDLE || isPushToTalkActive }
        root.onRootTouch = { event -> handleRootTouchEvent(event) }
    }

    private fun makeCompactActionButton(isPrimary: Boolean, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = LiquidGlassSurfaceDrawable(dpF(14f)).apply {
                configure(
                    tintRgb = if (isPrimary) SawtBrand.VERMILION_INT else Color.rgb(38, 30, 28),
                    alpha = if (isPrimary) 0.90f else 0.72f,
                    refraction = 0.55f,
                    cornerRadiusPx = dpF(14f),
                    warmBounce = if (isPrimary) 1.0f else 0.35f,
                    isLightSurface = false
                )
            }
            setPadding(dp(13), dp(7), dp(13), dp(7))
            setOnClickListener { onClick() }
        }
    }

    // =========================================================================
    // Live Appearance Palette & Optical Surface Updates
    // =========================================================================

    private fun resolveGlassPalette(): GlassPalette {
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val effectiveStyle = when (currentAppearance.glassStyle) {
            GlassStyle.AUTO -> if (isNight) GlassStyle.OBSIDIAN_DARK else GlassStyle.CLEAR_LIGHT
            else -> currentAppearance.glassStyle
        }
        return when (effectiveStyle) {
            GlassStyle.CLEAR_LIGHT -> GlassPalette(
                tintRgb = Color.rgb(239, 235, 233),
                isLightSurface = true,
                warmBounce = 0.22f,
                textColor = Color.rgb(22, 17, 16),
                secondaryTextColor = Color.rgb(112, 98, 94),
                mascotOutlineColor = Color.argb(118, 22, 16, 14),
                mascotOutlineWidthDp = 1.2f,
                drawVermilionMascotBg = false
            )
            GlassStyle.VERMILION_TINT -> GlassPalette(
                tintRgb = SawtBrand.VERMILION_INT,
                isLightSurface = false,
                warmBounce = 1.0f,
                textColor = Color.WHITE,
                secondaryTextColor = Color.argb(220, 255, 232, 224),
                mascotOutlineColor = Color.TRANSPARENT,
                mascotOutlineWidthDp = 0f,
                drawVermilionMascotBg = true
            )
            GlassStyle.OBSIDIAN_DARK, GlassStyle.AUTO -> GlassPalette(
                tintRgb = Color.rgb(22, 17, 16),
                isLightSurface = false,
                warmBounce = 0.62f,
                textColor = Color.WHITE,
                secondaryTextColor = Color.rgb(255, 168, 146),
                mascotOutlineColor = Color.TRANSPARENT,
                mascotOutlineWidthDp = 0f,
                drawVermilionMascotBg = false
            )
        }
    }

    private fun applyAppearanceLive(sizeChanged: Boolean) {
        if (rootFrame == null) return
        // Round 3: skip full drawable reconfigure + requestLayout when nothing
        // visual changed (syncWisprVisibility calls this on every show/flow tick).
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val key = listOf(
            currentAppearance.hashCode(), mode.ordinal, isIdleShrunken, isIdleDimmed,
            pttCancelHover, isPushToTalkActive, night
        ).hashCode()
        if (!sizeChanged && key == lastAppearanceKey) return
        lastAppearanceKey = key
        val palette = resolveGlassPalette()
        val blurActiveForSingleShape = computeEffectiveBlurPx(allowForCurrentMode = true) > 0
        val singleShapeAlpha = currentAppearance.opacityAlpha(crossWindowBlurEnabled = blurActiveForSingleShape)
        // 3-piece recording cluster intentionally keeps gaps transparent (window blur = 0), so apply adaptive alpha
        val clusterAlpha = currentAppearance.opacityAlpha(crossWindowBlurEnabled = false)
        val refract = currentAppearance.refractionNormalized()

        // 1. IDLE resting bubble
        val idleSize = OverlayGeometry.idleBubbleSizePx(currentAppearance, isIdleShrunken, resources.displayMetrics.density)
        val idleRadius = computeCurrentIdleCornerRadiusPx()
        idleContainer.layoutParams = (idleContainer.layoutParams as FrameLayout.LayoutParams).apply {
            width = idleSize.width
            height = idleSize.height
        }
        idleGlassDrawable.configure(
            tintRgb = palette.tintRgb,
            alpha = singleShapeAlpha,
            refraction = refract,
            cornerRadiusPx = idleRadius,
            warmBounce = palette.warmBounce,
            isLightSurface = palette.isLightSurface
        )
        idleMascot.apply {
            drawVermilionBg = palette.drawVermilionMascotBg && !isIdleShrunken
            cornerRadiusPx = idleRadius
            outlineColor = palette.mascotOutlineColor
            outlineWidthPx = dpF(palette.mascotOutlineWidthDp)
            horizontalInsetFraction = if (palette.drawVermilionMascotBg) 0f else 0.11f
            visibility = if (isIdleShrunken && currentAppearance.autoShrinkMode == ShrinkMode.EDGE_DOT) {
                View.GONE
            } else {
                View.VISIBLE
            }
        }
        idleEdgeDotIndicator.visibility = if (isIdleShrunken && currentAppearance.autoShrinkMode == ShrinkMode.EDGE_DOT) {
            View.VISIBLE
        } else {
            View.GONE
        }

        // 2. 3-piece Recording / Thinking cluster
        val clusterLayout = computeClusterLayout(isPushToTalk = isPushToTalkActive)
        val waveRadius = clusterLayout.wavePillHeightPx / 2f
        confirmBtn.layoutParams = (confirmBtn.layoutParams as LinearLayout.LayoutParams).apply {
            width = clusterLayout.confirmSizePx
            height = clusterLayout.confirmSizePx
        }
        confirmBtn.configureGlass(
            tintRgb = SawtBrand.VERMILION_INT,
            alpha = (clusterAlpha + 0.12f).coerceAtMost(0.95f),
            refraction = refract,
            iconColor = Color.WHITE,
            isLightSurface = false
        )

        val thinkingWidth = dp(OverlayGeometry.THINKING_PILL_WIDTH_DP.toInt())
        centerWavePill.layoutParams = (centerWavePill.layoutParams as LinearLayout.LayoutParams).apply {
            width = if (mode == PillMode.TRANSCRIBING) thinkingWidth else clusterLayout.wavePillWidthPx
            height = clusterLayout.wavePillHeightPx
            marginStart = if (mode == PillMode.TRANSCRIBING) 0 else clusterLayout.gapPx
            marginEnd = if (mode == PillMode.TRANSCRIBING) 0 else clusterLayout.gapPx
        }
        val waveSurfaceAlpha = if (mode == PillMode.TRANSCRIBING) singleShapeAlpha else clusterAlpha
        centerWaveGlassDrawable.configure(
            tintRgb = palette.tintRgb,
            alpha = waveSurfaceAlpha,
            refraction = refract,
            cornerRadiusPx = waveRadius,
            warmBounce = palette.warmBounce,
            isLightSurface = palette.isLightSurface
        )
        recordingMascot.apply {
            drawVermilionBg = false
            outlineColor = palette.mascotOutlineColor
            outlineWidthPx = dpF(palette.mascotOutlineWidthDp * 0.85f)
        }
        waveformView.setAdaptiveLightSurface(palette.isLightSurface)

        cancelBtn.layoutParams = (cancelBtn.layoutParams as LinearLayout.LayoutParams).apply {
            width = clusterLayout.cancelSizePx
            height = clusterLayout.cancelSizePx
        }
        cancelBtn.configureGlass(
            tintRgb = if (pttCancelHover) SawtBrand.VERMILION_INT else palette.tintRgb,
            alpha = if (pttCancelHover) 0.92f else clusterAlpha,
            refraction = refract,
            iconColor = if (pttCancelHover) Color.WHITE else palette.textColor,
            isLightSurface = !pttCancelHover && palette.isLightSurface
        )

        // 3. Minimal In-Place Undo Pill, Copy Card, Setup Prompt
        val cardAlpha = singleShapeAlpha.coerceAtLeast(if (blurActiveForSingleShape) 0.68f else 0.88f)
        toastGlassDrawable.configure(palette.tintRgb, cardAlpha, refract, dpF(19f), 0.15f, palette.isLightSurface)
        toastUndoBtn.setTextColor(palette.textColor)

        val maxCardW = (currentScreenBounds().screenWidthPx - dp(28)).coerceAtMost(dp(310))
        copyCardContainer.layoutParams = (copyCardContainer.layoutParams as FrameLayout.LayoutParams).apply {
            width = maxCardW
        }
        copyCardGlassDrawable.configure(palette.tintRgb, cardAlpha, refract, dpF(20f), palette.warmBounce, palette.isLightSurface)
        copyCardMascot.outlineColor = palette.mascotOutlineColor
        copyCardMascot.outlineWidthPx = dpF(palette.mascotOutlineWidthDp * 0.85f)
        copyCardHeaderText.setTextColor(palette.secondaryTextColor)
        copyCardBodyText.setTextColor(palette.textColor)

        val setupW = (currentScreenBounds().screenWidthPx - dp(28)).coerceAtMost(dp(300))
        setupPromptContainer.layoutParams = (setupPromptContainer.layoutParams as FrameLayout.LayoutParams).apply {
            width = setupW
        }
        setupPromptGlassDrawable.configure(palette.tintRgb, cardAlpha, refract, dpF(20f), palette.warmBounce, palette.isLightSurface)
        setupPromptMascot.outlineColor = palette.mascotOutlineColor
        setupPromptMascot.outlineWidthPx = dpF(palette.mascotOutlineWidthDp * 0.85f)
        setupPromptMsgText.setTextColor(palette.textColor)

        refreshBackdropBlurForCurrentMode()

        if (sizeChanged && mode == PillMode.IDLE && overlayVisible && !isDraggingIdle && !isSnoozeUiActive) {
            val target = computeIdlePositionPx(shrunken = isIdleShrunken)
            updateWindowPositionSafe(target.x, target.y)
        }
        if (mode == PillMode.IDLE && isIdleDimmed && !isPointerDown) {
            idleContainer.alpha = currentAppearance.idleDimAlpha()
        }
        rootFrame?.requestLayout()
    }

    private fun computeCurrentIdleCornerRadiusPx(): Float {
        return if (!isIdleShrunken) {
            dpF(currentAppearance.bubbleCornerRadiusDp())
        } else {
            when (currentAppearance.autoShrinkMode) {
                ShrinkMode.MINI_ICON -> dpF(9f)
                ShrinkMode.EDGE_DOT -> dpF(7f)
            }
        }
    }

    // =========================================================================
    // Mode Transitions, Auto-Shrink & Idle Auto-Dim (F3, F4, F9, F11)
    // =========================================================================

    private fun transitionToMode(next: PillMode) {
        if (serviceDestroyed) return
        if (next == PillMode.IDLE) {
            recorder.warmUp(DictationVault.isNoiseIsolationEnabled(this))
        }
        try {
            hideAnimGeneration++
            cancelSpringsAndAnimators()
            mainHandler.removeCallbacks(collapseRunnable)
            mainHandler.removeCallbacks(idleShrinkRunnable)
            countdownAnimator?.cancel()
            countdownAnimator = null

            val prev = mode
            mode = next
            if (next != PillMode.RECORDING) {
                recordingSessionGen++
            }

            if (next != PillMode.IDLE) {
                isIdleDimmed = false
                if (!overlayVisible && !isSnoozeUiActive) {
                    setOverlayVisibleSafe(true)
                }
                rootFrame?.let { r ->
                    r.animate().cancel()
                    r.alpha = 1f
                    r.scaleX = 1f
                    r.scaleY = 1f
                }
            }

            renderModeVisibility(next)

            when (next) {
                PillMode.IDLE -> {
                    syncWisprVisibility()
                    if (overlayVisible && !isSnoozeUiActive) {
                        if (SawtAccessibilityService.isSearchFieldFocused.value &&
                            currentAppearance.autoShrinkEnabled &&
                            currentAppearance.shrinkInSearchFields
                        ) {
                            applyIdleShrinkState(shrunken = true, animate = false)
                        } else {
                            applyIdleShrinkState(shrunken = false, animate = false)
                            scheduleIdleShrinkTimer()
                        }
                    }
                }
                PillMode.INSERTED_TOAST -> mainHandler.postDelayed(collapseRunnable, (DictationVault.getUndoDurationSec(this) * 1000).toLong())
                PillMode.COPY_CARD -> mainHandler.postDelayed(collapseRunnable, COPY_CARD_DISMISS_MS)
                PillMode.SETUP_PROMPT -> mainHandler.postDelayed(collapseRunnable, SETUP_PROMPT_DISMISS_MS)
                else -> {}
            }
        } catch (t: Throwable) {
            CrashGuard.record(this, "transitionToMode($next)", t)
        }
    }

    private fun renderModeVisibility(targetMode: PillMode) {
        val isAr = DictationVault.getUiLang(this) == "ar"

        idleContainer.visibility = if (targetMode == PillMode.IDLE) View.VISIBLE else View.GONE
        recordingClusterContainer.visibility =
            if (targetMode == PillMode.RECORDING || targetMode == PillMode.TRANSCRIBING) View.VISIBLE else View.GONE
        toastContainer.visibility = if (targetMode == PillMode.INSERTED_TOAST) View.VISIBLE else View.GONE
        copyCardContainer.visibility = if (targetMode == PillMode.COPY_CARD) View.VISIBLE else View.GONE
        setupPromptContainer.visibility = if (targetMode == PillMode.SETUP_PROMPT) View.VISIBLE else View.GONE

        when (targetMode) {
            PillMode.IDLE -> {
                idleMascot.mood = MascotMood.IDLE
                idleContainer.scaleX = 1f
                idleContainer.scaleY = 1f
                idleContainer.alpha = if (isIdleDimmed) currentAppearance.idleDimAlpha() else 1f
                applyAppearanceLive(sizeChanged = false)
                val pos = computeIdlePositionPx(shrunken = isIdleShrunken)
                animateWindowPosition(pos.x, pos.y, 170L)
            }

            PillMode.RECORDING -> {
                waveformView.setProcessingMode(false)
                confirmBtn.animate().cancel()
                cancelBtn.animate().cancel()
                confirmBtn.visibility = View.VISIBLE
                confirmBtn.scaleX = 1f
                confirmBtn.scaleY = 1f
                confirmBtn.alpha = 1f
                cancelBtn.visibility = View.VISIBLE
                cancelBtn.scaleX = 1f
                cancelBtn.scaleY = 1f
                cancelBtn.alpha = 1f
                applyAppearanceLive(sizeChanged = false)

                val layout = computeClusterLayout(isPushToTalk = isPushToTalkActive)
                lastActiveClusterY = layout.windowOrigin.y
                updateWindowPositionSafe(layout.windowOrigin.x, layout.windowOrigin.y)
                recordingClusterContainer.animate().cancel()
                recordingClusterContainer.alpha = 0f
                recordingClusterContainer.scaleX = 0.94f
                recordingClusterContainer.scaleY = 0.94f
                recordingClusterContainer.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(130L)
                    .setInterpolator(DecelerateInterpolator(1.6f))
                    .start()
            }

            PillMode.TRANSCRIBING -> {
                waveformView.setProcessingMode(true)
                confirmBtn.animate().cancel()
                cancelBtn.animate().cancel()
                confirmBtn.visibility = View.GONE
                cancelBtn.visibility = View.GONE
                applyAppearanceLive(sizeChanged = false)

                val pillW = dp(OverlayGeometry.THINKING_PILL_WIDTH_DP.toInt())
                val pillH = dp(OverlayGeometry.CLUSTER_HEIGHT_DP.toInt())
                val pos = OverlayGeometry.computeEdgeUndoOrigin(
                    position = currentEdgePosition,
                    viewWidthPx = pillW,
                    viewHeightPx = pillH,
                    bounds = currentScreenBounds(),
                    preferredAnchorY = lastActiveClusterY
                )
                animateWindowPosition(pos.x, pos.y, 130L)
            }

            PillMode.INSERTED_TOAST -> {
                toastContainer.layoutDirection = if (isAr) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                toastUndoBtn.text = if (isAr) "↩ تراجع" else "↩ Undo"
                applyAppearanceLive(sizeChanged = false)

                val pos = OverlayGeometry.computeEdgeUndoOrigin(
                    position = currentEdgePosition,
                    viewWidthPx = dp(106),
                    viewHeightPx = dp(38),
                    bounds = currentScreenBounds(),
                    preferredAnchorY = lastActiveClusterY
                )
                updateWindowPositionSafe(pos.x, pos.y)
                toastContainer.animate().cancel()
                toastContainer.alpha = 0f
                toastContainer.animate().alpha(1f).setDuration(130L).start()
            }

            PillMode.COPY_CARD -> {
                val hasAcc = SawtAccessibilityService.isEnabled(this)
                copyCardContainer.layoutDirection = if (isAr) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                copyCardHeaderText.text = if (isAr) {
                    if (hasAcc) "تم النسخ · خارج حقل كتابة" else "تم النسخ للحافظة"
                } else {
                    if (hasAcc) "Copied · No text field" else "Copied to clipboard"
                }
                copyCardBodyText.text = lastText
                copyCardCopyBtn.text = if (isAr) "نسخ" else "Copy"
                copyCardShareBtn.text = if (isAr) "مشاركة" else "Share"
                copyCardMascot.mood = MascotMood.HAPPY
                applyAppearanceLive(sizeChanged = false)
                startCountdown(copyCardCountdown, COPY_CARD_DISMISS_MS)

                val maxCardW = (currentScreenBounds().screenWidthPx - dp(32)).coerceAtMost(dp(286))
                copyCardContainer.measure(
                    View.MeasureSpec.makeMeasureSpec(maxCardW, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                val estH = copyCardContainer.measuredHeight.coerceAtLeast(dp(110))
                val pos = OverlayGeometry.computeToastOrigin(maxCardW, estH, currentScreenBounds(), lastActiveClusterY)
                animateWindowPosition(pos.x, pos.y, 160L)
                copyCardContainer.animate().cancel()
                copyCardContainer.alpha = 0f
                copyCardContainer.animate().alpha(1f).setDuration(150L).start()
            }

            PillMode.SETUP_PROMPT -> {
                setupPromptContainer.layoutDirection = if (isAr) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                setupPromptMsgText.text = setupPromptTitle
                setupPromptCtaBtn.text = setupPromptCta
                setupPromptMascot.mood = MascotMood.IDLE
                applyAppearanceLive(sizeChanged = false)

                val setupW = (currentScreenBounds().screenWidthPx - dp(32)).coerceAtMost(dp(286))
                setupPromptContainer.measure(
                    View.MeasureSpec.makeMeasureSpec(setupW, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                val estH = setupPromptContainer.measuredHeight.coerceAtLeast(dp(92))
                val pos = OverlayGeometry.computeToastOrigin(setupW, estH, currentScreenBounds(), lastActiveClusterY)
                animateWindowPosition(pos.x, pos.y, 160L)
                setupPromptContainer.animate().cancel()
                setupPromptContainer.alpha = 0f
                setupPromptContainer.animate().alpha(1f).setDuration(150L).start()
            }
        }
    }

    private fun scheduleIdleShrinkTimer() {
        mainHandler.removeCallbacks(idleShrinkRunnable)
        if (mode == PillMode.IDLE && overlayVisible && !isSnoozeUiActive) {
            mainHandler.postDelayed(idleShrinkRunnable, IDLE_SHRINK_DELAY_MS)
        }
    }

    private fun applyIdleShrinkState(shrunken: Boolean, animate: Boolean) {
        if (isIdleShrunken == shrunken && !animate) return
        isIdleShrunken = shrunken
        applyAppearanceLive(sizeChanged = false)
        if (mode == PillMode.IDLE && overlayVisible && !isDraggingIdle && !isSnoozeUiActive) {
            val target = computeIdlePositionPx(shrunken = shrunken)
            if (animate) {
                animateWindowPosition(target.x, target.y, 190L)
            } else {
                updateWindowPositionSafe(target.x, target.y)
            }
        }
    }

    private fun applyIdleDimState(dimmed: Boolean, animate: Boolean) {
        isIdleDimmed = dimmed
        val targetAlpha = if (dimmed) currentAppearance.idleDimAlpha() else 1f
        if (animate) {
            idleContainer.animate().alpha(targetAlpha).setDuration(if (dimmed) 220L else 90L).start()
        } else {
            idleContainer.animate().cancel()
            idleContainer.alpha = targetAlpha
        }
    }

    private fun syncWisprVisibility() {
        if (serviceDestroyed) return
        val root = rootFrame ?: return
        val gen = ++hideAnimGeneration

        if (isSnoozeUiActive || DictationVault.isSnoozed(this)) {
            root.animate().cancel()
            if (overlayVisible) {
                setOverlayVisibleSafe(false)
            }
            return
        }

        if (mode != PillMode.IDLE) {
            root.animate().cancel()
            if (!overlayVisible) {
                setOverlayVisibleSafe(true)
            }
            return
        }

        val accActive = SawtAccessibilityService.serviceConnected.value
        val sensitive = accActive && SawtAccessibilityService.isSensitiveContext.value
        val autoMode = currentAppearance.showOnlyOnInput

        val shouldShow = when {
            sensitive -> false
            autoMode && accActive -> SawtAccessibilityService.isInputSessionActive.value
            else -> true
        }

        if (shouldShow) {
            // ALWAYS cancel any in-flight 140ms fade-out animation FIRST (eliminates true->false->true race!)
            root.animate().cancel()

            val shrinkNow = SawtAccessibilityService.isSearchFieldFocused.value &&
                currentAppearance.autoShrinkEnabled &&
                currentAppearance.shrinkInSearchFields
            if (shrinkNow) {
                isIdleShrunken = true
            } else if (!overlayVisible) {
                // Reset stale shrunken state when reappearing in a normal text field!
                isIdleShrunken = false
            }

            applyAppearanceLive(sizeChanged = false)
            val target = computeIdlePositionPx(shrunken = isIdleShrunken)
            if (!overlayVisible) {
                updateWindowPositionSafe(target.x, target.y)
                // Round 3: show instantly at full alpha (135ms fade from 0 read
                // as "bubble appears slowly"); pre-warm recorder for tap lag.
                root.alpha = 1f
                root.scaleX = 1f
                root.scaleY = 1f
                setOverlayVisibleSafe(true)
                android.util.Log.i("SawtBubble", "bubble shown t=${System.currentTimeMillis()}")
                recorder.warmUp(DictationVault.isNoiseIsolationEnabled(this))
                if (!shrinkNow) {
                    applyIdleDimState(dimmed = false, animate = false)
                    scheduleIdleShrinkTimer()
                }
            } else {
                if (root.alpha < 0.99f || root.scaleX != 1f || root.scaleY != 1f) {
                    root.scaleX = 1f
                    root.scaleY = 1f
                    root.animate()
                        .alpha(1f)
                        .setDuration(90L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                }
                if (!shrinkNow && !isPointerDown && !isDraggingIdle) {
                    scheduleIdleShrinkTimer()
                }
            }
        } else if (overlayVisible) {
            mainHandler.removeCallbacks(idleShrinkRunnable)
            root.animate().cancel()
            // Instant crisp 75ms fade-out without scaling inside Dialog blur window (zero ghost box!)
            root.animate()
                .alpha(0f)
                .setDuration(75L)
                .withEndAction {
                    if (!serviceDestroyed && mode == PillMode.IDLE && gen == hideAnimGeneration) {
                        setOverlayVisibleSafe(false)
                    }
                }
                .start()
        }
    }

    // =========================================================================
    // Unified Zero-Chrome Drag, Spring Edge-Snap, Tap & Hold Push-to-Talk (F5, F6)
    // =========================================================================

    private fun handleRootTouchEvent(event: MotionEvent): Boolean {
        // Intercept only while in IDLE mode OR continuing an active Push-to-Talk hold
        if (mode != PillMode.IDLE && !isPushToTalkActive) {
            return false
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (mode != PillMode.IDLE) return false
                cancelSpringsAndAnimators()
                mainHandler.removeCallbacks(idleShrinkRunnable)
                mainHandler.removeCallbacks(holdToTalkRunnable)
                applyIdleDimState(dimmed = false, animate = true)

                isPointerDown = true
                isDraggingIdle = false
                isPushToTalkActive = false
                pttCancelHover = false
                snoozeHoverActive = false

                dragInitX = layoutParams.x
                dragInitY = layoutParams.y
                dragDownRawX = event.rawX
                dragDownRawY = event.rawY

                recycleVelocityTracker()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }

                idleGlassDrawable.setPressState(
                    press = 1f,
                    normX = if (idleContainer.width > 0) (event.x / idleContainer.width).coerceIn(0f, 1f) else 0.5f,
                    normY = if (idleContainer.height > 0) (event.y / idleContainer.height).coerceIn(0f, 1f) else 0.5f
                )
                idleContainer.animate().scaleX(1.07f).scaleY(0.92f).setDuration(90L).start()

                // Schedule Push-to-Talk hold threshold (>280ms)
                mainHandler.postDelayed(holdToTalkRunnable, HOLD_TO_TALK_MS)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!isPointerDown) return false
                velocityTracker?.addMovement(event)

                if (isPushToTalkActive) {
                    updatePushToTalkCancelHover(event.rawX, event.rawY)
                    return true
                }

                val dx = (event.rawX - dragDownRawX).roundToInt()
                val dy = (event.rawY - dragDownRawY).roundToInt()

                if (!isDraggingIdle && hypot(dx.toDouble(), dy.toDouble()) > dp(12).toDouble()) {
                    isDraggingIdle = true
                    mainHandler.removeCallbacks(holdToTalkRunnable)
                    SoundCuePlayer.playSnapTick(this)
                    // Drag keeps shrunken form if already shrunken — no unwanted expansion!
                    idleContainer.animate().scaleX(1.06f).scaleY(1.06f).setDuration(100L).start()
                }

                if (isDraggingIdle) {
                    val nx = dragInitX + dx
                    val ny = dragInitY + dy
                    updateWindowPositionSafe(nx, ny)

                    val cx = nx + idleContainer.width / 2f
                    val cy = ny + idleContainer.height / 2f
                    val bounds = currentScreenBounds()
                    val snoozeEval = OverlayGeometry.evaluateSnoozeZone(cx, cy, bounds)

                    if (snoozeEval.shouldRevealTarget) {
                        showSnoozeTargetIfNeeded(bounds)
                        snoozeTargetView?.updateCaptureState(
                            captured = snoozeEval.isCaptured,
                            proximity = snoozeEval.proximityFraction,
                            minutes = currentAppearance.snoozeMinutes
                        )
                    } else {
                        hideSnoozeTarget(immediate = false)
                    }

                    if (snoozeEval.isCaptured != snoozeHoverActive) {
                        snoozeHoverActive = snoozeEval.isCaptured
                        if (snoozeHoverActive) {
                            SoundCuePlayer.playSnoozeEnterZone(this, rootFrame)
                            idleContainer.animate().scaleX(0.84f).scaleY(0.84f).setDuration(110L).start()
                        } else {
                            idleContainer.animate().scaleX(1.06f).scaleY(1.06f).setDuration(110L).start()
                        }
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!isPointerDown) return false
                mainHandler.removeCallbacks(holdToTalkRunnable)
                isPointerDown = false
                idleGlassDrawable.setPressState(0f, 0.5f, 0.5f)

                var vx = 0f
                velocityTracker?.let { vt ->
                    vt.addMovement(event)
                    vt.computeCurrentVelocity(1000)
                    vx = vt.xVelocity
                }
                recycleVelocityTracker()

                if (isPushToTalkActive) {
                    val shouldCancel = pttCancelHover
                    isPushToTalkActive = false
                    pttCancelHover = false
                    resetCancelBtnHoverVisual()
                    mainHandler.post {
                        if (serviceDestroyed) return@post
                        if (mode == PillMode.RECORDING) {
                            if (shouldCancel) {
                                SoundCuePlayer.playCancel(this@FloatingPillService)
                                recorder.cancelAsync()
                                transitionToMode(PillMode.IDLE)
                            } else {
                                SoundCuePlayer.playConfirm(this@FloatingPillService)
                                finishRecordingAndProcess()
                            }
                        }
                    }
                    return true
                }

                idleContainer.animate()
                    .scaleX(1f).scaleY(1f)
                    .setDuration(150L)
                    .setInterpolator(OvershootInterpolator(1.25f))
                    .start()

                if (!isDraggingIdle) {
                    val now = System.currentTimeMillis()
                    if (now - lastTapMs > 320L) {
                        lastTapMs = now
                        // Always dispatch tap asynchronously AFTER touch pipeline completes!
                        mainHandler.post {
                            if (!serviceDestroyed) onTapIdleBubble()
                        }
                    }
                } else {
                    isDraggingIdle = false
                    val capturedSnooze = snoozeHoverActive
                    snoozeHoverActive = false
                    hideSnoozeTarget(immediate = false)

                    if (capturedSnooze) {
                        animateBubbleIntoSnooze(currentAppearance.snoozeMinutes)
                    } else {
                        val sizePx = SizePx(
                            idleContainer.width.coerceAtLeast(dp(14)),
                            idleContainer.height.coerceAtLeast(dp(28))
                        )
                        val isEdgeDot = isIdleShrunken && currentAppearance.autoShrinkMode == ShrinkMode.EDGE_DOT
                        val snap = OverlayGeometry.computeEdgeSnap(
                            currentX = layoutParams.x,
                            currentY = layoutParams.y,
                            velocityXPxPerSec = vx,
                            bounds = currentScreenBounds(),
                            viewSize = sizePx,
                            isEdgeDot = isEdgeDot
                        )
                        currentEdgePosition = snap.position
                        DictationVault.setFreeEdgePosition(this, snap.position)
                        springSnapWindowTo(snap.xPx, snap.yPx, velocityX = vx)
                        scheduleIdleShrinkTimer()
                    }
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                // INVARIANT: NEVER trigger onTap on ACTION_CANCEL!
                mainHandler.removeCallbacks(holdToTalkRunnable)
                isPointerDown = false
                idleGlassDrawable.setPressState(0f, 0.5f, 0.5f)
                recycleVelocityTracker()

                if (isPushToTalkActive) {
                    isPushToTalkActive = false
                    pttCancelHover = false
                    resetCancelBtnHoverVisual()
                    mainHandler.post {
                        if (serviceDestroyed) return@post
                        recorder.cancel()
                        transitionToMode(PillMode.IDLE)
                    }
                    return true
                }

                idleContainer.animate().scaleX(1f).scaleY(1f).setDuration(130L).start()
                if (isDraggingIdle) {
                    isDraggingIdle = false
                    snoozeHoverActive = false
                    hideSnoozeTarget(immediate = false)
                    val target = computeIdlePositionPx(shrunken = isIdleShrunken)
                    springSnapWindowTo(target.x, target.y, velocityX = 0f)
                }
                scheduleIdleShrinkTimer()
                return true
            }
        }
        return false
    }

    private fun startPushToTalkFromHold() {
        if (serviceDestroyed) return
        val isAr = DictationVault.getUiLang(this) == "ar"
        if (!checkMicAndModelOrPrompt(isAr)) {
            isPointerDown = false
            recycleVelocityTracker()
            idleGlassDrawable.setPressState(0f, 0.5f, 0.5f)
            idleContainer.animate().scaleX(1f).scaleY(1f).setDuration(100L).start()
            return
        }
        if (!ensureMicFgsOrLaunchTrampoline()) {
            // Trampoline launches cleanly into hands-free recording; release PTT hold cleanly
            isPointerDown = false
            isPushToTalkActive = false
            recycleVelocityTracker()
            idleGlassDrawable.setPressState(0f, 0.5f, 0.5f)
            idleContainer.animate().scaleX(1f).scaleY(1f).setDuration(100L).start()
            return
        }

        isPushToTalkActive = true
        pttCancelHover = false
        isIdleShrunken = false
        isIdleDimmed = false
        idleGlassDrawable.setPressState(0f, 0.5f, 0.5f)
        idleContainer.scaleX = 1f
        idleContainer.scaleY = 1f
        beginRecordingNow(fromHold = true)
    }

    private fun updatePushToTalkCancelHover(rawX: Float, rawY: Float) {
        val movedDist = hypot((rawX - dragDownRawX).toDouble(), (rawY - dragDownRawY).toDouble()).toFloat()
        var hovering = false
        if (movedDist > dpF(28f) && cancelBtn.visibility == View.VISIBLE && cancelBtn.width > 0) {
            val loc = IntArray(2)
            cancelBtn.getLocationOnScreen(loc)
            val slop = dp(20)
            val rect = Rect(
                loc[0] - slop,
                loc[1] - slop,
                loc[0] + cancelBtn.width + slop,
                loc[1] + cancelBtn.height + slop
            )
            val cancelCenterX = loc[0] + cancelBtn.width / 2f
            val slidTowardCancel = if (cancelCenterX < dragDownRawX) {
                (dragDownRawX - rawX) > dpF(68f)
            } else {
                (rawX - dragDownRawX) > dpF(68f)
            }
            hovering = rect.contains(rawX.roundToInt(), rawY.roundToInt()) || slidTowardCancel
        }

        if (hovering != pttCancelHover) {
            pttCancelHover = hovering
            if (hovering) {
                SoundCuePlayer.playSnapTick(this)
                cancelBtn.animate().scaleX(1.18f).scaleY(1.18f).setDuration(100L).start()
            } else {
                cancelBtn.animate().scaleX(1f).scaleY(1f).setDuration(100L).start()
            }
            applyAppearanceLive(sizeChanged = false)
        }
    }

    private fun resetCancelBtnHoverVisual() {
        cancelBtn.animate().scaleX(1f).scaleY(1f).setDuration(110L).start()
        applyAppearanceLive(sizeChanged = false)
    }

    /**
     * Allows effortless free dragging of the active recording cluster via the center acoustic pill
     * during hands-free recording without stopping recording or showing snooze targets.
     */
    private fun installActivePillDragListener(targetView: View) {
        var initX = 0
        var initY = 0
        var downX = 0f
        var downY = 0f
        var dragging = false

        targetView.setOnTouchListener { _, event ->
            if (mode != PillMode.RECORDING || isPushToTalkActive) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cancelSpringsAndAnimators()
                    initX = layoutParams.x
                    initY = layoutParams.y
                    downX = event.rawX
                    downY = event.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).roundToInt()
                    val dy = (event.rawY - downY).roundToInt()
                    if (!dragging && hypot(dx.toDouble(), dy.toDouble()) > dp(8).toDouble()) {
                        dragging = true
                    }
                    if (dragging) {
                        val clamped = OverlayGeometry.clampWindowOrigin(
                            x = initX + dx,
                            y = initY + dy,
                            viewWidthPx = recordingClusterContainer.width.coerceAtLeast(dp(160)),
                            viewHeightPx = recordingClusterContainer.height.coerceAtLeast(dp(40)),
                            bounds = currentScreenBounds()
                        )
                        updateWindowPositionSafe(clamped.x, clamped.y)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val wasDragging = dragging
                    dragging = false
                    if (!wasDragging && mode == PillMode.RECORDING && !isPushToTalkActive) {
                        SoundCuePlayer.playConfirm(this@FloatingPillService)
                        finishRecordingAndProcess()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    true
                }
                else -> false
            }
        }
    }

    // =========================================================================
    // Minimal Bottom-Center 15-Minute Sleep / Snooze & Double-Shake Wake (F7, F8)
    // =========================================================================

    @SuppressLint("RtlHardcoded")
    private fun showSnoozeTargetIfNeeded(bounds: ScreenBoundsPx = currentScreenBounds()) {
        if (serviceDestroyed) return
        if (snoozeTargetAttached) {
            updateSnoozeTargetPosition(bounds)
            return
        }
        val isAr = DictationVault.getUiLang(this) == "ar"
        val pill = SnoozeTargetPillView(this, isAr, currentAppearance.snoozeMinutes).apply {
            alpha = 0f
            translationY = dpF(24f)
        }
        // Measure pill so its visual center aligns pixel-for-pixel with OverlayGeometry.snoozeTargetCenter(bounds)
        pill.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val measuredH = pill.measuredHeight.coerceAtLeast(dp(44))
        val target = OverlayGeometry.snoozeTargetCenter(bounds)
        val targetTopY = (target.y - measuredH / 2).coerceAtLeast(0)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = targetTopY
        }
        snoozeTargetView = pill
        snoozeTargetParams = params
        try {
            windowManager.addView(pill, params)
            snoozeTargetAttached = true
            pill.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(180L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        } catch (_: Throwable) {
            snoozeTargetView = null
            snoozeTargetParams = null
            snoozeTargetAttached = false
        }
    }

    private fun updateSnoozeTargetPosition(bounds: ScreenBoundsPx) {
        val pill = snoozeTargetView ?: return
        val params = snoozeTargetParams ?: return
        if (!snoozeTargetAttached || serviceDestroyed) return
        val pillH = if (pill.height > 0) pill.height else pill.measuredHeight.coerceAtLeast(dp(44))
        val target = OverlayGeometry.snoozeTargetCenter(bounds)
        val desiredY = (target.y - pillH / 2).coerceAtLeast(0)
        if (params.y != desiredY) {
            params.y = desiredY
            try {
                windowManager.updateViewLayout(pill, params)
            } catch (_: Throwable) {}
        }
    }

    private fun hideSnoozeTarget(immediate: Boolean) {
        val view = snoozeTargetView
        snoozeTargetView = null
        snoozeTargetParams = null
        snoozeTargetAttached = false
        if (immediate) {
            if (view != null) {
                view.animate().setListener(null).cancel()
                try { windowManager.removeView(view) } catch (_: Throwable) {}
            }
            val pending = animatingOutSnoozeViews.toList()
            animatingOutSnoozeViews.clear()
            for (v in pending) {
                v.animate().setListener(null).cancel()
                try { windowManager.removeView(v) } catch (_: Throwable) {}
            }
            return
        }
        if (view == null) return
        animatingOutSnoozeViews.add(view)
        view.animate().cancel()
        view.animate()
            .alpha(0f)
            .translationY(dpF(20f))
            .setDuration(140L)
            .setListener(object : AnimatorListenerAdapter() {
                private var removed = false
                override fun onAnimationEnd(animation: Animator) {
                    if (removed) return
                    removed = true
                    animatingOutSnoozeViews.remove(view)
                    try { windowManager.removeView(view) } catch (_: Throwable) {}
                }
            })
            .start()
    }

    private fun animateBubbleIntoSnooze(minutes: Int) {
        if (serviceDestroyed) return
        SoundCuePlayer.playSnoozeConfirm(this, rootFrame)
        idleContainer.animate().cancel()
        idleContainer.animate()
            .scaleX(0.4f)
            .scaleY(0.4f)
            .alpha(0f)
            .setDuration(160L)
            .withEndAction {
                if (serviceDestroyed) return@withEndAction
                idleContainer.scaleX = 1f
                idleContainer.scaleY = 1f
                idleContainer.alpha = 1f
                enterSnoozeMode(durationMinutes = minutes, fromExternalSync = false, playFeedback = false)
            }
            .start()
    }

    /**
     * Enters silent Sleep/Snooze mode WITHOUT calling stopSelf().
     * Schedules triple-safeguard wake + accelerometer double-shake wake (ONLY while snoozed).
     */
    private fun enterSnoozeMode(
        durationMinutes: Int,
        fromExternalSync: Boolean,
        playFeedback: Boolean
    ) {
        if (serviceDestroyed) return
        hideAnimGeneration++
        mainHandler.removeCallbacks(collapseRunnable)
        mainHandler.removeCallbacks(idleShrinkRunnable)
        mainHandler.removeCallbacks(holdToTalkRunnable)
        cancelSpringsAndAnimators()

        if (mode == PillMode.RECORDING) {
            recorder.cancel()
        }
        mode = PillMode.IDLE
        isPointerDown = false
        isDraggingIdle = false
        isPushToTalkActive = false
        snoozeHoverActive = false
        hideSnoozeTarget(immediate = true)

        val safeMins = durationMinutes.coerceAtLeast(1)
        if (!fromExternalSync) {
            DictationVault.startSnooze(this, safeMins)
        }
        isSnoozeUiActive = true
        setOverlayVisibleSafe(false)

        if (playFeedback) {
            SoundCuePlayer.playSnoozeConfirm(this, rootFrame)
        }
        if (!fromExternalSync) {
            val isAr = DictationVault.getUiLang(this) == "ar"
            Toast.makeText(
                this,
                if (isAr) "تم الإخفاء لمدة $safeMins دقيقة — هز الجهاز مرتين للعودة" else "Hidden for $safeMins min — double-shake to wake",
                Toast.LENGTH_SHORT
            ).show()
        }

        registerShakeListener()
        registerScreenWakeReceiver()
        scheduleSnoozeWakeCallbacks()
        updateNotificationSafe()
    }

    private fun wakeFromSnooze(
        byShake: Boolean,
        showToast: Boolean,
        fromExternalSync: Boolean = false
    ) {
        if (serviceDestroyed) return
        val wasSnoozed = isSnoozeUiActive || DictationVault.isSnoozed(this)
        isSnoozeUiActive = false

        unregisterShakeListener()
        unregisterScreenWakeReceiver()
        mainHandler.removeCallbacks(snoozeWakeRunnable)
        mainHandler.removeCallbacks(snoozeNotifTickRunnable)
        cancelSnoozeAlarm()

        if (!fromExternalSync) {
            DictationVault.endSnooze(this)
        }
        updateNotificationSafe()

        if (wasSnoozed) {
            SoundCuePlayer.playWake(this)
            if (showToast) {
                val isAr = DictationVault.getUiLang(this) == "ar"
                val msg = if (byShake) {
                    if (isAr) "Sawt Flow رجع!" else "Sawt Flow is back!"
                } else {
                    if (isAr) "تم إيقاظ Sawt Flow" else "Sawt Flow awake"
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }

        isIdleShrunken = false
        isIdleDimmed = false
        syncWisprVisibility()
    }

    private fun scheduleSnoozeWakeCallbacks() {
        mainHandler.removeCallbacks(snoozeWakeRunnable)
        mainHandler.removeCallbacks(snoozeNotifTickRunnable)

        val now = System.currentTimeMillis()
        val until = DictationVault.snoozeUntilMs.value
        val remainingMs = (until - now).coerceAtLeast(1_000L)

        // Safeguard 1: Main Handler timer
        mainHandler.postDelayed(snoozeWakeRunnable, remainingMs)

        // Safeguard 2: Inexact idle-safe AlarmManager (zero SCHEDULE_EXACT_ALARM needed!)
        try {
            val am = getSystemService(AlarmManager::class.java)
            if (am != null) {
                val triggerAt = SystemClock.elapsedRealtime() + remainingMs
                val wakePi = createWakePendingIntent()
                if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, wakePi)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, wakePi)
                }
            }
        } catch (_: Throwable) {}

        // Safeguard 3: 60s notification countdown & wall-clock expiry check
        mainHandler.postDelayed(snoozeNotifTickRunnable, SNOOZE_NOTIF_TICK_MS)
    }

    private fun cancelSnoozeAlarm() {
        try {
            val am = getSystemService(AlarmManager::class.java)
            am?.cancel(createWakePendingIntent())
        } catch (_: Throwable) {}
    }

    private fun registerShakeListener() {
        if (shakeListenerRegistered) return
        val sm = sensorManager ?: return
        val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        shakeDetector.reset()
        try {
            shakeListenerRegistered = sm.registerListener(
                accelerometerListener,
                accel,
                SensorManager.SENSOR_DELAY_UI
            )
        } catch (_: Throwable) {
            shakeListenerRegistered = false
        }
    }

    private fun unregisterShakeListener() {
        if (!shakeListenerRegistered) return
        try {
            sensorManager?.unregisterListener(accelerometerListener)
        } catch (_: Throwable) {}
        shakeListenerRegistered = false
        shakeDetector.reset()
    }

    private fun registerScreenWakeReceiver() {
        if (screenReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        try {
            ContextCompat.registerReceiver(
                this,
                screenWakeReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            screenReceiverRegistered = true
        } catch (_: Throwable) {
            screenReceiverRegistered = false
        }
    }

    private fun unregisterScreenWakeReceiver() {
        if (!screenReceiverRegistered) return
        try {
            unregisterReceiver(screenWakeReceiver)
        } catch (_: Throwable) {}
        screenReceiverRegistered = false
    }

    // =========================================================================
    // Dictation Pipeline (Mic FGS -> AudioRecorder16k -> Native -> TextPostProcessor -> Insert)
    // =========================================================================

    private fun checkMicAndModelOrPrompt(isAr: Boolean): Boolean {
        if (!hasMicPermission()) {
            SoundCuePlayer.playCancel(this)
            setupPromptTitle = if (isAr) "امنح إذن المايكروفون لتبدأ الإملاء الصوتي" else "Grant Microphone permission to dictate"
            setupPromptCta = if (isAr) "فتح التطبيق للتفعيل" else "Open Sawt Flow"
            transitionToMode(PillMode.SETUP_PROMPT)
            return false
        }
        val activeModel = DictationVault.getActiveModel(this)
        if (!ModelManager.isDownloaded(this, activeModel)) {
            SoundCuePlayer.playCancel(this)
            setupPromptTitle = if (isAr) "حمّل نموذج Nano (335 MB) مرة واحدة فقط للعمل أوفلاين" else "Download Nano (335 MB) once for offline dictation"
            setupPromptCta = if (isAr) "تحميل النموذج الآن" else "Download Model"
            transitionToMode(PillMode.SETUP_PROMPT)
            return false
        }
        return true
    }

    private fun ensureMicFgsOrLaunchTrampoline(): Boolean {
        if (!hasMicFgs && Build.VERSION.SDK_INT >= 34) {
            promoteForegroundSafe(wantMicrophone = true)
            if (!hasMicFgs) {
                try {
                    startActivity(
                        Intent(this, MicActivatorActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    )
                    return false
                } catch (t: Throwable) {
                    CrashGuard.record(this, "MicActivatorActivity.launch", t)
                }
            }
        }
        return true
    }

    private fun onTapIdleBubble() {
        try {
            val isAr = DictationVault.getUiLang(this) == "ar"
            if (!checkMicAndModelOrPrompt(isAr)) return
            if (!ensureMicFgsOrLaunchTrampoline()) return
            isIdleShrunken = false
            isIdleDimmed = false
            beginRecordingNow(fromHold = false)
        } catch (t: Throwable) {
            CrashGuard.record(this, "onTapIdleBubble", t)
            transitionToMode(PillMode.IDLE)
        }
    }

    private fun beginRecordingNow(fromHold: Boolean) {
        val isAr = DictationVault.getUiLang(this) == "ar"
        if (!fromHold) {
            isPushToTalkActive = false
        }
        val gen = ++recordingSessionGen
        // Round 3: dispatch capture FIRST, then morph UI / play cue, so tap ->
        // mic-open latency is not spent on animation and sound routing.
        serviceScope.launch {
            val started = withContext(Dispatchers.IO) {
                recorder.start(
                    onLevel = { level, _ ->
                        mainHandler.post {
                            if (serviceDestroyed || gen != recordingSessionGen) return@post
                            recordingMascot.pushVoiceAmplitude(level)
                            waveformView.pushAmplitude(level)
                        }
                    },
                    onError = { err ->
                        CrashGuard.record(this@FloatingPillService, "AudioRecorder.start", IllegalStateException(err))
                    },
                    noiseIsolationEnabled = DictationVault.isNoiseIsolationEnabled(this@FloatingPillService),
                    context = this@FloatingPillService,
                    callSimulationEnabled = DictationVault.isCallSimulationEnabled(this@FloatingPillService)
                )
            }
            if (serviceDestroyed || gen != recordingSessionGen || mode != PillMode.RECORDING) {
                if (started) {
                    withContext(Dispatchers.IO) { recorder.cancel() }
                }
                return@launch
            }
            if (!started) {
                // Clear all pointer/PTT gesture state so releasing the finger NEVER double-triggers onTapIdleBubble()!
                isPushToTalkActive = false
                isPointerDown = false
                isDraggingIdle = false
                pttCancelHover = false
                recycleVelocityTracker()
                resetCancelBtnHoverVisual()
                SoundCuePlayer.playCancel(this@FloatingPillService)
                val reason = recorder.lastError
                Toast.makeText(
                    this@FloatingPillService,
                    if (isAr) "تعذر فتح المايكروفون — تأكد أن المايك غير مشغول" else "Mic unavailable ($reason)",
                    Toast.LENGTH_LONG
                ).show()
                transitionToMode(PillMode.IDLE)
            }
        }
        // Capture already dispatched above; morph UI + cue now (main thread).
        transitionToMode(PillMode.RECORDING)
        SoundCuePlayer.playStart(this)
    }

    private fun finishRecordingAndProcess() {
        try {
            transitionToMode(PillMode.TRANSCRIBING)

            val activeModel = DictationVault.getActiveModel(this)
            val modelFile = ModelManager.modelFile(this, activeModel)
            val language = DictationVault.getLanguage(this)
            val cleanStyle = DictationVault.isCleanStyle(this)
            val styleMode = DictationVault.getCleanStyleMode(this)

            serviceScope.launch {
                try {
                    // Stop AudioRecord on IO dispatcher so tapping Done NEVER freezes the UI thread!
                    val (pcmFloat, pcmShort) = withContext(Dispatchers.IO) { recorder.stop() }
                    if (pcmFloat.size < 2000) {
                        SoundCuePlayer.playCancel(this@FloatingPillService)
                        transitionToMode(PillMode.IDLE)
                        return@launch
                    }

                    val durationSec = pcmFloat.size / 16_000.0
                    val wavFile = File(DictationVault.recordingsDir(this@FloatingPillService), "rec_${UUID.randomUUID()}.wav")
                    withContext(Dispatchers.IO) {
                        try { AudioRecorder16k.writeWav16k(wavFile, pcmShort) } catch (_: Throwable) {}
                    }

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

                    val rawText = res.getOrNull()?.trim().orEmpty()
                    if (rawText.isBlank()) {
                        SoundCuePlayer.playCancel(this@FloatingPillService)
                        val err = res.exceptionOrNull()?.message
                        if (!err.isNullOrBlank()) {
                            Toast.makeText(this@FloatingPillService, err, Toast.LENGTH_SHORT).show()
                        }
                        transitionToMode(PillMode.IDLE)
                        return@launch
                    }

                    // Apply local offline Saudi/Gulf Arabic + English Dictionary, Snippets & Clean Style
                    val text = TextPostProcessor.apply(
                        rawText = rawText,
                        cleanStyle = styleMode,
                        dictionary = DictationVault.dictionary.value,
                        snippets = DictationVault.snippets.value
                    ).ifBlank { rawText }

                    DictationVault.addEntry(
                        context = this@FloatingPillService,
                        text = text,
                        durationSec = durationSec,
                        elapsedSec = elapsedSec,
                        modelId = activeModel,
                        audioPath = if (wavFile.isFile) wavFile.absolutePath else null
                    )

                    // Ahmad feature: fixed notice attached to output (insert + copy card);
                    // history entry above stays clean.
                    val targetPkg = SawtAccessibilityService.currentTargetPackage.value
                    // Round 4: read the field at insertion time; if the notice
                    // is already there (earlier burst, not yet sent), suppress
                    // it for this burst and paragraph-break instead.
                    val existingFieldText = SawtAccessibilityService.readActiveFieldText()
                    val (insertText, noticeDeduped) = DictationVault.applyNoticeForInsert(
                        this@FloatingPillService, text,
                        targetPackage = targetPkg, isCopy = false,
                        existingFieldText = existingFieldText
                    )
                    val copyText = DictationVault.applyNotice(
                        this@FloatingPillService, text, targetPackage = null, isCopy = true
                    )
                    val inserted = SawtAccessibilityService.insertTextIntoActiveField(
                        this@FloatingPillService, insertText, copyFallbackText = copyText,
                        paragraphBreakBefore = noticeDeduped
                    )
                    lastText = if (inserted) insertText else copyText
                    SoundCuePlayer.playInserted(this@FloatingPillService)
                    transitionToMode(when { !inserted -> PillMode.COPY_CARD; DictationVault.isUndoEnabled(this@FloatingPillService) -> PillMode.INSERTED_TOAST; else -> PillMode.IDLE })
                } catch (t: Throwable) {
                    CrashGuard.record(this@FloatingPillService, "finishRecording.launch", t)
                    SoundCuePlayer.playCancel(this@FloatingPillService)
                    transitionToMode(PillMode.IDLE)
                }
            }
        } catch (t: Throwable) {
            CrashGuard.record(this, "finishRecordingAndProcess", t)
            transitionToMode(PillMode.IDLE)
        }
    }

    // =========================================================================
    // Geometry & Animation Helpers
    // =========================================================================

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        v.toFloat(),
        resources.displayMetrics
    ).roundToInt()

    private fun dpF(v: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        v,
        resources.displayMetrics
    )

    private fun currentScreenBounds(): ScreenBoundsPx {
        val density = resources.displayMetrics.density
        var sw = resources.displayMetrics.widthPixels
        var sh = resources.displayMetrics.heightPixels
        var statusPx = dp(28)
        var navPx = dp(42)

        try {
            if (Build.VERSION.SDK_INT >= 30) {
                val metrics = windowManager.currentWindowMetrics
                sw = metrics.bounds.width()
                sh = metrics.bounds.height()
                val insets = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars())
                statusPx = insets.top.coerceAtLeast(dp(20))
                navPx = insets.bottom.coerceAtLeast(dp(16))
            }
        } catch (_: Throwable) {}

        val imeTop = SawtAccessibilityService.keyboardTopPx.value
        return ScreenBoundsPx(
            screenWidthPx = sw,
            screenHeightPx = sh,
            statusBarPx = statusPx,
            navBarPx = navPx,
            imeTopPx = if (imeTop > 160) imeTop else 0,
            density = density
        )
    }

    private fun computeIdlePositionPx(shrunken: Boolean): PointPx {
        val bounds = currentScreenBounds()
        val sizePx = OverlayGeometry.idleBubbleSizePx(currentAppearance, shrunken, bounds.density)
        val isEdgeDot = shrunken && currentAppearance.autoShrinkMode == ShrinkMode.EDGE_DOT
        return OverlayGeometry.edgeCoordinatesForPosition(
            position = currentEdgePosition,
            bounds = bounds,
            viewSize = sizePx,
            isEdgeDot = isEdgeDot
        )
    }

    private fun computeClusterLayout(isPushToTalk: Boolean): RecordingClusterLayout {
        val bounds = currentScreenBounds()
        val bubbleSize = OverlayGeometry.idleBubbleSizePx(currentAppearance, isIdleShrunken, bounds.density)
        val anchorOrigin = if (::layoutParams.isInitialized) {
            PointPx(layoutParams.x, layoutParams.y)
        } else {
            computeIdlePositionPx(isIdleShrunken)
        }
        return OverlayGeometry.computeRecordingClusterLayout(
            anchorBubbleOrigin = anchorOrigin,
            anchorBubbleSize = bubbleSize,
            appearance = currentAppearance,
            bounds = bounds,
            isPushToTalk = isPushToTalk
        )
    }

    private fun springSnapWindowTo(targetX: Int, targetY: Int, velocityX: Float) {
        cancelSpringsAndAnimators()
        val startX = layoutParams.x.toFloat()
        val startY = layoutParams.y.toFloat()

        springX = SpringAnimation(FloatValueHolder(startX)).apply {
            spring = SpringForce(targetX.toFloat())
                .setDampingRatio(0.78f)
                .setStiffness(380f)
            setStartVelocity(velocityX.coerceIn(-4500f, 4500f))
            addUpdateListener { _, value, _ ->
                updateWindowPositionSafe(value.roundToInt(), layoutParams.y)
            }
            start()
        }

        if (abs(startY - targetY) > 1f) {
            springY = SpringAnimation(FloatValueHolder(startY)).apply {
                spring = SpringForce(targetY.toFloat())
                    .setDampingRatio(0.84f)
                    .setStiffness(420f)
                addUpdateListener { _, value, _ ->
                    updateWindowPositionSafe(layoutParams.x, value.roundToInt())
                }
                start()
            }
        } else {
            updateWindowPositionSafe(layoutParams.x, targetY)
        }
    }

    private fun animateWindowPosition(targetX: Int, targetY: Int, durationMs: Long) {
        cancelSpringsAndAnimators()
        if (durationMs <= 0L) {
            updateWindowPositionSafe(targetX, targetY)
            return
        }
        val startX = layoutParams.x
        val startY = layoutParams.y
        if (startX == targetX && startY == targetY) return
        moveAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                val nx = (startX + (targetX - startX) * t).roundToInt()
                val ny = (startY + (targetY - startY) * t).roundToInt()
                updateWindowPositionSafe(nx, ny)
            }
            start()
        }
    }

    private fun animatePopIn(v: View) {
        v.animate().cancel()
        v.scaleX = 0.86f
        v.scaleY = 0.86f
        v.alpha = 0f
        v.animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(190L)
            .setInterpolator(OvershootInterpolator(0.9f))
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

    private fun cancelSpringsAndAnimators() {
        springX?.cancel()
        springX = null
        springY?.cancel()
        springY = null
        moveAnimator?.cancel()
        moveAnimator = null
    }

    private fun cancelAllViewPropertyAnimators() {
        rootFrame?.animate()?.cancel()
        if (::idleContainer.isInitialized) idleContainer.animate().cancel()
        if (::recordingClusterContainer.isInitialized) recordingClusterContainer.animate().cancel()
        if (::confirmBtn.isInitialized) confirmBtn.animate().cancel()
        if (::cancelBtn.isInitialized) cancelBtn.animate().cancel()
        if (::toastContainer.isInitialized) toastContainer.animate().cancel()
        if (::copyCardContainer.isInitialized) copyCardContainer.animate().cancel()
        if (::setupPromptContainer.isInitialized) setupPromptContainer.animate().cancel()
        snoozeTargetView?.animate()?.setListener(null)?.cancel()
        for (v in animatingOutSnoozeViews.toList()) {
            v.animate().setListener(null).cancel()
        }
    }

    private fun recycleVelocityTracker() {
        try { velocityTracker?.recycle() } catch (_: Throwable) {}
        velocityTracker = null
    }

    // =========================================================================
    // Persistent Touch-Safe Root Container
    // =========================================================================

    private class OverlayRootLayout(context: Context) : FrameLayout(context) {
        var shouldInterceptTouch: ((MotionEvent) -> Boolean)? = null
        var onRootTouch: ((MotionEvent) -> Boolean)? = null

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            return shouldInterceptTouch?.invoke(ev) == true || super.onInterceptTouchEvent(ev)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            return onRootTouch?.invoke(event) == true || super.onTouchEvent(event)
        }
    }

    // =========================================================================
    // Genuine Optical Liquid Glass Surface Drawable (API 33+ Cached AGSL + API 26-32 Cached Fallback)
    // =========================================================================

    private class LiquidGlassSurfaceDrawable(
        initialCornerRadiusPx: Float
    ) : Drawable() {

        companion object {
            // Compiled ONCE per drawable instance on API 33+. Returns PREMULTIPLIED half4(rgb * a, a)!
            private const val OVERLAY_LIQUID_GLASS_AGSL = """
                uniform float2 uRes;
                uniform float uRadius;
                uniform float uRefract;
                uniform float uDispersion;
                uniform float4 uTint;
                uniform float uPress;
                uniform float2 uPressPos;
                uniform float uWarmBounce;
                uniform float uLightSurface;

                float sdRoundRect(float2 p, float2 b, float r) {
                    float2 q = abs(p) - b + float2(r);
                    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
                }

                half4 main(float2 fragCoord) {
                    float2 halfSize = max(uRes * 0.5, float2(1.0));
                    float r = min(uRadius, min(halfSize.x, halfSize.y));
                    float2 p = fragCoord - halfSize;

                    float d = sdRoundRect(p, halfSize - float2(0.5), max(r - 0.5, 0.5));
                    float aa = clamp(0.5 - d, 0.0, 1.0);
                    if (aa <= 0.001) return half4(0.0);

                    // Analytic inward unit normal via central finite difference
                    float2 eps = float2(1.0, 0.0);
                    float2 grad = float2(
                        sdRoundRect(p + eps.xy, halfSize - float2(0.5), max(r - 0.5, 0.5)) -
                        sdRoundRect(p - eps.xy, halfSize - float2(0.5), max(r - 0.5, 0.5)),
                        sdRoundRect(p + eps.yx, halfSize - float2(0.5), max(r - 0.5, 0.5)) -
                        sdRoundRect(p - eps.yx, halfSize - float2(0.5), max(r - 0.5, 0.5))
                    );
                    float gLen = length(grad);
                    float2 n = gLen > 1e-5 ? (grad / gLen) : float2(0.0, -1.0);

                    float edgeDist = max(-d, 0.0);
                    float rimWidth = clamp(min(halfSize.x, halfSize.y) * 0.42, 4.0, 16.0);
                    float rimFactor = pow(clamp(1.0 - edgeDist / rimWidth, 0.0001, 1.0), 2.1);

                    // Studio top-left Fresnel specular + dome sheen (strict edge0 < edge1 per AGSL/SkSL spec)
                    float2 lightDir = normalize(float2(-0.45, -0.89));
                    float topLeftFresnel = pow(clamp(dot(n, lightDir) * 0.5 + 0.5, 0.0001, 1.0), 2.2) * rimFactor;
                    float bottomRightBounce = pow(clamp(dot(n, -lightDir) * 0.5 + 0.5, 0.0001, 1.0), 2.4) * rimFactor;
                    float domeSheen = (1.0 - smoothstep(-0.90, 0.42, p.y / halfSize.y)) * (1.0 - rimFactor * 0.35);

                    // Base optical body depth
                    float vDepth = clamp((p.y / halfSize.y) * 0.5 + 0.5, 0.0, 1.0);
                    float3 baseRgb = uTint.rgb * mix(1.06, 0.88, vDepth);

                    // Pure Apple Liquid Glass Fresnel specular (neutral cool-white rim on dark/clear glass; subtle vermilion only on brand accent)
                    float dispScale = uDispersion * rimFactor * (0.20 + 0.65 * uRefract);
                    float3 coolEdge = float3(0.96, 0.98, 1.0) * topLeftFresnel * (0.44 + 0.30 * uRefract);
                    float3 bounceTint = mix(float3(0.86, 0.88, 0.92), float3(1.0, 0.42, 0.24), smoothstep(0.80, 1.0, uWarmBounce));
                    float3 warmEdge = bounceTint * bottomRightBounce * (0.10 + 0.14 * uRefract + dispScale * 0.5);

                    // Interactive touch caustic
                    float2 touchDelta = (fragCoord - uPressPos * uRes) / max(min(uRes.x, uRes.y), 1.0);
                    float caustic = exp(-dot(touchDelta, touchDelta) * 5.2) * uPress * 0.22;

                    float sheenGain = mix(0.11, 0.22, uLightSurface);
                    float3 outRgb = baseRgb + coolEdge + warmEdge + float3(1.0) * (domeSheen * sheenGain + caustic);

                    // Ultra-clean 0.8px optical rim separation
                    float outerHairline = 1.0 - smoothstep(0.0, 1.10, edgeDist);
                    float3 hairlineColor = mix(float3(1.0, 1.0, 1.0), float3(0.14, 0.12, 0.12), uLightSurface);
                    float hairlineStrength = mix(0.22, 0.20, uLightSurface);
                    outRgb = mix(outRgb, hairlineColor, outerHairline * hairlineStrength);

                    float outAlpha = clamp(uTint.a + topLeftFresnel * 0.20 + outerHairline * 0.14 + caustic * 0.18, 0.0, 0.98) * aa;
                    outRgb = clamp(outRgb, 0.0, 1.0);
                    return half4(half3(outRgb * outAlpha), half(outAlpha));
                }
            """
        }

        private var tintRgb: Int = Color.rgb(22, 17, 16)
        private var surfaceAlpha: Float = 0.62f
        private var refraction: Float = 0.65f
        private var cornerRadiusPx: Float = initialCornerRadiusPx
        private var warmBounce: Float = 0.62f
        private var isLightSurface: Boolean = false
        private var pressAmount: Float = 0f
        private var pressNormX: Float = 0.5f
        private var pressNormY: Float = 0.5f

        // API 33+ cached RuntimeShader (compiled ONCE in init, NEVER inside draw()!)
        private val cachedRuntimeShader: RuntimeShader?
        private var agslFailed: Boolean = false
        private val agslPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            cachedRuntimeShader = if (Build.VERSION.SDK_INT >= 33) {
                try {
                    RuntimeShader(OVERLAY_LIQUID_GLASS_AGSL)
                } catch (_: Throwable) {
                    agslFailed = true
                    null
                }
            } else {
                null
            }
        }

        // API 26-32 fallback cached shaders (rebuilt ONLY in onBoundsChange / configure!)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
        }
        private val hairlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.4f
        }
        private val rect = RectF()
        private val sheenRect = RectF()
        private var fallbackDirty: Boolean = true

        fun configure(
            tintRgb: Int,
            alpha: Float,
            refraction: Float,
            cornerRadiusPx: Float,
            warmBounce: Float,
            isLightSurface: Boolean
        ) {
            this.tintRgb = tintRgb
            this.surfaceAlpha = alpha.coerceIn(0.15f, 0.96f)
            this.refraction = refraction.coerceIn(0f, 1f)
            this.cornerRadiusPx = cornerRadiusPx.coerceAtLeast(0f)
            this.warmBounce = warmBounce.coerceIn(0f, 1f)
            this.isLightSurface = isLightSurface
            this.fallbackDirty = true
            invalidateSelf()
        }

        fun setPressState(press: Float, normX: Float, normY: Float) {
            val p = press.coerceIn(0f, 1f)
            if (p != pressAmount || normX != pressNormX || normY != pressNormY) {
                pressAmount = p
                pressNormX = normX
                pressNormY = normY
                invalidateSelf()
            }
        }

        fun updateCornerRadius(radiusPx: Float) {
            val clamped = radiusPx.coerceAtLeast(0f)
            if (clamped != cornerRadiusPx) {
                cornerRadiusPx = clamped
                fallbackDirty = true
                invalidateSelf()
            }
        }

        override fun onBoundsChange(bounds: Rect) {
            super.onBoundsChange(bounds)
            fallbackDirty = true
        }

        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return

            val shader = cachedRuntimeShader
            if (Build.VERSION.SDK_INT >= 33 && shader != null && !agslFailed) {
                try {
                    shader.setFloatUniform("uRes", w, h)
                    shader.setFloatUniform("uRadius", cornerRadiusPx.coerceAtMost(minOf(w, h) * 0.5f))
                    shader.setFloatUniform("uRefract", refraction)
                    shader.setFloatUniform("uDispersion", 0.22f * refraction)
                    shader.setFloatUniform(
                        "uTint",
                        Color.red(tintRgb) / 255f,
                        Color.green(tintRgb) / 255f,
                        Color.blue(tintRgb) / 255f,
                        surfaceAlpha
                    )
                    shader.setFloatUniform("uPress", pressAmount)
                    shader.setFloatUniform("uPressPos", pressNormX, pressNormY)
                    shader.setFloatUniform("uWarmBounce", warmBounce)
                    shader.setFloatUniform("uLightSurface", if (isLightSurface) 1f else 0f)
                    agslPaint.shader = shader
                    canvas.save()
                    canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
                    canvas.drawRect(0f, 0f, w, h, agslPaint)
                    canvas.restore()
                    return
                } catch (_: Throwable) {
                    agslFailed = true
                    fallbackDirty = true
                }
            }

            drawCachedCanvasFallback(canvas, w, h)
        }

        private fun rebuildFallbackShaders(w: Float, h: Float) {
            val inset = 1.2f
            rect.set(bounds.left + inset, bounds.top + inset, bounds.right - inset, bounds.bottom - inset)
            sheenRect.set(rect.left + 1.5f, rect.top + 1.2f, rect.right - 1.5f, rect.top + rect.height() * 0.48f)

            val alphaInt = (surfaceAlpha * 255f).roundToInt().coerceIn(38, 244)
            val topColor = Color.argb(alphaInt, Color.red(tintRgb), Color.green(tintRgb), Color.blue(tintRgb))
            val bottomColor = Color.argb(
                (alphaInt + 18).coerceAtMost(246),
                (Color.red(tintRgb) * 0.86f).roundToInt(),
                (Color.green(tintRgb) * 0.86f).roundToInt(),
                (Color.blue(tintRgb) * 0.86f).roundToInt()
            )
            fillPaint.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.bottom,
                topColor, bottomColor, Shader.TileMode.CLAMP
            )

            val sheenAlpha = ((if (isLightSurface) 128 else 86) + (refraction * 38f)).roundToInt().coerceIn(40, 170)
            sheenPaint.shader = LinearGradient(
                sheenRect.left, sheenRect.top, sheenRect.left, sheenRect.bottom,
                Color.argb(sheenAlpha, 255, 255, 255),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )

            val warmAlpha = ((52 + warmBounce * 84) * (0.4f + 0.6f * refraction)).roundToInt().coerceIn(36, 175)
            rimPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(
                    Color.argb(205, 255, 255, 255),
                    Color.argb(72, 232, 240, 255),
                    Color.argb(warmAlpha, 255, 92, 54)
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            hairlinePaint.color = Color.argb(if (isLightSurface) 80 else 64, 14, 11, 10)
            fallbackDirty = false
        }

        private fun drawCachedCanvasFallback(canvas: Canvas, w: Float, h: Float) {
            if (fallbackDirty) {
                rebuildFallbackShaders(w, h)
            }
            val r = cornerRadiusPx.coerceAtMost(minOf(rect.width(), rect.height()) * 0.5f)
            canvas.drawRoundRect(rect, r, r, fillPaint)
            canvas.drawRoundRect(sheenRect, r * 0.82f, r * 0.82f, sheenPaint)
            canvas.drawRoundRect(rect, r, r, rimPaint)
            canvas.drawRoundRect(rect, r, r, hairlinePaint)
        }

        override fun setAlpha(alpha: Int) {
            agslPaint.alpha = alpha
            fillPaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            agslPaint.colorFilter = colorFilter
            fillPaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    // =========================================================================
    // Compact 3-Piece Cluster Controls & Minimal Snooze Target Pill
    // =========================================================================

    private enum class VectorIconKind { CLOSE, CHECK }

    private class LiquidGlassCircleButton(
        context: Context,
        private val kind: VectorIconKind,
        private val isVermilionAccent: Boolean
    ) : View(context) {
        private val glassBg = LiquidGlassSurfaceDrawable(64f)
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()

        init {
            background = glassBg
        }

        fun configureGlass(
            tintRgb: Int,
            alpha: Float,
            refraction: Float,
            iconColor: Int,
            isLightSurface: Boolean
        ) {
            iconPaint.color = iconColor
            val rad = if (width > 0) width / 2f else 64f
            glassBg.configure(
                tintRgb = tintRgb,
                alpha = alpha,
                refraction = refraction,
                cornerRadiusPx = rad,
                warmBounce = if (isVermilionAccent) 1.0f else 0.45f,
                isLightSurface = isLightSurface
            )
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w > 0 && h > 0) {
                glassBg.setBounds(0, 0, w, h)
                glassBg.updateCornerRadius(minOf(w, h) / 2f)
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(width, height) / 2f
            if (r <= 0f) return

            iconPaint.strokeWidth = (r * 0.145f).coerceAtLeast(3.4f)
            when (kind) {
                VectorIconKind.CLOSE -> {
                    val d = r * 0.30f
                    canvas.drawLine(cx - d, cy - d, cx + d, cy + d, iconPaint)
                    canvas.drawLine(cx + d, cy - d, cx - d, cy + d, iconPaint)
                }
                VectorIconKind.CHECK -> {
                    path.reset()
                    path.moveTo(cx - r * 0.34f, cy + r * 0.03f)
                    path.lineTo(cx - r * 0.08f, cy + r * 0.28f)
                    path.lineTo(cx + r * 0.36f, cy - r * 0.24f)
                    canvas.drawPath(path, iconPaint)
                }
            }
        }
    }

    /**
     * Compact 9-dot Wispr-Flow acoustic waveform that rests as subtle dots and expands smoothly
     * into vertical micro-pills on live voice RMS, or runs a travelling shimmer in THINKING mode.
     */
    private class AcousticDotWaveformView(context: Context) : View(context) {
        private val dotCount = 9
        private val displayed = FloatArray(dotCount) { 0.16f }
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rect = RectF()

        @Volatile private var targetAmp = 0.14f
        @Volatile private var processing = false
        private var lightSurface = false
        private var phase = 0f
        private var isAggregatedVisible = false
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

        fun pushAmplitude(amp: Float) {
            targetAmp = amp.coerceIn(0.14f, 1f)
        }

        fun setProcessingMode(isProcessing: Boolean) {
            processing = isProcessing
        }

        fun setAdaptiveLightSurface(isLight: Boolean) {
            lightSurface = isLight
            invalidate()
        }

        private fun syncLoop() {
            val shouldRun = isAttachedToWindow && isAggregatedVisible
            if (shouldRun && !running) {
                running = true
                postOnAnimation(tick)
            } else if (!shouldRun && running) {
                running = false
                removeCallbacks(tick)
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            isAggregatedVisible = visibility == VISIBLE
            syncLoop()
        }

        override fun onVisibilityAggregated(isVisible: Boolean) {
            super.onVisibilityAggregated(isVisible)
            isAggregatedVisible = isVisible
            syncLoop()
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
                val alpha = if (processing) {
                    (115 + 125 * level).roundToInt().coerceIn(110, 240)
                } else {
                    (170 + 85 * level).roundToInt().coerceIn(165, 255)
                }
                barPaint.color = if (lightSurface) {
                    Color.argb(alpha, 24, 20, 19)
                } else {
                    Color.argb(alpha, 255, 255, 255)
                }
                rect.set(cx - dotW / 2f, top, cx + dotW / 2f, top + bh)
                canvas.drawRoundRect(rect, dotW / 2f, dotW / 2f, barPaint)
            }
        }
    }

    private class CountdownLineView(context: Context, barColor: Int) : View(context) {
        var progress: Float = 1f
            set(value) {
                field = value.coerceIn(0f, 1f)
                invalidate()
            }
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(46, 255, 255, 255) }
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
     * Single minimal bottom-center translucent 15-minute Sleep/Snooze pill revealed ONLY while
     * dragging the resting bubble downward (zero fullscreen scrim, zero 6-box guides!).
     */
    private class SnoozeTargetPillView(
        context: Context,
        private val isAr: Boolean,
        initialMinutes: Int
    ) : LinearLayout(context) {
        private val glassBg = LiquidGlassSurfaceDrawable(dpF(22f))
        private val moonIcon: MoonIconView
        private val labelView: TextView
        private var captured: Boolean = false

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = if (isAr) LAYOUT_DIRECTION_RTL else LAYOUT_DIRECTION_LTR
            setPadding(dp(16), dp(10), dp(18), dp(10))
            background = glassBg
            elevation = 0f
            outlineProvider = null

            moonIcon = MoonIconView(context).apply {
                layoutParams = LayoutParams(dp(18), dp(18))
            }
            labelView = TextView(context).apply {
                text = formatLabel(initialMinutes)
                setTextColor(Color.WHITE)
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(8)
                }
            }
            addView(moonIcon)
            addView(labelView)
            applyStyle(isCaptured = false)
        }

        fun updateCaptureState(captured: Boolean, proximity: Float, minutes: Int) {
            labelView.text = formatLabel(minutes)
            if (this.captured != captured) {
                this.captured = captured
                applyStyle(captured)
                val targetScale = if (captured) 1.12f else (1f + proximity * 0.04f)
                animate().scaleX(targetScale).scaleY(targetScale).setDuration(130L).start()
            }
        }

        private fun applyStyle(isCaptured: Boolean) {
            glassBg.configure(
                tintRgb = if (isCaptured) SawtBrand.VERMILION_INT else Color.rgb(24, 18, 17),
                alpha = if (isCaptured) 0.90f else 0.78f,
                refraction = 0.65f,
                cornerRadiusPx = dpF(22f),
                warmBounce = if (isCaptured) 1.0f else 0.55f,
                isLightSurface = false
            )
        }

        private fun formatLabel(minutes: Int): String =
            if (isAr) "إخفاء لمدة $minutes دقيقة" else "Sleep $minutes min"

        private fun dp(v: Int): Int = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
        ).roundToInt()

        private fun dpF(v: Float): Float = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics
        )
    }

    private class MoonIconView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val path = Path()
        private val outerCircle = Path()
        private val cutCircle = Path()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cx = w * 0.50f
            val cy = h * 0.50f
            val r = minOf(w, h) * 0.44f
            outerCircle.reset()
            outerCircle.addCircle(cx, cy, r, Path.Direction.CW)
            cutCircle.reset()
            cutCircle.addCircle(cx + r * 0.42f, cy - r * 0.22f, r * 0.82f, Path.Direction.CW)
            path.op(outerCircle, cutCircle, Path.Op.DIFFERENCE)
            canvas.drawPath(path, paint)
        }
    }
}
