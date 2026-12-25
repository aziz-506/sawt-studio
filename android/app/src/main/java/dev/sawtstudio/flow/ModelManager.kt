package dev.sawtstudio.flow

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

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

enum class DownloadStage { IDLE, DOWNLOADING, LOADING }

data class DownloadUiState(
    val activeModelId: String? = null,
    val percent: Int = 0,
    val downloadedMb: Int = 0,
    val totalMb: Int = 0,
    val stage: DownloadStage = DownloadStage.IDLE,
    val error: String? = null
)

object ModelManager {
    private const val MIN_VALID_MODEL_BYTES = 100_000_000L
    private const val MAX_REDIRECTS = 10
    private const val MAX_ATTEMPTS = 4
    private const val USER_AGENT = "SawtFlowAndroid/1.9.2"

    val catalog: List<AndroidModelSpec> = listOf(
        AndroidModelSpec(
            id = "nano-q4",
            nameAr = "Nano 450M · خفيف وسريع (Q4_K_M)",
            nameEn = "Nano 450M · Mobile Fast (Q4_K_M)",
            descAr = "335 MB · يعمل أوفلاين 100% بلهجة سعودية وإنجليزي و14 لغة",
            descEn = "335 MB · 100% offline — Saudi Arabic, English & 14 languages",
            filename = "cohere-transcribe-2.0-nano-Q4_K_M.gguf",
            sizeMb = 335,
            url = "https://huggingface.co/aziz506/sawt-transcribe-2.0-nano/resolve/main/gguf/cohere-transcribe-2.0-nano-Q4_K_M.gguf"
        ),
        AndroidModelSpec(
            id = "nano-q8",
            nameAr = "Nano 450M · أعلى دقة (Q8_0)",
            nameEn = "Nano 450M · High Quality (Q8_0)",
            descAr = "528 MB · دقة فائقة للهواتف القوية بذاكرة 8GB+",
            descEn = "528 MB · Highest Nano accuracy for phones with 8GB+ RAM",
            filename = "cohere-transcribe-2.0-nano-Q8_0.gguf",
            sizeMb = 528,
            url = "https://huggingface.co/aziz506/sawt-transcribe-2.0-nano/resolve/main/gguf/cohere-transcribe-2.0-nano-Q8_0.gguf"
        )
    )

    private val downloadInFlight = AtomicBoolean(false)

    private val _downloadState = MutableStateFlow(DownloadUiState())
    val downloadState: StateFlow<DownloadUiState> = _downloadState

    fun clearError() {
        val cur = _downloadState.value
        if (cur.error != null) {
            _downloadState.value = cur.copy(error = null)
        }
    }

    fun modelsDir(context: Context): File = File(context.filesDir, "models").apply { mkdirs() }

    fun modelFile(context: Context, modelId: String): File? {
        val spec = catalog.find { it.id == modelId } ?: return null
        return File(modelsDir(context), spec.filename)
    }

    fun isDownloaded(context: Context, modelId: String): Boolean {
        val f = modelFile(context, modelId) ?: return false
        return f.isFile && f.length() >= MIN_VALID_MODEL_BYTES && hasValidGgufMagic(f)
    }

    internal fun isRedirectStatus(code: Int): Boolean =
        code == 301 || code == 302 || code == 303 || code == 307 || code == 308

    internal fun hasValidGgufMagicBytes(header: ByteArray): Boolean =
        header.size >= 4 &&
            header[0] == 'G'.code.toByte() &&
            header[1] == 'G'.code.toByte() &&
            header[2] == 'U'.code.toByte() &&
            header[3] == 'F'.code.toByte()

    internal fun hasValidGgufMagic(file: File): Boolean {
        if (!file.isFile || file.length() < 4L) return false
        return try {
            val header = ByteArray(4)
            FileInputStream(file).use { input ->
                var offset = 0
                while (offset < 4) {
                    val r = input.read(header, offset, 4 - offset)
                    if (r <= 0) return false
                    offset += r
                }
            }
            hasValidGgufMagicBytes(header)
        } catch (_: Throwable) {
            false
        }
    }

