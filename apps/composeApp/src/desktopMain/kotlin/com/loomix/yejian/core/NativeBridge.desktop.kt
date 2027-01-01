package com.loomix.yejian.core

import java.io.File

actual object NativeBridge {
    private val loadFailure: Throwable? by lazy {
        runCatching {
            val os = System.getProperty("os.name").lowercase()
            val libName = when {
                os.contains("win") -> "pagelens_ffi.dll"
                os.contains("mac") -> "libpagelens_ffi.dylib"
                else -> "libpagelens_ffi.so"
            }
            val resourcesDir = System.getProperty("compose.application.resources.dir")
                ?.takeIf { it.isNotBlank() }
                ?.let(::File)
            val packaged = resourcesDir?.resolve("native")?.resolve(libName)?.takeIf { it.isFile }
            val explicit = (System.getProperty("pagelens.native.lib") ?: System.getenv("PAGELENS_NATIVE_LIB"))
                ?.takeIf { it.isNotBlank() }
                ?.let(::File)
                ?.takeIf { it.isFile }
            val chosen = packaged ?: explicit
            if (chosen != null) {
                System.load(chosen.absolutePath)
            } else {
                System.loadLibrary("pagelens_ffi")
            }
            val modelDir = System.getProperty("pagelens.ocr.models")
                ?.takeIf { it.isNotBlank() }
                ?.let(::File)
                ?.takeIf { it.isDirectory }
                ?: resourcesDir?.resolve("ocr-models")?.takeIf { it.isDirectory }
            if (modelDir != null) {
                nativeSetOcrModelDir(modelDir.absolutePath)
            }
        }.exceptionOrNull()
    }

    private fun ensureLoaded() {
        loadFailure?.let { throw IllegalStateException("无法加载 PagesPDF 原生库：${it.message}", it) }
    }

    private external fun nativeAbiVersion(): Int
    private external fun nativeVersion(): String
    private external fun nativeOpenPath(path: String): Long
    private external fun nativeOpenBytes(bytes: ByteArray): Long
    private external fun nativeOpenPathWithPassword(path: String, password: String): Long
    private external fun nativeOpenBytesWithPassword(bytes: ByteArray, password: String): Long
    private external fun nativePageCount(handle: Long): Int
    private external fun nativePageSizes(handle: Long): String
    private external fun nativeRenderPagePng(handle: Long, pageIndex: Int, scale: Float): ByteArray
    private external fun nativeExtractText(handle: Long, raw: Boolean): String
    private external fun nativeSearch(handle: Long, query: String): String
    private external fun nativeMerge(inputPaths: Array<String>, outputPath: String): Int
    private external fun nativeMergeBytes(inputs: Array<ByteArray>): ByteArray

    actual fun mergeBytes(inputs: Array<ByteArray>): ByteArray {
        ensureLoaded()
        return nativeMergeBytes(inputs)
    }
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
    private external fun nativeFormFields(handle: Long): String
    private external fun nativeFillForm(handle: Long, json: String): Long
    private external fun nativeCreateFormField(handle: Long, name: String, kind: String, pageIndex: Int, widthMm: Double, heightMm: Double, anchor: String, marginMm: Double, options: String, defaultValue: String, fontSize: Double): Long
    private external fun nativeInsertTextBox(handle: Long, pageIndex: Int, text: String, widthMm: Double, heightMm: Double, anchor: String, marginMm: Double, fontSize: Double, red: Double, green: Double, blue: Double, align: String, fontBytes: ByteArray): Long
    private external fun nativeInsertImage(handle: Long, pageIndex: Int, widthMm: Double, heightMm: Double, anchor: String, marginMm: Double, imageBytes: ByteArray): Long
    private external fun nativeInsertShape(handle: Long, pageIndex: Int, shape: String, widthMm: Double, heightMm: Double, anchor: String, marginMm: Double, red: Double, green: Double, blue: Double, strokeWidth: Double, filled: Boolean): Long
    private external fun nativeInsertLink(handle: Long, pageIndex: Int, widthMm: Double, heightMm: Double, anchor: String, marginMm: Double, linkKind: String, target: String): Long
    private external fun nativeAddedObjects(handle: Long, pageIndex: Int): String
    private external fun nativeDeleteAdded(handle: Long, pageIndex: Int, id: String): Long
    private external fun nativeMoveAdded(handle: Long, pageIndex: Int, id: String, x0Mm: Double, y0Mm: Double, x1Mm: Double, y1Mm: Double): Long
    private external fun nativeOutlineItems(handle: Long): String
    private external fun nativeAddBookmark(handle: Long, title: String, pageIndex: Int): Long
    private external fun nativeRenameBookmark(handle: Long, id: String, title: String): Long
    private external fun nativeDeleteBookmark(handle: Long, id: String): Long
    private external fun nativeTextRuns(handle: Long, pageIndex: Int): String
    private external fun nativeEditTextRun(handle: Long, pageIndex: Int, runIndex: Int, newText: String): Long
    private external fun nativeAdvQuery(handle: Long, op: String, arg: String): String
    private external fun nativeAdvTool(handle: Long, op: String, arg: String): Long
    private external fun nativeAdvBlob(handle: Long, op: String, arg: String, data: ByteArray): Long
    private external fun nativeAdvBytes(handle: Long, op: String, arg: String): ByteArray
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
    private external fun nativeImageWatermark(
        handle: Long,
        pages: IntArray,
        imageBytes: ByteArray,
        opacity: Double,
        angle: Double,
        hideable: Boolean,
    ): Long
    private external fun nativeRemoveWatermark(handle: Long, pages: IntArray): Long
    private external fun nativeDecrypt(handle: Long, password: String): Long
    private external fun nativeInsertPdfPages(
        handle: Long,
        at: Int,
        sourceBytes: ByteArray,
        sourcePages: IntArray,
    ): Long
    private external fun nativeReplacePdfPages(
        handle: Long,
        targets: IntArray,
        sourceBytes: ByteArray,
        sourcePages: IntArray,
    ): Long
    private external fun nativeExtractImages(handle: Long, pages: IntArray, outputDir: String): String
    private external fun nativeImageBackground(
        handle: Long,
        pages: IntArray,
        imageBytes: ByteArray,
        opacity: Double,
        hideable: Boolean,
    ): Long
    private external fun nativePageNumbers(
        handle: Long,
        pages: IntArray,
        start: Long,
        prefix: String,
        suffix: String,
        digits: Int,
        slot: String,
        size: Double,
        fontBytes: ByteArray,
    ): Long
    private external fun nativeCropPages(
        handle: Long,
        targets: IntArray,
        top: Double,
        right: Double,
        bottom: Double,
        left: Double,
    ): Long
    private external fun nativeImageSignature(
        handle: Long,
        page: Int,
        imageBytes: ByteArray,
        widthMm: Double,
        heightMm: Double,
        anchor: String,
        marginMm: Double,
    ): Long
    private external fun nativeInkSignature(
        handle: Long,
        page: Int,
        strokes: String,
        widthMm: Double,
        heightMm: Double,
        anchor: String,
        marginMm: Double,
        red: Double,
        green: Double,
        blue: Double,
        lineWidth: Double,
    ): Long
    private external fun nativeExportLongImage(
        handle: Long,
        format: String,
        dpi: Int,
        quality: Int,
        outputDir: String,
        prefix: String,
    ): String
    private external fun nativeExportTextFile(
        handle: Long,
        format: String,
        outputDir: String,
        prefix: String,
    ): String
    private external fun nativeReplyAnnotation(handle: Long, id: String, contents: String, author: String): Long
    private external fun nativeSetAnnotationState(handle: Long, id: String, state: String, author: String): Long
    private external fun nativeSetAnnotationVisibility(handle: Long, id: String, visible: Boolean): Long
    private external fun nativeDeleteAnnotation(handle: Long, id: String): Long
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

    actual fun openPathWithPassword(path: String, password: String): Long {
        ensureLoaded()
        return nativeOpenPathWithPassword(path, password)
    }

    actual fun openBytesWithPassword(bytes: ByteArray, password: String): Long {
        ensureLoaded()
        return nativeOpenBytesWithPassword(bytes, password)
    }

    actual fun pageCount(handle: Long): Int {
        ensureLoaded()
        return nativePageCount(handle)
    }

    actual fun pageSizes(handle: Long): String {
        ensureLoaded()
        return nativePageSizes(handle)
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

    actual fun imageWatermark(
        handle: Long,
        pages: IntArray,
        imageBytes: ByteArray,
        opacity: Double,
        angle: Double,
        hideable: Boolean,
    ): Long {
        ensureLoaded()
        return nativeImageWatermark(handle, pages, imageBytes, opacity, angle, hideable)
    }

    actual fun removeWatermark(handle: Long, pages: IntArray): Long {
        ensureLoaded()
        return nativeRemoveWatermark(handle, pages)
    }
    actual fun decrypt(handle: Long, password: String): Long {
        ensureLoaded()
        return nativeDecrypt(handle, password)
    }

    actual fun insertPdfPages(
        handle: Long,
        at: Int,
        sourceBytes: ByteArray,
        sourcePages: IntArray,
    ): Long {
        ensureLoaded()
        return nativeInsertPdfPages(handle, at, sourceBytes, sourcePages)
    }

    actual fun replacePdfPages(
        handle: Long,
        targets: IntArray,
        sourceBytes: ByteArray,
        sourcePages: IntArray,
    ): Long {
        ensureLoaded()
        return nativeReplacePdfPages(handle, targets, sourceBytes, sourcePages)
    }
    actual fun extractImages(handle: Long, pages: IntArray, outputDir: String): String {
        ensureLoaded()
        return nativeExtractImages(handle, pages, outputDir)
    }

    actual fun imageBackground(
        handle: Long,
        pages: IntArray,
        imageBytes: ByteArray,
        opacity: Double,
        hideable: Boolean,
    ): Long {
        ensureLoaded()
        return nativeImageBackground(handle, pages, imageBytes, opacity, hideable)
    }

    actual fun pageNumbers(
        handle: Long,
        pages: IntArray,
        start: Long,
        prefix: String,
        suffix: String,
        digits: Int,
        slot: String,
        size: Double,
        fontBytes: ByteArray,
    ): Long {
        ensureLoaded()
        return nativePageNumbers(handle, pages, start, prefix, suffix, digits, slot, size, fontBytes)
    }
    actual fun cropPages(
        handle: Long,
        targets: IntArray,
        top: Double,
        right: Double,
        bottom: Double,
        left: Double,
    ): Long {
        ensureLoaded()
        return nativeCropPages(handle, targets, top, right, bottom, left)
    }

    actual fun imageSignature(
        handle: Long,
        page: Int,
        imageBytes: ByteArray,
        widthMm: Double,
        heightMm: Double,
        anchor: String,
        marginMm: Double,
    ): Long {
        ensureLoaded()
        return nativeImageSignature(handle, page, imageBytes, widthMm, heightMm, anchor, marginMm)
    }

    actual fun inkSignature(
        handle: Long,
        page: Int,
        strokes: String,
        widthMm: Double,
        heightMm: Double,
        anchor: String,
        marginMm: Double,
        red: Double,
        green: Double,
        blue: Double,
        lineWidth: Double,
    ): Long {
        ensureLoaded()
        return nativeInkSignature(handle, page, strokes, widthMm, heightMm, anchor, marginMm, red, green, blue, lineWidth)
    }

    actual fun exportLongImage(
        handle: Long,
        format: String,
        dpi: Int,
        quality: Int,
        outputDir: String,
        prefix: String,
    ): String {
        ensureLoaded()
        return nativeExportLongImage(handle, format, dpi, quality, outputDir, prefix)
    }

    actual fun exportTextFile(handle: Long, format: String, outputDir: String, prefix: String): String {
        ensureLoaded()
        return nativeExportTextFile(handle, format, outputDir, prefix)
    }

    actual fun replyAnnotation(handle: Long, id: String, contents: String, author: String): Long {
        ensureLoaded()
        return nativeReplyAnnotation(handle, id, contents, author)
    }

    actual fun setAnnotationState(handle: Long, id: String, state: String, author: String): Long {
        ensureLoaded()
        return nativeSetAnnotationState(handle, id, state, author)
    }

    actual fun setAnnotationVisibility(handle: Long, id: String, visible: Boolean): Long {
        ensureLoaded()
        return nativeSetAnnotationVisibility(handle, id, visible)
    }

    actual fun deleteAnnotation(handle: Long, id: String): Long {
        ensureLoaded()
        return nativeDeleteAnnotation(handle, id)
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

    actual fun formFields(handle: Long): String { ensureLoaded(); return nativeFormFields(handle) }
    actual fun fillForm(handle: Long, json: String): Long { ensureLoaded(); return nativeFillForm(handle, json) }
    actual fun createFormField(handle: Long, name: String, kind: String, pageIndex: Int, widthMm: Double, heightMm: Double, anchor: String, marginMm: Double, options: String, defaultValue: String, fontSize: Double): Long {
        ensureLoaded(); return nativeCreateFormField(handle, name, kind, pageIndex, widthMm, heightMm, anchor, marginMm, options, defaultValue, fontSize)
    }
    actual fun insertTextBox(handle: Long, pageIndex: Int, text: String, widthMm: Double, heightMm: Double, anchor: String, marginMm: Double, fontSize: Double, red: Double, green: Double, blue: Double, align: String, fontBytes: ByteArray): Long {
        ensureLoaded(); return nativeInsertTextBox(handle, pageIndex, text, widthMm, heightMm, anchor, marginMm, fontSize, red, green, blue, align, fontBytes)
    }
    actual fun insertImage(handle: Long, pageIndex: Int, widthMm: Double, heightMm: Double, anchor: String, marginMm: Double, imageBytes: ByteArray): Long {
        ensureLoaded(); return nativeInsertImage(handle, pageIndex, widthMm, heightMm, anchor, marginMm, imageBytes)
    }
    actual fun insertShape(handle: Long, pageIndex: Int, shape: String, widthMm: Double, heightMm: Double, anchor: String, marginMm: Double, red: Double, green: Double, blue: Double, strokeWidth: Double, filled: Boolean): Long {
        ensureLoaded(); return nativeInsertShape(handle, pageIndex, shape, widthMm, heightMm, anchor, marginMm, red, green, blue, strokeWidth, filled)
    }
    actual fun insertLink(handle: Long, pageIndex: Int, widthMm: Double, heightMm: Double, anchor: String, marginMm: Double, linkKind: String, target: String): Long {
        ensureLoaded(); return nativeInsertLink(handle, pageIndex, widthMm, heightMm, anchor, marginMm, linkKind, target)
    }
    actual fun addedObjects(handle: Long, pageIndex: Int): String { ensureLoaded(); return nativeAddedObjects(handle, pageIndex) }
    actual fun deleteAdded(handle: Long, pageIndex: Int, id: String): Long { ensureLoaded(); return nativeDeleteAdded(handle, pageIndex, id) }
    actual fun moveAdded(handle: Long, pageIndex: Int, id: String, x0Mm: Double, y0Mm: Double, x1Mm: Double, y1Mm: Double): Long { ensureLoaded(); return nativeMoveAdded(handle, pageIndex, id, x0Mm, y0Mm, x1Mm, y1Mm) }
    actual fun outlineItems(handle: Long): String { ensureLoaded(); return nativeOutlineItems(handle) }
    actual fun addBookmark(handle: Long, title: String, pageIndex: Int): Long { ensureLoaded(); return nativeAddBookmark(handle, title, pageIndex) }
    actual fun renameBookmark(handle: Long, id: String, title: String): Long { ensureLoaded(); return nativeRenameBookmark(handle, id, title) }
    actual fun deleteBookmark(handle: Long, id: String): Long { ensureLoaded(); return nativeDeleteBookmark(handle, id) }
    actual fun textRuns(handle: Long, pageIndex: Int): String { ensureLoaded(); return nativeTextRuns(handle, pageIndex) }
    actual fun editTextRun(handle: Long, pageIndex: Int, runIndex: Int, newText: String): Long { ensureLoaded(); return nativeEditTextRun(handle, pageIndex, runIndex, newText) }
    actual fun advQuery(handle: Long, op: String, arg: String): String { ensureLoaded(); return nativeAdvQuery(handle, op, arg) }
    actual fun advTool(handle: Long, op: String, arg: String): Long { ensureLoaded(); return nativeAdvTool(handle, op, arg) }
    actual fun advBlob(handle: Long, op: String, arg: String, data: ByteArray): Long { ensureLoaded(); return nativeAdvBlob(handle, op, arg, data) }
    actual fun advBytes(handle: Long, op: String, arg: String): ByteArray { ensureLoaded(); return nativeAdvBytes(handle, op, arg) }

    actual fun close(handle: Long) {
        if (loadFailure == null) {
            nativeClose(handle)
        }
    }
}

