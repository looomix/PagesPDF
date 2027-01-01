package com.loomix.yejian

import com.loomix.yejian.core.PdfDocument
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.awt.print.PageFormat
import java.awt.print.Printable
import java.awt.print.PrinterJob
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class PrintSheet(val items: List<Pair<Int, BufferedImage?>>)

private fun toGrayscale(source: BufferedImage): BufferedImage {
    val gray = BufferedImage(source.width, source.height, BufferedImage.TYPE_BYTE_GRAY)
    val g = gray.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
    g.drawImage(source, 0, 0, null)
    g.dispose()
    return gray
}

/** 把小册子模式下的原始页序列补成 4 的倍数并计算每张纸正反面的左右页（null 表示空白页）。 */
private fun bookletSheets(pages: List<Int>): List<List<Int?>> {
    if (pages.isEmpty()) return emptyList()
    val padded = pages.map<Int, Int?> { it }.toMutableList()
    while (padded.size % 4 != 0) padded.add(null)
    val total = padded.size
    val sheets = mutableListOf<List<Int?>>()
    var left = 0
    var right = total - 1
    while (left < right) {
        val frontLeft = padded[left]
        val frontRight = padded[right]
        left++
        right--
        val backLeft = padded[right]
        val backRight = padded[left]
        left++
        right--
        sheets += listOf(frontLeft, frontRight)
        sheets += listOf(backLeft, backRight)
    }
    return sheets
}

private suspend fun printPdfPagesInternal(
    document: PdfDocument,
    pages: List<Int>,
    copies: Int,
    options: PrintOptions,
    showDialog: Boolean,
): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching {
        if (pages.isEmpty()) error("没有可打印的页面")
        val ordered = if (options.reverseOrder) pages.reversed() else pages
        val decoded = ordered.associateWith { pageIndex ->
            val png = document.render(pageIndex, 2f)
            val raw = ImageIO.read(ByteArrayInputStream(png))
                ?: error("无法解码第 ${pageIndex + 1} 页的打印图像")
            if (options.grayscale) toGrayscale(raw) else raw
        }

        // 组装待打印的纸张序列：每张纸包含若干“页索引 + 可选图像”（小册子空白位为 null）。
        val sheets: List<PrintSheet> = if (options.booklet) {
            bookletSheets(ordered).map { pair -> PrintSheet(pair.map { idx -> (idx ?: -1) to (idx?.let { decoded[it] }) }) }
        } else {
            val nUp = when (options.nUp) {
                2, 4, 6, 9 -> options.nUp
                else -> 1
            }
            ordered.chunked(nUp).map { chunk -> PrintSheet(chunk.map { it to decoded[it] }) }
        }

        val job = PrinterJob.getPrinterJob()
        job.jobName = "PagesPDF"
        job.copies = copies.coerceIn(1, 99)
        job.setPrintable(
            object : Printable {
                override fun print(graphics: Graphics, pageFormat: PageFormat, pageIndex: Int): Int {
                    if (pageIndex >= sheets.size) return Printable.NO_SUCH_PAGE
                    val g = graphics as Graphics2D
                    g.color = Color.WHITE
                    g.fillRect(0, 0, pageFormat.width.toInt(), pageFormat.height.toInt())
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
                    val sheet = sheets[pageIndex]
                    val isBookletSheet = options.booklet
                    val count = sheet.items.size
                    if (count > 1 || isBookletSheet) {
                        val columns = if (isBookletSheet) 2 else when (options.nUp) {
                            4, 6, 9 -> if (options.nUp == 4) 2 else 3
                            else -> 2
                        }
                        val rows = if (isBookletSheet) 1 else kotlin.math.ceil(count / columns.toDouble()).toInt().coerceAtLeast(1)
                        val gap = if (isBookletSheet) 6.0 else 12.0
                        val cellW = (pageFormat.imageableWidth - gap * (columns - 1)) / columns
                        val cellH = (pageFormat.imageableHeight - gap * (rows - 1)) / rows
                        sheet.items.forEachIndexed { index, (_, image) ->
                            if (image == null) return@forEachIndexed
                            val col = index % columns
                            val row = index / columns
                            val cellX = pageFormat.imageableX + col * (cellW + gap)
                            val cellY = pageFormat.imageableY + row * (cellH + gap)
                            val scale = minOf(cellW / image.width, cellH / image.height)
                            val drawW = image.width * scale
                            val drawH = image.height * scale
                            val x = cellX + (cellW - drawW) / 2.0
                            val y = cellY + (cellH - drawH) / 2.0
                            g.drawImage(image, x.toInt(), y.toInt(), drawW.toInt(), drawH.toInt(), null)
                            if (options.drawBorder) {
                                g.color = Color(0xFFBFC4CA.toInt())
                                g.stroke = BasicStroke(0.6f)
                                g.drawRect(x.toInt(), y.toInt(), drawW.toInt(), drawH.toInt())
                                g.color = Color.WHITE
                            }
                        }
                    } else {
                        val image = sheet.items.firstOrNull()?.second ?: return Printable.PAGE_EXISTS
                        val scale = minOf(
                            pageFormat.imageableWidth / image.width,
                            pageFormat.imageableHeight / image.height,
                        )
                        val drawWidth = image.width * scale
                        val drawHeight = image.height * scale
                        val x = pageFormat.imageableX + (pageFormat.imageableWidth - drawWidth) / 2.0
                        val y = pageFormat.imageableY + (pageFormat.imageableHeight - drawHeight) / 2.0
                        g.drawImage(image, x.toInt(), y.toInt(), drawWidth.toInt(), drawHeight.toInt(), null)
                    }
                    return Printable.PAGE_EXISTS
                }
            },
        )
        if (showDialog) {
            val accepted = AtomicReference(false)
            SwingUtilities.invokeAndWait { accepted.set(job.printDialog()) }
            if (!accepted.get()) error("已取消打印")
        }
        job.print()
    }
}

actual suspend fun printPdfPages(
    document: PdfDocument,
    pages: List<Int>,
    copies: Int,
    options: PrintOptions,
): Result<Unit> = printPdfPagesInternal(document, pages, copies, options, showDialog = true)

actual suspend fun printPdfPagesToDefault(
    document: PdfDocument,
    pages: List<Int>,
    copies: Int,
    options: PrintOptions,
): Result<Unit> = printPdfPagesInternal(document, pages, copies, options, showDialog = false)
