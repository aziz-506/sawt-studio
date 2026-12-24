package dev.sawtstudio.flow

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.content.ContextCompat

/**
 * Invisible 1-frame foreground trampoline for Android 14/15.
 * When FloatingPillService was started in SPECIAL_USE mode from background and Android 14/15 blocks
 * upgrading directly to FOREGROUND_SERVICE_TYPE_MICROPHONE, this invisible activity momentarily gives
 * the process foreground eligibility (<30ms, zero animation), upgrades the service to microphone FGS,
 * and triggers recording immediately without disturbing WhatsApp / TikTok!
 */
class MicActivatorActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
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
        }
        finish()
        try {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        } catch (_: Throwable) {}
    }
}
