package dev.sawtstudio.flow

import org.junit.Assert.assertEquals
import org.junit.Test

class TextPostProcessorTest {

    @Test
    fun emptyAndBlankInputsReturnEmpty() {
        assertEquals("", TextPostProcessor.apply("", "clean"))
        assertEquals("", TextPostProcessor.apply("   \t\n  ", "clean"))
        assertEquals("", TextPostProcessor.apply("   ", "verbatim"))
    }

    @Test
    fun dictionaryReplacesEnglishCaseInsensitiveWithWordBoundaries() {
        val dict = listOf(
            DictionaryEntry("1", "cohere", "Cohere"),
            DictionaryEntry("2", "ai", "AI")
        )
        assertEquals(
            "Cohere AI said check email",
            TextPostProcessor.apply("cohere ai said check email", "verbatim", dictionary = dict)
        )
    }

    @Test
    fun dictionaryHandlesArabicDiacriticsAlefAndTaMarbutaWithoutCorruptingUnmatchedText() {
        val dict = listOf(
            DictionaryEntry("1", "صوت فلو", "Sawt Flow"),
            DictionaryEntry("2", "الرياضة", "الرياض")
        )
        assertEquals(
            "أهلاً بكم في Sawt Flow",
            TextPostProcessor.apply("أهلاً بكم في صَوت فلو", "verbatim", dictionary = dict)
        )
        // Ta marbuta / ha normalization
        assertEquals(
            "مدينة الرياض",
            TextPostProcessor.apply("مدينة الرياضه", "verbatim", dictionary = dict)
        )
    }

    @Test
    fun dictionaryLongestFirstAndNonCascading() {
        val dict = listOf(
            DictionaryEntry("1", "صوت", "Voice"),
            DictionaryEntry("2", "صوت فلو", "Sawt Flow"),
            DictionaryEntry("3", "فلو", "صوت فلو")
        )
        assertEquals(
            "استخدم Sawt Flow يومياً",
            TextPostProcessor.apply("استخدم صوت فلو يومياً", "verbatim", dictionary = dict)
        )
        // Single-pass non-cascading: "فلو" -> "صوت فلو" does NOT cascade into "Sawt Flow"
        assertEquals(
            "تطبيق صوت فلو",
            TextPostProcessor.apply("تطبيق فلو", "verbatim", dictionary = dict)
        )
    }

    @Test
    fun dictionaryHandlesBlankRulesAndRegexMetacharacters() {
        val dict = listOf(
            DictionaryEntry("1", "", "ignored"),
            DictionaryEntry("2", "ignored", "   "),
            DictionaryEntry("3", "c++", "C++"),
            DictionaryEntry("4", "(v1)", "(v2)"),
            DictionaryEntry("5", "$50", "50 SAR")
        )
        assertEquals(
            "Build C++ (v2) costs 50 SAR not $500",
            TextPostProcessor.apply("Build c++ (v1) costs $50 not $500", "verbatim", dictionary = dict)
        )
    }

    @Test
    fun snippetsExpandStandaloneWithPunctuationAndInlinePhrases() {
        val snippets = listOf(
            VoiceSnippet("1", "إيميلي", "aziz@sawt.dev"),
            VoiceSnippet("2", "تحية", "السلام عليكم"),
            VoiceSnippet("3", "تحية العمل", "السلام عليكم ورحمة الله،\nآمل أن تكونوا بخير.")
        )
        // Standalone with trailing punctuation
        assertEquals("aziz@sawt.dev", TextPostProcessor.apply("إيميلي.", "clean", snippets = snippets))
        // Inline expansion
        assertEquals(
            "ارسل على aziz@sawt.dev اليوم",
            TextPostProcessor.apply("ارسل على إيميلي اليوم", "clean", snippets = snippets)
        )
        // Longest-first multi-word snippet beats shorter prefix and preserves newline!
        assertEquals(
            "السلام عليكم ورحمة الله،\nآمل أن تكونوا بخير.",
            TextPostProcessor.apply("تحية العمل", "clean", snippets = snippets)
        )
    }

    @Test
    fun snippetExpansionProtectedFromFillerStrippingAndDictionaryMutation() {
        val dict = listOf(DictionaryEntry("1", "sawt", "WRONG"))
        val snippets = listOf(VoiceSnippet("1", "توقيعي", "طيب، تواصل معي على sawt@studio.dev"))
        assertEquals(
            "طيب، تواصل معي على sawt@studio.dev",
            TextPostProcessor.apply("توقيعي", "clean", dictionary = dict, snippets = snippets)
        )
    }

