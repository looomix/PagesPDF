package com.loomix.yejian.ui

import com.loomix.yejian.core.PdfDocument
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 大文档回归：默认跳过，设置环境变量 PAGELENS_RUN_LARGE_TESTS=1 后运行
 * （可直接运行 packaging/windows/verify-large-documents.ps1）。
 */
class LargeDocumentRegressionTest {
    private val enabled = System.getenv("PAGELENS_RUN_LARGE_TESTS") == "1"

    private val miniPdfBase64 =
        "JVBERi0xLjQKJeLjz9MKMSAwIG9iago8PCAvVHlwZSAvQ2F0YWxvZyAvUGFnZXMgMiAwIFIgPj4KZW5kb2JqCjIgMCBvYmoKPDwgL1R5cGUgL1BhZ2VzIC9LaWRzIFs0IDAgUiA2IDAgUl0gL0NvdW50IDIgPj4KZW5kb2JqCjMgMCBvYmoKPDwgL1R5cGUgL0ZvbnQgL1N1YnR5cGUgL1R5cGUxIC9CYXNlRm9udCAvSGVsdmV0aWNhID4+CmVuZG9iago0IDAgb2JqCjw8IC9UeXBlIC9QYWdlIC9QYXJlbnQgMiAwIFIgL01lZGlhQm94IFswIDAgNjEyIDc5Ml0gL1Jlc291cmNlcyA8PCAvRm9udCA8PCAvRjEgMyAwIFIgPj4gPj4gL0NvbnRlbnRzIDUgMCBSID4+CmVuZG9iago1IDAgb2JqCjw8IC9MZW5ndGggNTQgPj4Kc3RyZWFtCkJUIC9GMSAyNCBUZiA3MiA3MjAgVGQgKEhlbGxvIFBhZ2VMZW5zIC0gUGFnZSAxKSBUaiBFVAplbmRzdHJlYW0KZW5kb2JqCjYgMCBvYmoKPDwgL1R5cGUgL1BhZ2UgL1BhcmVudCAyIDAgUiAvTWVkaWFCb3ggWzAgMCA2MTIgNzkyXSAvUmVzb3VyY2VzIDw8IC9Gb250IDw8IC9GMSAzIDAgUiA+PiA+PiAvQ29udGVudHMgNyAwIFIgPj4KZW5kb2JqCjcgMCBvYmoKPDwgL0xlbmd0aCA1NCA+PgpzdHJlYW0KQlQgL0YxIDI0IFRmIDcyIDcyMCBUZCAoSGVsbG8gUGFnZUxlbnMgLSBQYWdlIDIpIFRqIEVUCmVuZHN0cmVhbQplbmRvYmoKeHJlZgowIDgKMDAwMDAwMDAwMCA2NTUzNSBmIAowMDAwMDAwMDE1IDAwMDAwIG4gCjAwMDAwMDAwNjQgMDAwMDAgbiAKMDAwMDAwMDEyNyAwMDAwMCBuIAowMDAwMDAwMTk3IDAwMDAwIG4gCjAwMDAwMDAwMzIzIDAwMDAwIG4gCjAwMDAwMDAwNDI3IDAwMDAwIG4gCjAwMDAwMDAwNTUzIDAwMDAwIG4gCnRyYWlsZXIKPDwgL1NpemUgOCAvUm9vdCAxIDAgUiA+PgpzdGFydHhyZWYKNjU3CiUlRU9GCg=="

    @Test
    fun opensSearchesRendersAndSavesLargeDocument() {
        if (!enabled) return
        val dir = File(System.getProperty("java.io.tmpdir"), "pagelens-large-test-${System.nanoTime()}")
        dir.mkdirs()
        try {
            val base = PdfDocument.openBytes(java.util.Base64.getDecoder().decode(miniPdfBase64))
            val largeBytes: ByteArray
            val expectedPages: Int
            try {
                val large = base.withBlankPages(at = 2, count = 300, size = "a4")
                try {
                    expectedPages = large.pageCount
                    assertEquals(302, expectedPages)
                    largeBytes = large.bytes()
                } finally {
                    large.close()
                }
            } finally {
                base.close()
            }
            val file = File(dir, "large-302.pdf").apply { writeBytes(largeBytes) }
            val started = System.nanoTime()
            val doc = PdfDocument.openPath(file.absolutePath)
            try {
                assertEquals(expectedPages, doc.pageCount)
                val hits = doc.search("PageLens")
                assertTrue(hits.isNotEmpty(), "大文档应能命中第 1 页文字")
                assertEquals(1, hits.first().page)
                val first = doc.render(0, 1.0f)
                assertTrue(first.size > 8 && first[0] == 0x89.toByte())
                val last = doc.render(expectedPages - 1, 1.0f)
                assertTrue(last.size > 8 && last[0] == 0x89.toByte())
                val text = doc.extractText()
                assertTrue(text.contains("Hello PageLens - Page 1"), "大文档全文应包含第 1 页文本")
            } finally {
                doc.close()
            }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            println("LargeDocumentRegressionTest: pages=$expectedPages bytes=${largeBytes.size} elapsed=${elapsedMs}ms")
            assertTrue(elapsedMs < 120_000, "302 页文档的基础操作应在 120 秒内完成，实际 ${elapsedMs}ms")
        } finally {
            dir.deleteRecursively()
        }
    }
}
