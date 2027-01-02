package dev.sawtstudio.flow

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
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

@Deprecated("Replaced by FreeEdgePosition in v1.6.0; kept for MainActivity compatibility until M2")
enum class DockSlot(val key: String, val isRightEdge: Boolean, val verticalFraction: Float) {
    RIGHT_TOP("right_top", true, 0.25f),
    RIGHT_MID("right_mid", true, 0.48f),
    RIGHT_BOTTOM("right_bottom", true, 0.72f),
    LEFT_TOP("left_top", false, 0.25f),
    LEFT_MID("left_mid", false, 0.48f),
    LEFT_BOTTOM("left_bottom", false, 0.72f);

    @Suppress("DEPRECATION")
    companion object {
        fun fromKey(k: String?): DockSlot = entries.firstOrNull { it.key == k } ?: RIGHT_MID
    }
}

object DictationVault {
    private const val PREFS = "sawt_flow_prefs"

    // Legacy SharedPreferences keys (preserved verbatim — NEVER change names or types!)
    private const val KEY_ACTIVE_MODEL = "active_model"
    private const val KEY_LANGUAGE = "language"
    private const val KEY_CLEAN_STYLE = "clean_style" // STRICTLY Boolean!
    private const val KEY_UI_LANG = "ui_lang"
    private const val KEY_DOCK_SLOT = "dock_slot"
    private const val KEY_SOUND_CUES = "sound_cues"
    private const val KEY_AUTO_SHOW_ON_INPUT = "auto_show_on_input"
    private const val KEY_HAPTICS = "haptics"

    // Ahmad features (2027-01-01): noise isolation + fixed notice text
    private const val KEY_NOISE_ISOLATION = "ahmad_noise_isolation"
    private const val KEY_NOTICE_ENABLED = "ahmad_notice_enabled"
    private const val KEY_NOTICE_TEXT = "ahmad_notice_text"
    private const val KEY_NOTICE_POSITION = "ahmad_notice_position" // "top" | "bottom"
    private const val KEY_NOTICE_APP_MODE = "ahmad_notice_app_mode" // "blacklist" (default) | "whitelist"
    private const val KEY_NOTICE_APPS = "ahmad_notice_apps" // selected package names
    private const val KEY_NOTICE_ON_COPY = "ahmad_notice_on_copy"
    // Round 5 bilingual notice. KEY_NOTICE_TEXT stays the Arabic text so the
    // user's existing edited Arabic notice migrates untouched.
    private const val KEY_NOTICE_TEXT_EN = "ahmad_notice_text_en"
    private const val KEY_NOTICE_LANG_MODE = "ahmad_notice_lang_mode" // "follow" (default) | "ar" | "en"
    private const val KEY_CALL_SIMULATION = "ahmad_call_simulation"
    // Round 7: undo toast customization
    private const val KEY_UNDO_ENABLED = "ahmad_undo_enabled"
    private const val KEY_UNDO_DURATION_SEC = "ahmad_undo_duration_sec"
    // Round 9: history/storage retention. All rules OFF by default so an
    // in-place update never deletes Ahmad's existing history unannounced.
    private const val KEY_RET_AGE_ENABLED = "ahmad_ret_age_enabled"
    private const val KEY_RET_AGE_DAYS = "ahmad_ret_age_days"
    private const val KEY_RET_SIZE_ENABLED = "ahmad_ret_size_enabled"
    private const val KEY_RET_SIZE_MB = "ahmad_ret_size_mb"
    private const val KEY_RET_COUNT_ENABLED = "ahmad_ret_count_enabled"
    private const val KEY_RET_COUNT_MAX = "ahmad_ret_count_max"
    const val DEFAULT_NOTICE_TEXT =
        "هذا النص تم تفريغه من خلال ميزة تفريغ الصوت، الرجاء الانتباه إذا كان في أشياء مو دقيقة أو كلمات مو صحيحة لأنه تم تفريغه صوتياً. استخدم ذاكرتك والسياق والمعرفة لمقاربة المعنى وتدقيق إذا كان في شيء مو واضح."
    const val DEFAULT_NOTICE_TEXT_EN =
        "This text was transcribed using voice dictation. Please note that some words may be inaccurate because it was transcribed from speech. Use your memory, context and knowledge to infer the intended meaning and verify anything unclear."

    // Additive v1.6.0 Contract A keys
    private const val KEY_BLUR_PERCENT = "overlay_blur_percent"
    private const val KEY_OPACITY_PERCENT = "overlay_opacity_percent"
    private const val KEY_REFRACTION_PERCENT = "overlay_refraction_percent"
    private const val KEY_BUBBLE_SIZE_DP = "overlay_bubble_size_dp"
    private const val KEY_AUTO_SHRINK_ENABLED = "overlay_auto_shrink_enabled"
    private const val KEY_AUTO_SHRINK_MODE = "overlay_auto_shrink_mode"
    private const val KEY_SHRINK_IN_SEARCH = "overlay_shrink_in_search"
    private const val KEY_IDLE_DIM_PERCENT = "overlay_idle_dim_percent"
    private const val KEY_GLASS_STYLE = "overlay_glass_style"
    private const val KEY_SNOOZE_MINUTES = "overlay_snooze_minutes"
    private const val KEY_IS_RIGHT_EDGE = "overlay_is_right_edge"
    private const val KEY_Y_FRACTION = "overlay_y_fraction"
    private const val KEY_SNOOZE_UNTIL_MS = "overlay_snooze_until_ms"
    private const val KEY_CLEAN_STYLE_MODE = "clean_style_mode"
    private const val KEY_DICTIONARY_JSON = "custom_dictionary_json"
    private const val KEY_SNIPPETS_JSON = "voice_snippets_json"

