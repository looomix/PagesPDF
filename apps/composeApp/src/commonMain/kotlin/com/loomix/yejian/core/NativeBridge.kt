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
    fun bytes(handle: Long): ByteArray
    fun save(handle: Long, path: String)
    fun close(handle: Long)
}