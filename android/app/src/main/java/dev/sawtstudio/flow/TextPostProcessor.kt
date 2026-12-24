package dev.sawtstudio.flow

/**
 * Contract A — Local offline custom dictionary term replacement entry.
 */
data class DictionaryEntry(
    val id: String,
    val spoken: String,
    val replacement: String
)

/**
 * Contract A — Local offline spoken voice snippet expansion entry.
 */
data class VoiceSnippet(
    val id: String,
    val trigger: String,
    val expansion: String
)

/**
 * Pure-Kotlin offline text post-processing pipeline (zero android.* imports):
 * 1. Clean Style filler stripping (Saudi/Gulf Arabic & English hesitations + discourse fillers)
 * 2. Custom Dictionary replacements (diacritic/alef/ta-marbuta-tolerant, longest-first, single-pass)
 * 3. Spoken Voice Snippets expansion (standalone & inline, longest-first, protected from stage 1/2)
 * 4. Whitespace & punctuation spacing polish (preserving intentional snippet newlines)
 */
object TextPostProcessor {

    private val VERBATIM_MODES = setOf("verbatim", "raw", "off", "false", "none", "exact")

    private val ARABIC_PURE_HESITATION_PATTERNS = listOf(
        Regex("^ا+م{2,}$"),        // امم، اممم (bare alef only — preserves "أم" and "أمم"!)
        Regex("^[اأإآ]+م{3,}$"),   // أممم، إممم، آممم (3+ meems — preserves "أمم"!)
        Regex("^م{2,}$"),          // مم، ممم
        Regex("^[اأإآ]+ه+$"),      // اه، آه، ااه، أه، إه
        Regex("^ه+م{2,}$"),        // همم، هممم (preserves "هم")
        Regex("^[اأإآ]+و+ه+$")     // اوه، أوه، آوه
    )

    // Exact discourse filler forms preserving 'ة' and 'آ' (never strips "آية" or "أية"!)
    private val ARABIC_DISCOURSE_FILLERS = setOf("يعني", "طيب", "إيه", "ايه")

    private val ENGLISH_PURE_HESITATION_PATTERNS = listOf(
        Regex("^u+m+$"),
        Regex("^u+h+$"),
        Regex("^e+r+m+$"),
        Regex("^e+r+$"),
        Regex("^h+m{2,}$"),
        Regex("^a+h+$")
    )

    private val CLAUSE_BOUNDARY_CHARS = setOf('.', '!', '?', '؟', ',', '،', ';', '؛', ':', '\n')
    private val COMMA_CHARS = setOf(',', '،')
    private val PUNCT_NO_SPACE_BEFORE = setOf(',', '،', '.', '!', '?', '؟', ';', '؛', ':')
    private val STANDALONE_STRIP_PUNCT = setOf('.', '،', ',', '!', '?', '؟', ':', ';', '"', '\'', '«', '»')

    fun apply(
        rawText: String,
        cleanStyle: String,
        dictionary: List<DictionaryEntry> = emptyList(),
        snippets: List<VoiceSnippet> = emptyList()
    ): String {
        if (rawText.isBlank()) return ""

        val isClean = cleanStyle.trim().lowercase() !in VERBATIM_MODES

        // Stage 1: Clean Style filler removal
        var current = if (isClean) {
            stripFillers(rawText)
        } else {
            rawText.trim()
        }
        if (current.isBlank()) return ""

        // Stage 2: Custom Dictionary (longest-first, single-pass, non-cascading)
        val dictRules = dictionary
            .asSequence()
            .filter { it.spoken.isNotBlank() && it.replacement.isNotBlank() }
            .mapNotNull { entry ->
                val normKey = normalizeKey(entry.spoken)
                if (normKey.isEmpty()) null else ReplacementRule(normKey, entry.replacement.trim())
            }
            .sortedByDescending { it.normKey.length }
            .toList()

        if (dictRules.isNotEmpty()) {
            current = applyRulesSinglePass(current, dictRules)
        }

        // Stage 3: Voice Snippets (after clean & dictionary so expansions are never mutated)
        val snippetRules = snippets
            .asSequence()
            .filter { it.trigger.isNotBlank() && it.expansion.isNotBlank() }
            .mapNotNull { snippet ->
                val normKey = normalizeKey(snippet.trigger)
                if (normKey.isEmpty()) null else ReplacementRule(normKey, snippet.expansion.trim())
            }
            .sortedByDescending { it.normKey.length }
            .toList()

        if (snippetRules.isNotEmpty()) {
            val standaloneKey = normalizeKey(stripOuterPunctuation(current))
            val exactSnippet = if (standaloneKey.isNotEmpty()) {
                snippetRules.firstOrNull { it.normKey == standaloneKey }
            } else {
                null
            }
            current = exactSnippet?.replacement ?: applyRulesSinglePass(current, snippetRules)
        }

        // Stage 4: Whitespace & punctuation polish (preserving intentional newlines)
        return polishSpacing(current)
    }

