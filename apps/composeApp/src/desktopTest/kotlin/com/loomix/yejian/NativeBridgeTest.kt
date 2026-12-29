package com.loomix.yejian

import com.loomix.yejian.core.NativeBridge
import com.loomix.yejian.core.PdfDocument
import java.io.File
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NativeBridgeTest {
    private val miniPdfBase64 =
        "JVBERi0xLjQKJeLjz9MKMSAwIG9iago8PCAvVHlwZSAvQ2F0YWxvZyAvUGFnZXMgMiAwIFIgPj4KZW5kb2JqCjIgMCBvYmoKPDwgL1R5cGUgL1BhZ2VzIC9LaWRzIFs0IDAgUiA2IDAgUl0gL0NvdW50IDIgPj4KZW5kb2JqCjMgMCBvYmoKPDwgL1R5cGUgL0ZvbnQgL1N1YnR5cGUgL1R5cGUxIC9CYXNlRm9udCAvSGVsdmV0aWNhID4+CmVuZG9iago0IDAgb2JqCjw8IC9UeXBlIC9QYWdlIC9QYXJlbnQgMiAwIFIgL01lZGlhQm94IFswIDAgNjEyIDc5Ml0gL1Jlc291cmNlcyA8PCAvRm9udCA8PCAvRjEgMyAwIFIgPj4gPj4gL0NvbnRlbnRzIDUgMCBSID4+CmVuZG9iago1IDAgb2JqCjw8IC9MZW5ndGggNTQgPj4Kc3RyZWFtCkJUIC9GMSAyNCBUZiA3MiA3MjAgVGQgKEhlbGxvIFBhZ2VMZW5zIC0gUGFnZSAxKSBUaiBFVAplbmRzdHJlYW0KZW5kb2JqCjYgMCBvYmoKPDwgL1R5cGUgL1BhZ2UgL1BhcmVudCAyIDAgUiAvTWVkaWFCb3ggWzAgMCA2MTIgNzkyXSAvUmVzb3VyY2VzIDw8IC9Gb250IDw8IC9GMSAzIDAgUiA+PiA+PiAvQ29udGVudHMgNyAwIFIgPj4KZW5kb2JqCjcgMCBvYmoKPDwgL0xlbmd0aCA1NCA+PgpzdHJlYW0KQlQgL0YxIDI0IFRmIDcyIDcyMCBUZCAoSGVsbG8gUGFnZUxlbnMgLSBQYWdlIDIpIFRqIEVUCmVuZHN0cmVhbQplbmRvYmoKeHJlZgowIDgKMDAwMDAwMDAwMCA2NTUzNSBmIAowMDAwMDAwMDE1IDAwMDAwIG4gCjAwMDAwMDAwNjQgMDAwMDAgbiAKMDAwMDAwMDEyNyAwMDAwMCBuIAowMDAwMDAwMTk3IDAwMDAwIG4gCjAwMDAwMDAzMjMgMDAwMDAgbiAKMDAwMDAwMDQyNyAwMDAwMCBuIAowMDAwMDAwNTUzIDAwMDAwIG4gCnRyYWlsZXIKPDwgL1NpemUgOCAvUm9vdCAxIDAgUiA+PgpzdGFydHhyZWYKNjU3CiUlRU9GCg=="

    private fun miniPdf(): ByteArray = Base64.getDecoder().decode(miniPdfBase64)

    @Test
    fun reportsVersionAndAbi() {
        assertTrue(NativeBridge.abiVersion() >= 1)
        assertTrue(NativeBridge.version().isNotEmpty())
    }

    @Test
    fun opensRendersReadsAndSearchesMiniPdf() {
        val doc = PdfDocument.openBytes(miniPdf())
        try {
            assertEquals(2, doc.pageCount)
            val png = doc.render(0, 1.0f)
            assertTrue(png.size > 8)
            assertEquals(0x89.toByte(), png[0])
            assertEquals('P'.code.toByte(), png[1])
            val text = doc.extractText()
            assertTrue(text.contains("Hello PageLens - Page 1"), text)
            val hits = doc.search("Page")
            assertEquals(listOf(1, 2), hits.map { it.page })
        } finally {
            doc.close()
        }
    }

    @Test
    fun opensFromPathAndMerges() {
        val dir = File(System.getProperty("java.io.tmpdir"), "pagelens-jni-test-${System.nanoTime()}")
        dir.mkdirs()
        val first = File(dir, "first.pdf").apply { writeBytes(miniPdf()) }
        try {
            val doc = PdfDocument.openPath(first.absolutePath)
            assertEquals(2, doc.pageCount)
            doc.close()

            val merged = File(dir, "merged.pdf")
            val pages = PdfDocument.merge(arrayOf(first.absolutePath, first.absolutePath), merged.absolutePath)
            assertEquals(4, pages)
            val reopened = PdfDocument.openPath(merged.absolutePath)
            assertEquals(4, reopened.pageCount)
            reopened.close()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rejectsInvalidPdf() {
        var failed = false
        try {
            PdfDocument.openBytes("not a pdf".toByteArray())
        } catch (_: RuntimeException) {
            failed = true
        }
        assertTrue(failed, "无效 PDF 应抛出 RuntimeException")
    }
}
