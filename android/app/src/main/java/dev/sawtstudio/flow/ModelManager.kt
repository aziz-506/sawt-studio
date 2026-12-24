package dev.sawtstudio.flow

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class AndroidModelSpec(
    val id: String,
    val nameAr: String,
    val nameEn: String,
    val descAr: String,
    val descEn: String,
    val filename: String,
    val sizeMb: Int,
    val url: String
)

data class DownloadUiState(
    val activeModelId: String? = null,
    val percent: Int = 0,
    val error: String? = null
)

object ModelManager {
    val catalog: List<AndroidModelSpec> = listOf(
        AndroidModelSpec(
            id = "nano-q4",
            nameAr = "Nano 450M · خفيف للجوال (Q4_K_M)",
            nameEn = "Nano 450M · Mobile Fast (Q4_K_M)",
            descAr = "335 MB فقط · يعمل أوفلاين 100% على أندرويد بلهجة سعودية وإنجليزي و14 لغة",
            descEn = "Only 335 MB · 100% offline on Android — Saudi Arabic, English & 14 languages",
            filename = "cohere-transcribe-2.0-nano-Q4_K_M.gguf",
            sizeMb = 335,
            url = "https://huggingface.co/aziz506/sawt-transcribe-2.0-nano/resolve/main/gguf/cohere-transcribe-2.0-nano-Q4_K_M.gguf"
        ),
        AndroidModelSpec(
            id = "nano-q8",
            nameAr = "Nano 450M · دقة عالية (Q8_0)",
            nameEn = "Nano 450M · High Quality (Q8_0)",
            descAr = "528 MB · أعلى دقة للنسخة الخفيفة للهواتف القوية بذاكرة 8GB+",
            descEn = "528 MB · Highest Nano accuracy for phones with 8GB+ RAM",
            filename = "cohere-transcribe-2.0-nano-Q8_0.gguf",
            sizeMb = 528,
            url = "https://huggingface.co/aziz506/sawt-transcribe-2.0-nano/resolve/main/gguf/cohere-transcribe-2.0-nano-Q8_0.gguf"
        )
    )

    private val _downloadState = MutableStateFlow(DownloadUiState())
    val downloadState: StateFlow<DownloadUiState> = _downloadState

    fun modelsDir(context: Context): File = File(context.filesDir, "models").apply { mkdirs() }

    fun modelFile(context: Context, modelId: String): File? {
        val spec = catalog.find { it.id == modelId } ?: return null
        return File(modelsDir(context), spec.filename)
    }

    fun isDownloaded(context: Context, modelId: String): Boolean {
        val f = modelFile(context, modelId) ?: return false
        return f.isFile && f.length() > 100_000_000L
    }

    suspend fun downloadAndLoad(context: Context, modelId: String): Result<File> = withContext(Dispatchers.IO) {
        val spec = catalog.find { it.id == modelId }
            ?: return@withContext Result.failure(IllegalArgumentException("Unknown model $modelId"))
        val target = File(modelsDir(context), spec.filename)
        if (isDownloaded(context, modelId)) {
            SawtNativeEngine.loadModel(modelId, target.absolutePath)
            DictationVault.setActiveModel(context, modelId)
            return@withContext Result.success(target)
        }

        val part = File(modelsDir(context), "${spec.filename}.part")
        _downloadState.value = DownloadUiState(activeModelId = modelId, percent = 1)
        try {
            val conn = (URL(spec.url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 20_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "SawtFlowAndroid/1.2.0")
            }
            conn.connect()
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conn.responseCode}")
            }
            val total = conn.contentLengthLong.coerceAtLeast(1L)
            var downloaded = 0L
            var lastPct = 0
            conn.inputStream.use { input ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        downloaded += read
                        val pct = ((downloaded * 100L) / total).toInt().coerceIn(1, 99)
                        if (pct > lastPct) {
                            lastPct = pct
                            _downloadState.value = DownloadUiState(activeModelId = modelId, percent = pct)
                        }
                    }
                    out.flush()
                }
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                throw IllegalStateException("Failed to finalize model file")
            }

            _downloadState.value = DownloadUiState(activeModelId = modelId, percent = 100)
            DictationVault.setActiveModel(context, modelId)
            SawtNativeEngine.loadModel(modelId, target.absolutePath)
            _downloadState.value = DownloadUiState()
            Result.success(target)
        } catch (e: Exception) {
            part.delete()
            _downloadState.value = DownloadUiState(error = e.message ?: "Download failed")
            Result.failure(e)
        }
    }

    fun deleteModel(context: Context, modelId: String) {
        if (SawtNativeEngine.loadedModelId == modelId) {
            SawtNativeEngine.nativeClose()
        }
        modelFile(context, modelId)?.delete()
    }
}
