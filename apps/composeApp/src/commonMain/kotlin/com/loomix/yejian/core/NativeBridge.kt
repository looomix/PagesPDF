package com.loomix.yejian.core

/**
 * Rust 内核的 JNI 门面。Kotlin 侧只通过本对象访问本地库；
 * 具体加载方式（Windows/Linux JVM 动态库或 Android `.so`）由各平台 actual 实现。
 */
expect object NativeBridge {
    fun abiVersion(): Int
    fun version(): String

    fun openPath(path: String): Long
    fun openBytes(bytes: ByteArray): Long
    fun pageCount(handle: Long): Int
    fun renderPagePng(handle: Long, pageIndex: Int, scale: Float): ByteArray
    fun extractText(handle: Long, raw: Boolean): String
    /** 返回每行 `页码\t摘要` 的命中文本，页码从 1 开始。 */
    fun search(handle: Long, query: String): String
    fun merge(inputPaths: Array<String>, outputPath: String): Int
    fun outline(handle: Long): String
    fun pageLines(handle: Long, pageIndex: Int): String
    fun listAnnotations(handle: Long): String
    fun addAnnotation(
        handle: Long,
        pageIndex: Int,
        kind: String,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        comment: String,
    ): Long

    /**
     * 页面整理：对会话执行 [op]（rotate/delete/extract/reorder/insert/flatten/sanitise）并返回新句柄。
     * pages 为 0 起始页索引（rotate/delete/extract/reorder 使用）；insert 时 value 为插入位置、count 为页数、text 为尺寸名；
     * rotate 时 value 为角度。
     */
    fun organise(handle: Long, op: String, pages: IntArray, value: Int, count: Int, text: String): Long
    /** 加密并返回新句柄；`permissionsMask` 位：1 打印、2 高清打印、4 复制、8 填表、16 批注、32 装配。 */
    fun encrypt(handle: Long, userPassword: String, ownerPassword: String, permissionsMask: Int): Long
    /** 返回 `字段\t值` 逐行文本（title/authors/subject/keywords/creator/producer）。 */
    fun metaRead(handle: Long): String
    /** 写入文档属性并返回新句柄；`authors` 以 `;` 分隔多个作者。 */
    fun metaWrite(
        handle: Long,
        title: String,
        authors: String,
        subject: String,
        keywords: String,
        creator: String,
    ): Long
    /** 叠加文字水印并返回新句柄；`fontBytes` 为空数组时使用内建字体（仅适合西文）。 */
    fun watermark(
        handle: Long,
        pages: IntArray,
        text: String,
        size: Double,
        opacity: Double,
        angle: Double,
        hideable: Boolean,
        fontBytes: ByteArray,
    ): Long

    /** 写入页眉页脚并返回新句柄；`slots` 依次为顶部左/中/右、底部左/中/右（空串表示空槽）。 */
    fun headerFooter(
        handle: Long,
        pages: IntArray,
        slots: Array<String?>,
        size: Double,
        date: String,
        file: String,
        fontBytes: ByteArray,
    ): Long

    /** 统一页面纸张并返回新句柄；`sizeName` 为 a3/a4/a5/a6/letter/legal。 */
    fun resizePages(handle: Long, pages: IntArray, sizeName: String): Long

    /** 对指定页应用密文涂黑并返回新句柄；`rects` 为扁平的 [x, y, 宽, 高, ...]（pt，左上角原点）。 */
    fun redact(handle: Long, pageIndex: Int, rects: DoubleArray): Long

    /** 压缩文档并返回新句柄；`mode` 为 lossless 或 raster，`dpi`/`quality` 仅栅格化模式使用。 */
    fun compress(handle: Long, mode: String, dpi: Double, quality: Int): Long

    /**
     * 数字签名并返回新句柄；`keyBytes` 为 PKCS#8 ECDSA 私钥（PEM 或 DER），`certBytes` 为证书
     * （PEM 链或 DER），`claimedTime` 为 Unix 秒（<=0 取当前时间）。
     */
    fun sign(
        handle: Long,
        pageIndex: Int,
        keyBytes: ByteArray,
        certBytes: ByteArray,
        reason: String,
        location: String,
        contact: String,
        claimedTime: Long,
    ): Long

    /**
     * 验签：返回每条签名一行，字段用 `\u001f` 分隔（签名域、是否有效 1/0、签名人、签名时间、可信度、详情），
     * 记录间用 `\u001e` 分隔。`anchorBytes` 为可选信任根证书（PEM 或 DER），`nowUnix` <= 0 取当前时间。
     */
    fun verifySignatures(handle: Long, nowUnix: Long, anchorBytes: ByteArray): String

    /** 返回一份支持中文的系统字体字节（找不到时为空数组）。 */
    fun systemFontBytes(): ByteArray

    /** 指定运行时 OCR 模型目录（空串恢复自动查找）；Android 启动时把随包模型解压到应用目录后调用。 */
    fun setOcrModelDir(path: String)

    /** 扫描检测：每行 `页索引\t类别\t可见字符数\t不可见字符数\t图像覆盖率`（页索引 0 起始）。 */
    fun scanReport(handle: Long): String

    /**
     * 离线 OCR 指定页（空数组表示全部页），返回逐行记录：记录之间以 `\u001e` 分隔、字段以
     * `\u001f` 分隔，依次为页索引、x0、y0、x1、y1（像素）、置信度、是否低置信度（1/0）、文本。
     */
    fun ocrText(handle: Long, pages: IntArray, dpi: Double, language: String, threshold: Double): String

    /** 生成双层可搜索 PDF 并返回新句柄；`pages` 为空表示全部页。 */
    fun ocrSearchable(
        handle: Long,
        pages: IntArray,
        dpi: Double,
        language: String,
        threshold: Double,
        quality: Int,
        fontBytes: ByteArray,
    ): Long

    /** 按校对结果生成双层可搜索 PDF：`edits` 为记录文本（记录间 `\u001e`，字段间 `\u001f`：页索引、行索引、文字）。 */
    fun ocrSearchableEdits(
        handle: Long,
        pages: IntArray,
        dpi: Double,
        language: String,
        threshold: Double,
        quality: Int,
        fontBytes: ByteArray,
        edits: String,
    ): Long

    /**
     * 导出指定页为 PNG/JPEG 并写入 `outputDir`，返回每行 `路径\t字节数`。
     * `pages` 为空表示全部页；单页输出 `{prefix}.{ext}`，多页输出 `{prefix}-{页码}.{ext}`。
     */
    fun exportImages(
        handle: Long,
        pages: IntArray,
        format: String,
        dpi: Double,
        quality: Int,
        outputDir: String,
        prefix: String,
    ): String

    /** 导出整篇文本：`format` 为 `txt` 或 `html`。 */
    fun exportText(handle: Long, format: String): String

    /** 把多张图片字节按顺序合成为 PDF 并返回新句柄；`paper` 为 `image` 时按图片自身尺寸。 */
    fun imagesToPdf(images: Array<ByteArray>, paper: String, marginMm: Double, dpi: Double): Long

    fun bytes(handle: Long): ByteArray
    fun save(handle: Long, path: String)
    fun close(handle: Long)
}
