package com.loomix.yejian

import com.loomix.yejian.core.PdfDocument

actual suspend fun printPdfPages(
    document: PdfDocument,
    pages: List<Int>,
    copies: Int,
    options: PrintOptions,
): Result<Unit> = Result.failure(UnsupportedOperationException("Android 端打印将在后续版本提供"))

actual suspend fun printPdfPagesToDefault(
    document: PdfDocument,
    pages: List<Int>,
    copies: Int,
    options: PrintOptions,
): Result<Unit> = printPdfPages(document, pages, copies, options)
