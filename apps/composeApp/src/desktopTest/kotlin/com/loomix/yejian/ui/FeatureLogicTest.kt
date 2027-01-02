package com.loomix.yejian.ui

import com.loomix.yejian.core.OcrTextLine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FeatureLogicTest {
    private fun ocrLine(page: Int, text: String) = OcrTextLine(
        pageIndex = page,
        x0 = 0f, y0 = 0f, x1 = 10f, y1 = 10f,
        confidence = 0.9f,
        lowConfidence = false,
        text = text,
    )

    @Test
    fun normalizesOutputFileName() {
        assertEquals("报告.pdf", normalizeOutputFileName("报告", "报告.pdf"))
        assertEquals("报告.pdf", normalizeOutputFileName(" 报告 ", "报告.pdf"))
        assertEquals("slides.pptx", normalizeOutputFileName("slides.pptx", "slides.pdf"))
        assertEquals("导出.docx", normalizeOutputFileName("导出", "导出.docx"))
        assertEquals("a/b/报告.pdf", normalizeOutputFileName("a/b/报告", "报告.pdf"))
        assertEquals("", normalizeOutputFileName("  ", "报告.pdf"))
    }

    @Test
    fun clampsScrollLinesAndBoost() {
        assertEquals(1, clampScrollLines("0"))
        assertEquals(60, clampScrollLines("999"))
        assertEquals(3, clampScrollLines("abc"))
        assertEquals(12, clampScrollLines(" 12 "))
        assertEquals(1f, scrollBoostFor("3"), 0.0001f)
        assertEquals(20f, scrollBoostFor("60"), 0.0001f)
    }

    @Test
    fun limitsRenderScale() {
        val normal = clampRenderScale(595f, 842f, 2f)
        assertEquals(2f, normal, 0.0001f)
        val huge = clampRenderScale(595f, 842f, 20f)
        assertTrue(huge < 20f)
        assertTrue(595f * huge <= MAX_RENDER_EDGE + 1f)
        assertTrue(595f * huge * 842f * huge <= MAX_RENDER_PIXELS + 1f)
        assertTrue(clampRenderScale(0f, 0f, 100f) <= 8f)
    }

    @Test
    fun readingPositionKeysAreStableAndTrimmed() {
        val a = readingPositionKey("C:\\docs\\a.pdf")
        val b = readingPositionKey("C:\\docs\\a.pdf")
        val c = readingPositionKey("C:\\docs\\b.pdf")
        assertEquals(a, b)
        assertTrue(a.startsWith("lastPage:"))
        assertTrue(a.length < 40)
        assertTrue(a != c)

        var raw: String? = null
        val removed = mutableListOf<String>()
        for (i in 1..205) {
            val result = trimReadingPositionKeys(raw, "lastPage:k$i", maxKeys = 200)
            raw = result.first
            removed += result.second
        }
        val kept = raw!!.split('\n')
        assertEquals(200, kept.size)
        assertTrue("lastPage:k205" in kept)
        assertTrue("lastPage:k1" !in kept)
        assertEquals(5, removed.size)
    }

    @Test
    fun recentDocumentsRoundTripAndLimit() {
        val items = listOf(
            RecentDocument("a\u001fb.pdf", "C:\\a\u001eb.pdf"),
            RecentDocument("换行\n名称", "C:\\c.pdf"),
        )
        val decoded = decodeRecentDocuments(encodeRecentDocuments(items))
        assertEquals(2, decoded.size)
        assertEquals("a b.pdf", decoded[0].name)
        assertEquals("C:\\a b.pdf", decoded[0].path)
        assertEquals("换行 名称", decoded[1].name)

        val many = (1..20).map { RecentDocument("doc$it.pdf", "C:\\doc$it.pdf") }
        assertEquals(12, decodeRecentDocuments(encodeRecentDocuments(many)).size)
        assertTrue(decodeRecentDocuments(null).isEmpty())
        assertTrue(decodeRecentDocuments("broken").isEmpty())
    }

    @Test
    fun splitsLongTextIntoDisplayChunks() {
        assertTrue(splitTextForDisplay("").isEmpty())
        val text = (1..120).joinToString("\n") { "第 $it 行内容" }
        val chunks = splitTextForDisplay(text, maxChars = 2500)
        assertTrue(chunks.size >= 1)
        assertEquals(text, chunks.joinToString(""))
        assertTrue(chunks.all { it.length <= 2500 })
        val longLine = "字".repeat(7000)
        val lineChunks = splitTextForDisplay(longLine, maxChars = 2500)
        assertEquals(3, lineChunks.size)
        assertEquals(longLine, lineChunks.joinToString(""))
    }

    @Test
    fun aggregatesOcrHitsPerPage() {
        assertTrue(aggregateOcrSearchHits(listOf(ocrLine(0, "发票")), " ").isEmpty())
        val lines = listOf(
            ocrLine(0, "电子发票 第一行"),
            ocrLine(0, "发票号码 123"),
            ocrLine(2, "另一页的发票"),
            ocrLine(1, "没有关键词"),
        )
        val hits = aggregateOcrSearchHits(lines, "发票")
        assertEquals(listOf(1, 3), hits.map { it.page })
        assertTrue(hits[0].snippet.contains("电子发票") && hits[0].snippet.contains("发票号码"))
        assertEquals(1, hits[1].snippet.count { it == '发' })
    }

    @Test
    fun pushesUndoWithinStepAndByteLimits() {
        val stack = (1..12).map { ByteArray(10) { i -> i.toByte() } }
        val next = pushUndoSnapshot(stack, ByteArray(10))
        assertEquals(MAX_UNDO_STEPS, next.size)

        val limited = pushUndoSnapshot(stack, ByteArray(10), maxSteps = 3, maxBytes = 25)
        assertEquals(2, limited.size)

        assertTrue(pushUndoSnapshot(stack, ByteArray(30), maxSteps = 10, maxBytes = 25).isEmpty())
    }

    @Test
    fun normalizesBackground() {
        assertEquals("深灰画布", normalizeBackgroundSetting("夜间"))
        assertEquals("护眼绿", normalizeBackgroundSetting("护眼绿"))
        assertEquals("默认", normalizeBackgroundSetting("默认"))
    }

    @Test
    fun decodesLegacyAndNewSettings() {
        val sep = "\u001F"
        val legacy = listOf(
            "适合宽度", "双页", "true", "淡出", "false", "999", "手型", "夜间",
            "true", "true", "true", "false", "true", "false",
        ).joinToString(sep)
        val decoded = decodeSettings(legacy)
        assertNotNull(decoded)
        assertEquals("适合宽度", decoded.zoomRatio)
        assertEquals("双页", decoded.pageLayout)
        assertEquals("60", decoded.scrollLines)
        assertEquals("深灰画布", decoded.backgroundColor)
        assertEquals("不使用代理", decoded.proxyType)
        assertTrue(decoded.recordCloseSettings)

        val roundTrip = SettingsDraft(
            zoomRatio = "150%",
            scrollLines = "12",
            backgroundColor = "柔和灰",
            proxyHost = "127.0.0.1",
        ).encodeSettings()
        val again = decodeSettings(roundTrip)!!
        assertEquals("150%", again.zoomRatio)
        assertEquals("12", again.scrollLines)
        assertEquals("柔和灰", again.backgroundColor)
        assertEquals("127.0.0.1", again.proxyHost)

        assertTrue(decodeSettings(null) == null)
        assertTrue(decodeSettings("a${sep}b") == null)
    }

    @Test
    fun parsesPageRanges() {
        assertEquals(listOf(0, 1, 2, 4), parsePageRange("1-3, 5", 10).getOrThrow())
        assertEquals(listOf(1, 2), parsePageRange("2，3", 10).getOrThrow())
        assertEquals(listOf(1, 0), parsePageRange("2、1", 10).getOrThrow())
        assertTrue(parsePageRange("  ", 10).getOrThrow().isEmpty())
        assertFailsWith<IllegalArgumentException> { parsePageRange("0", 10).getOrThrow() }
        assertFailsWith<IllegalArgumentException> { parsePageRange("11", 10).getOrThrow() }
        assertFailsWith<IllegalArgumentException> { parsePageRange("5-3", 10).getOrThrow() }
        assertFailsWith<IllegalArgumentException> { parsePageRange("abc", 10).getOrThrow() }
    }

    @Test
    fun mapsFailuresToFriendlyChinese() {
        assertTrue(userFriendlyFailure("保存", RuntimeException("Permission denied")).contains("没有访问权限"))
        assertTrue(userFriendlyFailure("打开", RuntimeException("password incorrect")).contains("密码不正确"))
        assertTrue(userFriendlyFailure("写入", RuntimeException("No space left on device")).contains("磁盘空间不足"))
        assertTrue(userFriendlyFailure("保存", RuntimeException("No such file or directory")).contains("文件不存在"))
        assertTrue(userFriendlyFailure("打开", RuntimeException("out of memory")).contains("内存不足"))
        val unknown = userFriendlyFailure("处理", RuntimeException("weird upstream"))
        assertTrue(unknown.startsWith("处理 失败："))
        assertTrue(unknown.contains("weird upstream"))
    }
}
