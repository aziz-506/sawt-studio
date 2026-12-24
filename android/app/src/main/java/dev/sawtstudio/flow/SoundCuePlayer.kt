package dev.sawtstudio.flow

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Low-latency synthesized UI sound cues & tactile haptics inspired by Wispr Flow.
 * Produces warm, soft, glassy chimes via 44.1 kHz PCM AudioTrack without blocking the UI thread.
 */
object SoundCuePlayer {
    private val executor = Executors.newSingleThreadExecutor()
    private const val SAMPLE_RATE = 44_100

    fun playStart(context: Context) {
        if (DictationVault.isHapticsEnabled(context)) vibrate(context, isStrong = false)
        if (!DictationVault.isSoundCuesEnabled(context)) return
        // Warm rising glassy pop (D5 -> A5)
        playChimeAsync(
            notes = listOf(
                ToneNote(freqHz = 587.33, startMs = 0, durationMs = 68, gain = 0.22),
                ToneNote(freqHz = 880.00, startMs = 42, durationMs = 88, gain = 0.20)
            )
        )
    }

    fun playConfirm(context: Context) {
        if (DictationVault.isHapticsEnabled(context)) vibrate(context, isStrong = true)
        if (!DictationVault.isSoundCuesEnabled(context)) return
        // Crisp affirmative Wispr checkmark chime (E5 -> B5)
        playChimeAsync(
            notes = listOf(
                ToneNote(freqHz = 659.25, startMs = 0, durationMs = 65, gain = 0.20),
                ToneNote(freqHz = 987.77, startMs = 45, durationMs = 110, gain = 0.22)
            )
        )
    }

    fun playInserted(context: Context) {
        if (DictationVault.isHapticsEnabled(context)) vibrate(context, isStrong = false)
        if (!DictationVault.isSoundCuesEnabled(context)) return
        // Subtle crystalline sparkle ping (C6)
        playChimeAsync(
            notes = listOf(
                ToneNote(freqHz = 1046.50, startMs = 0, durationMs = 95, gain = 0.16)
            )
        )
    }

    fun playCancel(context: Context) {
        if (DictationVault.isHapticsEnabled(context)) vibrate(context, isStrong = false)
        if (!DictationVault.isSoundCuesEnabled(context)) return
        // Soft descending tick (G4 -> D4)
        playChimeAsync(
            notes = listOf(
                ToneNote(freqHz = 392.00, startMs = 0, durationMs = 52, gain = 0.17),
                ToneNote(freqHz = 293.66, startMs = 34, durationMs = 64, gain = 0.14)
            )
        )
    }

    fun playSnapTick(context: Context) {
        if (!DictationVault.isHapticsEnabled(context)) return
        try {
            val vibrator = getVibrator(context) ?: return
            if (Build.VERSION.SDK_INT >= 29) {
                vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
            } else {
                vibrator.vibrate(VibrationEffect.createOneShot(10L, 70))
            }
        } catch (_: Exception) {}
    }

    /** Crisp tactile confirmation when the dragged bubble enters the bottom-center 15-min Sleep capture zone. */
    fun playSnoozeEnterZone(context: Context, anchorView: View? = null) {
        if (!DictationVault.isHapticsEnabled(context)) return
        performConfirmHaptic(context, anchorView)
    }

    /** Tactile confirmation + gentle descending sleep lullaby chime on entering 15-min Sleep/Snooze. */
    fun playSnoozeConfirm(context: Context, anchorView: View? = null) {
        if (DictationVault.isHapticsEnabled(context)) {
            performConfirmHaptic(context, anchorView)
        }
        if (!DictationVault.isSoundCuesEnabled(context)) return
        // Soft descending lullaby chime (A4 -> E4)
        playChimeAsync(
            notes = listOf(
                ToneNote(freqHz = 440.00, startMs = 0, durationMs = 74, gain = 0.14),
                ToneNote(freqHz = 329.63, startMs = 52, durationMs = 115, gain = 0.14)
            )
        )
    }

    /** Crisp click haptic + gentle ascending wake chime when returning from Snooze (double-shake / wake). */
    fun playWake(context: Context) {
        if (DictationVault.isHapticsEnabled(context)) vibrate(context, isStrong = false)
        if (!DictationVault.isSoundCuesEnabled(context)) return
        // Gentle ascending wake chime (G5 -> D6)
        playChimeAsync(
            notes = listOf(
                ToneNote(freqHz = 783.99, startMs = 0, durationMs = 68, gain = 0.15),
                ToneNote(freqHz = 1174.66, startMs = 46, durationMs = 108, gain = 0.15)
            )
        )
    }

    private fun performConfirmHaptic(context: Context, anchorView: View?) {
        try {
            if (Build.VERSION.SDK_INT >= 30 && anchorView != null) {
                if (anchorView.performHapticFeedback(HapticFeedbackConstants.CONFIRM)) {
                    return
                }
            }
            val vibrator = getVibrator(context) ?: return
            if (Build.VERSION.SDK_INT >= 29) {
                vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK))
            } else {
                vibrator.vibrate(VibrationEffect.createOneShot(18L, 125))
            }
        } catch (_: Throwable) {}
    }

    private fun vibrate(context: Context, isStrong: Boolean) {
        try {
            val vibrator = getVibrator(context) ?: return
            if (Build.VERSION.SDK_INT >= 29) {
                val effect = if (isStrong) VibrationEffect.EFFECT_HEAVY_CLICK else VibrationEffect.EFFECT_CLICK
                vibrator.vibrate(VibrationEffect.createPredefined(effect))
            } else {
                vibrator.vibrate(VibrationEffect.createOneShot(if (isStrong) 22L else 14L, if (isStrong) 140 else 95))
            }
        } catch (_: Exception) {}
    }

    private fun getVibrator(context: Context): Vibrator? {
        return if (Build.VERSION.SDK_INT >= 31) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private data class ToneNote(
        val freqHz: Double,
        val startMs: Int,
        val durationMs: Int,
        val gain: Double
    )

    private fun playChimeAsync(notes: List<ToneNote>) {
        executor.execute {
            try {
                val totalMs = notes.maxOf { it.startMs + it.durationMs } + 18
                val totalSamples = (SAMPLE_RATE * totalMs) / 1000
                val mix = DoubleArray(totalSamples)

                for (n in notes) {
                    val startIdx = (SAMPLE_RATE * n.startMs) / 1000
                    val len = (SAMPLE_RATE * n.durationMs) / 1000
                    val attack = (SAMPLE_RATE * 0.006).toInt().coerceAtLeast(1)
                    for (i in 0 until len) {
                        val idx = startIdx + i
                        if (idx >= totalSamples) break
                        val t = i.toDouble() / SAMPLE_RATE
                        val env = if (i < attack) {
                            i.toDouble() / attack
                        } else {
                            exp(-5.2 * (i - attack).toDouble() / len.coerceAtLeast(1))
                        }
                        // Fundamental sine + subtle 2nd harmonic warmth for glass marimba feel
                        val sample = (sin(2.0 * PI * n.freqHz * t) * 0.85 +
                            sin(2.0 * PI * (n.freqHz * 2.0) * t) * 0.15) * env * n.gain
                        mix[idx] += sample
                    }
                }

                val pcm = ShortArray(totalSamples) { i ->
                    (mix[i].coerceIn(-0.95, 0.95) * Short.MAX_VALUE).toInt().toShort()
                }

                val byteLen = pcm.size * 2
                val minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(byteLen)

                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep((totalMs + 25).toLong())
                track.stop()
                track.release()
            } catch (_: Exception) {}
        }
    }
}
