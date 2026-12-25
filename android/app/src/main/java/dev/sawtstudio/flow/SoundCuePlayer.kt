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
import kotlin.math.sqrt

/**
 * Refined Apple / Wispr-Flow-style tactile acoustic cues + crisp haptics.
 *
 * Design philosophy (zero cartoon pitch sweeps, zero cheap toy blips!):
 * - Real luxury UI cues (iOS Dictation, macOS, Wispr Flow) NEVER slide frequency like a cartoon
 *   water drop. Instead they use ultra-short, warm, felt-damped modal resonant taps passed
 *   through a 2-pole Butterworth low-pass filter (~1.7 kHz) at whisper-soft loudness (-20 dBFS).
 * - Start: subtle warm felt-mallet two-note perfect-fifth glow (D5 587 Hz -> A5 880 Hz, 34ms gap)
 * - Confirm / Stop: single soft damped warm tap (A5 880 Hz -> D5 587 Hz subtle close, ultra-brief)
 * - Inserted: SILENT by default (feather-light haptic tick only — never spams a 3rd beep!)
 * - Cancel: barely-audible muted soft wood thud (196 Hz, 26ms)
 * - All cues pre-baked into SoundPool with 120ms zero-padded tail for <5ms latency & zero clicks.
 */
object SoundCuePlayer {
    private const val SAMPLE_RATE = 44_100
    private const val CACHE_VERSION = "v4_modal"

    @Volatile private var soundPool: SoundPool? = null
    @Volatile private var initialized = false
    @Volatile private var idStart = 0
    @Volatile private var idConfirm = 0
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

                // Start dictation: warm soft felt-damped 2-note fifth (D5 -> A5, 36ms spacing)
                idStart = sp.load(ensureCueFile(dir, "start.wav") {
                    synthTwoToneAcoustic(
                        f1 = 587.33, f2 = 880.0,
                        gapMs = 36, decay1Ms = 38.0, decay2Ms = 58.0,
                        gain1 = 0.16, gain2 = 0.19, lpfHz = 1750.0
                    )
                }.absolutePath, 1)

                // Finish / Done: soft warm downward close (A5 -> F#5, 28ms spacing, ultra-subtle)
                idConfirm = sp.load(ensureCueFile(dir, "confirm.wav") {
                    synthTwoToneAcoustic(
                        f1 = 783.99, f2 = 587.33,
                        gapMs = 26, decay1Ms = 30.0, decay2Ms = 46.0,
                        gain1 = 0.14, gain2 = 0.16, lpfHz = 1600.0
                    )
                }.absolutePath, 1)

                // Cancel: ultra-soft muted low felt tap (G3 196 Hz, 28ms decay)
                idCancel = sp.load(ensureCueFile(dir, "cancel.wav") {
                    synthSingleFeltTap(freqHz = 220.0, decayMs = 26.0, gain = 0.18, lpfHz = 900.0)
                }.absolutePath, 1)

                // Snooze: calm muted low fifth (D4 -> A3)
                idSnooze = sp.load(ensureCueFile(dir, "snooze.wav") {
                    synthTwoToneAcoustic(
                        f1 = 392.0, f2 = 293.66,
                        gapMs = 44, decay1Ms = 42.0, decay2Ms = 64.0,
                        gain1 = 0.13, gain2 = 0.14, lpfHz = 1100.0
                    )
                }.absolutePath, 1)

                // Wake: soft subtle warm fifth (D4 -> A4)
                idWake = sp.load(ensureCueFile(dir, "wake.wav") {
                    synthTwoToneAcoustic(
                        f1 = 440.0, f2 = 659.25,
                        gapMs = 38, decay1Ms = 36.0, decay2Ms = 54.0,
                        gain1 = 0.14, gain2 = 0.16, lpfHz = 1500.0
                    )
                }.absolutePath, 1)