    @Test
    fun cleanStyleStripsArabicAndEnglishFillersWhilePreservingRealWords() {
        assertEquals(
            "السلام عليكم أخبارك",
            TextPostProcessor.apply("يعني، اممم السلام عليكم اه أخبارك", "clean")
        )
        assertEquals(
            "I like coffee and we should ship today.",
            TextPostProcessor.apply("Um, like, I like coffee and uh we should ship today.", "clean")
        )
        // Preserves real Arabic words "أم" (mother) and "هم" (they)
        assertEquals(
            "أم خالد وهم موجودون",
            TextPostProcessor.apply("اممم أم خالد وهم موجودون", "clean")
        )
    }

    @Test
    fun cleanStylePreservesSingleWordDiscourseReply() {
        assertEquals("طيب", TextPostProcessor.apply("طيب", "clean"))
        assertEquals("إيه", TextPostProcessor.apply("إيه", "clean"))
        assertEquals("يعني", TextPostProcessor.apply("يعني", "clean"))
    }

    @Test
    fun verbatimAndRawModesPreserveFillersWhileHonoringDictionaryAndSnippets() {
        val dict = listOf(DictionaryEntry("1", "كوهير", "Cohere"))
        val snippets = listOf(VoiceSnippet("1", "إيميلي", "team@sawt.dev"))
        assertEquals(
            "يعني اممم جرب Cohere على team@sawt.dev",
            TextPostProcessor.apply("يعني اممم جرب كوهير على إيميلي", "verbatim", dict, snippets)
        )
        assertEquals(
            "Um, hello",
            TextPostProcessor.apply("Um, hello", "raw")
        )
        // Boolean overload matches legacy DictationVault.isCleanStyle
        assertEquals(
            "Um, hello",
            TextPostProcessor.apply("Um, hello", cleanStyle = false)
        )
    }

    @Test
    fun fullBilingualSaudiEnglishEndToEndPipeline() {
        val dict = listOf(DictionaryEntry("1", "كوهير", "Cohere"))
        val snippets = listOf(VoiceSnippet("1", "إيميلي", "team@sawt.dev"))
        val result = TextPostProcessor.apply(
            rawText = "يعني، اممم ارسل تقرير كوهير على إيميلي لو سمحت",
            cleanStyle = "clean",
            dictionary = dict,
            snippets = snippets
        )
        assertEquals("ارسل تقرير Cohere على team@sawt.dev لو سمحت", result)
    }

    @Test
    fun cleanStylePreservesRealArabicWordsAyahAyyahAndUmamWhileStrippingFillers() {
        assertEquals("قرأت آية من القرآن", TextPostProcessor.apply("قرأت آية من القرآن", "clean"))
        assertEquals("بدون أية مشكلة", TextPostProcessor.apply("بدون أية مشكلة", "clean"))
        assertEquals("أمم كثيرة حول العالم", TextPostProcessor.apply("أمم كثيرة حول العالم", "clean"))
        assertEquals(
            "مرحبا",
            TextPostProcessor.apply("يعني طيب إيه ايه امم اممم أممم ممم اه آه مرحبا", "clean")
        )
    }

    @Test
    fun cleanStylePreservesPunctuatedDiscourseRepliesAndStripsPureHesitationPunctuation() {
        assertEquals("طيب.", TextPostProcessor.apply("طيب.", "clean"))
        assertEquals("إيه!", TextPostProcessor.apply("إيه!", "clean"))
        assertEquals("يعني؟", TextPostProcessor.apply("يعني؟", "clean"))
        assertEquals("طيب، يعني.", TextPostProcessor.apply("طيب، يعني.", "clean"))

        assertEquals("", TextPostProcessor.apply("اممم.", "clean"))
        assertEquals("", TextPostProcessor.apply("um...", "clean"))
    }

    @Test
    fun cleanStyleCleansConsecutiveFillersBidiMarksParentheticalLikeAndMidClauseLike() {
        assertEquals("Hello.", TextPostProcessor.apply("Hello, um, يعني.", "clean"))
        assertEquals("مرحبا.", TextPostProcessor.apply("مرحبا، يعني، اممم.", "clean"))
        assertEquals("مرحبا", TextPostProcessor.apply("يعني\u200F، مرحبا", "clean"))
        assertEquals("It was amazing", TextPostProcessor.apply("It was, like, amazing", "clean"))
        assertEquals("I like apples", TextPostProcessor.apply("I um like apples", "clean"))
        assertEquals("hello", TextPostProcessor.apply("um, like, hello", "clean"))
        assertEquals("seriously", TextPostProcessor.apply("Like, seriously", "clean"))
    }
}