    /** Convenience overload matching legacy DictationVault.isCleanStyle(context): Boolean. */
    fun apply(
        rawText: String,
        cleanStyle: Boolean,
        dictionary: List<DictionaryEntry> = emptyList(),
        snippets: List<VoiceSnippet> = emptyList()
    ): String = apply(rawText, if (cleanStyle) "clean" else "verbatim", dictionary, snippets)

    private data class ReplacementRule(
        val normKey: String,
        val replacement: String
    )

    private data class NormalizedText(
        val norm: String,
        val origStart: IntArray,
        val origEnd: IntArray
    )

    private enum class TokenKind { WORD, SPACE, NEWLINE, FORMAT, PUNCT }

    private data class Token(
        val kind: TokenKind,
        val text: String
    )

    private fun stripFillers(input: String): String {
        val tokens = tokenizeForFillers(input)
        if (tokens.isEmpty()) return ""

        val remove = BooleanArray(tokens.size)
        var hadAnyWord = false
        var keptAnyWord = false
        var hadRealOrDiscourseWord = false
        var prevWordRemovedAsHesitation = false
        var atClauseStart = true

        for (i in tokens.indices) {
            if (remove[i]) continue
            val tok = tokens[i]
            when (tok.kind) {
                TokenKind.SPACE, TokenKind.FORMAT -> Unit
                TokenKind.NEWLINE -> {
                    atClauseStart = true
                    prevWordRemovedAsHesitation = false
                }
                TokenKind.PUNCT -> {
                    if (tok.text.any { it in CLAUSE_BOUNDARY_CHARS }) {
                        atClauseStart = true
                    }
                    // Keep prevWordRemovedAsHesitation across a single comma (e.g. "um, like, hello")
                    if (!tok.text.all { it in COMMA_CHARS }) {
                        prevWordRemovedAsHesitation = false
                    }
                }
                TokenKind.WORD -> {
                    hadAnyWord = true
                    val norm = normalizeWordForFiller(tok.text)
                    val isPureHesitation = isArabicPureHesitation(norm) || isEnglishPureHesitation(norm)
                    val isArabicDiscourse = norm in ARABIC_DISCOURSE_FILLERS
                    val isEnglishLikeFiller = norm == "like" &&
                        isDiscourseLike(tokens, remove, i, atClauseStart, prevWordRemovedAsHesitation)

                    if (!isPureHesitation) {
                        hadRealOrDiscourseWord = true
                    }

                    if (isPureHesitation || isArabicDiscourse || isEnglishLikeFiller) {
                        remove[i] = true
                        removeAttachedFormatMarks(tokens, remove, i)
                        consumeAdjacentFillerComma(tokens, remove, i, removeBothIfParenthetical = isEnglishLikeFiller)
                        prevWordRemovedAsHesitation = isPureHesitation
                    } else {
                        keptAnyWord = true
                        atClauseStart = false
                        prevWordRemovedAsHesitation = false
                    }
                }
            }
        }

        // Single-word / all-filler guard:
        // - If real/discourse words existed (e.g. "طيب.", "إيه!", "يعني؟", "طيب، يعني.") and all words were stripped, preserve original!
        // - If ONLY pure vocal hesitations existed (e.g. "اممم.", "um..."), return "" instead of orphan punctuation!
        if (hadAnyWord && !keptAnyWord) {
            return if (hadRealOrDiscourseWord) polishSpacing(input) else ""
        }

        val sb = StringBuilder(input.length)
        for (i in tokens.indices) {
            if (!remove[i]) {
                sb.append(tokens[i].text)
            }
        }
        return polishSpacing(sb.toString())
    }

