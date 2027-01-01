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
    val id: String = "",
    val flags: Int = 0,
    val state: String = "",
    val replyTo: String = "",
) {
    /** 是否被隐藏（Hidden 或 NoView 标志）。 */
    val hidden: Boolean get() = (flags and 0x22) != 0
}

/** 文档属性（元数据）。 */
data class DocumentMeta(
    val title: String = "",
    val authors: List<String> = emptyList(),
    val subject: String = "",
    val keywords: String = "",
    val creator: String = "",
    val producer: String = "",
)

/** 加密权限策略；仅对不知道所有者密码的读者生效。 */
data class EncryptPolicy(
    val allowPrint: Boolean = true,
    val highResolutionPrint: Boolean = true,
    val allowCopy: Boolean = true,
    val allowFillForms: Boolean = true,
    val allowComment: Boolean = true,
    val allowAssemble: Boolean = true,
) {
    /** 打包为原生层权限位掩码。 */
    fun toMask(): Int {
        var mask = 0
        if (allowPrint) {
            mask = mask or 1
            if (highResolutionPrint) mask = mask or 2
        }
        if (allowCopy) mask = mask or 4
        if (allowFillForms) mask = mask or 8
        if (allowComment) mask = mask or 16
        if (allowAssemble) mask = mask or 32
        return mask
    }
}

/** 待写入的加密设置：当前预览保持可编辑，另存为时按此设置生成加密 PDF。 */
data class EncryptionRequest(
    val userPassword: String,
    val ownerPassword: String,
    val policy: EncryptPolicy = EncryptPolicy(),
)

/** 文档中的一条数字签名及其验签结论。 */
data class SignatureInfo(
    val fieldName: String,
    val valid: Boolean,
    val signer: String,
    val signedAt: String,
    val trust: String,
    val detail: String,
)

/** 单页扫描检测结果。 */
data class ScanPageInfo(
    val pageIndex: Int,
    val kind: String,
    val visibleChars: Int,
    val invisibleChars: Int,
    val imageShare: Float,
)

/** 文档扫描检测报告。 */
data class ScanReport(val pages: List<ScanPageInfo>) {
    /** 需要 OCR 的页（0 起始）。 */
    val needsOcrPages: List<Int>
        get() = pages.filter { it.kind == "needs-ocr" }.map { it.pageIndex }

    /** 已带不可见 OCR 文字层的页（0 起始）。 */
    val ocrLayerPages: List<Int>
        get() = pages.filter { it.kind == "ocr-layer" }.map { it.pageIndex }

    /** 是否包含需要 OCR 的扫描页。 */
    val hasScannedPages: Boolean
        get() = pages.any { it.kind == "needs-ocr" }
}

/** 一行 OCR 识别结果；包围盒为识别图像像素坐标（左上角原点）。 */
data class OcrTextLine(
    val pageIndex: Int,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    val confidence: Float,
    val lowConfidence: Boolean,
    val text: String,
)

/** OCR 校对后的一行修改（写回不可见文字层）。 */
data class OcrCorrection(val pageIndex: Int, val lineIndex: Int, val text: String)

/** 导出到磁盘的一张图片。 */
data class ExportedImageFile(val path: String, val sizeBytes: Long)

/** 一次已打开的 PDF 文档会话；使用完毕后调用 [close] 释放原生句柄。 */
class PdfDocument private constructor(val handle: Long) : AutoCloseable {
    val pageCount: Int
        get() = NativeBridge.pageCount(handle)

