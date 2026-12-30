package com.loomix.yejian.core

import java.io.File

actual object NativeBridge {
    private val loadFailure: Throwable? by lazy {
        runCatching {
            val explicit = System.getProperty("pagelens.native.lib")?.takeIf { it.isNotBlank() }
            if (explicit != null) {
                System.load(File(explicit).absolutePath)
            } else {
                System.loadLibrary("pagelens_ffi")
            }
        }.exceptionOrNull()
    }

    private fun ensureLoaded() {
        loadFailure?.let { throw IllegalStateException("无法加载 PageLens 原生库：${it.message}", it) }
    }

    private external fun nativeAbiVersion(): Int
    private external fun nativeVersion(): String
    private external fun nativeOpenPath(path: String): Long
    private external fun nativeOpenBytes(bytes: ByteArray): Long
    private external fun nativePageCount(handle: Long): Int
    private external fun nativeRenderPagePng(handle: Long, pageIndex: Int, scale: Float): ByteArray
    private external fun nativeExtractText(handle: Long, raw: Boolean): String
    private external fun nativeSearch(handle: Long, query: String): String
    private external fun nativeMerge(inputPaths: Array<String>, outputPath: String): Int
    private external fun nativeOutline(handle: Long): String
    private external fun nativePageLines(handle: Long, pageIndex: Int): String
    private external fun nativeListAnnotations(handle: Long): String
    private external fun nativeAddAnnotation(
        handle: Long,
        pageIndex: Int,
        kind: String,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        comment: String,
    ): Long
    private external fun nativeOrganise(
        handle: Long,
        op: String,
        pages: IntArray,
        value: Int,
        count: Int,
        text: String,
    ): Long
    private external fun nativeBytes(handle: Long): ByteArray
    private external fun nativeSave(handle: Long, path: String)
    private external fun nativeClose(handle: Long)
    private external fun nativeEncrypt(
        handle: Long,
        userPassword: String,
        ownerPassword: String,
        permissionsMask: Int,
    ): Long
    private external fun nativeMetaRead(handle: Long): String
    private external fun nativeMetaWrite(
        handle: Long,
        title: String,
        authors: String,
        subject: String,
        keywords: String,
        creator: String,
    ): Long
    private external fun nativeWatermark(
        handle: Long,
        pages: IntArray,
        text: String,
        size: Double,
        opacity: Double,
        angle: Double,
        hideable: Boolean,
        fontBytes: ByteArray,
    ): Long
    private external fun nativeHeaderFooter(
        handle: Long,
        pages: IntArray,
        slots: Array<String?>,
        size: Double,
        date: String,
        file: String,
        fontBytes: ByteArray,
    ): Long
    private external fun nativeResizePages(handle: Long, pages: IntArray, sizeName: String): Long
    private external fun nativeRedact(handle: Long, pageIndex: Int, rects: DoubleArray): Long
    private external fun nativeCompress(handle: Long, mode: String, dpi: Double, quality: Int): Long
    private external fun nativeSign(
        handle: Long,
        pageIndex: Int,
        keyBytes: ByteArray,
        certBytes: ByteArray,
        reason: String,
        location: String,
        contact: String,
        claimedTime: Long,
    ): Long
    private external fun nativeVerifySignatures(handle: Long, nowUnix: Long, anchorBytes: ByteArray): String
    private external fun nativeSetOcrModelDir(path: String)
    private external fun nativeScanReport(handle: Long): String
    private external fun nativeOcrText(
        handle: Long,
        pages: IntArray,
        dpi: Double,
        language: String,
        threshold: Double,
    ): String
    private external fun nativeOcrSearchable(
        handle: Long,
        pages: IntArray,
        dpi: Double,
        language: String,
        threshold: Double,
        quality: Int,
        fontBytes: ByteArray,
    ): Long
    private external fun nativeOcrSearchableEdits(
        handle: Long,
        pages: IntArray,
        dpi: Double,
        language: String,
        threshold: Double,
        quality: Int,
        fontBytes: ByteArray,
        edits: String,
    ): Long
    private external fun nativeExportImages(
        handle: Long,
        pages: IntArray,
        format: String,
        dpi: Double,
        quality: Int,
        outputDir: String,
        prefix: String,
    ): String
    private external fun nativeExportText(handle: Long, format: String): String
    private external fun nativeImagesToPdfBytes(
        images: Array<ByteArray>,
        paper: String,
        marginMm: Double,
        dpi: Double,
    ): Long

    actual fun abiVersion(): Int {
        ensureLoaded()
        return nativeAbiVersion()
    }

    actual fun version(): String {
        ensureLoaded()
        return nativeVersion()
    }

    actual fun openPath(path: String): Long {
        ensureLoaded()
        return nativeOpenPath(path)
    }

    actual fun openBytes(bytes: ByteArray): Long {
        ensureLoaded()
        return nativeOpenBytes(bytes)
    }

    actual fun pageCount(handle: Long): Int {
        ensureLoaded()
        return nativePageCount(handle)
    }

    actual fun renderPagePng(handle: Long, pageIndex: Int, scale: Float): ByteArray {
        ensureLoaded()
        return nativeRenderPagePng(handle, pageIndex, scale)
    }

    actual fun extractText(handle: Long, raw: Boolean): String {
        ensureLoaded()
        return nativeExtractText(handle, raw)
    }

    actual fun search(handle: Long, query: String): String {
        ensureLoaded()
        return nativeSearch(handle, query)
    }

    actual fun merge(inputPaths: Array<String>, outputPath: String): Int {
        ensureLoaded()
        return nativeMerge(inputPaths, outputPath)
    }

    actual fun outline(handle: Long): String {
        ensureLoaded()
        return nativeOutline(handle)
    }

    actual fun pageLines(handle: Long, pageIndex: Int): String {
        ensureLoaded()
        return nativePageLines(handle, pageIndex)
    }

    actual fun listAnnotations(handle: Long): String {
        ensureLoaded()
        return nativeListAnnotations(handle)
    }

    actual fun addAnnotation(
        handle: Long,
        pageIndex: Int,
        kind: String,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        comment: String,
    ): Long {
        ensureLoaded()
        return nativeAddAnnotation(handle, pageIndex, kind, x0, y0, x1, y1, comment)
    }

    actual fun organise(
        handle: Long,
        op: String,
        pages: IntArray,
        value: Int,
        count: Int,
        text: String,
    ): Long {
        ensureLoaded()
        return nativeOrganise(handle, op, pages, value, count, text)
    }

    actual fun bytes(handle: Long): ByteArray {
        ensureLoaded()
        return nativeBytes(handle)
    }

    actual fun save(handle: Long, path: String) {
        ensureLoaded()
        nativeSave(handle, path)
    }

    actual fun encrypt(
        handle: Long,
        userPassword: String,
        ownerPassword: String,
        permissionsMask: Int,
    ): Long {
        ensureLoaded()
        return nativeEncrypt(handle, userPassword, ownerPassword, permissionsMask)
    }

    actual fun metaRead(handle: Long): String {
        ensureLoaded()
        return nativeMetaRead(handle)
    }

    actual fun metaWrite(
        handle: Long,
        title: String,
        authors: String,
        subject: String,
        keywords: String,
        creator: String,
    ): Long {
        ensureLoaded()
        return nativeMetaWrite(handle, title, authors, subject, keywords, creator)
    }

    actual fun watermark(
        handle: Long,
        pages: IntArray,
        text: String,
        size: Double,
        opacity: Double,
        angle: Double,
        hideable: Boolean,
        fontBytes: ByteArray,
    ): Long {
        ensureLoaded()
        return nativeWatermark(handle, pages, text, size, opacity, angle, hideable, fontBytes)
    }

    actual fun headerFooter(
        handle: Long,
        pages: IntArray,
        slots: Array<String?>,
        size: Double,
        date: String,
        file: String,
        fontBytes: ByteArray,
    ): Long {
        ensureLoaded()
        return nativeHeaderFooter(handle, pages, slots, size, date, file, fontBytes)
    }

    actual fun resizePages(handle: Long, pages: IntArray, sizeName: String): Long {
        ensureLoaded()
        return nativeResizePages(handle, pages, sizeName)
    }

    actual fun redact(handle: Long, pageIndex: Int, rects: DoubleArray): Long {
        ensureLoaded()
        return nativeRedact(handle, pageIndex, rects)
    }

    actual fun compress(handle: Long, mode: String, dpi: Double, quality: Int): Long {
        ensureLoaded()
        return nativeCompress(handle, mode, dpi, quality)
    }

    actual fun sign(
        handle: Long,
        pageIndex: Int,
        keyBytes: ByteArray,
        certBytes: ByteArray,
        reason: String,
        location: String,
        contact: String,
        claimedTime: Long,
    ): Long {
        ensureLoaded()
        return nativeSign(handle, pageIndex, keyBytes, certBytes, reason, location, contact, claimedTime)
    }

    actual fun verifySignatures(handle: Long, nowUnix: Long, anchorBytes: ByteArray): String {
        ensureLoaded()
        return nativeVerifySignatures(handle, nowUnix, anchorBytes)
    }

    actual fun setOcrModelDir(path: String) {
        ensureLoaded()
        nativeSetOcrModelDir(path)
    }

    actual fun scanReport(handle: Long): String {
        ensureLoaded()
        return nativeScanReport(handle)
    }

    actual fun ocrText(handle: Long, pages: IntArray, dpi: Double, language: String, threshold: Double): String {
        ensureLoaded()
        return nativeOcrText(handle, pages, dpi, language, threshold)
    }

    actual fun ocrSearchable(
        handle: Long,
        pages: IntArray,
        dpi: Double,
        language: String,
        threshold: Double,
        quality: Int,
        fontBytes: ByteArray,
    ): Long {
        ensureLoaded()
        return nativeOcrSearchable(handle, pages, dpi, language, threshold, quality, fontBytes)
    }

    actual fun ocrSearchableEdits(
        handle: Long,
        pages: IntArray,
        dpi: Double,
        language: String,
        threshold: Double,
        quality: Int,
        fontBytes: ByteArray,
        edits: String,
    ): Long {
        ensureLoaded()
        return nativeOcrSearchableEdits(handle, pages, dpi, language, threshold, quality, fontBytes, edits)
    }

    actual fun exportImages(
        handle: Long,
        pages: IntArray,
        format: String,
        dpi: Double,
        quality: Int,
        outputDir: String,
        prefix: String,
    ): String {
        ensureLoaded()
        return nativeExportImages(handle, pages, format, dpi, quality, outputDir, prefix)
    }

    actual fun exportText(handle: Long, format: String): String {
        ensureLoaded()
        return nativeExportText(handle, format)
    }

    actual fun imagesToPdf(images: Array<ByteArray>, paper: String, marginMm: Double, dpi: Double): Long {
        ensureLoaded()
        return nativeImagesToPdfBytes(images, paper, marginMm, dpi)
    }

    private val cachedFont: ByteArray by lazy { loadSystemFont() }

    actual fun systemFontBytes(): ByteArray = cachedFont

    private fun loadSystemFont(): ByteArray {
        val windir = System.getenv("WINDIR") ?: System.getenv("SystemRoot") ?: "C:\\Windows"
        val candidates = buildList {
            System.getProperty("pagelens.cjk.font")?.takeIf { it.isNotBlank() }?.let(::add)
            add("$windir\\Fonts\\msyh.ttc")
            add("$windir\\Fonts\\simhei.ttf")
            add("$windir\\Fonts\\Deng.ttf")
            add("$windir\\Fonts\\simsun.ttc")
            add("$windir\\Fonts\\simkai.ttf")
            add("/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc")
            add("/usr/share/fonts/truetype/droid/DroidSansFallbackFull.ttf")
            add("/usr/share/fonts/truetype/wqy/wqy-zenhei.ttc")
            add("/usr/share/fonts/truetype/arphic/uming.ttc")
            add("/System/Library/Fonts/PingFang.ttc")
            add("/System/Library/Fonts/STHeiti Light.ttc")
        }
        for (path in candidates) {
            val file = File(path)
            if (file.isFile) {
                val bytes = runCatching { file.readBytes() }.getOrNull()
                if (bytes != null && bytes.isNotEmpty()) return bytes
            }
        }
        return ByteArray(0)
    }

    actual fun close(handle: Long) {
        if (loadFailure == null) {
            nativeClose(handle)
        }
    }
}