    private fun isDiscourseLike(
        tokens: List<Token>,
        remove: BooleanArray,
        index: Int,
        atClauseStart: Boolean,
        prevWordRemovedAsHesitation: Boolean
    ): Boolean {
        val prevVisible = findPrevActiveNonSpace(tokens, remove, index)
        val nextVisible = findNextActiveNonSpace(tokens, remove, index)

        val prevIsComma = prevVisible != null && tokens[prevVisible].kind == TokenKind.PUNCT &&
            tokens[prevVisible].text.all { it in COMMA_CHARS }
        val nextIsComma = nextVisible != null && tokens[nextVisible].kind == TokenKind.PUNCT &&
            tokens[nextVisible].text.all { it in COMMA_CHARS }

        // "Like, we should go" (at clause/sentence start with comma)
        if (atClauseStart && nextIsComma) return true
        // "It was, like, amazing" (parenthetical surrounded by commas)
        if (prevIsComma && nextIsComma) return true
        // "um, like, hello" / "um like, hello" / clause-initial "um like ..." (preserves "I um like apples")
        if (prevWordRemovedAsHesitation && (atClauseStart || nextIsComma)) return true

        return false
    }

    private fun removeAttachedFormatMarks(tokens: List<Token>, remove: BooleanArray, fillerIdx: Int) {
        var j = fillerIdx + 1
        while (j < tokens.size && tokens[j].kind == TokenKind.FORMAT) {
            remove[j] = true
            j++
        }
        var k = fillerIdx - 1
        while (k >= 0 && tokens[k].kind == TokenKind.FORMAT) {
            remove[k] = true
            k--
        }
    }

    private fun consumeAdjacentFillerComma(
        tokens: List<Token>,
        remove: BooleanArray,
        fillerIdx: Int,
        removeBothIfParenthetical: Boolean
    ) {
        val prev = findPrevActiveNonSpace(tokens, remove, fillerIdx)
        val next = findNextActiveNonSpace(tokens, remove, fillerIdx)

        val prevIsComma = prev != null && tokens[prev].kind == TokenKind.PUNCT &&
            tokens[prev].text.all { it in COMMA_CHARS }
        val nextIsComma = next != null && tokens[next].kind == TokenKind.PUNCT &&
            tokens[next].text.all { it in COMMA_CHARS }

        // Parenthetical ", like," -> remove BOTH surrounding commas ("It was, like, amazing" -> "It was amazing")
        if (removeBothIfParenthetical && prevIsComma && nextIsComma) {
            remove[prev!!] = true
            remove[next!!] = true
            return
        }

        // Consume immediately following comma: "يعني، السلام عليكم" -> "السلام عليكم", "يعني\u200F، مرحبا" -> "مرحبا"
        if (nextIsComma) {
            remove[next!!] = true
            if (prevIsComma) {
                val beforePrev = findPrevActiveNonSpace(tokens, remove, prev!!)
                if (beforePrev == null || tokens[beforePrev].kind == TokenKind.NEWLINE) {
                    remove[prev] = true
                }
            }
            return
        }

        // No following comma: if preceded by comma right before sentence end / newline / EOF:
        // "Hello, um." -> "Hello.", "Hello, um, يعني." -> "Hello.", "مرحبا، يعني، اممم." -> "مرحبا."
        val atEndOrSentencePunct = next == null ||
            tokens[next].kind == TokenKind.NEWLINE ||
            (tokens[next].kind == TokenKind.PUNCT && tokens[next].text.any { it in setOf('.', '!', '?', '؟', ';', '؛') })
        if (atEndOrSentencePunct && prevIsComma) {
            remove[prev!!] = true
        }
    }

