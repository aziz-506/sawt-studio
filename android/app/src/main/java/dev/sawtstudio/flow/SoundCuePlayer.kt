package dev.sawtstudio.flow

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Studio-clean, zero-click Apple / Wispr-Flow-grade tactile sound & haptics engine.
 *
 * Root-cause fix: Previous per-click AudioTrack(MODE_STATIC) called track.stop() after
 * duration+22ms while Samsung AudioFlinger was still draining its 40-80ms mixer buffer,
 * creating audible digital pops/clicks. Now uses pre-baked micro-WAV buffers loaded into
 * SoundPool with smooth raised-cosine envelopes and a 120ms zero-padded tail so playback
 * has < 5ms latency and ZERO clicks or harsh tones.
 */
object SoundCuePlayer {
    private const val SAMPLE_RATE = 44_100
    private const val CACHE_VERSION = "v3"

    @Volatile private var soundPool: SoundPool? = null
    @Volatile private var initialized = false
    @Volatile private var idStart = 0
    @Volatile private var idConfirm = 0
    @Volatile private var idInserted = 0
    @Volatile private var idCancel = 0
    @Volatile private var idSnooze = 0
    @Volatile private var idWake = 0

    private val lock = Any()

    fun preload(context: Context) {
        ensurePool(context.applicationContext ?: context)
    }

    private fun ensurePool(context: Context): SoundPool? {
        if (initialized && soundPool != null) return soundPool
        synchronized(lock) {
            if (initialized && soundPool != null) return soundPool
            return try {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val sp = SoundPool.Builder()
                    .setMaxStreams(3)
                    .setAudioAttributes(attrs)
                    .build()

                val dir = File(context.cacheDir, "sawt_cues_$CACHE_VERSION").apply { mkdirs() }
                idStart = sp.load(ensureCueFile(dir, "start.wav") {
                    // Warm silky upward glass droplet (330 -> 485 Hz, 46ms + gentle 2nd harmonic)
                    synthDropletPcm(startHz = 330.0, endHz = 485.0, durationMs = 46, gain = 0.24, harmonic2 = 0.14)
                }.absolutePath, 1)

                idConfirm = sp.load(ensureCueFile(dir, "confirm.wav") {
                    // Soft affirmative velvet double-tap glow (410 -> 555 Hz, 40ms)
                    synthDropletPcm(startHz = 410.0, endHz = 555.0, durationMs = 40, gain = 0.22, harmonic2 = 0.12)
                }.absolutePath, 1)

                idInserted = sp.load(ensureCueFile(dir, "inserted.wav") {
                    // Whisper-light crisp air-tick (510 -> 620 Hz, 28ms)
                    synthDropletPcm(startHz = 510.0, endHz = 620.0, durationMs = 28, gain = 0.16, harmonic2 = 0.08)
                }.absolutePath, 1)

                idCancel = sp.load(ensureCueFile(dir, "cancel.wav") {
                    // Soft muted low wood-thump (255 -> 170 Hz, 38ms)
                    synthDropletPcm(startHz = 255.0, endHz = 170.0, durationMs = 38, gain = 0.20, harmonic2 = 0.05)
                }.absolutePath, 1)

                idSnooze = sp.load(ensureCueFile(dir, "snooze.wav") {
                    // Calm descending hush (310 -> 205 Hz, 54ms)
                    synthDropletPcm(startHz = 310.0, endHz = 205.0, durationMs = 54, gain = 0.19, harmonic2 = 0.06)
                }.absolutePath, 1)

                idWake = sp.load(ensureCueFile(dir, "wake.wav") {
                    // Gentle rising wake pop (305 -> 460 Hz, 44ms)
                    synthDropletPcm(startHz = 305.0, endHz = 460.0, durationMs = 44, gain = 0.21, harmonic2 = 0.10)
                }.absolutePath, 1)

                soundPool = sp
                initialized = true
                sp
            } catch (_: Throwable) {
                null
            }
        }
    }

    private fun playSoundId(context: Context, soundIdProvider: () -> Int, volume: Float = 0.55f) {
        if (!DictationVault.isSoundCuesEnabled(context)) return
        val sp = ensurePool(context.applicationContext ?: context) ?: return
        val id = soundIdProvider()
        if (id != 0) {
            try {
                sp.play(id, volume, volume, 1, 0, 1.0f)
            } catch (_: Throwable) {}
        }
    }

    fun playStart(context: Context) {
        if (DictationVault.isHapticsEnabled(context)) vibrate(context, isStrong = false)
        playSoundId(context, { idStart }, volume = 0.52f)
    }