    private val lock = Any()

    @Volatile
    private var prefsHydrated = false

    private val snoozeState = SnoozeState()

    private val _entries = MutableStateFlow<List<AndroidDictationEntry>>(emptyList())
    val entries: StateFlow<List<AndroidDictationEntry>> = _entries

    @Suppress("DEPRECATION")
    private val _dockSlot = MutableStateFlow(DockSlot.RIGHT_MID)

    @Deprecated("Replaced by freeEdgePosition in v1.6.0; kept for MainActivity compatibility until M2")
    @Suppress("DEPRECATION")
    val dockSlot: StateFlow<DockSlot> = _dockSlot

    private val _autoShowOnInput = MutableStateFlow(true)
    val autoShowOnInput: StateFlow<Boolean> = _autoShowOnInput

    private val _appearance = MutableStateFlow(OverlayAppearance.Default)
    val appearance: StateFlow<OverlayAppearance> = _appearance

    private val _freeEdgePosition = MutableStateFlow(FreeEdgePosition.Default)
    val freeEdgePosition: StateFlow<FreeEdgePosition> = _freeEdgePosition

    private val _snoozeUntilMs = MutableStateFlow(0L)
    val snoozeUntilMs: StateFlow<Long> = _snoozeUntilMs
    val snoozeUntilEpochMs: StateFlow<Long> get() = snoozeUntilMs

    private val _dictionary = MutableStateFlow<List<DictionaryEntry>>(emptyList())
    val dictionary: StateFlow<List<DictionaryEntry>> = _dictionary

    private val _snippets = MutableStateFlow<List<VoiceSnippet>>(emptyList())
    val snippets: StateFlow<List<VoiceSnippet>> = _snippets

    private val _cleanStyleMode = MutableStateFlow("clean")
    val cleanStyleMode: StateFlow<String> = _cleanStyleMode