    /** 各页显示尺寸（宽、高 pt，已包含页面旋转）。 */
    fun pageSizes(): List<Pair<Float, Float>> {
        val payload = NativeBridge.pageSizes(handle)
        if (payload.isBlank()) return emptyList()
        return payload.lineSequence().mapNotNull { line ->
            val parts = line.split('\t')
            val width = parts.getOrNull(0)?.toFloatOrNull() ?: return@mapNotNull null
            val height = parts.getOrNull(1)?.toFloatOrNull() ?: return@mapNotNull null
            if (width > 0f && height > 0f) width to height else null
        }.toList()
    }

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
            val parts = line.split('\t', limit = 8)
            if (parts.size < 8) return@mapNotNull null
            val page = parts[0].toIntOrNull() ?: return@mapNotNull null
            val box = parts[2].split(',').mapNotNull { it.toFloatOrNull() }
            if (box.size != 4) return@mapNotNull null
            AnnotationItem(
                pageIndex = page,
                subtype = parts[1],
                x0 = box[0],
                y0 = box[1],
                x1 = box[2],
                y1 = box[3],
                contents = parts[7],
                id = parts[3],
                flags = parts[4].toIntOrNull() ?: 0,
                state = parts[5],
                replyTo = parts[6],
            )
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

    /** 裁剪指定页（0 起始）四边边距（mm）并返回新文档。 */
    fun cropped(
        pages: List<Int>,
        topMm: Double,
        rightMm: Double,
        bottomMm: Double,
        leftMm: Double,
    ): PdfDocument = PdfDocument(
        NativeBridge.cropPages(handle, pages.toIntArray(), topMm, rightMm, bottomMm, leftMm),
    )

    /** 在指定页放置图片签名并返回新文档。 */
    fun withImageSignature(
        pageIndex: Int,
        imageBytes: ByteArray,
        widthMm: Double = 50.0,
        heightMm: Double = 18.0,
        anchor: String = "bottom-right",
        marginMm: Double = 15.0,
    ): PdfDocument = PdfDocument(
        NativeBridge.imageSignature(handle, pageIndex, imageBytes, widthMm, heightMm, anchor, marginMm),
    )

    /** 写入矢量手写签名并返回新文档；`strokes` 为归一化坐标笔画（每行一笔，`x,y x,y`）。 */
    fun withInkSignature(
        pageIndex: Int,
        strokes: String,
        widthMm: Double = 50.0,
        heightMm: Double = 18.0,
        anchor: String = "bottom-right",
        marginMm: Double = 15.0,
        red: Double = 0.06,
        green: Double = 0.06,
        blue: Double = 0.12,
        lineWidth: Double = 1.6,
    ): PdfDocument = PdfDocument(
        NativeBridge.inkSignature(
            handle, pageIndex, strokes, widthMm, heightMm, anchor, marginMm, red, green, blue, lineWidth,
        ),
    )

    /** 导出整篇文档为纵向长图，返回 `路径\t字节数`。 */
    fun exportLongImage(
        format: String,
        dpi: Int,
        quality: Int,
        outputDir: String,
        prefix: String,
    ): String = NativeBridge.exportLongImage(handle, format, dpi, quality, outputDir, prefix)

    /** 导出文本/HTML 文件到目录，返回 `路径\t字节数`。 */
    fun exportTextFile(format: String, outputDir: String, prefix: String): String =
        NativeBridge.exportTextFile(handle, format, outputDir, prefix)

    /** 回复一条批注并返回新文档。 */
    fun withAnnotationReply(id: String, contents: String, author: String = "PagesPDF 用户"): PdfDocument =
        PdfDocument(NativeBridge.replyAnnotation(handle, id, contents, author))

    /** 设置批注审阅状态并返回新文档。 */
    fun withAnnotationState(id: String, state: String, author: String = "PagesPDF 用户"): PdfDocument =
        PdfDocument(NativeBridge.setAnnotationState(handle, id, state, author))

    /** 显示或隐藏批注并返回新文档。 */
    fun withAnnotationVisibility(id: String, visible: Boolean): PdfDocument =
        PdfDocument(NativeBridge.setAnnotationVisibility(handle, id, visible))

    /** 删除一条批注并返回新文档。 */
    fun withoutAnnotation(id: String): PdfDocument =
        PdfDocument(NativeBridge.deleteAnnotation(handle, id))
    /** 旋转指定页（0 起始，角度为 90 的倍数），返回新文档；原文档保持不变。 */
    fun rotated(pages: List<Int>, degrees: Int): PdfDocument =
        PdfDocument(NativeBridge.organise(handle, "rotate", pages.toIntArray(), degrees, 0, ""))