    private fun findPrevActiveNonSpace(tokens: List<Token>, remove: BooleanArray, idx: Int): Int? {
        var i = idx - 1
        while (i >= 0) {
            if (!remove[i] && tokens[i].kind != TokenKind.SPACE && tokens[i].kind != TokenKind.FORMAT) {
                return i
            }
            i--
        }
        return null
    }

    private fun findNextActiveNonSpace(tokens: List<Token>, remove: BooleanArray, idx: Int): Int? {
        var i = idx + 1
        while (i < tokens.size) {
            if (!remove[i] && tokens[i].kind != TokenKind.SPACE && tokens[i].kind != TokenKind.FORMAT) {
                return i
            }
            i++
        }
        return null
    }

    private fun tokenizeForFillers(input: String): List<Token> {
        val out = ArrayList<Token>()
        var i = 0
        val n = input.length
        while (i < n) {
            val c = input[i]
            when {
                c == '\n' -> {
                    out.add(Token(TokenKind.NEWLINE, "\n"))
                    i++
                }
                c == ' ' || c == '\t' || c == '\r' -> {
                    val start = i
                    while (i < n && (input[i] == ' ' || input[i] == '\t' || input[i] == '\r')) i++
                    out.add(Token(TokenKind.SPACE, input.substring(start, i)))
                }
                isInvisibleFormatChar(c) -> {
                    out.add(Token(TokenKind.FORMAT, c.toString()))
                    i++
                }
                isWordOrArabicMark(c) -> {
                    val start = i
                    while (i < n && isWordOrArabicMark(input[i])) i++
                    out.add(Token(TokenKind.WORD, input.substring(start, i)))
                }
                else -> {
                    out.add(Token(TokenKind.PUNCT, c.toString()))
                    i++
                }
            }
        }
        return out
    }

    private fun isArabicPureHesitation(norm: String): Boolean =
        norm.isNotEmpty() && ARABIC_PURE_HESITATION_PATTERNS.any { it.matches(norm) }

    private fun isEnglishPureHesitation(norm: String): Boolean =
        norm.isNotEmpty() && ENGLISH_PURE_HESITATION_PATTERNS.any { it.matches(norm) }

    /**
     * Filler-specific normalizer: strips Arabic diacritics & tatweel and lowercases Latin,
     * while preserving 'ة', 'آ', 'أ', and 'إ' so real Arabic words ("آية", "أية", "أمم")
     * are NEVER conflated with colloquial fillers ("إيه"/"ايه", "امم").
     */
    private fun normalizeWordForFiller(word: String): String {
        val sb = StringBuilder(word.length)
        for (ch in word) {
            if (isArabicDiacriticOrTatweel(ch)) continue
            sb.append(if (ch == 'ٱ') 'ا' else ch.lowercaseChar())
        }
        return sb.toString()
    }

    private fun isInvisibleFormatChar(ch: Char): Boolean =
        ch in '\u200B'..'\u200F' || ch == '\uFEFF' || ch in '\u202A'..'\u202E' || ch in '\u2066'..'\u2069'

    private fun applyRulesSinglePass(text: String, sortedRules: List<ReplacementRule>): String {
        val normText = normalizeWithMap(text)
        val norm = normText.norm
        if (norm.isEmpty()) return text

        val result = StringBuilder(text.length + 16)
        var lastOrigCopied = 0
        var pos = 0

        while (pos < norm.length) {
            var matched: ReplacementRule? = null
            for (rule in sortedRules) {
                val key = rule.normKey
                val endPos = pos + key.length
                if (endPos > norm.length) continue
                if (!norm.regionMatches(pos, key, 0, key.length)) continue

                val leftOk = if (isWordChar(key.first())) {
                    pos == 0 || !isWordChar(norm[pos - 1])
                } else {
                    true
                }
                if (!leftOk) continue

                val rightOk = if (isWordChar(key.last())) {
                    endPos == norm.length || !isWordChar(norm[endPos])
                } else {
                    true
                }
                if (!rightOk) continue

                matched = rule
                break
            }

            if (matched != null) {
                val endPos = pos + matched.normKey.length
                val matchOrigStart = normText.origStart[pos]
                val matchOrigEnd = normText.origEnd[endPos - 1]
                if (matchOrigStart > lastOrigCopied) {
                    result.append(text, lastOrigCopied, matchOrigStart)
                }
                result.append(matched.replacement)
                lastOrigCopied = matchOrigEnd
                pos = endPos
            } else {
                pos++
            }
        }

        if (lastOrigCopied < text.length) {
            result.append(text, lastOrigCopied, text.length)
        }
        return result.toString()
    }