    private fun prefs(context: Context): SharedPreferences =
        (context.applicationContext ?: context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun vaultFile(context: Context) = File((context.applicationContext ?: context).filesDir, "vault.json")
    fun recordingsDir(context: Context) = File((context.applicationContext ?: context).filesDir, "recordings").apply { mkdirs() }

    /**
     * Thread-safe lazy hydration ensuring cold-start services (e.g. SawtAccessibilityService)
     * always see persisted snooze expiry, appearance, free edge position, and vocabulary.
     */
    private fun ensurePrefsHydrated(context: Context) {
        if (prefsHydrated) return
        synchronized(lock) {
            if (prefsHydrated) return
            val p = prefs(context)

            @Suppress("DEPRECATION")
            val legacySlot = DockSlot.fromKey(p.getString(KEY_DOCK_SLOT, DockSlot.RIGHT_MID.key))
            @Suppress("DEPRECATION")
            _dockSlot.value = legacySlot

            val showOnInput = p.getBoolean(KEY_AUTO_SHOW_ON_INPUT, true)
            _autoShowOnInput.value = showOnInput

            val loadedAppearance = OverlayAppearance(
                blurPercent = p.getInt(KEY_BLUR_PERCENT, OverlayAppearance.DEFAULT_BLUR_PERCENT),
                opacityPercent = p.getInt(KEY_OPACITY_PERCENT, OverlayAppearance.DEFAULT_OPACITY_PERCENT),
                refractionPercent = p.getInt(KEY_REFRACTION_PERCENT, OverlayAppearance.DEFAULT_REFRACTION_PERCENT),
                bubbleSizeDp = p.getInt(KEY_BUBBLE_SIZE_DP, OverlayAppearance.DEFAULT_BUBBLE_SIZE_DP),
                autoShrinkEnabled = p.getBoolean(KEY_AUTO_SHRINK_ENABLED, false),
                autoShrinkMode = ShrinkMode.fromKey(p.getString(KEY_AUTO_SHRINK_MODE, ShrinkMode.MINI_ICON.key)),
                shrinkInSearchFields = p.getBoolean(KEY_SHRINK_IN_SEARCH, false),
                idleDimPercent = p.getInt(KEY_IDLE_DIM_PERCENT, OverlayAppearance.DEFAULT_IDLE_DIM_PERCENT),
                glassStyle = GlassStyle.fromKey(p.getString(KEY_GLASS_STYLE, GlassStyle.AUTO.key)),
                snoozeMinutes = p.getInt(KEY_SNOOZE_MINUTES, OverlayAppearance.DEFAULT_SNOOZE_MINUTES),
                showOnlyOnInput = showOnInput
            ).sanitized()
            _appearance.value = loadedAppearance

            // One-time migration from legacy dock_slot ONLY if overlay_y_fraction is absent and dock_slot exists.
            // Fresh installs default to FreeEdgePosition(isRightEdge = true, yFraction = 0.62f).
            val loadedPos = when {
                p.contains(KEY_Y_FRACTION) -> FreeEdgePosition(
                    isRightEdge = p.getBoolean(KEY_IS_RIGHT_EDGE, true),
                    yFraction = p.getFloat(KEY_Y_FRACTION, FreeEdgePosition.DEFAULT_Y_FRACTION)
                ).sanitized()
                p.contains(KEY_DOCK_SLOT) -> {
                    val migrated = FreeEdgePosition.fromLegacyDockSlotKey(p.getString(KEY_DOCK_SLOT, null))
                    p.edit()
                        .putBoolean(KEY_IS_RIGHT_EDGE, migrated.isRightEdge)
                        .putFloat(KEY_Y_FRACTION, migrated.yFraction)
                        .apply()
                    migrated
                }
                else -> FreeEdgePosition.Default
            }
            _freeEdgePosition.value = loadedPos

            val now = System.currentTimeMillis()
            val persistedSnooze = p.getLong(KEY_SNOOZE_UNTIL_MS, 0L)
            snoozeState.hydrate(persistedSnooze, now)
            val activeSnooze = snoozeState.snoozeUntilEpochMs.value
            _snoozeUntilMs.value = activeSnooze
            if (persistedSnooze > 0L && activeSnooze == 0L) {
                p.edit().putLong(KEY_SNOOZE_UNTIL_MS, 0L).apply()
            }

            val legacyClean = readCleanBooleanSafe(p)
            val styleMode = p.getString(KEY_CLEAN_STYLE_MODE, null)?.takeIf { it.isNotBlank() }
                ?: if (legacyClean) "clean" else "verbatim"
            _cleanStyleMode.value = styleMode

            _dictionary.value = parseDictionaryJson(p.getString(KEY_DICTIONARY_JSON, null))
            _snippets.value = parseSnippetsJson(p.getString(KEY_SNIPPETS_JSON, null))

            prefsHydrated = true
        }
    }

    private fun readCleanBooleanSafe(p: SharedPreferences): Boolean = try {
        p.getBoolean(KEY_CLEAN_STYLE, true)
    } catch (_: ClassCastException) {
        true
    }

    @Volatile private var vaultLoaded = false

    fun init(context: Context) {
        // Round 2 speed fix: vault file was re-read+parsed on the main thread on
        // every service/accessibility (re)connect, delaying the floating bubble.
        if (vaultLoaded) { ensurePrefsHydrated(context); return }
        ensurePrefsHydrated(context)
        val f = vaultFile(context)
        if (!f.isFile) {
            _entries.value = emptyList()
            vaultLoaded = true
            applyRetention(context)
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
        vaultLoaded = true
        applyRetention(context)
    }

    fun addEntry(
        context: Context,
        text: String,
        durationSec: Double,
        elapsedSec: Double,
        modelId: String,
        audioPath: String?
    ): AndroidDictationEntry {
        ensurePrefsHydrated(context)
        val item = AndroidDictationEntry(
            id = UUID.randomUUID().toString(),
            text = text,
            timestampMs = System.currentTimeMillis(),
            durationSec = durationSec,
            elapsedSec = elapsedSec,
            modelId = modelId,
            audioPath = audioPath
        )
        val kept = _entries.value.take(199)
        _entries.value.drop(199).forEach { it.audioPath?.let { path -> File(path).delete() } }
        val next = listOf(item) + kept
        _entries.value = next
        persist(context, next)
        applyRetention(context)
        return item
    }

    // =========================================================================
    // Round 9: history & storage retention
    // =========================================================================

    fun isRetentionAgeEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_RET_AGE_ENABLED, false)
    fun setRetentionAgeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_RET_AGE_ENABLED, enabled).apply()
        if (enabled) applyRetention(context)
    }
    fun getRetentionAgeDays(context: Context): Int =
        prefs(context).getInt(KEY_RET_AGE_DAYS, 30).coerceIn(1, 365)
    fun setRetentionAgeDays(context: Context, days: Int) {
        prefs(context).edit().putInt(KEY_RET_AGE_DAYS, days.coerceIn(1, 365)).apply()
        if (isRetentionAgeEnabled(context)) applyRetention(context)
    }

    fun isRetentionSizeEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_RET_SIZE_ENABLED, false)
    fun setRetentionSizeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_RET_SIZE_ENABLED, enabled).apply()
        if (enabled) applyRetention(context)
    }
    fun getRetentionSizeMb(context: Context): Int =
        prefs(context).getInt(KEY_RET_SIZE_MB, 200).coerceIn(10, 2000)
    fun setRetentionSizeMb(context: Context, mb: Int) {
        prefs(context).edit().putInt(KEY_RET_SIZE_MB, mb.coerceIn(10, 2000)).apply()
        if (isRetentionSizeEnabled(context)) applyRetention(context)
    }

    fun isRetentionCountEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_RET_COUNT_ENABLED, false)
    fun setRetentionCountEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_RET_COUNT_ENABLED, enabled).apply()
        if (enabled) applyRetention(context)
    }
    fun getRetentionCountMax(context: Context): Int =
        prefs(context).getInt(KEY_RET_COUNT_MAX, 200).coerceIn(5, 200)
    fun setRetentionCountMax(context: Context, max: Int) {
        prefs(context).edit().putInt(KEY_RET_COUNT_MAX, max.coerceIn(5, 200)).apply()
        if (isRetentionCountEnabled(context)) applyRetention(context)
    }

    /** Total bytes of history audio + vault file, and entry count. */
    fun historyStats(context: Context): Pair<Long, Int> {
        var bytes = 0L
        recordingsDir(context).listFiles()?.forEach { if (it.isFile) bytes += it.length() }
        val vf = vaultFile(context)
        if (vf.isFile) bytes += vf.length()
        return bytes to _entries.value.size
    }

    /**
     * Applies enabled retention rules (age, then count, then size; oldest
     * first) and deletes orphan WAVs not referenced by any entry. Entries
     * are newest-first. Never touches models, dictionary or settings.
     */
    fun applyRetention(context: Context) {
        try {
            var list = _entries.value
            val removed = ArrayList<AndroidDictationEntry>()
            if (isRetentionAgeEnabled(context)) {
                val cutoff = System.currentTimeMillis() -
                    getRetentionAgeDays(context).toLong() * 24L * 60L * 60L * 1000L
                val (keep, drop) = list.partition { it.timestampMs >= cutoff }
                removed += drop; list = keep
            }
            if (isRetentionCountEnabled(context)) {
                val max = getRetentionCountMax(context)
                if (list.size > max) {
                    removed += list.drop(max); list = list.take(max)
                }
            }
            if (isRetentionSizeEnabled(context)) {
                val limit = getRetentionSizeMb(context).toLong() * 1024L * 1024L
                fun total(entries: List<AndroidDictationEntry>): Long =
                    entries.sumOf { e -> e.audioPath?.let { File(it).takeIf { f -> f.isFile }?.length() ?: 0L } ?: 0L }
                while (list.isNotEmpty() && total(list) > limit) {
                    removed += list.last(); list = list.dropLast(1)
                }
            }
            if (removed.isNotEmpty()) {
                removed.forEach { it.audioPath?.let { path -> File(path).delete() } }
                _entries.value = list
                persist(context, list)
                Log.i("SawtRetention", "removed=${removed.size} kept=${list.size}")
            }
            // Orphan WAV cleanup: files in recordingsDir with no entry.
            val referenced = _entries.value.mapNotNull { it.audioPath }.toSet()
            recordingsDir(context).listFiles()?.forEach { f ->
                if (f.isFile && f.absolutePath !in referenced) f.delete()
            }
        } catch (_: Throwable) {}
    }

    /** Clears all history entries and their audio. Models/dictionary/settings untouched. */
    fun clearAllHistory(context: Context) {
        _entries.value.forEach { it.audioPath?.let { path -> File(path).delete() } }
        _entries.value = emptyList()
        persist(context, emptyList())
        recordingsDir(context).listFiles()?.forEach { if (it.isFile) it.delete() }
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
        try {
            vaultFile(context).writeText(arr.toString())
        } catch (_: Throwable) {}
    }

    // =========================================================================
    // Legacy Preference Accessors (100% Preserved Names & Types)
    // =========================================================================

    fun getActiveModel(context: Context): String =
        prefs(context).getString(KEY_ACTIVE_MODEL, "nano-q4") ?: "nano-q4"

    fun setActiveModel(context: Context, modelId: String) {
        prefs(context).edit().putString(KEY_ACTIVE_MODEL, modelId).apply()
    }

    fun getLanguage(context: Context): String =
        prefs(context).getString(KEY_LANGUAGE, "auto") ?: "auto"

    fun setLanguage(context: Context, lang: String) {
        prefs(context).edit().putString(KEY_LANGUAGE, lang).apply()
    }

    fun isCleanStyle(context: Context): Boolean =
        readCleanBooleanSafe(prefs(context))

    fun setCleanStyle(context: Context, clean: Boolean) {
        ensurePrefsHydrated(context)
        val mode = if (clean) "clean" else "verbatim"
        prefs(context).edit()
            .putBoolean(KEY_CLEAN_STYLE, clean)
            .putString(KEY_CLEAN_STYLE_MODE, mode)
            .apply()
        _cleanStyleMode.value = mode
    }

    fun getCleanStyleMode(context: Context): String {
        ensurePrefsHydrated(context)
        return _cleanStyleMode.value
    }

    fun setCleanStyleMode(context: Context, mode: String) {
        ensurePrefsHydrated(context)
        val norm = mode.trim().lowercase().ifBlank { "clean" }
        val isClean = norm !in setOf("verbatim", "raw", "off", "false", "none", "exact")
        prefs(context).edit()
            .putString(KEY_CLEAN_STYLE_MODE, norm)
            .putBoolean(KEY_CLEAN_STYLE, isClean)
            .apply()
        _cleanStyleMode.value = norm
    }

    fun getUiLang(context: Context): String =
        prefs(context).getString(KEY_UI_LANG, "ar") ?: "ar"

    fun setUiLang(context: Context, lang: String) {
        prefs(context).edit().putString(KEY_UI_LANG, lang).apply()
    }

    @Deprecated("Replaced by getFreeEdgePosition in v1.6.0; kept for MainActivity compatibility until M2")
    @Suppress("DEPRECATION")
    fun getDockSlot(context: Context): DockSlot {
        val k = prefs(context).getString(KEY_DOCK_SLOT, DockSlot.RIGHT_MID.key)
        return DockSlot.fromKey(k)
    }

    @Deprecated("Replaced by setFreeEdgePosition in v1.6.0; kept for MainActivity compatibility until M2")
    @Suppress("DEPRECATION")
    fun setDockSlot(context: Context, slot: DockSlot) {
        ensurePrefsHydrated(context)
        prefs(context).edit().putString(KEY_DOCK_SLOT, slot.key).apply()
        _dockSlot.value = slot
        setFreeEdgePosition(context, FreeEdgePosition.fromLegacyDockSlot(slot))
    }

    fun isSoundCuesEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SOUND_CUES, true)

    fun setSoundCuesEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SOUND_CUES, enabled).apply()
    }

    fun isAutoShowOnInput(context: Context): Boolean {
        ensurePrefsHydrated(context)
        return _autoShowOnInput.value
    }

    fun setAutoShowOnInput(context: Context, enabled: Boolean) {
        ensurePrefsHydrated(context)
        prefs(context).edit().putBoolean(KEY_AUTO_SHOW_ON_INPUT, enabled).apply()
        _autoShowOnInput.value = enabled
        _appearance.value = _appearance.value.copy(showOnlyOnInput = enabled)
    }

    fun isHapticsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_HAPTICS, true)

    fun setHapticsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_HAPTICS, enabled).apply()
    }

    // =========================================================================
    // Ahmad features: noise isolation + fixed notice text
    // =========================================================================

    fun isNoiseIsolationEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NOISE_ISOLATION, true)

    fun setNoiseIsolationEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_NOISE_ISOLATION, enabled).apply()
    }

    /** Telecom self-managed call simulation during dictation (Mic mode attempt). Default ON. */
    fun isCallSimulationEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CALL_SIMULATION, true)

    fun setCallSimulationEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_CALL_SIMULATION, enabled).apply()
    }

    /** Show the Undo button after insertion. Default ON (previous behaviour). */
    fun isUndoEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_UNDO_ENABLED, true)

    fun setUndoEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_UNDO_ENABLED, enabled).apply()
    }

    /** Undo button visibility in seconds, 1..10. Default 4.5 (previous fixed value). */
    fun getUndoDurationSec(context: Context): Float =
        prefs(context).getFloat(KEY_UNDO_DURATION_SEC, 4.5f).coerceIn(1f, 10f)

    fun setUndoDurationSec(context: Context, seconds: Float) {
        prefs(context).edit().putFloat(KEY_UNDO_DURATION_SEC, seconds.coerceIn(1f, 10f)).apply()
    }

    fun isNoticeEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NOTICE_ENABLED, true)

    fun setNoticeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_NOTICE_ENABLED, enabled).apply()
    }

    /** Arabic notice text (legacy key: existing user text migrates untouched). */
    fun getNoticeTextAr(context: Context): String =
        prefs(context).getString(KEY_NOTICE_TEXT, DEFAULT_NOTICE_TEXT) ?: DEFAULT_NOTICE_TEXT

    fun getNoticeTextEn(context: Context): String =
        prefs(context).getString(KEY_NOTICE_TEXT_EN, DEFAULT_NOTICE_TEXT_EN) ?: DEFAULT_NOTICE_TEXT_EN

    fun getNoticeTextForLang(context: Context, lang: String): String =
        if (lang == "en") getNoticeTextEn(context) else getNoticeTextAr(context)

    fun setNoticeTextForLang(context: Context, lang: String, text: String) {
        prefs(context).edit()
            .putString(if (lang == "en") KEY_NOTICE_TEXT_EN else KEY_NOTICE_TEXT, text)
            .apply()
    }

    /** Reset one language's notice to its default; the other is untouched. */
    fun resetNoticeTextForLang(context: Context, lang: String): String {
        val def = if (lang == "en") DEFAULT_NOTICE_TEXT_EN else DEFAULT_NOTICE_TEXT
        setNoticeTextForLang(context, lang, def)
        return def
    }

    /** "follow" (default: app UI language) | "ar" | "en". */
    fun getNoticeLangMode(context: Context): String =
        when (prefs(context).getString(KEY_NOTICE_LANG_MODE, "follow")) {
            "ar" -> "ar"
            "en" -> "en"
            else -> "follow"
        }

    fun setNoticeLangMode(context: Context, mode: String) {
        prefs(context).edit()
            .putString(KEY_NOTICE_LANG_MODE, if (mode == "ar" || mode == "en") mode else "follow")
            .apply()
    }

    /** Effective notice language: selector mode, else current app UI language. */
    fun resolvedNoticeLang(context: Context): String =
        when (val mode = getNoticeLangMode(context)) {
            "ar", "en" -> mode
            else -> if (getUiLang(context) == "en") "en" else "ar"
        }

    /** Notice text in the effective language (all output paths use this). */
    fun getNoticeText(context: Context): String =
        getNoticeTextForLang(context, resolvedNoticeLang(context))

    fun setNoticeText(context: Context, text: String) {
        setNoticeTextForLang(context, resolvedNoticeLang(context), text)
    }

    /** "top" (default) or "bottom". */
    fun getNoticePosition(context: Context): String =
        if (prefs(context).getString(KEY_NOTICE_POSITION, "top") == "bottom") "bottom" else "top"

    fun setNoticePosition(context: Context, position: String) {
        prefs(context).edit()
            .putString(KEY_NOTICE_POSITION, if (position == "bottom") "bottom" else "top")
            .apply()
    }

    /**
     * Attaches the fixed notice to a dictated text for OUTPUT (insert / copy / share).
     * History entries stay clean; this is applied only at output time.
     * Idempotent: text already containing the notice is returned unchanged.
     */
    /** "blacklist" (default: notice everywhere except selected) or "whitelist" (only selected). */
    fun getNoticeAppMode(context: Context): String =
        if (prefs(context).getString(KEY_NOTICE_APP_MODE, "blacklist") == "whitelist") "whitelist" else "blacklist"

    fun setNoticeAppMode(context: Context, mode: String) {
        prefs(context).edit()
            .putString(KEY_NOTICE_APP_MODE, if (mode == "whitelist") "whitelist" else "blacklist")
            .apply()
    }

    fun getNoticeApps(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_NOTICE_APPS, emptySet())?.toSet() ?: emptySet()

    fun setNoticeAppSelected(context: Context, pkg: String, selected: Boolean) {
        val cur = getNoticeApps(context).toMutableSet()
        if (selected) cur.add(pkg) else cur.remove(pkg)
        prefs(context).edit().putStringSet(KEY_NOTICE_APPS, cur).apply()
    }

    /** Attach notice on manual copy/share (destination app unknown). Default ON. */
    fun isNoticeOnCopy(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NOTICE_ON_COPY, true)

    fun setNoticeOnCopy(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_NOTICE_ON_COPY, enabled).apply()
    }

    /**
     * Per-app rule: copy path uses the copy toggle; insert path uses
     * whitelist/blacklist against [targetPackage]; unknown target falls
     * back to the copy toggle.
     */
    fun shouldAttachNotice(context: Context, targetPackage: String?, isCopy: Boolean): Boolean {
        if (!isNoticeEnabled(context)) return false
        if (isCopy || targetPackage.isNullOrBlank()) return isNoticeOnCopy(context)
        val selected = getNoticeApps(context).contains(targetPackage)
        return if (getNoticeAppMode(context) == "whitelist") selected else !selected
    }

    /** Normalize for notice matching: strip bidi marks, collapse whitespace. */
    private fun normalizeForNoticeMatch(s: String): String =
        s.replace(Regex("[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

    /**
     * Round 4 dedupe: is the configured notice already present in the target
     * field's existing text? Normalized containment; very long fields are
     * checked at head + tail (notice sits at top or bottom). Null/unreadable
     * field returns false (fail open: notice attaches as before).
     */
    fun isNoticeAlreadyInField(context: Context, fieldText: String?): Boolean {
        if (fieldText.isNullOrBlank()) return false
        // Round 5: match EITHER language's notice so switching notice
        // language mid-field never duplicates it in the second language.
        val notices = listOf(getNoticeTextAr(context), getNoticeTextEn(context))
            .map { normalizeForNoticeMatch(it) }
            .filter { it.isNotEmpty() }
            .distinct()
        if (notices.isEmpty()) return false
        val capped = if (fieldText.length > 20_000) {
            fieldText.substring(0, 10_000) + "\n" + fieldText.substring(fieldText.length - 10_000)
        } else {
            fieldText
        }
        val normalizedField = normalizeForNoticeMatch(capped)
        return notices.any { normalizedField.contains(it) }
    }

    fun applyNotice(
        context: Context,
        dictated: String,
        targetPackage: String? = null,
        isCopy: Boolean = false
    ): String = applyNoticeForInsert(context, dictated, targetPackage, isCopy, null).first

    /**
     * Insert-path notice with dedupe against the field's current text.
     * Returns output text + whether the notice was suppressed because it
     * already exists in the field (caller then paragraph-breaks the burst).
     * Copy path passes existingFieldText = null and is unchanged.
     */
    fun applyNoticeForInsert(
        context: Context,
        dictated: String,
        targetPackage: String? = null,
        isCopy: Boolean = false,
        existingFieldText: String? = null
    ): Pair<String, Boolean> {
        val body = dictated.trim()
        if (body.isEmpty() || !shouldAttachNotice(context, targetPackage, isCopy)) {
            return dictated to false
        }
        val notice = getNoticeText(context).trim()
        if (notice.isEmpty()) return dictated to false
        val normalizedBody = normalizeForNoticeMatch(body)
        val alreadyInBody = listOf(getNoticeTextAr(context), getNoticeTextEn(context))
            .map { normalizeForNoticeMatch(it) }
            .filter { it.isNotEmpty() }
            .any { normalizedBody.contains(it) }
        if (alreadyInBody) return dictated to false
        if (!isCopy && existingFieldText != null) {
            val present = isNoticeAlreadyInField(context, existingFieldText)
            // Privacy: log sizes/decision only, never field content.
            Log.i(
                "SawtNotice",
                "fieldChars=${existingFieldText.length} noticePresent=$present " +
                    if (present) "suppressed" else "attached"
            )
            if (present) return body to true
        }
        val out = if (getNoticePosition(context) == "bottom") {
            "$body\n\n$notice"
        } else {
            "$notice\n\n$body"
        }
        return out to false
    }

    // =========================================================================
    // Contract A — Overlay Appearance, Free Edge Position, Snooze & Vocabulary
    // =========================================================================

    fun getAppearance(context: Context): OverlayAppearance {
        ensurePrefsHydrated(context)
        return _appearance.value
    }

    fun setAppearance(context: Context, value: OverlayAppearance) {
        ensurePrefsHydrated(context)
        val clean = value.sanitized()
        prefs(context).edit()
            .putInt(KEY_BLUR_PERCENT, clean.blurPercent)
            .putInt(KEY_OPACITY_PERCENT, clean.opacityPercent)
            .putInt(KEY_REFRACTION_PERCENT, clean.refractionPercent)
            .putInt(KEY_BUBBLE_SIZE_DP, clean.bubbleSizeDp)
            .putBoolean(KEY_AUTO_SHRINK_ENABLED, clean.autoShrinkEnabled)
            .putString(KEY_AUTO_SHRINK_MODE, clean.autoShrinkMode.key)
            .putBoolean(KEY_SHRINK_IN_SEARCH, clean.shrinkInSearchFields)
            .putInt(KEY_IDLE_DIM_PERCENT, clean.idleDimPercent)
            .putString(KEY_GLASS_STYLE, clean.glassStyle.key)
            .putInt(KEY_SNOOZE_MINUTES, clean.snoozeMinutes)
            .putBoolean(KEY_AUTO_SHOW_ON_INPUT, clean.showOnlyOnInput)
            .apply()
        _appearance.value = clean
        _autoShowOnInput.value = clean.showOnlyOnInput
    }

    fun updateAppearance(
        context: Context,
        transform: (OverlayAppearance) -> OverlayAppearance
    ): OverlayAppearance {
        val next = transform(getAppearance(context)).sanitized()
        setAppearance(context, next)
        return next
    }

    fun resetAppearance(context: Context, resetPosition: Boolean = false) {
        setAppearance(context, OverlayAppearance.Default)
        if (resetPosition) {
            resetFreeEdgePosition(context)
        }
    }

    fun getFreeEdgePosition(context: Context): FreeEdgePosition {
        ensurePrefsHydrated(context)
        return _freeEdgePosition.value
    }

    fun setFreeEdgePosition(context: Context, position: FreeEdgePosition) {
        ensurePrefsHydrated(context)
        val clean = position.sanitized()
        prefs(context).edit()
            .putBoolean(KEY_IS_RIGHT_EDGE, clean.isRightEdge)
            .putFloat(KEY_Y_FRACTION, clean.yFraction)
            .apply()
        _freeEdgePosition.value = clean
    }

    fun resetFreeEdgePosition(context: Context) {
        setFreeEdgePosition(context, FreeEdgePosition.Default)
    }

    fun startSnooze(
        context: Context,
        durationMinutes: Int = getAppearance(context).snoozeMinutes,
        nowMs: Long = System.currentTimeMillis()
    ): Long {
        ensurePrefsHydrated(context)
        val until = snoozeState.startSnooze(durationMinutes, nowMs)
        prefs(context).edit().putLong(KEY_SNOOZE_UNTIL_MS, until).apply()
        _snoozeUntilMs.value = until
        return until
    }

    fun endSnooze(context: Context) {
        ensurePrefsHydrated(context)
        snoozeState.endSnooze()
        prefs(context).edit().putLong(KEY_SNOOZE_UNTIL_MS, 0L).apply()
        _snoozeUntilMs.value = 0L
    }

    fun isSnoozed(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        ensurePrefsHydrated(context)
        val active = snoozeState.isSnoozed(nowMs)
        if (!active && _snoozeUntilMs.value > 0L) {
            snoozeState.endSnooze()
            _snoozeUntilMs.value = 0L
            prefs(context).edit().putLong(KEY_SNOOZE_UNTIL_MS, 0L).apply()
        }
        return active
    }

    fun isSnoozed(nowMs: Long = System.currentTimeMillis()): Boolean =
        snoozeState.isSnoozed(nowMs)

    fun remainingSnoozeSeconds(context: Context, nowMs: Long = System.currentTimeMillis()): Long {
        ensurePrefsHydrated(context)
        return snoozeState.remainingSeconds(nowMs)
    }

    fun remainingSeconds(nowMs: Long = System.currentTimeMillis()): Long =
        snoozeState.remainingSeconds(nowMs)

    fun remainingSnoozeMinutesCeil(context: Context, nowMs: Long = System.currentTimeMillis()): Int {
        ensurePrefsHydrated(context)
        return snoozeState.remainingMinutesCeil(nowMs)
    }

    fun getDictionary(context: Context): List<DictionaryEntry> {
        ensurePrefsHydrated(context)
        return _dictionary.value
    }

    fun setDictionary(context: Context, items: List<DictionaryEntry>) {
        ensurePrefsHydrated(context)
        val normalized = items
            .filter { it.spoken.isNotBlank() && it.replacement.isNotBlank() }
            .map { item ->
                item.copy(
                    id = item.id.ifBlank { UUID.randomUUID().toString() },
                    spoken = item.spoken.trim(),
                    replacement = item.replacement.trim()
                )
            }
        val arr = JSONArray()
        for (item in normalized) {
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("spoken", item.spoken)
                    put("replacement", item.replacement)
                }
            )
        }
        prefs(context).edit().putString(KEY_DICTIONARY_JSON, arr.toString()).apply()
        _dictionary.value = normalized
    }

    fun upsertDictionaryEntry(context: Context, entry: DictionaryEntry) {
        ensurePrefsHydrated(context)
        if (entry.spoken.isBlank() || entry.replacement.isBlank()) return
        val id = entry.id.ifBlank { UUID.randomUUID().toString() }
        val cleanEntry = entry.copy(id = id, spoken = entry.spoken.trim(), replacement = entry.replacement.trim())
        val existing = _dictionary.value
        val next = if (existing.any { it.id == id }) {
            existing.map { if (it.id == id) cleanEntry else it }
        } else {
            listOf(cleanEntry) + existing
        }
        setDictionary(context, next)
    }

    fun deleteDictionaryEntry(context: Context, id: String) {
        ensurePrefsHydrated(context)
        setDictionary(context, _dictionary.value.filterNot { it.id == id })
    }

    fun getSnippets(context: Context): List<VoiceSnippet> {
        ensurePrefsHydrated(context)
        return _snippets.value
    }

    fun setSnippets(context: Context, items: List<VoiceSnippet>) {
        ensurePrefsHydrated(context)
        val normalized = items
            .filter { it.trigger.isNotBlank() && it.expansion.isNotBlank() }
            .map { item ->
                item.copy(
                    id = item.id.ifBlank { UUID.randomUUID().toString() },
                    trigger = item.trigger.trim(),
                    expansion = item.expansion.trim()
                )
            }
        val arr = JSONArray()
        for (item in normalized) {
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("trigger", item.trigger)
                    put("expansion", item.expansion)
                }
            )
        }
        prefs(context).edit().putString(KEY_SNIPPETS_JSON, arr.toString()).apply()
        _snippets.value = normalized
    }

    fun upsertSnippet(context: Context, snippet: VoiceSnippet) {
        ensurePrefsHydrated(context)
        if (snippet.trigger.isBlank() || snippet.expansion.isBlank()) return
        val id = snippet.id.ifBlank { UUID.randomUUID().toString() }
        val cleanSnippet = snippet.copy(id = id, trigger = snippet.trigger.trim(), expansion = snippet.expansion.trim())
        val existing = _snippets.value
        val next = if (existing.any { it.id == id }) {
            existing.map { if (it.id == id) cleanSnippet else it }
        } else {
            listOf(cleanSnippet) + existing
        }
        setSnippets(context, next)
    }

    fun deleteSnippet(context: Context, id: String) {
        ensurePrefsHydrated(context)
        setSnippets(context, _snippets.value.filterNot { it.id == id })
    }

    private fun parseDictionaryJson(raw: String?): List<DictionaryEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<DictionaryEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val spoken = o.optString("spoken", "").trim()
                val replacement = o.optString("replacement", "").trim()
                if (spoken.isNotEmpty() && replacement.isNotEmpty()) {
                    list.add(
                        DictionaryEntry(
                            id = o.optString("id", "").ifBlank { UUID.randomUUID().toString() },
                            spoken = spoken,
                            replacement = replacement
                        )
                    )
                }
            }
            list
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun parseSnippetsJson(raw: String?): List<VoiceSnippet> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<VoiceSnippet>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val trigger = o.optString("trigger", "").trim()
                val expansion = o.optString("expansion", "").trim()
                if (trigger.isNotEmpty() && expansion.isNotEmpty()) {
                    list.add(
                        VoiceSnippet(
                            id = o.optString("id", "").ifBlank { UUID.randomUUID().toString() },
                            trigger = trigger,
                            expansion = expansion
                        )
                    )
                }
            }
            list
        } catch (_: Throwable) {
            emptyList()
        }
    }
}
