package com.loomix.yejian.core

/** 搜索结果（页码从 1 开始）。 */
data class SearchHit(val page: Int, val snippet: String)

/** 大纲条目。 */
data class OutlineEntry(val depth: Int, val title: String, val pageIndex: Int?)

/** 页面文本行及其在页面坐标系中的包围盒（pt，左上角原点）。 */
data class TextLineBox(val text: String, val x0: Float, val y0: Float, val x1: Float, val y1: Float)

/** 文档中的一条既有批注。 */
data class AnnotationItem(
    val pageIndex: Int,
    val subtype: String,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    val contents: String,
)

/** 一次已打开的 PDF 文档会话；使用完毕后调用 [close] 释放原生句柄。 */
class PdfDocument private constructor(val handle: Long) : AutoCloseable {
    val pageCount: Int
        get() = NativeBridge.pageCount(handle)

    fun render(pageIndex: Int, scale: Float): ByteArray =
        NativeBridge.renderPagePng(handle, pageIndex, scale)

    fun extractText(raw: Boolean = false): String =
        NativeBridge.extractText(handle, raw)

    fun search(query: String): List<SearchHit> {
        val payload = NativeBridge.search(handle, query)
        if (payload.isBlank()) return emptyList()
        return payload.lineSequence().mapNotNull { line ->
            val separator = line.indexOf('\t')
            if (separator <= 0) return@mapNotNull null
            val page = line.substring(0, separator).toIntOrNull() ?: return@mapNotNull null
            SearchHit(page = page, snippet = line.substring(separator + 1))
        }.toList()
    }

    fun outline(): List<OutlineEntry> {
        val payload = NativeBridge.outline(handle)
        if (payload.isBlank()) return emptyList()
        return payload.lineSequence().mapNotNull { line ->
            val parts = line.split('\t', limit = 3)
            if (parts.size < 3) return@mapNotNull null
            val depth = parts[0].toIntOrNull() ?: 0
            val page = parts[1].toIntOrNull() ?: -1
            OutlineEntry(depth, parts[2], page.takeIf { it >= 0 })
        }.toList()
    }

    fun pageLines(pageIndex: Int): List<TextLineBox> {
        val payload = NativeBridge.pageLines(handle, pageIndex)
        if (payload.isBlank()) return emptyList()
        return payload.lineSequence().mapNotNull { line ->
            val separator = line.indexOf('\t')
            if (separator <= 0) return@mapNotNull null
            val box = line.substring(0, separator).split(',').mapNotNull { it.toFloatOrNull() }
            if (box.size != 4) return@mapNotNull null
            TextLineBox(line.substring(separator + 1), box[0], box[1], box[2], box[3])
        }.toList()
    }

    fun annotations(): List<AnnotationItem> {
        val payload = NativeBridge.listAnnotations(handle)
        if (payload.isBlank()) return emptyList()
        return payload.lineSequence().mapNotNull { line ->
            val parts = line.split('\t', limit = 4)
            if (parts.size < 4) return@mapNotNull null
            val page = parts[0].toIntOrNull() ?: return@mapNotNull null
            val box = parts[2].split(',').mapNotNull { it.toFloatOrNull() }
            if (box.size != 4) return@mapNotNull null
            AnnotationItem(page, parts[1], box[0], box[1], box[2], box[3], parts[3])
        }.toList()
    }

    /** 写入一条批注并返回新文档；原文档保持不变，请自行关闭。 */
    fun withAnnotation(
        pageIndex: Int,
        kind: String,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        comment: String,
    ): PdfDocument = PdfDocument(
        NativeBridge.addAnnotation(handle, pageIndex, kind, x0, y0, x1, y1, comment),
    )

    /** 当前文档完整字节（包含尚未另存的批注修改）。 */
    fun bytes(): ByteArray = NativeBridge.bytes(handle)

    override fun close() {
        NativeBridge.close(handle)
    }

    companion object {
        fun openPath(path: String): PdfDocument = PdfDocument(NativeBridge.openPath(path))

        fun openBytes(bytes: ByteArray): PdfDocument = PdfDocument(NativeBridge.openBytes(bytes))

        fun merge(inputPaths: Array<String>, outputPath: String): Int =
            NativeBridge.merge(inputPaths, outputPath)
    }
}