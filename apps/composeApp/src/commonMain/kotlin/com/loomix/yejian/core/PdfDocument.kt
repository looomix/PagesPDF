package com.loomix.yejian.core

/** 搜索结果（页码从 1 开始）。 */
data class SearchHit(val page: Int, val snippet: String)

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