    private fun normalizeWithMap(text: String): NormalizedText {
        val sb = StringBuilder(text.length)
        val starts = IntArray(text.length)
        val ends = IntArray(text.length)
        var outLen = 0
        var i = 0
        val n = text.length

        while (i < n) {
            val ch = text[i]
            when {
                isArabicDiacriticOrTatweel(ch) -> {
                    // Attach combining marks to the preceding normalized character span
                    if (outLen > 0) {
                        ends[outLen - 1] = i + 1
                    }
                    i++
                }
                ch == ' ' || ch == '\t' || ch == '\r' -> {
                    val start = i
                    while (i < n && (text[i] == ' ' || text[i] == '\t' || text[i] == '\r')) i++
                    sb.append(' ')
                    starts[outLen] = start
                    ends[outLen] = i
                    outLen++
                }
                else -> {
                    sb.append(foldChar(ch))
                    starts[outLen] = i
                    ends[outLen] = i + 1
                    outLen++
                    i++
                }
            }
        }

        return NormalizedText(
            norm = sb.toString(),
            origStart = starts.copyOf(outLen),
            origEnd = ends.copyOf(outLen)
        )
    }

    private fun normalizeKey(raw: String): String =
        normalizeWithMap(raw.trim()).norm.trim()

    private fun stripOuterPunctuation(text: String): String {
        var start = 0
        var end = text.length
        while (start < end && (text[start].isWhitespace() || text[start] in STANDALONE_STRIP_PUNCT)) {
            start++
        }
        while (end > start && (text[end - 1].isWhitespace() || text[end - 1] in STANDALONE_STRIP_PUNCT)) {
            end--
        }
        return text.substring(start, end)
    }

    private fun polishSpacing(text: String): String {
        if (text.isBlank()) return ""
        val lines = text.split('\n')
        val cleanedLines = lines.map { line ->
            val collapsed = line.replace(Regex("[ \\t\\r]{2,}"), " ")
            val sb = StringBuilder(collapsed.length)
            for (ch in collapsed) {
                if (ch in PUNCT_NO_SPACE_BEFORE && sb.isNotEmpty() && sb[sb.length - 1] == ' ') {
                    sb.setLength(sb.length - 1)
                }
                sb.append(ch)
            }
            sb.toString().trim(' ', '\t', '\r')
        }
        // Trim leading/trailing empty lines while preserving internal intentional newlines
        var first = 0
        var last = cleanedLines.size - 1
        while (first <= last && cleanedLines[first].isEmpty()) first++
        while (last >= first && cleanedLines[last].isEmpty()) last--
        if (first > last) return ""
        return cleanedLines.subList(first, last + 1).joinToString("\n")
    }

    private fun isArabicDiacriticOrTatweel(ch: Char): Boolean {
        val code = ch.code
        return ch == '\u0640' ||
            (code in 0x064B..0x065F) ||
            code == 0x0670 ||
            (code in 0x06D6..0x06ED)
    }

    private fun foldChar(ch: Char): Char = when (ch) {
        'أ', 'إ', 'آ', 'ٱ' -> 'ا'
        'ة' -> 'ه'
        'ى' -> 'ي'
        else -> ch.lowercaseChar()
    }

    private fun isWordChar(ch: Char): Boolean = ch.isLetterOrDigit() || ch == '_'

    private fun isWordOrArabicMark(ch: Char): Boolean =
        ch.isLetterOrDigit() || ch == '_' || isArabicDiacriticOrTatweel(ch)
}
