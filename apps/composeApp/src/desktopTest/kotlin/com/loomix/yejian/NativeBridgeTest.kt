package com.loomix.yejian

import com.loomix.yejian.core.NativeBridge
import com.loomix.yejian.core.PdfDocument
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class NativeBridgeTest {
    @Test
    fun exposesVersionAndAbi() {
        assertTrue(NativeBridge.abiVersion() >= 1, "ABI 版本应 >= 1")
        assertTrue(NativeBridge.version().isNotBlank(), "内核版本不应为空")
    }

    @Test
    fun opensRendersExtractsAndSearchesSamplePdf() {
        PdfDocument.openBytes(SAMPLE_PDF).use { document ->
            assertEquals(2, document.pageCount)

            val png = document.render(0, 1.0f)
            assertTrue(png.size > 8, "PNG 结果不应为空")
            assertTrue(
                png.take(8) == listOf(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A),
                "渲染结果必须是 PNG",
            )

            val text = document.extractText()
            assertTrue("PageLens" in text, "文本应包含 PageLens：$text")
            assertTrue("Hello PDF" in text, "文本应包含 Hello PDF：$text")

            val hits = document.search("PageLens")
            assertTrue(hits.isNotEmpty(), "搜索应命中 PageLens")
            assertEquals(1, hits.first().page)
            assertTrue("PageLens" in hits.first().snippet)
        }
    }

    @Test
    fun opensFromPathAndMergesDocuments() {
        val dir = Files.createTempDirectory("pagelens-jni-test").toFile()
        try {
            val inputPath = File(dir, "sample.pdf")
            inputPath.writeBytes(SAMPLE_PDF)
            val outputPath = File(dir, "merged.pdf")

            PdfDocument.openPath(inputPath.absolutePath).use { document ->
                assertEquals(2, document.pageCount)
            }

            val mergedPages = PdfDocument.merge(
                arrayOf(inputPath.absolutePath, inputPath.absolutePath),
                outputPath.absolutePath,
            )
            assertEquals(4, mergedPages)
            assertTrue(outputPath.length() > 0, "合并结果应已写出")

            PdfDocument.openPath(outputPath.absolutePath).use { merged ->
                assertEquals(4, merged.pageCount)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rejectsInvalidPdfWithRuntimeException() {
        assertFailsWith<RuntimeException> {
            PdfDocument.openBytes("not a pdf".toByteArray())
        }
    }

    private companion object {
        /** 2 页 Helvetica 文本 PDF，页面内容分别为 "Hello PDF" 与 "PageLens"。 */
        val SAMPLE_PDF: ByteArray = java.util.Base64.getDecoder().decode(
            "JVBERi0xLjQKMSAwIG9iago8PCAvVHlwZSAvQ2F0YWxvZyAvUGFnZXMgMiAwIFIgPj4KZW5kb2JqCjIgMCBvYmoKPDwgL1R5cGUgL1BhZ2VzIC9LaWRzIFsgMyAwIFIgNSAwIFIgXSAvQ291bnQgMiA+PgplbmRvYmoKMyAwIG9iago8PCAvVHlwZSAvUGFnZSAvUGFyZW50IDIgMCBSIC9NZWRpYUJveCBbMCAwIDMgMV0gL1Jlc291cmNlcyA8PCAvRm9udCA8PCAvRjEgNyAwIFIgPj4gPj4gL0NvbnRlbnRzIDQgMCBSID4+CmVuZG9iagpjZW50IPA="
        )
    }
}
