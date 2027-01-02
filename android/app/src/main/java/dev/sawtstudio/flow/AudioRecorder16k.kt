package dev.sawtstudio.flow

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.os.Build
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.util.Log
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

    // Ahmad feature: noise isolation (call-style capture + effects + spectral denoise)
    @Volatile private var noiseIsolation = true
    private var audioEffects: List<AudioEffect> = emptyList()

    // Ahmad round 2: VoIP-call simulation so Samsung Mic mode / Voice Focus may
    // appear in Quick Settings during dictation (speakerphone VoIP route).
    private var callSimAudioManager: AudioManager? = null
    private var callSimPrevMode: Int = AudioManager.MODE_NORMAL
    private var callSimPrevSpeakerphone: Boolean = false
    private var callSimSilentTrack: AudioTrack? = null
    @Volatile private var callSimActive = false

    // Ahmad round 3: pre-warmed AudioRecord (created, not started) so tap ->
    // capture has no init latency; plus capture-first ordering below.
    private var warmedRecorder: AudioRecord? = null
    private var warmedNoiseIsolation: Boolean? = null
    @Volatile private var warmUpInFlight = false

    /**
     * Creates (but does NOT start) an AudioRecord in the background while the
     * bubble is visible. No mic indicator: capture only begins on tap.
     * Consumed by start(); any mismatch/failure falls back to normal init.
     */
    @SuppressLint("MissingPermission")
    fun warmUp(noiseIsolationEnabled: Boolean) {
        if (isRecording.get() || warmUpInFlight) return
        synchronized(lifecycleLock) {
            if (warmedRecorder != null && warmedNoiseIsolation == noiseIsolationEnabled) return
            try { warmedRecorder?.release() } catch (_: Throwable) {}
            warmedRecorder = null
            warmedNoiseIsolation = null
        }
        warmUpInFlight = true
        Thread({
            try {
                val src = if (noiseIsolationEnabled) {
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION
                } else {
                    MediaRecorder.AudioSource.VOICE_RECOGNITION
                }
                val minBuf = AudioRecord.getMinBufferSize(
                    16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                )
                val bufSize = (if (minBuf > 0) minBuf * 2 else 8192).coerceAtLeast(8192)
                val rec = AudioRecord(
                    src, 16_000, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufSize
                )
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    synchronized(lifecycleLock) {
                        if (!isRecording.get() && warmedRecorder == null) {
                            warmedRecorder = rec
                            warmedNoiseIsolation = noiseIsolationEnabled
                            Log.i("SawtNoise", "Recorder pre-warmed (source=$src)")
                        } else {
                            try { rec.release() } catch (_: Throwable) {}
                        }
                    }
                } else {
                    try { rec.release() } catch (_: Throwable) {}
                }
            } catch (e: Throwable) {
                Log.w("SawtNoise", "Recorder warm-up failed (normal init will be used): ${e.message}")
            } finally {
                warmUpInFlight = false
            }
        }, "SawtRecorderWarmUp").start()
    }

    @Volatile
    var lastNoiseReport: String = ""
        private set

    fun active(): Boolean = isRecording.get()

    @SuppressLint("MissingPermission")
    fun start(
        onLevel: (Float, Double) -> Unit,
        onError: ((String) -> Unit)? = null,
        noiseIsolationEnabled: Boolean = true,
        context: Context? = null,
        callSimulationEnabled: Boolean = true
    ): Boolean = synchronized(lifecycleLock) {
        val startCallMs = System.currentTimeMillis()
        noiseIsolation = noiseIsolationEnabled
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

        // Call-style capture first when noise isolation is on: VOICE_COMMUNICATION
        // routes through the phone's call audio path (platform NS/AEC/AGC tuning),
        // then fall back to the original source order if it fails.
        val sources = if (noiseIsolation) intArrayOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.DEFAULT,
            MediaRecorder.AudioSource.CAMCORDER
        ) else intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.DEFAULT,
            MediaRecorder.AudioSource.CAMCORDER
        )

        // Round 3 capture-first: AudioRecord starts BEFORE any call-simulation
        // setup (round 2 engaged it first, delaying capture and cutting the
        // first word). Simulation engages in background once capture runs.
        var activeRecorder: AudioRecord? = null
        var activeSource = -1
        var failureReason: String? = null

        val warmed = warmedRecorder
        warmedRecorder = null
        if (warmed != null && warmedNoiseIsolation == noiseIsolation) {
            try {
                warmed.startRecording()
                if (warmed.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    activeRecorder = warmed
                    activeSource = sources[0]
                    Log.i("SawtNoise", "Capture via pre-warmed recorder")
                } else {
                    try { warmed.stop() } catch (_: Throwable) {}
                    try { warmed.release() } catch (_: Throwable) {}
                }
            } catch (e: Throwable) {
                Log.w("SawtNoise", "Pre-warmed recorder failed, normal init: ${e.message}")
                try { warmed.release() } catch (_: Throwable) {}
            }
        } else if (warmed != null) {
            try { warmed.release() } catch (_: Throwable) {}
        }
        warmedNoiseIsolation = null

        for (src in if (activeRecorder != null) intArrayOf() else sources) {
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
                    activeSource = src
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
            restoreCallSimulation()
            SawtCallSimulation.end("capture failed")
            lastError = failureReason ?: "AudioRecord init failed"
            onError?.invoke(lastError!!)
            return false
        }

        audioEffects = if (noiseIsolation) attachCallEffects(recorder) else emptyList()
        lastNoiseReport = "source=$activeSource noiseIsolation=$noiseIsolation " +
            "effects=[${audioEffects.joinToString { it.javaClass.simpleName + ":" + runCatching { it.enabled }.getOrDefault(false) }}]"
        Log.i(
            "SawtNoise",
            "Capture started in ${System.currentTimeMillis() - startCallMs}ms: $lastNoiseReport"
        )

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
                releaseEffects()
                restoreCallSimulation()
                SawtCallSimulation.end("recording finished")
            }
        }, "SawtAudioRecorder16k").apply { start() }

        // Call simulation AFTER capture is running (never delays first word):
        // round-2 audio-mode route + round-3 Telecom self-managed call.
        if (noiseIsolation && context != null) {
            val appCtx = context.applicationContext ?: context
            Thread({
                if (isRecording.get()) engageCallSimulation(appCtx)
                if (callSimulationEnabled && isRecording.get()) {
                    SawtCallSimulation.engage(appCtx)
                }
            }, "SawtCallSimEngage").start()
        }

        return true
    }

    fun stop(): Pair<FloatArray, ShortArray> = synchronized(lifecycleLock) {
        isRecording.set(false)
        try {
            thread?.join(1500)
        } catch (_: Throwable) {}
        thread = null
        val rawShorts = synchronized(samplesLock) { pcm16List.toShortArray() }
        val rawFloats = FloatArray(rawShorts.size) { i -> rawShorts[i] / 32768f }
        if (!noiseIsolation || rawFloats.size < 1024) {
            return rawFloats to rawShorts
        }
        // In-app spectral denoising stage; falls back to raw audio on any failure.
        val denoised = SpectralDenoiser.denoise(rawFloats)
        if (denoised === rawFloats) {
            Log.i("SawtNoise", "Denoise stage skipped/failed; raw audio used. $lastNoiseReport")
            return rawFloats to rawShorts
        }
        Log.i("SawtNoise", "Denoise stage applied. $lastNoiseReport")
        val shorts = ShortArray(denoised.size) { i ->
            (denoised[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
        }
        denoised to shorts
    }

    /** Enables Android call audio effects on this AudioRecord session where available. */
    private fun attachCallEffects(recorder: AudioRecord): List<AudioEffect> {
        val sessionId = try { recorder.audioSessionId } catch (_: Throwable) { 0 }
        if (sessionId == 0) {
            Log.w("SawtNoise", "No audio session id; call effects unavailable")
            return emptyList()
        }
        val attached = ArrayList<AudioEffect>()
        fun tryAttach(name: String, available: Boolean, create: () -> AudioEffect?) {
            try {
                if (!available) {
                    Log.i("SawtNoise", "$name not available on this device")
                    return
                }
                val effect = create()
                if (effect == null) {
                    Log.w("SawtNoise", "$name create() returned null")
                    return
                }
                effect.enabled = true
                attached.add(effect)
                Log.i("SawtNoise", "$name attached, enabled=${effect.enabled}")
            } catch (t: Throwable) {
                Log.w("SawtNoise", "$name attach failed: ${t.message}")
            }
        }
        tryAttach("NoiseSuppressor", NoiseSuppressor.isAvailable()) { NoiseSuppressor.create(sessionId) }
        tryAttach("AcousticEchoCanceler", AcousticEchoCanceler.isAvailable()) { AcousticEchoCanceler.create(sessionId) }
        tryAttach("AutomaticGainControl", AutomaticGainControl.isAvailable()) { AutomaticGainControl.create(sessionId) }
        return attached
    }

    private fun releaseEffects() {
        val effects = audioEffects
        audioEffects = emptyList()
        for (e in effects) {
            try { e.enabled = false } catch (_: Throwable) {}
            try { e.release() } catch (_: Throwable) {}
        }
    }

    fun cancelAsync() {
        isRecording.set(false)
        synchronized(samplesLock) { pcm16List.clear() }
    }

    /**
     * Puts the device into VoIP communication mode on the built-in speaker and
     * holds it with a silent VOICE_COMMUNICATION playback stream (Android resets
     * MODE_IN_COMMUNICATION unless communication capture/playback is active).
     * Every step is best-effort: failure leaves previous recording behaviour.
     */
    private fun engageCallSimulation(context: Context) {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            callSimAudioManager = am
            callSimPrevMode = am.mode
            @Suppress("DEPRECATION")
            callSimPrevSpeakerphone = try { am.isSpeakerphoneOn } catch (_: Throwable) { false }

            // Silent communication stream first, so the mode is held.
            try {
                val frames = 1600
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(16_000)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(frames * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(ShortArray(frames), 0, frames)
                track.setLoopPoints(0, frames, -1)
                try { track.setVolume(0f) } catch (_: Throwable) {}
                track.play()
                callSimSilentTrack = track
                Log.i("SawtNoise", "CallSim: silent VOICE_COMMUNICATION stream playing")
            } catch (t: Throwable) {
                Log.w("SawtNoise", "CallSim: silent stream failed: ${t.message}")
            }

            am.mode = AudioManager.MODE_IN_COMMUNICATION
            Log.i("SawtNoise", "CallSim: mode prev=$callSimPrevMode now=${am.mode}")

            var routed = false
            if (Build.VERSION.SDK_INT >= 31) {
                try {
                    val speaker = am.availableCommunicationDevices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    }
                    if (speaker != null) {
                        routed = am.setCommunicationDevice(speaker)
                        Log.i("SawtNoise", "CallSim: setCommunicationDevice(speaker)=$routed")
                    } else {
                        Log.w("SawtNoise", "CallSim: no built-in speaker communication device")
                    }
                } catch (t: Throwable) {
                    Log.w("SawtNoise", "CallSim: setCommunicationDevice failed: ${t.message}")
                }
            }
            if (!routed) {
                try {
                    @Suppress("DEPRECATION")
                    am.isSpeakerphoneOn = true
                    Log.i("SawtNoise", "CallSim: speakerphoneOn=true (legacy route)")
                } catch (t: Throwable) {
                    Log.w("SawtNoise", "CallSim: speakerphone route failed: ${t.message}")
                }
            }
            callSimActive = true
        } catch (t: Throwable) {
            Log.w("SawtNoise", "CallSim: engage failed, continuing normally: ${t.message}")
            restoreCallSimulation()
        }
    }

    private fun restoreCallSimulation() {
        if (!callSimActive && callSimSilentTrack == null && callSimAudioManager == null) return
        callSimActive = false
        try { callSimSilentTrack?.stop() } catch (_: Throwable) {}
        try { callSimSilentTrack?.release() } catch (_: Throwable) {}
        callSimSilentTrack = null
        val am = callSimAudioManager
        callSimAudioManager = null
        if (am != null) {
            try {
                if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice()
            } catch (_: Throwable) {}
            try {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = callSimPrevSpeakerphone
            } catch (_: Throwable) {}
            try { am.mode = callSimPrevMode } catch (_: Throwable) {}
            Log.i("SawtNoise", "CallSim: restored mode=$callSimPrevMode speakerphone=$callSimPrevSpeakerphone")
        }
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