    /** 删除指定页（0 起始），返回新文档。 */
    fun deleted(pages: List<Int>): PdfDocument =
        PdfDocument(NativeBridge.organise(handle, "delete", pages.toIntArray(), 0, 0, ""))

    /** 按给定顺序提取页为新文档。 */
    fun extracted(pages: List<Int>): PdfDocument =
        PdfDocument(NativeBridge.organise(handle, "extract", pages.toIntArray(), 0, 0, ""))

    /** 按新顺序重排全部页面（必须是 0 起始的全部页号的一个排列），返回新文档。 */
    fun reordered(order: List<Int>): PdfDocument =
        PdfDocument(NativeBridge.organise(handle, "reorder", order.toIntArray(), 0, 0, ""))

    /** 在第 [at] 页之前插入 [count] 张空白页（`at` 等于页数表示追加到末尾）。 */
    fun withBlankPages(at: Int, count: Int, size: String = "a4"): PdfDocument =
        PdfDocument(NativeBridge.organise(handle, "insert", IntArray(0), at, count, size))

    /** 展平表单，返回新文档。 */
    fun flattened(): PdfDocument =
        PdfDocument(NativeBridge.organise(handle, "flatten", IntArray(0), 0, 0, ""))

    /** 生成安全分享副本（清理元数据、批注、附件、脚本与隐藏内容），返回新文档。 */
    fun sanitised(): PdfDocument =
        PdfDocument(NativeBridge.organise(handle, "sanitise", IntArray(0), 0, 0, ""))

    /** 设置打开密码与权限密码，返回新文档；原文档保持不变。空密码表示不校验对应口令。 */
    fun encrypted(
        userPassword: String,
        ownerPassword: String,
        policy: EncryptPolicy = EncryptPolicy(),
    ): PdfDocument = PdfDocument(
        NativeBridge.encrypt(handle, userPassword, ownerPassword, policy.toMask()),
    )

    /** 读取文档属性。 */
    fun metadata(): DocumentMeta {
        val values = mutableMapOf<String, String>()
        NativeBridge.metaRead(handle).lineSequence().forEach { line ->
            val separator = line.indexOf('\t')
            if (separator > 0) values[line.substring(0, separator)] = line.substring(separator + 1)
        }
        return DocumentMeta(
            title = values["title"].orEmpty(),
            authors = values["authors"].orEmpty().split(';').map { it.trim() }.filter { it.isNotEmpty() },
            subject = values["subject"].orEmpty(),
            keywords = values["keywords"].orEmpty(),
            creator = values["creator"].orEmpty(),
            producer = values["producer"].orEmpty(),
        )
    }

    /** 写入文档属性并返回新文档；原文档保持不变。 */
    fun withMetadata(
        title: String,
        authors: List<String>,
        subject: String,
        keywords: String,
        creator: String,
    ): PdfDocument = PdfDocument(
        NativeBridge.metaWrite(handle, title, authors.joinToString(";"), subject, keywords, creator),
    )

    /** 叠加文字水印并返回新文档；`pages` 为空表示全部页面，默认使用系统 CJK 字体。 */
    fun watermarked(
        text: String,
        pages: List<Int> = emptyList(),
        size: Double = 48.0,
        opacity: Double = 0.25,
        angle: Double = 45.0,
        hideable: Boolean = true,
        fontBytes: ByteArray = NativeBridge.systemFontBytes(),
    ): PdfDocument = PdfDocument(
        NativeBridge.watermark(handle, pages.toIntArray(), text, size, opacity, angle, hideable, fontBytes),
    )

