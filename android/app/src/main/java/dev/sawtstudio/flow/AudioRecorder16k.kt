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

class AudioRecorder16k {
    private val isRecording = AtomicBoolean(false)
    private var thread: Thread? = null
    private val samplesLock = Any()
    private val pcm16List = ArrayList<Short>(16_000 * 10)
    private var startedAtMs: Long = 0L

    fun active(): Boolean = isRecording.get()

    @SuppressLint("MissingPermission")
    fun start(onLevel: (Float, Double) -> Unit): Boolean {
        if (isRecording.get()) return true
        val sampleRate = 16_000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        var recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            recorder = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                return false
            }
        }

        synchronized(samplesLock) { pcm16List.clear() }
        startedAtMs = System.currentTimeMillis()
        isRecording.set(true)

        thread = Thread {
            val buf = ShortArray(1024)
            var lastEmit = 0L
            try {
                recorder.startRecording()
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
                        if (now - lastEmit >= 55L) {
                            lastEmit = now
                            val rms = sqrt(sumSq / read.toDouble()).toFloat()
                            val norm = (rms * 6.5f).coerceIn(0f, 1f)
                            onLevel(norm, (now - startedAtMs) / 1000.0)
                        }
                    }
                }
            } finally {
                try {
                    recorder.stop()
                } catch (_: Exception) {}
                recorder.release()
            }
        }.apply { start() }
        return true
    }

    fun stop(): Pair<FloatArray, ShortArray> {
        isRecording.set(false)
        try {
            thread?.join(1500)
        } catch (_: Exception) {}
        thread = null
        val shorts = synchronized(samplesLock) { pcm16List.toShortArray() }
        val floats = FloatArray(shorts.size) { i -> shorts[i] / 32768f }
        return floats to shorts
    }

    fun cancel() {
        isRecording.set(false)
        try {
            thread?.join(1000)
        } catch (_: Exception) {}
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
