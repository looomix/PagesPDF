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
    fun readsLinesOutlineAndWritesAnnotations() {
        val doc = PdfDocument.openBytes(miniPdf())
        try {
            val lines = doc.pageLines(0)
            assertTrue(lines.isNotEmpty(), "第一页应有文本行")
            val line = lines.first { "Hello PageLens" in it.text }
            assertTrue(line.x1 > line.x0 && line.y1 > line.y0, "文本行包围盒应有效")

            assertTrue(doc.outline().isEmpty(), "测试 PDF 无大纲")
            assertTrue(doc.annotations().isEmpty(), "测试 PDF 初始无批注")

            val annotated = doc.withAnnotation(0, "highlight", line.x0, line.y0, line.x1, line.y1, "重点")
            try {
                val annotations = annotated.annotations()
                assertEquals(1, annotations.size)
                assertEquals("Highlight", annotations.first().subtype)
                assertEquals(0, annotations.first().pageIndex)
                assertEquals("重点", annotations.first().contents)
                val bytes = annotated.bytes()
                assertTrue(bytes.size > miniPdf().size, "批注后字节应增长")
                assertTrue(String(bytes, 0, 5) == "%PDF-", "仍应是合法 PDF")
            } finally {
                annotated.close()
            }
        } finally {
            doc.close()
        }
    }

    @Test
    fun organisesPagesFlattensAndSanitises() {
        val doc = PdfDocument.openBytes(miniPdf())
        try {
            val extracted = doc.extracted(listOf(1))
            try {
                assertEquals(1, extracted.pageCount)
            } finally {
                extracted.close()
            }
            val rotated = doc.rotated(listOf(0), 90)
            try {
                assertEquals(2, rotated.pageCount)
            } finally {
                rotated.close()
            }
            val inserted = doc.withBlankPages(at = 1, count = 1, size = "a4")
            try {
                assertEquals(3, inserted.pageCount)
            } finally {
                inserted.close()
            }
            val deleted = doc.deleted(listOf(0))
            try {
                assertEquals(1, deleted.pageCount)
            } finally {
                deleted.close()
            }
            val flattened = doc.flattened()
            try {
                assertEquals(2, flattened.pageCount)
            } finally {
                flattened.close()
            }
            val clean = doc.sanitised()
            try {
                val bytes = clean.bytes()
                assertTrue(String(bytes, 0, 5) == "%PDF-", "清理结果仍应是合法 PDF")
                assertEquals(2, clean.pageCount)
            } finally {
                clean.close()
            }
            assertEquals(2, doc.pageCount, "整理操作不应修改原会话")
        } finally {
            doc.close()
        }
    }

    @Test
    fun detectsScansExportsImagesTextAndBuildsImagePdf() {
        val dir = File(System.getProperty("java.io.tmpdir"), "pagelens-m3-test-${System.nanoTime()}")
        dir.mkdirs()
        val doc = PdfDocument.openBytes(miniPdf())
        try {
            val report = doc.scanReport()
            assertEquals(2, report.pages.size)
            assertTrue(report.pages.all { it.kind == "native" }, "测试 PDF 应识别为文字页")
            assertTrue(!report.hasScannedPages)

            val jpegDir = File(dir, "jpeg").apply { mkdirs() }
            val jpegs = doc.exportImages(format = "jpeg", dpi = 96.0, quality = 80, outputDir = jpegDir.absolutePath, prefix = "page")
            assertEquals(2, jpegs.size)
            assertTrue(jpegs.all { it.sizeBytes > 100L && File(it.path).isFile })
            assertTrue(jpegs.all { it.path.endsWith(".jpg") })
            val single = doc.exportImages(
                pages = listOf(1),
                format = "png",
                dpi = 96.0,
                outputDir = jpegDir.absolutePath,
                prefix = "single",
            )
            assertEquals(1, single.size)
            assertTrue(single.first().path.endsWith("single.png"))

            val text = doc.exportText("txt")
            assertTrue(text.contains("Hello PageLens - Page 1"), text)
            val html = doc.exportText("html")
            assertTrue(html.contains("<html", ignoreCase = true), html)

            val images = listOf(doc.render(0, 1.0f), doc.render(1, 1.0f))
            val imagePdf = PdfDocument.imagesToPdf(images, paper = "a4", marginMm = 5.0, dpi = 96.0)
            try {
                assertEquals(2, imagePdf.pageCount)
                assertTrue(imagePdf.bytes().size > 1000)
            } finally {
                imagePdf.close()
            }
        } finally {
            doc.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun recognizesTextAndBuildsSearchablePdf() {
        val doc = PdfDocument.openBytes(miniPdf())
        try {
            val lines = doc.ocrText(pages = listOf(0), dpi = 300.0, language = "zh-cn", threshold = 0.6)
            assertTrue(lines.isNotEmpty(), "应识别出文字行")
            assertTrue(lines.any { it.text.contains("Hello", ignoreCase = true) }, lines.joinToString { it.text })
            val font = NativeBridge.systemFontBytes()
            assertTrue(font.isNotEmpty(), "测试环境需要系统字体")
            val searchable = doc.withOcrLayer(pages = listOf(0), dpi = 300.0, quality = 70, fontBytes = font)
            try {
                assertEquals(2, searchable.pageCount)
                val text = searchable.extractText()
                assertTrue(text.contains("Hello", ignoreCase = true), text)
                assertTrue(searchable.search("PageLens").isNotEmpty(), "OCR 文字层应可搜索")
            } finally {
                searchable.close()
            }
        } finally {
            doc.close()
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