    /** 叠加图片水印（JPEG/PNG 字节）并返回新文档；`pages` 为空表示全部页面。 */
    fun withImageWatermark(
        imageBytes: ByteArray,
        pages: List<Int> = emptyList(),
        opacity: Double = 0.25,
        angle: Double = 0.0,
        hideable: Boolean = true,
    ): PdfDocument = PdfDocument(
        NativeBridge.imageWatermark(handle, pages.toIntArray(), imageBytes, opacity, angle, hideable),
    )

    /** 把源 PDF 的页面插入到第 [at] 页之前（0 起始；`at == pageCount` 表示末尾），返回新文档。 */
    fun withInsertedPages(
        sourceBytes: ByteArray,
        at: Int,
        sourcePages: List<Int> = emptyList(),
    ): PdfDocument = PdfDocument(
        NativeBridge.insertPdfPages(handle, at, sourceBytes, sourcePages.toIntArray()),
    )

    /** 用源 PDF 的页面按顺序替换 [targets] 页，返回新文档。 */
    fun withReplacedPages(
        targets: List<Int>,
        sourceBytes: ByteArray,
        sourcePages: List<Int> = emptyList(),
    ): PdfDocument = PdfDocument(
        NativeBridge.replacePdfPages(handle, targets.toIntArray(), sourceBytes, sourcePages.toIntArray()),
    )
    /** 提取指定页（空表示全部页）中嵌入的图片到 [outputDir]，返回每行 文件名\\t字节数。 */
    fun extractImages(pages: List<Int> = emptyList(), outputDir: String): String =
        NativeBridge.extractImages(handle, pages.toIntArray(), outputDir)

    /** 写入图片背景（整页铺满、位于内容下方）并返回新文档；`pages` 为空表示全部页。 */
    fun withImageBackground(
        imageBytes: ByteArray,
        pages: List<Int> = emptyList(),
        opacity: Double = 1.0,
        hideable: Boolean = true,
    ): PdfDocument = PdfDocument(
        NativeBridge.imageBackground(handle, pages.toIntArray(), imageBytes, opacity, hideable),
    )

    /** 写入连续页码并返回新文档；`slot` 为 top/bottom 与 left/center/right 的组合，如 `bottom-center`。 */
    fun withPageNumbers(
        pages: List<Int> = emptyList(),
        start: Long = 1L,
        prefix: String = "",
        suffix: String = "",
        digits: Int = 1,
        slot: String = "bottom-center",
        size: Double = 10.0,
        fontBytes: ByteArray = NativeBridge.systemFontBytes(),
    ): PdfDocument = PdfDocument(
        NativeBridge.pageNumbers(handle, pages.toIntArray(), start, prefix, suffix, digits, slot, size, fontBytes),
    )
    /** 解除密码保护并返回未加密的新文档；需提供打开密码或所有者密码。 */
    fun decrypted(password: String): PdfDocument = PdfDocument(NativeBridge.decrypt(handle, password))

    /** 删除页面标记水印并返回新文档；`pages` 为空表示全部页面。 */
    fun withoutWatermark(pages: List<Int> = emptyList()): PdfDocument =
        PdfDocument(NativeBridge.removeWatermark(handle, pages.toIntArray()))
    /**
     * 写入页眉页脚并返回新文档。`slots` 依次为顶部左/中/右、底部左/中/右（可用 `{page}` `{pages}`
     * `{label}` `{date}` `{file}` 占位符）；`pages` 为空表示全部页面。
     */
    fun withHeaderFooter(
        slots: List<String?>,
        pages: List<Int> = emptyList(),
        size: Double = 9.0,
        date: String = "",
        file: String = "",
        fontBytes: ByteArray = NativeBridge.systemFontBytes(),
    ): PdfDocument {
        val six = Array<String?>(6) { index -> slots.getOrNull(index)?.takeIf { it.isNotBlank() } }
        return PdfDocument(
            NativeBridge.headerFooter(handle, pages.toIntArray(), six, size, date, file, fontBytes),
        )
    }

