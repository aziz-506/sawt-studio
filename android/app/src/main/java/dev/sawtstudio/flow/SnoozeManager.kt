package dev.sawtstudio.flow

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import kotlin.math.sqrt

/**
 * Contract A — Pure-Kotlin 15-minute (configurable) Sleep/Snooze state machine.
 * Zero android.* imports for deterministic JVM unit tests.
 */
class SnoozeState(initialUntilEpochMs: Long = 0L) {
    private val _snoozeUntilEpochMs = MutableStateFlow(initialUntilEpochMs.coerceAtLeast(0L))
    val snoozeUntilEpochMs: StateFlow<Long> = _snoozeUntilEpochMs

    fun startSnooze(
        durationMinutes: Int = OverlayAppearance.DEFAULT_SNOOZE_MINUTES,
        nowMs: Long = System.currentTimeMillis()
    ): Long {
        if (durationMinutes <= 0) {
            _snoozeUntilEpochMs.value = 0L
            return 0L
        }
        val addMs = durationMinutes.toLong() * 60_000L
        val baseNow = nowMs.coerceAtLeast(0L)
        val until = if (baseNow > Long.MAX_VALUE - addMs) Long.MAX_VALUE else baseNow + addMs
        _snoozeUntilEpochMs.value = until
        return until
    }

    fun endSnooze() {
        _snoozeUntilEpochMs.value = 0L
    }

    /** Hydrates persisted snooze deadline on cold start, clearing negative or expired deadlines automatically. */
    fun hydrate(persistedUntilEpochMs: Long, nowMs: Long = System.currentTimeMillis()) {
        _snoozeUntilEpochMs.value = if (persistedUntilEpochMs > 0L && persistedUntilEpochMs > nowMs) {
            persistedUntilEpochMs
        } else {
            0L
        }
    }

    fun isSnoozed(nowMs: Long = System.currentTimeMillis()): Boolean {
        val until = _snoozeUntilEpochMs.value
        return until > 0L && nowMs < until
    }

    fun remainingSeconds(nowMs: Long = System.currentTimeMillis()): Long {
        val until = _snoozeUntilEpochMs.value
        if (until <= 0L || nowMs >= until) return 0L
        val diffMs = if (nowMs < 0L && until > Long.MAX_VALUE + nowMs) {
            Long.MAX_VALUE
        } else {
            until - nowMs
        }
        return ((diffMs - 1L) / 1_000L) + 1L
    }