    internal fun parseContentRangeTotal(contentRange: String?): Long? {
        if (contentRange.isNullOrBlank()) return null
        val slash = contentRange.lastIndexOf('/')
        if (slash < 0 || slash >= contentRange.length - 1) return null
        return contentRange.substring(slash + 1).trim().toLongOrNull()?.takeIf { it > 0L }
    }

    internal fun computeDownloadPercent(downloadedBytes: Long, totalBytes: Long): Int {
        if (totalBytes <= 0L) return 1
        return ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(1, 99)
    }

    private fun openWithManualRedirects(
        startUrl: String,
        rangeStartBytes: Long
    ): HttpURLConnection {
        var currentUrl = startUrl
        for (hop in 0 until MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 45_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "*/*")
                if (rangeStartBytes > 0L) {
                    setRequestProperty("Range", "bytes=$rangeStartBytes-")
                }
            }
            val code = conn.responseCode
            if (isRedirectStatus(code)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) {
                    throw IOException("Redirect HTTP $code missing Location header")
                }
                currentUrl = URL(URL(currentUrl), loc).toString()
                continue
            }
            return conn
        }
        throw IOException("Too many redirects while downloading model")
    }

    suspend fun downloadAndLoad(context: Context, modelId: String): Result<File> = withContext(Dispatchers.IO) {
        val spec = catalog.find { it.id == modelId }
            ?: return@withContext Result.failure(IllegalArgumentException("Unknown model $modelId"))

        if (!downloadInFlight.compareAndSet(false, true)) {
            return@withContext Result.failure(IllegalStateException("Another model download is already in progress"))
        }

        try {
            val target = File(modelsDir(context), spec.filename)

            // Already downloaded & validated -> load directly into native engine
            if (isDownloaded(context, modelId)) {
                _downloadState.value = DownloadUiState(
                    activeModelId = modelId,
                    percent = 100,
                    downloadedMb = spec.sizeMb,
                    totalMb = spec.sizeMb,
                    stage = DownloadStage.LOADING
                )
                val loadRes = SawtNativeEngine.loadModel(modelId, target.absolutePath)
                if (loadRes.isFailure) {
                    val msg = loadRes.exceptionOrNull()?.message ?: "Failed to load offline engine"
                    _downloadState.value = DownloadUiState(error = msg)
                    return@withContext Result.failure(IllegalStateException(msg))
                }
                DictationVault.setActiveModel(context, modelId)
                _downloadState.value = DownloadUiState()
                return@withContext Result.success(target)
            }

            // Clean up any stale corrupt final file before downloading fresh
            if (target.exists() && !isDownloaded(context, modelId)) {
                target.delete()
            }

            val part = File(modelsDir(context), "${spec.filename}.part")
            val existingStartMb = ((part.takeIf { it.isFile }?.length() ?: 0L) / (1024L * 1024L)).toInt()
            _downloadState.value = DownloadUiState(
                activeModelId = modelId,
                percent = if (existingStartMb > 0) ((existingStartMb * 100) / spec.sizeMb).coerceIn(1, 99) else 1,
                downloadedMb = existingStartMb,
                totalMb = spec.sizeMb,
                stage = DownloadStage.DOWNLOADING
            )

            var lastError: Throwable? = null
            var downloadedOk = false

            for (attempt in 1..MAX_ATTEMPTS) {
                var conn: HttpURLConnection? = null
                try {
                    val resumeOffset = if (part.isFile && part.length() > 0L) part.length() else 0L
                    conn = openWithManualRedirects(spec.url, resumeOffset)
                    val code = conn.responseCode

                    if (code == 416) {
                        // Server rejected Range (file complete or stale .part) -> check or reset
                        conn.disconnect()
                        conn = null
                        if (part.isFile && part.length() >= MIN_VALID_MODEL_BYTES && hasValidGgufMagic(part)) {
                            downloadedOk = true
                            break
                        }
                        part.delete()
                        continue
                    }

                    if (code !in 200..299) {
                        throw IOException("HTTP $code")
                    }

                    val appendMode = (code == 206 && resumeOffset > 0L)
                    val baseOffset = if (appendMode) resumeOffset else 0L
                    val contentLen = conn.contentLengthLong
                    val totalBytes = parseContentRangeTotal(conn.getHeaderField("Content-Range"))
                        ?: if (contentLen > 0L) baseOffset + contentLen else spec.sizeMb.toLong() * 1024L * 1024L
                    val totalMb = ((totalBytes + 524_288L) / (1024L * 1024L)).toInt().coerceAtLeast(spec.sizeMb)

                    var downloaded = baseOffset
                    var lastReportedPct = -1
                    var lastReportedMb = -1

                    conn.inputStream.use { input ->
                        FileOutputStream(part, appendMode).use { out ->
                            val buf = ByteArray(128 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                out.write(buf, 0, read)
                                downloaded += read
                                val pct = computeDownloadPercent(downloaded, totalBytes)
                                val dlMb = (downloaded / (1024L * 1024L)).toInt()
                                if (pct != lastReportedPct || dlMb != lastReportedMb) {
                                    lastReportedPct = pct
                                    lastReportedMb = dlMb
                                    _downloadState.value = DownloadUiState(
                                        activeModelId = modelId,
                                        percent = pct,
                                        downloadedMb = dlMb,
                                        totalMb = totalMb,
                                        stage = DownloadStage.DOWNLOADING
                                    )
                                }
                            }
                            out.flush()
                        }
                    }

                    if (part.length() < MIN_VALID_MODEL_BYTES) {
                        throw IOException("Incomplete download (${part.length() / (1024 * 1024)} MB received)")
                    }
                    if (!hasValidGgufMagic(part)) {
                        part.delete()
                        throw IOException("Downloaded file is not a valid GGUF model (check Wi-Fi/portal)")
                    }

                    downloadedOk = true
                    break
                } catch (t: Throwable) {
                    lastError = t
                    CrashGuard.record(context, "ModelManager.attempt$attempt($modelId)", t)
                    if (attempt < MAX_ATTEMPTS) {
                        delay(1_500L * (1L shl (attempt - 1)))
                    }
                } finally {
                    try { conn?.disconnect() } catch (_: Throwable) {}
                }
            }

            if (!downloadedOk) {
                val msg = lastError?.message ?: "Download failed — check connection and retry"
                _downloadState.value = DownloadUiState(error = msg)
                return@withContext Result.failure(lastError ?: IOException(msg))
            }

            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                try {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                } catch (e: Throwable) {
                    val msg = "Failed to save model file: ${e.message}"
                    _downloadState.value = DownloadUiState(error = msg)
                    return@withContext Result.failure(IOException(msg, e))
                }
            }

            val finalMb = (target.length() / (1024L * 1024L)).toInt().coerceAtLeast(spec.sizeMb)
            _downloadState.value = DownloadUiState(
                activeModelId = modelId,
                percent = 100,
                downloadedMb = finalMb,
                totalMb = finalMb,
                stage = DownloadStage.LOADING
            )

            val loadRes = SawtNativeEngine.loadModel(modelId, target.absolutePath)
            if (loadRes.isFailure) {
                val msg = loadRes.exceptionOrNull()?.message ?: "Model downloaded but failed to initialize"
                CrashGuard.record(context, "ModelManager.loadAfterDownload($modelId)", loadRes.exceptionOrNull() ?: IllegalStateException(msg))
                _downloadState.value = DownloadUiState(error = msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }

            DictationVault.setActiveModel(context, modelId)
            _downloadState.value = DownloadUiState()
            Result.success(target)
        } finally {
            downloadInFlight.set(false)
        }
    }

    fun deleteModel(context: Context, modelId: String) {
        if (SawtNativeEngine.loadedModelId == modelId) {
            SawtNativeEngine.closeModel()
        }
        val f = modelFile(context, modelId)
        f?.delete()
        f?.let { File(it.parentFile, "${it.name}.part").delete() }
    }
}