    /** 把纸张统一为 [sizeName]（a3/a4/a5/a6/letter/legal），返回新文档；`pages` 为空表示全部页面。 */
    fun withPageSize(pages: List<Int> = emptyList(), sizeName: String = "a4"): PdfDocument =
        PdfDocument(NativeBridge.resizePages(handle, pages.toIntArray(), sizeName))

    /**
     * 对 [pageIndex] 页应用密文涂黑并返回新文档；区域为 pt，原点位于页面左上角。
     * 被涂页会被替换为栅格页，涂黑区域内的文字永久不可提取。
     */
    fun redacted(
        pageIndex: Int,
        x: Float,
        y: Float,
        width: Float,
        height: Float,
    ): PdfDocument = PdfDocument(
        NativeBridge.redact(
            handle,
            pageIndex,
            doubleArrayOf(x.toDouble(), y.toDouble(), width.toDouble(), height.toDouble()),
        ),
    )

    /**
     * 对 [pageIndex] 页一次应用多个密文涂黑区域并返回新文档；每个区域为 `[x, y, width, height]`（pt，原点在左上角）。
     * 整页只栅格化一次，区域内文字永久不可提取。
     */
    fun redactedRects(pageIndex: Int, rects: List<FloatArray>): PdfDocument {
        require(rects.isNotEmpty()) { "至少需要一个涂黑区域" }
        val flat = DoubleArray(rects.size * 4)
        rects.forEachIndexed { index, rect ->
            require(rect.size == 4) { "涂黑区域需要 x、y、宽、高四个值" }
            flat[index * 4] = rect[0].toDouble()
            flat[index * 4 + 1] = rect[1].toDouble()
            flat[index * 4 + 2] = rect[2].toDouble()
            flat[index * 4 + 3] = rect[3].toDouble()
        }
        return PdfDocument(NativeBridge.redact(handle, pageIndex, flat))
    }

    /** 压缩文档并返回新文档；`mode` 为 lossless（无损）或 raster（栅格化为 JPEG，丢文字层）。 */
    fun compressed(
        mode: String,
        dpi: Double = 150.0,
        quality: Int = 75,
    ): PdfDocument = PdfDocument(NativeBridge.compress(handle, mode, dpi, quality))

    /**
     * 数字签名并返回新文档；`keyBytes` 为 PKCS#8 ECDSA 私钥（PEM 或 DER），`certBytes` 为证书
     * （PEM 链或 DER）。`claimedTime` 传 0 表示使用当前时间。
     */
    fun signed(
        pageIndex: Int,
        keyBytes: ByteArray,
        certBytes: ByteArray,
        reason: String = "",
        location: String = "",
        contact: String = "",
        claimedTime: Long = 0L,
    ): PdfDocument = PdfDocument(
        NativeBridge.sign(handle, pageIndex, keyBytes, certBytes, reason, location, contact, claimedTime),
    )

    /** 校验文档中的全部数字签名；未签名文档返回空列表。`nowUnix` 传 0 表示使用当前时间。 */
    fun signatures(
        nowUnix: Long = 0L,
        anchorBytes: ByteArray = ByteArray(0),
    ): List<SignatureInfo> {
        val payload = NativeBridge.verifySignatures(handle, nowUnix, anchorBytes)
        if (payload.isBlank()) return emptyList()
        return payload.split('\u001e').mapNotNull { row ->
            val parts = row.split('\u001f')
            if (parts.size < 6) return@mapNotNull null
            SignatureInfo(
                fieldName = parts[0],
                valid = parts[1] == "1",
                signer = parts[2],
                signedAt = parts[3],
                trust = parts[4],
                detail = parts[5],
            )
        }
    }