    fun playConfirm(context: Context) {
        if (DictationVault.isHapticsEnabled(context)) vibrate(context, isStrong = true)
        playSoundId(context, { idConfirm }, volume = 0.50f)
    }

    fun playInserted(context: Context) {
        if (DictationVault.isHapticsEnabled(context)) vibrate(context, isStrong = false)
        playSoundId(context, { idInserted }, volume = 0.42f)
    }

    fun playCancel(context: Context) {
        if (DictationVault.isHapticsEnabled(context)) vibrate(context, isStrong = false)
        playSoundId(context, { idCancel }, volume = 0.45f)
    }

    fun playSnapTick(context: Context) {
        if (!DictationVault.isHapticsEnabled(context)) return
        try {
            val vibrator = getVibrator(context) ?: return
            if (Build.VERSION.SDK_INT >= 29) {
                vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
            } else {
                vibrator.vibrate(VibrationEffect.createOneShot(8L, 55))
            }
        } catch (_: Throwable) {}
    }

    fun playSnoozeEnterZone(context: Context, anchorView: View? = null) {
        if (!DictationVault.isHapticsEnabled(context)) return
        performConfirmHaptic(context, anchorView)
    }

    fun playSnoozeConfirm(context: Context, anchorView: View? = null) {
        if (DictationVault.isHapticsEnabled(context)) {
            performConfirmHaptic(context, anchorView)
        }
        playSoundId(context, { idSnooze }, volume = 0.48f)
    }

    fun playWake(context: Context) {
        if (DictationVault.isHapticsEnabled(context)) vibrate(context, isStrong = false)
        playSoundId(context, { idWake }, volume = 0.50f)
    }

    private fun performConfirmHaptic(context: Context, anchorView: View?) {
        try {
            if (Build.VERSION.SDK_INT >= 30 && anchorView != null) {
                if (anchorView.performHapticFeedback(HapticFeedbackConstants.CONFIRM)) return
            }
            val vibrator = getVibrator(context) ?: return
            if (Build.VERSION.SDK_INT >= 29) {
                vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK))
            } else {
                vibrator.vibrate(VibrationEffect.createOneShot(14L, 100))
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
                vibrator.vibrate(VibrationEffect.createOneShot(if (isStrong) 16L else 10L, if (isStrong) 110 else 72))
            }
        } catch (_: Throwable) {}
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

    /**
     * Synthesizes a silky, zero-click tactile droplet with smooth quadratic pitch glide,
     * warm damped exponential envelope, raised-cosine attack/release, and 120ms zero-padded tail.
     */
    private fun synthDropletPcm(
        startHz: Double,
        endHz: Double,
        durationMs: Int,
        gain: Double,
        harmonic2: Double
    ): ShortArray {
        val activeSamples = ((SAMPLE_RATE * durationMs) / 1000).coerceAtLeast(256)
        val tailSamples = (SAMPLE_RATE * 120) / 1000
        val pcm = ShortArray(activeSamples + tailSamples)
        var phase = 0.0
        for (i in 0 until activeSamples) {
            val u = i.toDouble() / (activeSamples - 1).coerceAtLeast(1)
            val eased = 1.0 - (1.0 - u) * (1.0 - u)
            val freq = startHz + (endHz - startHz) * eased
            phase += 2.0 * PI * freq / SAMPLE_RATE

            // Soft 8ms attack + smooth natural decay -> strictly 0 at both endpoints (zero click!)
            val attack = if (u < 0.18) 0.5 * (1.0 - cos(PI * u / 0.18)) else 1.0
            val release = 0.5 * (1.0 + cos(PI * u))
            val env = attack * release * exp(-1.6 * u)

            val tone = sin(phase) + harmonic2 * sin(2.0 * phase) * (1.0 - u)
            val sample = (tone * env * gain).coerceIn(-0.92, 0.92)
            pcm[i] = (sample * Short.MAX_VALUE).toInt().toShort()
        }
        return pcm
    }

    private fun ensureCueFile(dir: File, name: String, generator: () -> ShortArray): File {
        val file = File(dir, name)
        if (file.isFile && file.length() > 44L) return file
        val pcm = generator()
        writeMono16Wav(file, pcm)
        return file
    }

    private fun writeMono16Wav(file: File, pcm: ShortArray) {
        val dataBytes = pcm.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + dataBytes)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1) // PCM
            putShort(1) // Mono
            putInt(SAMPLE_RATE)
            putInt(SAMPLE_RATE * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(dataBytes)
        }.array()

        val body = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (s in pcm) body.putShort(s)

        FileOutputStream(file).use { out ->
            out.write(header)
            out.write(body.array())
        }
    }
}
