package dev.sawtstudio.flow

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.core.content.ContextCompat

/**
 * Non-focusable, non-touchable 1-pixel foreground trampoline for Android 14/15.
 *
 * Root-cause fix:
 * 1. Sets FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE | 1×1 transparent window so it NEVER steals
 *    IME focus or closes WhatsApp/Chrome's keyboard!
 * 2. Waits up to 160ms (checking every 20ms for FloatingPillService.micFgsActive) BEFORE calling
 *    finish() so the async onStartCommand -> startForeground(MICROPHONE) upgrade executes reliably
 *    while this activity is still alive (eliminates the previous instant-finish race condition!).
 */
class MicActivatorActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var finished = false
    private var polls = 0

    private val waitRunnable = object : Runnable {
        override fun run() {
            if (finished) return
            polls++
            if (FloatingPillService.isMicFgsActive() || polls >= 8) {
                finishSilently()
            } else {
                handler.postDelayed(this, 20L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            )
            window.setLayout(1, 1)
            window.setDimAmount(0f)
            if (Build.VERSION.SDK_INT >= 34) {
                overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
            } else {
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
        } catch (_: Throwable) {}

        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (hasMic) {
            FloatingPillService.requestUpgradeAndRecord(this)
            handler.postDelayed(waitRunnable, 25L)
        } else {
            finishSilently()
        }
    }

    private fun finishSilently() {
        if (finished) return
        finished = true
        handler.removeCallbacksAndMessages(null)
        finish()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
            } else {
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
        } catch (_: Throwable) {}
    }

    override fun onDestroy() {
        finished = true
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
