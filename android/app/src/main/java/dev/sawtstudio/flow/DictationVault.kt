package dev.sawtstudio.flow

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class AndroidDictationEntry(
    val id: String,
    val text: String,
    val timestampMs: Long,
    val durationSec: Double,
    val elapsedSec: Double,
    val modelId: String,
    val audioPath: String?
)

object DictationVault {
    private const val PREFS = "sawt_flow_prefs"
    private val _entries = MutableStateFlow<List<AndroidDictationEntry>>(emptyList())
    val entries: StateFlow<List<AndroidDictationEntry>> = _entries

    private fun vaultFile(context: Context) = File(context.filesDir, "vault.json")
    fun recordingsDir(context: Context) = File(context.filesDir, "recordings").apply { mkdirs() }

    fun init(context: Context) {
        val f = vaultFile(context)
        if (!f.isFile) {
            _entries.value = emptyList()
            return
        }
        try {
            val arr = JSONArray(f.readText())
            val list = ArrayList<AndroidDictationEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    AndroidDictationEntry(
                        id = o.getString("id"),
                        text = o.getString("text"),
                        timestampMs = o.optLong("timestampMs", 0L),
                        durationSec = o.optDouble("durationSec", 0.0),
                        elapsedSec = o.optDouble("elapsedSec", 0.0),
                        modelId = o.optString("modelId", "nano-q4"),
                        audioPath = o.optString("audioPath", "").ifBlank { null }
                    )
                )
            }
            _entries.value = list
        } catch (_: Exception) {
            _entries.value = emptyList()
        }
    }

    fun addEntry(
        context: Context,
        text: String,
        durationSec: Double,
        elapsedSec: Double,
        modelId: String,
        audioPath: String?
    ): AndroidDictationEntry {
        val item = AndroidDictationEntry(
            id = UUID.randomUUID().toString(),
            text = text,
            timestampMs = System.currentTimeMillis(),
            durationSec = durationSec,
            elapsedSec = elapsedSec,
            modelId = modelId,
            audioPath = audioPath
        )
        val next = listOf(item) + _entries.value.take(199)
        _entries.value = next
        persist(context, next)
        return item
    }

    fun updateText(context: Context, id: String, newText: String, elapsedSec: Double) {
        val next = _entries.value.map {
            if (it.id == id) it.copy(text = newText, elapsedSec = elapsedSec) else it
        }
        _entries.value = next
        persist(context, next)
    }

    fun deleteEntry(context: Context, id: String) {
        val removed = _entries.value.find { it.id == id }
        removed?.audioPath?.let { File(it).delete() }
        val next = _entries.value.filterNot { it.id == id }
        _entries.value = next
        persist(context, next)
    }

    private fun persist(context: Context, list: List<AndroidDictationEntry>) {
        val arr = JSONArray()
        for (e in list) {
            arr.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("text", e.text)
                    put("timestampMs", e.timestampMs)
                    put("durationSec", e.durationSec)
                    put("elapsedSec", e.elapsedSec)
                    put("modelId", e.modelId)
                    put("audioPath", e.audioPath ?: "")
                }
            )
        }
        vaultFile(context).writeText(arr.toString())
    }

    fun getActiveModel(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("active_model", "nano-q4") ?: "nano-q4"

    fun setActiveModel(context: Context, modelId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("active_model", modelId).apply()
    }

    fun getLanguage(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("language", "auto") ?: "auto"

    fun setLanguage(context: Context, lang: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("language", lang).apply()
    }

    fun isCleanStyle(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("clean_style", true)

    fun setCleanStyle(context: Context, clean: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("clean_style", clean).apply()
    }

    fun getUiLang(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("ui_lang", "ar") ?: "ar"

    fun setUiLang(context: Context, lang: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("ui_lang", lang).apply()
    }
}
