package dev.sawtstudio.flow

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object SawtNativeEngine {
    init {
        System.loadLibrary("sawt_jni")
    }

    @Volatile
    var loadedModelId: String? = null
        private set

    external fun nativeIsCompiled(): Boolean
    external fun nativeLoadModel(modelPath: String, nThreads: Int): String
    external fun nativeTranscribe(pcm16k: FloatArray, language: String?, cleanStyle: Boolean): String
    external fun nativeClose()

    suspend fun loadModel(modelId: String, modelPath: String): Result<Unit> = withContext(Dispatchers.IO) {
        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 6)
        val res = nativeLoadModel(modelPath, threads)
        if (res == "OK") {
            loadedModelId = modelId
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(res.removePrefix("ERR:")))
        }
    }

    suspend fun transcribe(
        pcm16k: FloatArray,
        language: String,
        cleanStyle: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        val langArg = if (language.isBlank() || language == "auto") null else language
        val res = nativeTranscribe(pcm16k, langArg, cleanStyle)
        if (res.startsWith("ERR:")) {
            Result.failure(IllegalStateException(res.removePrefix("ERR:")))
        } else {
            Result.success(res.trim())
        }
    }
}
