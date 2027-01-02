package dev.sawtstudio.flow

import android.util.Log
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lightweight in-app speech denoiser for 16 kHz mono audio (Ahmad feature, 2027-01-01).
 *
 * RNNoise expects 48 kHz and a native build; resampling 16k->48k->16k around it risks
 * artifacts and bloat, so this is a pure-Kotlin STFT spectral-gating denoiser designed
 * for 16 kHz speech instead:
 *  - 512-sample Hann frames, 256 hop (32 ms / 16 ms at 16 kHz)
 *  - per-bin noise floor tracked with minimum statistics (falls fast, rises very slowly)
 *  - Wiener-style gain with a conservative floor so speech is never fully gated out
 *  - temporal + frequency gain smoothing to avoid musical noise
 *  - overlap-add reconstruction, output length == input length
 *
 * Any failure returns the original audio unchanged (graceful fallback).
 */
object SpectralDenoiser {
    private const val TAG = "SawtNoise"
    private const val FRAME = 512
    private const val HOP = 256
    private const val BINS = FRAME / 2 + 1
    private const val GAIN_FLOOR = 0.12f
    private const val OVER_SUBTRACT = 1.15f

    fun denoise(input: FloatArray): FloatArray {
        if (input.size < FRAME * 2) return input
        return try {
            val t0 = System.currentTimeMillis()
            val out = process(input)
            Log.i(TAG, "SpectralDenoiser: ${input.size} samples in ${System.currentTimeMillis() - t0}ms")
            out
        } catch (t: Throwable) {
            Log.w(TAG, "SpectralDenoiser failed, using raw audio: ${t.message}")
            input
        }
    }

    private fun process(input: FloatArray): FloatArray {
        val window = FloatArray(FRAME) { i ->
            (0.5 - 0.5 * cos(2.0 * PI * i / (FRAME - 1))).toFloat()
        }
        val out = FloatArray(input.size + FRAME)
        val norm = FloatArray(input.size + FRAME)

        val re = FloatArray(FRAME)
        val im = FloatArray(FRAME)
        val mag = FloatArray(BINS)
        val noise = FloatArray(BINS) { -1f }
        val gainPrev = FloatArray(BINS) { 1f }
        val gain = FloatArray(BINS)

        var pos = 0
        var frameIndex = 0
        while (pos < input.size) {
            for (i in 0 until FRAME) {
                val idx = pos + i
                re[i] = if (idx < input.size) input[idx] * window[i] else 0f
                im[i] = 0f
            }
            fft(re, im, inverse = false)

            for (b in 0 until BINS) {
                mag[b] = sqrt(re[b] * re[b] + im[b] * im[b])
            }

            // Noise floor: seed conservatively (round 3: the first word must not
            // be learned as "noise" and gated out), then minimum-statistics.
            for (b in 0 until BINS) {
                val m = mag[b]
                noise[b] = when {
                    noise[b] < 0f -> m * 0.25f
                    frameIndex < 6 -> min(noise[b], m * 0.5f)
                    m < noise[b] -> 0.85f * noise[b] + 0.15f * m          // fall fast
                    else -> 0.998f * noise[b] + 0.002f * m                 // rise very slowly
                }
            }

            // Wiener-style gain, smoothed over time. Round 3 initial-speech
            // protection: first ~500ms (32 frames x 16ms hop) gain floor ramps
            // from 1.0 down, so the first word(s) are never suppressed while
            // the noise estimate is still unreliable.
            val protectFloor = if (frameIndex < 32) {
                1f - (frameIndex / 32f) * 0.85f
            } else 0f
            for (b in 0 until BINS) {
                val m = mag[b]
                val raw = if (m <= 1e-9f) GAIN_FLOOR
                    else max(GAIN_FLOOR, 1f - OVER_SUBTRACT * noise[b] / m)
                gain[b] = max(protectFloor, 0.55f * gainPrev[b] + 0.45f * raw)
            }
            // Light frequency smoothing.
            var prev = gain[0]
            for (b in 1 until BINS - 1) {
                val cur = gain[b]
                gain[b] = 0.25f * prev + 0.5f * cur + 0.25f * gain[b + 1]
                prev = cur
            }
            System.arraycopy(gain, 0, gainPrev, 0, BINS)

            for (b in 0 until BINS) {
                re[b] *= gain[b]
                im[b] *= gain[b]
            }
            for (b in 1 until FRAME / 2) {
                re[FRAME - b] *= gain[b]
                im[FRAME - b] *= gain[b]
            }

            fft(re, im, inverse = true)
            for (i in 0 until FRAME) {
                val idx = pos + i
                out[idx] += re[i] * window[i]
                norm[idx] += window[i] * window[i]
            }
            pos += HOP
            frameIndex++
        }

        val result = FloatArray(input.size)
        for (i in result.indices) {
            result[i] = if (norm[i] > 1e-6f) (out[i] / norm[i]).coerceIn(-1f, 1f) else input[i]
        }
        return result
    }

    /** Iterative radix-2 FFT. FRAME must be a power of two. */
    private fun fft(re: FloatArray, im: FloatArray, inverse: Boolean) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j or bit
            if (i < j) {
                var tmp = re[i]; re[i] = re[j]; re[j] = tmp
                tmp = im[i]; im[i] = im[j]; im[j] = tmp
            }
        }
        var len = 2
        while (len <= n) {
            val ang = 2.0 * PI / len * if (inverse) 1 else -1
            val wr = cos(ang).toFloat()
            val wi = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var cwr = 1f
                var cwi = 0f
                for (k in 0 until len / 2) {
                    val ur = re[i + k]
                    val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cwr - im[i + k + len / 2] * cwi
                    val vi = re[i + k + len / 2] * cwi + im[i + k + len / 2] * cwr
                    re[i + k] = ur + vr
                    im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr
                    im[i + k + len / 2] = ui - vi
                    val nwr = cwr * wr - cwi * wi
                    cwi = cwr * wi + cwi * wr
                    cwr = nwr
                }
                i += len
            }
            len = len shl 1
        }
        if (inverse) {
            for (i in 0 until n) {
                re[i] = re[i] / n
                im[i] = im[i] / n
            }
        }
    }
}