    fun remainingMinutesCeil(nowMs: Long = System.currentTimeMillis()): Int {
        val secs = remainingSeconds(nowMs)
        if (secs <= 0L) return 0
        return (((secs - 1L) / 60L) + 1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    fun formatCountdown(nowMs: Long = System.currentTimeMillis()): String {
        val secs = remainingSeconds(nowMs)
        val mins = secs / 60L
        val remSecs = secs % 60L
        return String.format(Locale.US, "%02d:%02d", mins, remSecs)
    }

    fun canAutoStartOverlay(nowMs: Long = System.currentTimeMillis()): Boolean = !isSnoozed(nowMs)
}

/**
 * Pure-Kotlin accelerometer double-shake detector (2 firm shakes within 1.2s).
 * Guards against resting gravity, single-jolt rebound ringing, continuous vibration,
 * locked screens, and restricted banking/sensitive apps.
 */
class DoubleShakeDetector(
    private val gForceThreshold: Float = 2.35f,
    private val rearmGThreshold: Float = 1.60f,
    private val minShakeSpacingMs: Long = 220L,
    private val doubleShakeWindowMs: Long = 1_200L,
    private val triggerCooldownMs: Long = 1_500L
) {
    private var hasFirstShake: Boolean = false
    private var firstShakeMs: Long = 0L
    private var lastHighGMs: Long = 0L
    private var hasLastTimestamp: Boolean = false
    private var lastTimestampMs: Long = 0L
    private var inValley: Boolean = false
    private var valleyStartMs: Long = 0L
    private var armedForSecondShake: Boolean = false
    private var sawIntermediateAboveRearm: Boolean = false
    private var hasCooldown: Boolean = false
    private var cooldownUntilMs: Long = 0L

    private fun clearFirstShake() {
        hasFirstShake = false
        firstShakeMs = 0L
        inValley = false
        valleyStartMs = 0L
        armedForSecondShake = false
        sawIntermediateAboveRearm = false
    }

    fun reset() {
        clearFirstShake()
        lastHighGMs = 0L
        hasLastTimestamp = false
        lastTimestampMs = 0L
        hasCooldown = false
        cooldownUntilMs = 0L
    }

    private fun safeDiff(laterMs: Long, earlierMs: Long): Long {
        if (laterMs >= 0L && earlierMs < 0L && laterMs > Long.MAX_VALUE + earlierMs) {
            return Long.MAX_VALUE
        }
        if (laterMs < 0L && earlierMs >= 0L && laterMs < Long.MIN_VALUE + earlierMs) {
            return Long.MIN_VALUE
        }
        return laterMs - earlierMs
    }

    fun onAcceleration(
        ax: Float,
        ay: Float,
        az: Float,
        timestampMs: Long,
        isScreenLocked: Boolean = false,
        isRestrictedBankingApp: Boolean = false
    ): Boolean {
        if (hasLastTimestamp && timestampMs < lastTimestampMs) {
            if (safeDiff(lastTimestampMs, timestampMs) > triggerCooldownMs) {
                // Backwards clock jump: recover cleanly instead of getting trapped in cooldown
                reset()
            } else {
                // Minor out-of-order sample: ignore without corrupting lastHighGMs/state
                return false
            }
        }
        hasLastTimestamp = true
        lastTimestampMs = timestampMs

        if (isScreenLocked || isRestrictedBankingApp) {
            clearFirstShake()
            return false
        }

        if (hasCooldown) {
            if (timestampMs < cooldownUntilMs) {
                return false
            }
            hasCooldown = false
        }

        val magnitude = sqrt((ax * ax + ay * ay + az * az).toDouble()).toFloat()
        val gForce = magnitude / EARTH_GRAVITY
        if (gForce.isNaN() || gForce.isInfinite()) {
            return false
        }

        if (gForce < gForceThreshold) {
            if (hasFirstShake) {
                if (safeDiff(timestampMs, firstShakeMs) > doubleShakeWindowMs) {
                    clearFirstShake()
                } else if (gForce <= rearmGThreshold) {
                    if (!inValley) {
                        inValley = true
                        valleyStartMs = timestampMs
                    }
                    if (safeDiff(timestampMs, valleyStartMs) >= MIN_VALLEY_DURATION_MS) {
                        armedForSecondShake = true
                    }
                } else {
                    if (inValley && safeDiff(timestampMs, valleyStartMs) >= MIN_VALLEY_DURATION_MS) {
                        armedForSecondShake = true
                    }
                    inValley = false
                    sawIntermediateAboveRearm = true
                }
            }
            return false
        }

        // High-G spike detected
        if (!hasFirstShake) {
            hasFirstShake = true
            firstShakeMs = timestampMs
            lastHighGMs = timestampMs
            inValley = false
            valleyStartMs = 0L
            armedForSecondShake = false
            sawIntermediateAboveRearm = false
            return false
        }

        val sinceFirst = safeDiff(timestampMs, firstShakeMs)
        val sinceLastHigh = safeDiff(timestampMs, lastHighGMs)

        if (sinceFirst > doubleShakeWindowMs) {
            hasFirstShake = true
            firstShakeMs = timestampMs
            lastHighGMs = timestampMs
            inValley = false
            valleyStartMs = 0L
            armedForSecondShake = false
            sawIntermediateAboveRearm = false
            return false
        }

        if (sinceFirst < minShakeSpacingMs) {
            // Rebound inside < 220ms: clear any brief dip and advance lastHighGMs
            inValley = false
            valleyStartMs = 0L
            armedForSecondShake = false
            lastHighGMs = timestampMs
            return false
        }

        val hasRealValley = armedForSecondShake ||
            (inValley && safeDiff(timestampMs, valleyStartMs) >= MIN_VALLEY_DURATION_MS) ||
            (!sawIntermediateAboveRearm && !inValley && sinceLastHigh >= minShakeSpacingMs)

        if (hasRealValley) {
            clearFirstShake()
            lastHighGMs = timestampMs
            cooldownUntilMs = if (timestampMs > Long.MAX_VALUE - triggerCooldownMs) {
                Long.MAX_VALUE
            } else {
                timestampMs + triggerCooldownMs
            }
            hasCooldown = true
            return true
        }

        // Continuous or high-frequency AC vibration without a genuine deceleration valley
        inValley = false
        valleyStartMs = 0L
        armedForSecondShake = false
        lastHighGMs = timestampMs
        return false
    }

    companion object {
        const val EARTH_GRAVITY = 9.80665f
        private const val MIN_VALLEY_DURATION_MS = 80L
    }
}

/**
 * Unified pure-Kotlin sensitive, banking, and search-field classifier shared by
 * SawtAccessibilityService and FloatingPillService (zero android.* imports).
 */
object AccessibilityFieldClassifier {
    // Inline integer constants matching android.text.InputType
    const val TYPE_MASK_CLASS = 0x0000000F
    const val TYPE_MASK_VARIATION = 0x00000FF0
    const val TYPE_CLASS_TEXT = 0x00000001
    const val TYPE_CLASS_NUMBER = 0x00000002
    const val TYPE_CLASS_PHONE = 0x00000003
    const val TYPE_TEXT_VARIATION_URI = 0x00000010
    const val TYPE_TEXT_VARIATION_PASSWORD = 0x00000080
    const val TYPE_TEXT_VARIATION_VISIBLE_PASSWORD = 0x00000090
    const val TYPE_TEXT_VARIATION_FILTER = 0x000000B0
    const val TYPE_TEXT_VARIATION_WEB_PASSWORD = 0x000000E0

    private val CAMEL_BOUNDARY_REGEX = Regex(
        "(?<=[a-z])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])|(?<=[a-zA-Z])(?=[0-9])|(?<=[0-9])(?=[a-zA-Z])"
    )
    private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")

    // Substring matches safe against false positives on mainstream chat/social/browser/utility apps
    private val BANKING_SUBSTRINGS = listOf(
        // Saudi & Gulf banks, fintechs, wallets & national ID auth
        "alrajhi", "alahli", "alinma", "riyadbank", "albilad", "bankalbilad",
        "alawwal", "alfransi", "aljazira", "stcpay", "stcbank", "urpay",
        "madapay", "sa.mada", "com.mada", "com.snb", "sa.com.snb", "com.ncb",
        "com.anb", "sa.com.anb", "com.bsf", "sa.com.bsf", "com.baj",
        "nafath", "absher", "sa.gov.nic.myid", "sa.gov.moi.absher",
        "tamara", "tabby", "transferwise",
        // Global banks, payment apps & password managers
        "paypal", "samsungpass", "banking", "mobilebanking", "mobilebank",
        "netbank", "ebank", "mybank", "ibanking", "openbank", "revolut",
        "bankofamerica", "wellsfargo", "citibank", "barclays", "venmo",
        "cashapp", "authenticator", "authy", "bitwarden", "onepassword",
        "1password", "lastpass", "dashlane", "keepass", "walletnfcrel"
    )

    // Exact dot-segment matches for short brand tokens so mainstream apps never false-positive
    private val BANKING_EXACT_SEGMENTS = setOf(
        "snb", "ncb", "anb", "bsf", "baj", "sabb", "d360", "tiqmo", "barq", "meem",
        "mada", "spay", "gpay", "chase", "hsbc", "monzo", "wise",
        "bank", "banking", "wallet", "pay"
    )

    private val SENSITIVE_SINGLE_TOKENS = setOf(
        "otp", "pin", "pincode", "cvv", "cvc", "ccv",
        "passcode", "password", "passwd", "pwd", "passphrase",
        "secret", "mfa", "totp", "iban", "ssn", "iqama", "absher"
    )

    private val SENSITIVE_PHRASES = listOf(
        "pin code", "security code", "verification code", "verify code",
        "auth code", "card number", "credit card", "debit card",
        "exp date", "expiry date", "national id", "one time"
    )

    // Normalized Arabic cues (diacritics/tatweel stripped, alef folded to ا, ة -> ه, ى -> ي)
    private val SENSITIVE_ARABIC_CUES = listOf(
        "كلمه المرور", "كلمه السر", "الرقم السري", "رمز التحقق",
        "رمز التفعيل", "رمز الامان", "رقم البطاقه",
        "رقم الهويه", "رقم الاقامه", "الايبان", "ايبان"
    )

    private val BROWSER_PACKAGES = setOf(
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev",
        "com.chrome.canary",
        "com.sec.android.app.sbrowser",
        "com.sec.android.app.sbrowser.beta",
        "org.mozilla.firefox",
        "org.mozilla.firefox_beta",
        "org.mozilla.fenix",
        "org.mozilla.focus",
        "com.microsoft.emmx",
        "com.microsoft.emmx.beta",
        "com.brave.browser",
        "com.opera.browser",
        "com.opera.mini.native",
        "com.opera.gx",
        "com.vivaldi.browser",
        "com.duckduckgo.mobile.android",
        "com.kiwibrowser.browser"
    )

    private val URL_BAR_VIEW_IDS = setOf(
        "url_bar",
        "url_bar_title",
        "location_bar",
        "location_bar_edit_text",
        "toolbar_edit_url",
        "mozac_browser_toolbar_edit_url_view",
        "url_edit_text",
        "url_field",
        "address_bar",
        "omnibox",
        "omnibox_text_input",
        "search_or_url",
        "url_input"
    )

    private val BROWSER_URL_HINTS = listOf(
        "url", "web address", "website", "عنوان ويب", "ابحث أو اكتب عنوان", "ابحث او اكتب عنوان", "اكتب عنوان"
    )

    fun isRestrictedBankingPackage(pkg: String?): Boolean {
        val p = pkg?.trim()?.lowercase() ?: return false
        if (p.isEmpty()) return false

        if (BANKING_SUBSTRINGS.any { p.contains(it) }) return true

        val segments = p.split('.')
        return segments.any { seg ->
            seg in BANKING_EXACT_SEGMENTS ||
                (seg.length > 6 && seg.endsWith("wallet"))
        }
    }

    fun isSensitiveField(
        isPassword: Boolean,
        inputType: Int,
        viewIdResourceName: String? = null,
        hintText: String? = null,
        contentDescription: String? = null,
        className: String? = null
    ): Boolean {
        if (isPassword) return true

        val inputClass = inputType and TYPE_MASK_CLASS
        val inputVariation = inputType and TYPE_MASK_VARIATION
        if (inputClass == TYPE_CLASS_TEXT && (
                inputVariation == TYPE_TEXT_VARIATION_PASSWORD ||
                    inputVariation == TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    inputVariation == TYPE_TEXT_VARIATION_WEB_PASSWORD
                )
        ) {
            return true
        }
        if (inputClass == TYPE_CLASS_NUMBER || inputClass == TYPE_CLASS_PHONE) {
            return true
        }

        val lowerClass = className?.lowercase().orEmpty()
        if (lowerClass.contains("pinview") || lowerClass.contains("otpview")) {
            return true
        }

        val idEntry = extractViewIdEntry(viewIdResourceName)
        val combinedEnglish = listOfNotNull(idEntry, hintText, contentDescription)
        for (raw in combinedEnglish) {
            if (raw.isBlank()) continue
            val tokens = tokenizeIdentifierAndText(raw)
            if (tokens.any { it in SENSITIVE_SINGLE_TOKENS }) return true
            if (tokens.size >= 2) {
                val joined = tokens.joinToString(" ")
                if (SENSITIVE_PHRASES.any { joined.contains(it) }) return true
            }
            val normArabic = normalizeArabicForCue(raw)
            if (SENSITIVE_ARABIC_CUES.any { normArabic.contains(it) }) return true
        }

        return false
    }

    fun isSearchField(
        inputType: Int,
        viewIdResourceName: String? = null,
        hintText: String? = null,
        contentDescription: String? = null,
        className: String? = null,
        packageName: String? = null,
        imeActionLabel: String? = null
    ): Boolean {
        val inputClass = inputType and TYPE_MASK_CLASS
        val inputVariation = inputType and TYPE_MASK_VARIATION

        // Step 1: Browser URL bar EXCLUSION FIRST
        if (inputClass == TYPE_CLASS_TEXT && inputVariation == TYPE_TEXT_VARIATION_URI) {
            return false
        }

        val rawIdEntry = extractViewIdEntry(viewIdResourceName)
        val idEntry = rawIdEntry?.lowercase().orEmpty()
        if (idEntry.isNotEmpty() && (idEntry in URL_BAR_VIEW_IDS || idEntry.contains("omnibar"))) {
            return false
        }

        val normPkg = packageName?.trim()?.lowercase().orEmpty()
        val isBrowser = normPkg in BROWSER_PACKAGES
        if (isBrowser) {
            if (idEntry.contains("url") || idEntry.contains("omnibox") || idEntry.contains("omnibar") || idEntry.contains("location_bar")) {
                return false
            }
            val hintLower = hintText?.lowercase().orEmpty()
            val descLower = contentDescription?.lowercase().orEmpty()
            if (BROWSER_URL_HINTS.any { hintLower.contains(it) || descLower.contains(it) }) {
                return false
            }
        }

        // Step 2: Positive in-app search signals
        if (className?.endsWith("SearchAutoComplete", ignoreCase = true) == true) {
            return true
        }
        if (inputClass == TYPE_CLASS_TEXT && inputVariation == TYPE_TEXT_VARIATION_FILTER) {
            return true
        }

        if (!rawIdEntry.isNullOrEmpty()) {
            val idTokens = tokenizeIdentifierAndText(rawIdEntry)
            if ("search" in idTokens || "query" in idTokens) return true
        }

        val imeLower = imeActionLabel?.trim()?.lowercase().orEmpty()
        if (imeLower.isNotEmpty() && (imeLower.contains("search") || normalizeArabicForCue(imeLower).contains("بحث"))) {
            return true
        }

        for (label in listOfNotNull(hintText, contentDescription)) {
            if (label.isBlank()) continue
            val tokens = tokenizeIdentifierAndText(label)
            if ("search" in tokens) return true
            val normArabic = normalizeArabicForCue(label)
            if (normArabic.contains("بحث")) return true
        }

        return false
    }

    private fun extractViewIdEntry(viewIdResourceName: String?): String? {
        if (viewIdResourceName.isNullOrBlank()) return null
        val slash = viewIdResourceName.lastIndexOf('/')
        return if (slash >= 0 && slash + 1 < viewIdResourceName.length) {
            viewIdResourceName.substring(slash + 1)
        } else {
            viewIdResourceName
        }
    }

    private fun tokenizeIdentifierAndText(raw: String): List<String> {
        val splitCamel = CAMEL_BOUNDARY_REGEX.replace(raw, " ")
        return NON_ALNUM_REGEX.split(splitCamel.lowercase()).filter { it.isNotEmpty() }
    }

    private fun normalizeArabicForCue(raw: String): String {
        val sb = StringBuilder(raw.length)
        var prevSpace = false
        for (ch in raw) {
            val code = ch.code
            if (ch == '\u0640' || code in 0x064B..0x065F || code == 0x0670 || code in 0x06D6..0x06ED) {
                continue
            }
            if (ch.isWhitespace()) {
                if (!prevSpace && sb.isNotEmpty()) {
                    sb.append(' ')
                    prevSpace = true
                }
                continue
            }
            prevSpace = false
            val folded = when (ch) {
                'أ', 'إ', 'آ', 'ٱ' -> 'ا'
                'ة' -> 'ه'
                'ى' -> 'ي'
                else -> ch.lowercaseChar()
            }
            sb.append(folded)
        }
        return sb.toString().trim()
    }
}
