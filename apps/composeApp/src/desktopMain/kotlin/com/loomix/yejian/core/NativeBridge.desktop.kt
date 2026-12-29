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
    private external fun nativeClose(handle: Long)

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

    actual fun close(handle: Long) {
        if (loadFailure == null) {
            nativeClose(handle)
        }
    }
}
