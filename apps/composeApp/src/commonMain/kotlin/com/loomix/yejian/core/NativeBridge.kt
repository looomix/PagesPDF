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

    /** 返回一份支持中文的系统字体字节（找不到时为空数组）。 */
    fun systemFontBytes(): ByteArray

    fun bytes(handle: Long): ByteArray
    fun save(handle: Long, path: String)
    fun close(handle: Long)
}
