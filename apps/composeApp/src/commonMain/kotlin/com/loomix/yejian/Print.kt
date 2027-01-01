package com.loomix.yejian

import com.loomix.yejian.core.PdfDocument

/**
 * 打印排版选项。
 *
 * @param nUp 每张纸排版页数（1 / 2 / 4 / 6 / 9）
 * @param booklet 小册子模式（每张 2 页并按折页顺序编排，适合横向纸张对折装订）
 * @param grayscale 灰度打印
 * @param reverseOrder 逆序打印
 * @param drawBorder 多页排版时绘制页边框
 */
data class PrintOptions(
    val nUp: Int = 1,
    val booklet: Boolean = false,
    val grayscale: Boolean = false,
    val reverseOrder: Boolean = false,
    val drawBorder: Boolean = true,
)

/**
 * 调用系统打印界面打印指定页面。
 *
 * @param document 当前打开的文档
 * @param pages 0 起始页索引列表
 * @param copies 打印份数
 * @param options 打印排版选项
 */
expect suspend fun printPdfPages(
    document: PdfDocument,
    pages: List<Int>,
    copies: Int,
    options: PrintOptions = PrintOptions(),
): Result<Unit>

/** 使用系统默认打印机直接打印（不弹出打印对话框），用于批量打印。 */
expect suspend fun printPdfPagesToDefault(
    document: PdfDocument,
    pages: List<Int>,
    copies: Int,
    options: PrintOptions = PrintOptions(),
): Result<Unit>
