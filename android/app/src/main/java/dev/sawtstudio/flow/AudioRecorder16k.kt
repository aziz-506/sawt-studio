package dev.sawtstudio.flow

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * Hardened 16 kHz mono PCM16 recorder for Android 8–15 (including Samsung One UI + WhatsApp coexistence).
 * - Tries multiple audio sources (VOICE_RECOGNITION -> MIC -> DEFAULT -> CAMCORDER).
 * - Calls startRecording() synchronously inside try/catch BEFORE spawning the worker thread so
 *   any hardware/WhatsApp source conflict automatically falls through to the next source.
 * - Never throws uncaught exceptions on the main or worker threads.
 */
class AudioRecorder16k {
    private val isRecording = AtomicBoolean(false)
    private val lifecycleLock = Any()
    private var thread: Thread? = null
    private val samplesLock = Any()
    private val pcm16List = ArrayList<Short>(16_000 * 10)
    private var startedAtMs: Long = 0L

    @Volatile
    var lastError: String? = null
        private set

    fun active(): Boolean = isRecording.get()

    @SuppressLint("MissingPermission")
    fun start(
        onLevel: (Float, Double) -> Unit,
        onError: ((String) -> Unit)? = null
    ): Boolean = synchronized(lifecycleLock) {
        if (isRecording.get()) return true
        lastError = null

        // If a previous async cancel is still finishing AudioRecord.release(), wait briefly so mic isn't busy
        val lingering = thread
        if (lingering != null && lingering.isAlive) {
            try { lingering.join(450) } catch (_: Throwable) {}
            thread = null
        }

        val sampleRate = 16_000
        val minBufRaw = try {
            AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
        } catch (_: Throwable) {
            4096
        }
        val bufSize = (if (minBufRaw > 0) minBufRaw * 2 else 8192).coerceAtLeast(8192)

        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.DEFAULT,
            MediaRecorder.AudioSource.CAMCORDER
        )

        var activeRecorder: AudioRecord? = null
        var failureReason: String? = null

        for (src in sources) {
            var candidate: AudioRecord? = null
            try {
                candidate = AudioRecord(
                    src,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufSize
                )
                if (candidate.state != AudioRecord.STATE_INITIALIZED) {
                    candidate.release()
                    candidate = null
                    continue
                }
                candidate.startRecording()
                if (candidate.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    activeRecorder = candidate
                    break
                } else {
                    try { candidate.stop() } catch (_: Throwable) {}
                    candidate.release()
                    candidate = null
                }
            } catch (t: Throwable) {
                failureReason = "${t.javaClass.simpleName}: ${t.message}"
                try { candidate?.stop() } catch (_: Throwable) {}
                try { candidate?.release() } catch (_: Throwable) {}
                candidate = null
            }
        }

        val recorder = activeRecorder
        if (recorder == null) {
            lastError = failureReason ?: "AudioRecord init failed"
            onError?.invoke(lastError!!)
            return false
        }

        synchronized(samplesLock) { pcm16List.clear() }
        startedAtMs = System.currentTimeMillis()
        isRecording.set(true)

        thread = Thread({
            val buf = ShortArray(512)
            var lastEmit = 0L
            try {
                while (isRecording.get()) {
                    val read = recorder.read(buf, 0, buf.size)
                    if (read > 0) {
                        var sumSq = 0.0
                        synchronized(samplesLock) {
                            for (i in 0 until read) {
                                val s = buf[i]
                                pcm16List.add(s)
                                val f = s / 32768.0
                                sumSq += f * f
                            }
                        }
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 32L) {
                            lastEmit = now
                            val rms = sqrt(sumSq / read.toDouble()).toFloat()
                            val norm = (rms * 7.2f).coerceIn(0f, 1f)
                            try {
                                onLevel(norm, (now - startedAtMs) / 1000.0)
                            } catch (_: Throwable) {}
                        }
                    } else if (read < 0) {
                        lastError = "AudioRecord read error ($read)"
                        break
                    }
                }
            } catch (t: Throwable) {
                lastError = "${t.javaClass.simpleName}: ${t.message}"
            } finally {
                isRecording.set(false)
                try {
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        recorder.stop()
                    }
                } catch (_: Throwable) {}
                try {
                    recorder.release()
                } catch (_: Throwable) {}
            }
        }, "SawtAudioRecorder16k").apply { start() }

        return true
    }

    fun stop(): Pair<FloatArray, ShortArray> = synchronized(lifecycleLock) {
        isRecording.set(false)
        try {
            thread?.join(1500)
        } catch (_: Throwable) {}
        thread = null
        val shorts = synchronized(samplesLock) { pcm16List.toShortArray() }
        val floats = FloatArray(shorts.size) { i -> shorts[i] / 32768f }
        floats to shorts
    }

    fun cancelAsync() {
        isRecording.set(false)
        synchronized(samplesLock) { pcm16List.clear() }
    }

    fun cancel() = synchronized(lifecycleLock) {
        isRecording.set(false)
        try {
            thread?.join(1000)
        } catch (_: Throwable) {}
        thread = null
        synchronized(samplesLock) { pcm16List.clear() }
    }

    companion object {
        fun writeWav16k(file: File, pcm16: ShortArray) {
            val byteLen = pcm16.size * 2
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray())
                putInt(36 + byteLen)
                put("WAVE".toByteArray())
                put("fmt ".toByteArray())
                putInt(16)
                putShort(1) // PCM
                putShort(1) // Mono
                putInt(16_000)
                putInt(16_000 * 2)
                putShort(2)
                putShort(16)
                put("data".toByteArray())
                putInt(byteLen)
            }
            FileOutputStream(file).use { out ->
                out.write(header.array())
                val bb = ByteBuffer.allocate(byteLen).order(ByteOrder.LITTLE_ENDIAN)
                for (s in pcm16) bb.putShort(s)
                out.write(bb.array())
            }
        }

        fun readWav16kAsFloat(file: File): FloatArray {
            val bytes = file.readBytes()
            if (bytes.size <= 44) return FloatArray(0)
            val count = (bytes.size - 44) / 2
            val bb = ByteBuffer.wrap(bytes, 44, count * 2).order(ByteOrder.LITTLE_ENDIAN)
            return FloatArray(count) { bb.short / 32768f }
        }
    }
}