                soundPool = sp
                initialized = true
                sp
            } catch (_: Throwable) {
                null
            }
        }
    }

    private fun playSoundId(context: Context, soundIdProvider: () -> Int, volume: Float = 0.45f) {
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
        playSoundId(context, { idStart }, volume = 0.44f)
    }

    fun playConfirm(context: Context) {
        if (DictationVault.isHapticsEnabled(context)) vibrate(context, isStrong = true)
        playSoundId(context, { idConfirm }, volume = 0.40f)
    }

    /**
     * Insertion is intentionally quiet (feather-light haptic tick only — matches Wispr Flow's
     * restrained feedback without playing a noisy third sound right after finish!).
     */
    fun playInserted(context: Context) {
        if (DictationVault.isHapticsEnabled(context)) playSnapTick(context)
    }

    fun playCancel(context: Context) {
        if (DictationVault.isHapticsEnabled(context)) vibrate(context, isStrong = false)
        playSoundId(context, { idCancel }, volume = 0.36f)
    }

    fun playSnapTick(context: Context) {
        if (!DictationVault.isHapticsEnabled(context)) return
        try {
            val vibrator = getVibrator(context) ?: return
            if (Build.VERSION.SDK_INT >= 29) {
                vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
            } else {
                vibrator.vibrate(VibrationEffect.createOneShot(7L, 50))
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
        playSoundId(context, { idSnooze }, volume = 0.38f)
    }

    fun playWake(context: Context) {
        if (DictationVault.isHapticsEnabled(context)) vibrate(context, isStrong = false)
        playSoundId(context, { idWake }, volume = 0.40f)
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
                vibrator.vibrate(VibrationEffect.createOneShot(14L, 95))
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
                vibrator.vibrate(VibrationEffect.createOneShot(if (isStrong) 14L else 9L, if (isStrong) 98 else 64))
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
     * Synthesizes a felt-damped physical resonant tone (wooden/glass mallet physics:
     * fundamental + soft octave partial + tiny fast strike body, NO frequency sweeps)
     * followed by a 2-pole Butterworth low-pass filter and 120ms zero tail.
     */
    private fun synthSingleFeltTap(
        freqHz: Double,
        decayMs: Double,
        gain: Double,
        lpfHz: Double
    ): ShortArray {
        val activeMs = (decayMs * 4.5).toInt().coerceIn(70, 260)
        val nActive = (SAMPLE_RATE * activeMs) / 1000
        val nTail = (SAMPLE_RATE * 120) / 1000
        val buf = DoubleArray(nActive + nTail)
        addFeltModalNote(buf, startSample = 0, freqHz = freqHz, decayMs = decayMs, gain = gain)
        applyButterworthLowPass(buf, lpfHz)
        return doubleToPcm16(buf)
    }

    private fun synthTwoToneAcoustic(
        f1: Double,
        f2: Double,
        gapMs: Int,
        decay1Ms: Double,
        decay2Ms: Double,
        gain1: Double,
        gain2: Double,
        lpfHz: Double
    ): ShortArray {
        val gapSamples = (SAMPLE_RATE * gapMs) / 1000
        val activeMs = gapMs + (decay2Ms * 4.8).toInt().coerceIn(90, 320)
        val nActive = (SAMPLE_RATE * activeMs) / 1000
        val nTail = (SAMPLE_RATE * 120) / 1000
        val buf = DoubleArray(nActive + nTail)
        addFeltModalNote(buf, startSample = 0, freqHz = f1, decayMs = decay1Ms, gain = gain1)
        addFeltModalNote(buf, startSample = gapSamples, freqHz = f2, decayMs = decay2Ms, gain = gain2)
        applyButterworthLowPass(buf, lpfHz)
        return doubleToPcm16(buf)
    }

    private fun addFeltModalNote(
        buf: DoubleArray,
        startSample: Int,
        freqHz: Double,
        decayMs: Double,
        gain: Double
    ) {
        val attackSec = 0.0045 // 4.5ms silky felt attack (zero click!)
        val tau1 = decayMs / 1000.0
        val tau2 = tau1 * 0.42
        val tauBody = 0.009 // subtle 9ms muted wooden body impulse
        val maxLen = (tau1 * 5.2 * SAMPLE_RATE).toInt()
        val endSample = (startSample + maxLen).coerceAtMost(buf.size)
        for (i in startSample until endSample) {
            val t = (i - startSample).toDouble() / SAMPLE_RATE
            val atk = if (t < attackSec) 0.5 * (1.0 - cos(PI * t / attackSec)) else 1.0
            val fundamental = sin(2.0 * PI * freqHz * t) * exp(-t / tau1)
            val harmonic2 = 0.16 * sin(2.0 * PI * freqHz * 2.0 * t) * exp(-t / tau2)
            val body = 0.09 * sin(2.0 * PI * (freqHz * 0.5) * t) * exp(-t / tauBody)
            buf[i] += (fundamental + harmonic2 + body) * atk * gain
        }
    }

    private fun applyButterworthLowPass(buf: DoubleArray, cutoffHz: Double) {
        val w0 = 2.0 * PI * (cutoffHz.coerceIn(200.0, 8000.0) / SAMPLE_RATE)
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / sqrt(2.0) // Q = 0.7071 Butterworth (maximally flat, zero ringing)
        val b0 = (1.0 - cosW0) * 0.5
        val b1 = 1.0 - cosW0
        val b2 = (1.0 - cosW0) * 0.5
        val a0 = 1.0 + alpha
        val a1 = -2.0 * cosW0
        val a2 = 1.0 - alpha

        val nb0 = b0 / a0
        val nb1 = b1 / a0
        val nb2 = b2 / a0
        val na1 = a1 / a0
        val na2 = a2 / a0

        var x1 = 0.0
        var x2 = 0.0
        var y1 = 0.0
        var y2 = 0.0
        for (i in buf.indices) {
            val x0 = buf[i]
            val y0 = nb0 * x0 + nb1 * x1 + nb2 * x2 - na1 * y1 - na2 * y2
            buf[i] = y0
            x2 = x1
            x1 = x0
            y2 = y1
            y1 = y0
        }
    }

    private fun doubleToPcm16(buf: DoubleArray): ShortArray {
        val out = ShortArray(buf.size)
        for (i in buf.indices) {
            val s = buf[i].coerceIn(-0.92, 0.92)
            out[i] = (s * Short.MAX_VALUE).toInt().toShort()
        }
        return out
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