    /** 检测扫描页：逐页给出文字层状态与图像覆盖率，供打开时提示是否 OCR。 */
    fun scanReport(): ScanReport {
        val payload = NativeBridge.scanReport(handle)
        if (payload.isBlank()) return ScanReport(emptyList())
        val pages = payload.lineSequence().mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size < 5) return@mapNotNull null
            val page = parts[0].toIntOrNull() ?: return@mapNotNull null
            val visible = parts[2].toIntOrNull() ?: 0
            val invisible = parts[3].toIntOrNull() ?: 0
            val share = parts[4].toFloatOrNull() ?: 0f
            ScanPageInfo(page, parts[1], visible, invisible, share)
        }.toList()
        return ScanReport(pages)
    }

    /** 离线 OCR 指定页（空列表表示全部页）；返回按页、从上到下的文本行。 */
    fun ocrText(
        pages: List<Int> = emptyList(),
        dpi: Double = 300.0,
        language: String = "zh-cn",
        threshold: Double = 0.6,
    ): List<OcrTextLine> {
        val payload = NativeBridge.ocrText(handle, pages.toIntArray(), dpi, language, threshold)
        if (payload.isBlank()) return emptyList()
        return payload.split('\u001e').mapNotNull { record ->
            val parts = record.split('\u001f')
            if (parts.size < 8) return@mapNotNull null
            val page = parts[0].toIntOrNull() ?: return@mapNotNull null
            OcrTextLine(
                pageIndex = page,
                x0 = parts[1].toFloatOrNull() ?: 0f,
                y0 = parts[2].toFloatOrNull() ?: 0f,
                x1 = parts[3].toFloatOrNull() ?: 0f,
                y1 = parts[4].toFloatOrNull() ?: 0f,
                confidence = parts[5].toFloatOrNull() ?: 0f,
                lowConfidence = parts[6] == "1",
                text = parts[7],
            )
        }
    }

    /** 生成双层可搜索 PDF 并返回新文档；原文档外观保持不变，文字层不可见但可搜索复制。 */
    fun withOcrLayer(
        pages: List<Int> = emptyList(),
        dpi: Double = 300.0,
        language: String = "zh-cn",
        threshold: Double = 0.6,
        quality: Int = 80,
        fontBytes: ByteArray = NativeBridge.systemFontBytes(),
        corrections: List<OcrCorrection> = emptyList(),
    ): PdfDocument {
        val encoded = corrections.joinToString("\u001e") {
            "${it.pageIndex}\u001f${it.lineIndex}\u001f${it.text.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ')}"
        }
        return PdfDocument(
            NativeBridge.ocrSearchableEdits(
                handle,
                pages.toIntArray(),
                dpi,
                language,
                threshold,
                quality,
                fontBytes,
                encoded,
            ),
        )
    }

    /**
     * 导出指定页为 PNG/JPEG 并写入 `outputDir`；`pages` 为空表示全部页。
     * 单页输出 `{prefix}.{ext}`，多页输出 `{prefix}-{页码}.{ext}`（页码从 1 开始）。
     */
    fun exportImages(
        pages: List<Int> = emptyList(),
        format: String = "jpeg",
        dpi: Double = 150.0,
        quality: Int = 88,
        outputDir: String,
        prefix: String = "page",
    ): List<ExportedImageFile> {
        val payload = NativeBridge.exportImages(
            handle,
            pages.toIntArray(),
            format,
            dpi,
            quality,
            outputDir,
            prefix,
        )
        if (payload.isBlank()) return emptyList()
        return payload.lineSequence().mapNotNull { line ->
            val separator = line.lastIndexOf('\t')
            if (separator <= 0) return@mapNotNull null
            val path = line.substring(0, separator)
            val size = line.substring(separator + 1).toLongOrNull() ?: 0L
            ExportedImageFile(path, size)
        }.toList()
    }

    /** 导出整篇文本（`format` 为 `txt` 或 `html`）。 */
    fun exportText(format: String): String = NativeBridge.exportText(handle, format)

    /** 当前文档完整字节（包含尚未另存的批注修改）。 */
    // ===== 第二批：表单 / 插入内容 / 原生文本编辑 =====
    /** 交互表单字段，每行 `id\tname\tkind\tvalue\toptions\tpage\tx0\ty0\tx1\ty1`（坐标为 pt，左下原点）。 */
    fun formFields(): String = NativeBridge.formFields(handle)

    /** 按表单数据 JSON（`{"fields":{"字段名":值}}`）填写并返回新文档。 */
    fun filledForm(json: String): PdfDocument = PdfDocument(NativeBridge.fillForm(handle, json))

    /** 新建交互表单域并返回新文档；options 用换行分隔。 */
    fun withCreatedField(
        name: String,
        kind: String,
        pageIndex: Int,
        widthMm: Double,
        heightMm: Double,
        anchor: String = "top-left",
        marginMm: Double = 20.0,
        options: String = "",
        defaultValue: String = "",
        fontSize: Double = 12.0,
    ): PdfDocument = PdfDocument(
        NativeBridge.createFormField(handle, name, kind, pageIndex, widthMm, heightMm, anchor, marginMm, options, defaultValue, fontSize),
    )

    /** 在页面锚点处插入文本框并返回新文档。 */
    fun withInsertedTextBox(
        pageIndex: Int,
        text: String,
        widthMm: Double,
        heightMm: Double,
        anchor: String = "top-left",
        marginMm: Double = 20.0,
        fontSize: Double = 14.0,
        red: Double = 0.1,
        green: Double = 0.1,
        blue: Double = 0.1,
        align: String = "left",
        fontBytes: ByteArray = NativeBridge.systemFontBytes(),
    ): PdfDocument = PdfDocument(
        NativeBridge.insertTextBox(handle, pageIndex, text, widthMm, heightMm, anchor, marginMm, fontSize, red, green, blue, align, fontBytes),
    )

    /** 在页面锚点处插入图片并返回新文档。 */
    fun withInsertedImage(
        pageIndex: Int,
        imageBytes: ByteArray,
        widthMm: Double,
        heightMm: Double,
        anchor: String = "center",
        marginMm: Double = 20.0,
    ): PdfDocument = PdfDocument(
        NativeBridge.insertImage(handle, pageIndex, widthMm, heightMm, anchor, marginMm, imageBytes),
    )

    /** 在页面锚点处插入矢量形状并返回新文档；shape 为 rect / rounded / ellipse / line。 */
    fun withInsertedShape(
        pageIndex: Int,
        shape: String,
        widthMm: Double,
        heightMm: Double,
        anchor: String = "center",
        marginMm: Double = 20.0,
        red: Double = 0.8,
        green: Double = 0.16,
        blue: Double = 0.18,
        strokeWidth: Double = 2.0,
        filled: Boolean = true,
    ): PdfDocument = PdfDocument(
        NativeBridge.insertShape(handle, pageIndex, shape, widthMm, heightMm, anchor, marginMm, red, green, blue, strokeWidth, filled),
    )

    /** 在页面锚点处添加链接并返回新文档；linkKind 为 uri 或 page（目标为 1 起始页码）。 */
    fun withInsertedLink(
        pageIndex: Int,
        widthMm: Double,
        heightMm: Double,
        anchor: String = "top-left",
        marginMm: Double = 20.0,
        linkKind: String = "uri",
        target: String,
    ): PdfDocument = PdfDocument(
        NativeBridge.insertLink(handle, pageIndex, widthMm, heightMm, anchor, marginMm, linkKind, target),
    )

    /** 页面上的已添加内容对象（文本框、图片、形状、签名等），每行 `id\tx0\ty0\tx1\ty1`。 */
    fun addedObjects(pageIndex: Int): String = NativeBridge.addedObjects(handle, pageIndex)

    /** 删除指定 ID 的已添加内容对象并返回新文档。 */
    fun withoutAdded(pageIndex: Int, id: String): PdfDocument =
        PdfDocument(NativeBridge.deleteAdded(handle, pageIndex, id))

    /** 移动/缩放已添加对象到新的页面范围（mm，左上原点）并返回新文档。 */
    fun withMovedAdded(pageIndex: Int, id: String, x0Mm: Double, y0Mm: Double, x1Mm: Double, y1Mm: Double): PdfDocument =
        PdfDocument(NativeBridge.moveAdded(handle, pageIndex, id, x0Mm, y0Mm, x1Mm, y1Mm))

    /** 文档书签：每行 `id\t深度\t目标页(1 起始或 0)\t标题`。 */
    fun outlineItems(): String = NativeBridge.outlineItems(handle)

    /** 在指定页（0 起始）添加书签并返回新文档。 */
    fun withAddedBookmark(title: String, pageIndex: Int): PdfDocument =
        PdfDocument(NativeBridge.addBookmark(handle, title, pageIndex))

    /** 重命名书签并返回新文档。 */
    fun withRenamedBookmark(id: String, title: String): PdfDocument =
        PdfDocument(NativeBridge.renameBookmark(handle, id, title))

    /** 删除书签并返回新文档。 */
    fun withDeletedBookmark(id: String): PdfDocument =
        PdfDocument(NativeBridge.deleteBookmark(handle, id))

    /** 原生文本片段，每行 `index\ttext\tfont\tsize\tx0\ty0\tx1\ty1\teditable`。 */
    fun textRuns(pageIndex: Int): String = NativeBridge.textRuns(handle, pageIndex)

    /** 原生文本编辑：改写指定文本片段并返回新文档。 */
    fun withEditedTextRun(pageIndex: Int, runIndex: Int, newText: String): PdfDocument =
        PdfDocument(NativeBridge.editTextRun(handle, pageIndex, runIndex, newText))
    /** P1/P2 高级查询（对象树、附件、表单字段、图层等）。 */
    fun advQuery(op: String, arg: String = ""): String = NativeBridge.advQuery(handle, op, arg)

    /** P1/P2 高级文档操作，返回新文档句柄。 */
    fun advTool(op: String, arg: String = ""): PdfDocument =
        PdfDocument(NativeBridge.advTool(handle, op, arg))

    /** P1/P2 需要外部文件字节的高级操作（添加附件、导入 FDF、插入图片/条码等）。 */
    fun advBlob(op: String, arg: String, data: ByteArray): PdfDocument =
        PdfDocument(NativeBridge.advBlob(handle, op, arg, data))

    /** P1/P2 二进制导出（读取附件、导出 FDF 等）。 */
    fun advBytes(op: String, arg: String = ""): ByteArray = NativeBridge.advBytes(handle, op, arg)

    fun bytes(): ByteArray = NativeBridge.bytes(handle)

    override fun close() {
        NativeBridge.close(handle)
    }

    companion object {
        fun openPath(path: String): PdfDocument = PdfDocument(NativeBridge.openPath(path))

        fun openBytes(bytes: ByteArray): PdfDocument = PdfDocument(NativeBridge.openBytes(bytes))

        /** 用打开密码解密后打开本地文件。 */
        fun openPathWithPassword(path: String, password: String): PdfDocument =
            PdfDocument(NativeBridge.openPathWithPassword(path, password))

        /** 用打开密码解密后打开内存中的 PDF。 */
        fun openBytesWithPassword(bytes: ByteArray, password: String): PdfDocument =
            PdfDocument(NativeBridge.openBytesWithPassword(bytes, password))

        fun merge(inputPaths: Array<String>, outputPath: String): Int =
            NativeBridge.merge(inputPaths, outputPath)

        /** 合并多个内存中的 PDF，按列表顺序生成新文档。 */
        fun mergeDocuments(inputs: List<ByteArray>): PdfDocument =
            openBytes(NativeBridge.mergeBytes(inputs.toTypedArray()))

        /** 把多张图片字节按顺序合成为 PDF；`paper` 为 `image` 时每页按图片自身尺寸。 */
        fun imagesToPdf(
            images: List<ByteArray>,
            paper: String = "a4",
            marginMm: Double = 0.0,
            dpi: Double = 96.0,
        ): PdfDocument = PdfDocument(
            NativeBridge.imagesToPdf(images.toTypedArray(), paper, marginMm, dpi),
        )
    }
}
