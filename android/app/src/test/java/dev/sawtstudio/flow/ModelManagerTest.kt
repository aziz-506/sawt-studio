package dev.sawtstudio.flow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ModelManagerTest {

    @Test
    fun redirectStatusCovers301Through308() {
        listOf(301, 302, 303, 307, 308).forEach { code ->
            assertTrue("Expected $code to be treated as redirect", ModelManager.isRedirectStatus(code))
        }
        listOf(200, 206, 304, 400, 404, 416, 500).forEach { code ->
            assertFalse("Expected $code NOT to be treated as redirect", ModelManager.isRedirectStatus(code))
        }
    }

    @Test
    fun ggufMagicValidationAcceptsValidHeaderAndRejectsHtmlOrShort() {
        assertTrue(ModelManager.hasValidGgufMagicBytes(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte())))
        assertFalse(ModelManager.hasValidGgufMagicBytes("<!DO".toByteArray()))
        assertFalse(ModelManager.hasValidGgufMagicBytes(byteArrayOf('G'.code.toByte(), 'G'.code.toByte())))
    }

    @Test
    fun ggufMagicFileCheckWorksOnTempFiles() {
        val validFile = File.createTempFile("sawt_valid_", ".gguf")
        val htmlFile = File.createTempFile("sawt_html_", ".gguf")
        try {
            validFile.writeBytes(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte(), 3, 0, 0, 0))
            htmlFile.writeText("<html>Captive Portal Login</html>")
            assertTrue(ModelManager.hasValidGgufMagic(validFile))
            assertFalse(ModelManager.hasValidGgufMagic(htmlFile))
        } finally {
            validFile.delete()
            htmlFile.delete()
        }
    }

    @Test
    fun contentRangeTotalParsesStandardAndRejectsWildcard() {
        assertEquals(351_272_960L, ModelManager.parseContentRangeTotal("bytes 1048576-351272959/351272960"))
        assertNull(ModelManager.parseContentRangeTotal("bytes 0-100/*"))
        assertNull(ModelManager.parseContentRangeTotal(null))
        assertNull(ModelManager.parseContentRangeTotal(""))
    }

    @Test
    fun progressPercentClampsCleanlyBetween1And99() {
        assertEquals(1, ModelManager.computeDownloadPercent(0L, 1000L))
        assertEquals(50, ModelManager.computeDownloadPercent(500L, 1000L))
        assertEquals(99, ModelManager.computeDownloadPercent(1000L, 1000L))
        assertEquals(1, ModelManager.computeDownloadPercent(500L, 0L))
    }

    @Test
    fun catalogEntriesUsePublicHuggingFaceResolveUrls() {
        assertTrue(ModelManager.catalog.size >= 2)
        ModelManager.catalog.forEach { spec ->
            assertTrue(spec.url.startsWith("https://huggingface.co/aziz506/sawt-transcribe-2.0-nano/resolve/main/gguf/"))
            assertTrue(spec.filename.endsWith(".gguf"))
        }
    }
}
