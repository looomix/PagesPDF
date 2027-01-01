package com.loomix.yejian.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.loomix.yejian.PickedDocument
import com.loomix.yejian.PlatformLazyVerticalScrollbar
import com.loomix.yejian.PlatformVerticalScrollbar
import com.loomix.yejian.PrintOptions
import com.loomix.yejian.buildTextDocx
import com.loomix.yejian.buildTextPptx
import com.loomix.yejian.buildTextXlsx
import com.loomix.yejian.writeBytesToDirectory
import com.loomix.yejian.core.DocumentMeta
import com.loomix.yejian.core.EncryptPolicy
import com.loomix.yejian.core.EncryptionRequest
import com.loomix.yejian.core.NativeBridge
import com.loomix.yejian.core.OcrCorrection
import com.loomix.yejian.core.OcrTextLine
import com.loomix.yejian.core.PdfDocument
import com.loomix.yejian.decodeImageBitmap
import com.loomix.yejian.loadPreference
import com.loomix.yejian.openFolder
import com.loomix.yejian.printPdfPages
import com.loomix.yejian.printPdfPagesToDefault
import com.loomix.yejian.rememberDefaultExportDirectory
import com.loomix.yejian.rememberDirectoryPicker
import com.loomix.yejian.rememberDocumentPicker
import com.loomix.yejian.rememberExternalOpener
import com.loomix.yejian.rememberImagePicker
import com.loomix.yejian.savePreference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private const val PROJECT_URL = "https://github.com/looomix/PagesPDF"
private const val PROJECT_RELEASES_URL = "https://github.com/looomix/PagesPDF/releases"
private const val CONTACT_EMAIL = "wu011111@gmail.com"

enum class ToolDialog(val title: String) {
    Watermark("添加水印"),
    PageNumber("插入页码"),
    Background("页面背景"),
    RemoveWatermark("移除水印"),
    HeaderFooter("页眉页脚"),
    PageSize("统一页面尺寸"),
    Crop("裁剪页面"),
    PageRange("提取或删除页面"),
    SplitPages("拆分页面"),
    InsertPages("插入 PDF 页面"),
    ReplacePage("替换页面"),
    Merge("合并 PDF"),
    Compare("文档比对"),
    Print("打印"),
    Redact("密文涂黑"),
    KeywordRedact("关键词涂黑"),
    Compress("文档压缩"),
    Encrypt("文档加密"),
    Decrypt("解除密码保护"),
    Properties("文档属性"),
    Signature("数字签名"),
    HandSignature("手写 / 图片签名"),
    Ocr("OCR 识别与校对"),
    ExportImage("导出图片"),
    ExtractImages("提取图片"),
    ExportLongImage("导出长图"),
    BatchConvert("批量处理"),
    ExportText("导出文本 / HTML"),
    PdfToWord("PDF 转 Word"),
    PdfToExcel("PDF 转 Excel"),
    PdfToPpt("PDF 转 PPT"),
    BatchPrint("批量打印"),
    Bookmarks("书签编辑"),
    ObjectEditor("插入对象画布"),
    ImagesToPdf("图片转 PDF"),
    FormFill("表单填写"),
    FormCreate("创建表单域"),
    InsertText("插入文字"),
    InsertImage("插入图片"),
    InsertShape("插入形状"),
    InsertLink("插入链接"),
    EditText("编辑文字"),
    AddedObjects("管理已插入内容"),
    AdvancedCenter("高级工具中心"),
    Settings("自定义设置"),
    About("关于 PagesPDF"),
}

@Stable
private class OperationRunner(
    private val scope: CoroutineScope,
    private val onApplied: (PdfDocument, String) -> Unit,
) {
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun run(label: String, operation: () -> PdfDocument) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            val result = runCatching { withContext(Dispatchers.Default) { operation() } }
            result.onSuccess { updated ->
                busy = false
                onApplied(updated, "$label 完成")
            }.onFailure { failure ->
                if (failure is CancellationException) throw failure
                busy = false
                error = friendlyOperationError(label, failure)
            }
        }
    }
}

private fun friendlyOperationError(label: String, failure: Throwable): String {
    val raw = (failure.message ?: failure.toString()).trim()
    val hint = when {
        raw.contains("password", ignoreCase = true) -> "请确认密码正确后重试。"
        raw.contains("signature", ignoreCase = true) -> "该操作会改动已签名内容，请先生成副本再处理。"
        raw.contains("encrypt", ignoreCase = true) -> "请先解除密码保护，或另存为新文件后再操作。"
        raw.contains("permission", ignoreCase = true) || raw.contains("denied", ignoreCase = true) ||
            raw.contains("read-only", ignoreCase = true) -> "请检查文件是否只读，或是否正被其他程序占用。"
        raw.contains("No such file", ignoreCase = true) || raw.contains("not found", ignoreCase = true) ->
            "请确认所选文件仍然存在且路径可访问。"
        raw.contains("I/O", ignoreCase = true) -> "请检查目标文件夹是否存在以及是否有写入权限。"
        else -> "请检查输入内容后重试。"
    }
    return "$label 失败：$raw\n$hint"
}

@Composable
private fun rememberRunner(document: PdfDocument, onApplied: (PdfDocument, String) -> Unit): OperationRunner {
    val scope = rememberCoroutineScope()
    return remember(document) { OperationRunner(scope, onApplied) }
}

@Composable
fun DocumentToolDialog(
    tool: ToolDialog,
    document: PdfDocument,
    pageCount: Int,
    currentPage: Int,
    documentName: String,
    pageWidthPt: Float? = null,
    pageHeightPt: Float? = null,
    selectedPages: Set<Int> = emptySet(),
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
    onSave: (String, ByteArray) -> Unit,
    onEncrypt: (EncryptionRequest) -> Unit = {},
    onGoToPage: (Int) -> Unit = {},
) {
    when (tool) {
        ToolDialog.Watermark -> WatermarkDialog(document, currentPage, onDismiss, onApplied)
        ToolDialog.PageNumber -> PageNumberDialog(document, currentPage, onDismiss, onApplied)
        ToolDialog.Background -> BackgroundDialog(document, currentPage, onDismiss, onApplied)
        ToolDialog.RemoveWatermark -> RemoveWatermarkDialog(document, currentPage, onDismiss, onApplied)
        ToolDialog.HeaderFooter -> HeaderFooterDialog(document, currentPage, onDismiss, onApplied)
        ToolDialog.PageSize -> PageSizeDialog(document, currentPage, pageWidthPt, pageHeightPt, onDismiss, onApplied)
        ToolDialog.PageRange -> PageRangeDialog(document, pageCount, currentPage, onDismiss, onApplied)
        ToolDialog.SplitPages -> SplitPagesDialog(document, pageCount, documentName, onDismiss)
        ToolDialog.Compare -> CompareDialog(document, pageCount, documentName, onDismiss)
        ToolDialog.Crop -> CropDialog(document, pageCount, currentPage, selectedPages, onDismiss, onApplied)
        ToolDialog.InsertPages -> InsertPagesDialog(document, pageCount, onDismiss, onApplied)
        ToolDialog.ReplacePage -> ReplacePageDialog(document, pageCount, currentPage, onDismiss, onApplied)
        ToolDialog.Merge -> MergeDialog(document, onDismiss, onApplied)
        ToolDialog.Print -> PrintDialog(document, pageCount, currentPage, onDismiss)
        ToolDialog.Redact -> RedactDialog(document, currentPage, pageWidthPt, pageHeightPt, onDismiss, onApplied)
        ToolDialog.KeywordRedact -> KeywordRedactDialog(document, pageCount, currentPage, onDismiss, onApplied)
        ToolDialog.Compress -> CompressDialog(document, onDismiss, onApplied)
        ToolDialog.Encrypt -> EncryptDialog(document, onDismiss, onEncrypt)
        ToolDialog.Decrypt -> DecryptDialog(document, onDismiss, onApplied)
        ToolDialog.Properties -> PropertiesDialog(document, onDismiss, onApplied)
        ToolDialog.Signature -> SignatureDialog(document, currentPage, onDismiss, onApplied)
        ToolDialog.HandSignature -> HandSignatureDialog(document, currentPage, onDismiss, onApplied)
        ToolDialog.Ocr -> OcrDialog(document, pageCount, currentPage, onDismiss, onApplied)
        ToolDialog.ExportImage -> ExportImageDialog(document, currentPage, documentName, onDismiss, onApplied)
        ToolDialog.ExtractImages -> ExtractImagesDialog(document, currentPage, onDismiss)
        ToolDialog.ExportLongImage -> ExportLongImageDialog(document, documentName, currentPage, onDismiss)
        ToolDialog.BatchConvert -> BatchConvertDialog(onDismiss)
        ToolDialog.ExportText -> ExportTextDialog(document, documentName, onDismiss, onSave)
        ToolDialog.PdfToWord -> PdfToWordDialog(document, pageCount, documentName, onDismiss, onSave)
        ToolDialog.PdfToExcel -> PdfToOfficeDialog(document, pageCount, documentName, "Excel", onDismiss, onSave)
        ToolDialog.PdfToPpt -> PdfToOfficeDialog(document, pageCount, documentName, "PPT", onDismiss, onSave)
        ToolDialog.BatchPrint -> BatchPrintDialog(document, pageCount, currentPage, onDismiss)
        ToolDialog.Bookmarks -> BookmarksDialog(document, pageCount, currentPage, onDismiss, onApplied, onGoToPage)
        ToolDialog.ObjectEditor -> ObjectEditorDialog(document, currentPage, onDismiss, onApplied)
        ToolDialog.ImagesToPdf -> ImagesToPdfDialog(onDismiss, onApplied)
        ToolDialog.FormFill -> FormFillDialog(document, currentPage, onDismiss, onApplied)
        ToolDialog.FormCreate -> FormCreateDialog(document, currentPage, onDismiss, onApplied)
        ToolDialog.InsertText -> InsertTextDialog(document, currentPage, onDismiss, onApplied)
        ToolDialog.InsertImage -> InsertImageDialog(document, currentPage, onDismiss, onApplied)
        ToolDialog.InsertShape -> InsertShapeDialog(document, currentPage, onDismiss, onApplied)
        ToolDialog.InsertLink -> InsertLinkDialog(document, pageCount, currentPage, onDismiss, onApplied)
        ToolDialog.EditText -> EditTextDialog(document, currentPage, onDismiss, onApplied)
        ToolDialog.AddedObjects -> AddedObjectsDialog(document, currentPage, onDismiss, onApplied)
        ToolDialog.AdvancedCenter -> AdvancedCenterDialog(document, pageCount, currentPage, documentName, onDismiss, onApplied, onSave)
        ToolDialog.Settings -> SettingsDialog(onDismiss)
        ToolDialog.About -> AboutDialog(onDismiss)
    }
}

@Composable
private fun ChoiceChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(26.dp)
            .appClickable(
                onClick = onClick,
                shape = RoundedCornerShape(4.dp),
                selected = selected,
                selectedColor = AccentSoft,
                baseColor = if (selected) AccentSoft else Color.White,
                hoverColor = Hover,
            )
            .border(1.dp, if (selected) Accent else FieldBorder, RoundedCornerShape(4.dp))
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 11.5.sp,
            lineHeight = 15.sp,
            color = if (selected) Accent else Ink,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
private fun ErrorLine(message: String?) {
    val sink = LocalDialogErrorSink.current
    if (sink != null) {
        LaunchedEffect(message) { sink.message = message }
        return
    }
    if (message != null) {
        InfoCard(message, tone = Seal, modifier = Modifier.padding(top = 10.dp))
    }
}

@Composable
private fun WatermarkDialog(
    document: PdfDocument,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    var mode by remember(document) { mutableStateOf(0) }
    var text by remember(document) { mutableStateOf("内部资料 请勿外传") }
    var size by remember(document) { mutableStateOf("48") }
    var opacity by remember(document) { mutableStateOf("25") }
    var angle by remember(document) { mutableStateOf("45") }
    var allPages by remember(document) { mutableStateOf(true) }
    var hideable by remember(document) { mutableStateOf(true) }
    var image by remember(document) { mutableStateOf<PickedDocument?>(null) }
    val pickImage = rememberImagePicker { picked -> image = picked }
    val presets = listOf("内部资料 请勿外传", "机密 禁止外传", "草稿 DRAFT")
    val sizeValue = (size.toFloatOrNull() ?: 48f).coerceIn(8f, 96f)
    val opacityPercent = (opacity.toFloatOrNull() ?: 25f).coerceIn(5f, 95f)
    val angleValue = (angle.toFloatOrNull() ?: 45f).coerceIn(-90f, 90f)

    DialogShell(
        busy = runner.busy,
        title = "添加水印",
        onDismiss = onDismiss,
        width = 640.dp,
        footer = {
            AppButton("取消", onDismiss)
            if (mode == 0) {
                AppButton(
                    text = "添加水印",
                    onClick = {
                        runner.run("添加水印") {
                            document.watermarked(
                                text = text.trim(),
                                pages = if (allPages) emptyList() else listOf(currentPage),
                                size = sizeValue.toDouble(),
                                opacity = (opacityPercent / 100f).toDouble(),
                                angle = angleValue.toDouble(),
                                hideable = hideable,
                            )
                        }
                    },
                    style = AppButtonStyle.Primary,
                    enabled = !runner.busy && text.isNotBlank(),
                )
            } else {
                AppButton(
                    text = "添加图片水印",
                    onClick = {
                        val picked = image
                        if (picked != null) {
                            runner.run("添加图片水印") {
                                document.withImageWatermark(
                                    imageBytes = picked.bytes,
                                    pages = if (allPages) emptyList() else listOf(currentPage),
                                    opacity = (opacityPercent / 100f).toDouble(),
                                    angle = angleValue.toDouble(),
                                    hideable = hideable,
                                )
                            }
                        }
                    },
                    style = AppButtonStyle.Primary,
                    enabled = !runner.busy && image != null,
                )
            }
        },
    ) {
        SegmentedChoice(
            options = listOf("文字水印", "图片水印"),
            selectedIndex = mode,
            onSelect = { mode = it },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Column(Modifier.weight(1f)) {
                if (mode == 0) {
                    SectionTitle("文字预设")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        presets.forEach { preset ->
                            ChoiceChip(preset, selected = text == preset) { text = preset }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    FormField("水印文字", text, { text = it }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FormField("字号 (8–96 pt)", size, { size = it }, modifier = Modifier.weight(1f))
                        FormField("透明度 (5–95%)", opacity, { opacity = it }, modifier = Modifier.weight(1f))
                        FormField("角度 (-90–90°)", angle, { angle = it }, modifier = Modifier.weight(1f))
                    }
                } else {
                    SectionTitle("图片水印")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        AppButton("选择图片（JPG / PNG）", onClick = { pickImage() }, leadingIcon = PdfIcon.Image)
                        if (image != null) {
                            AppButton("清除", onClick = { image = null }, style = AppButtonStyle.Ghost)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    InfoCard(
                        image?.let { "已选择：${it.displayName}（${it.bytes.size / 1024} KB）\n图片将等比缩放并整页居中显示。" }
                            ?: "尚未选择图片。支持 JPG、PNG 格式；图片会作为页面标记写入，可在图层面板中关闭（勾选可隐藏时）。",
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FormField("透明度 (5–95%)", opacity, { opacity = it }, modifier = Modifier.weight(1f))
                        FormField("角度 (-90–90°)", angle, { angle = it }, modifier = Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    CheckRow("全部页面", allPages) { allPages = it }
                    CheckRow("可隐藏（写入可选内容图层）", hideable) { hideable = it }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    if (mode == 0) "参数超出范围时会按以上区间自动收紧，预览与实际写入一致。"
                    else "图片水印会按页面大小自动缩放，透明度与角度超出范围时自动收紧。",
                    fontSize = 11.sp,
                    color = InkSoft,
                )
                ErrorLine(runner.error)
            }
            Column(Modifier.width(172.dp)) {
                SectionTitle("预览")
                Box(
                    modifier = Modifier.width(172.dp).height(224.dp).background(PaperDeep).padding(8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize().background(Color.White)
                            .border(1.dp, DividerColor, RoundedCornerShape(2.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (mode == 0) {
                            Text(
                                text = text.ifBlank { "水印" },
                                color = Ink.copy(alpha = opacityPercent / 100f),
                                fontSize = (sizeValue * 0.28f).coerceIn(10f, 22f).sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(10.dp).rotate(-angleValue),
                            )
                        } else {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                PdfIcon(PdfIcon.Image, tint = Ink.copy(alpha = opacityPercent / 100f), size = 44.dp)
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    image?.displayName ?: "未选择图片",
                                    fontSize = 10.5.sp,
                                    color = InkSoft,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "效果仅供预览，实际水印按页面尺寸生成。",
                    fontSize = 10.5.sp,
                    lineHeight = 15.sp,
                    color = InkSoft,
                )
            }
        }
    }
}

@Composable
private fun RemoveWatermarkDialog(
    document: PdfDocument,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    var allPages by remember(document) { mutableStateOf(true) }
    DialogShell(
        busy = runner.busy,
        title = "移除水印",
        onDismiss = onDismiss,
        width = 520.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "移除水印",
                onClick = {
                    runner.run("移除水印") {
                        document.withoutWatermark(if (allPages) emptyList() else listOf(currentPage))
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy,
            )
        },
    ) {
        InfoCard("移除 PagesPDF 以页面标记方式写入的文字/图片水印（可在图层面板中单独隐藏的那类水印）。已经合并进页面内容的水印不会受影响。")
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CheckRow("全部页面", allPages) { allPages = it }
            CheckRow("仅当前页（第 ${currentPage + 1} 页）", !allPages) { allPages = !it }
        }
        ErrorLine(runner.error)
    }
}
@Composable
private fun InsertPagesDialog(
    document: PdfDocument,
    pageCount: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    var source by remember(document) { mutableStateOf<PickedDocument?>(null) }
    var atText by remember(document) { mutableStateOf("") }
    var rangeText by remember(document) { mutableStateOf("") }
    val pickDocument = rememberDocumentPicker { picked -> source = picked }
    DialogShell(
        busy = runner.busy,
        title = "插入 PDF 页面",
        onDismiss = onDismiss,
        width = 600.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "插入页面",
                onClick = {
                    val picked = source
                    runner.run("插入 PDF 页面") {
                        if (picked == null) throw IllegalArgumentException("请先选择要插入的源 PDF 文件")
                        val at = if (atText.isBlank()) {
                            pageCount
                        } else {
                            val number = atText.trim().toIntOrNull()
                                ?: throw IllegalArgumentException("插入位置必须是 1–$pageCount 的页码")
                            if (number !in 1..pageCount) throw IllegalArgumentException("插入位置必须在 1–$pageCount 之间")
                            number - 1
                        }
                        val sourcePages = if (rangeText.isBlank()) emptyList()
                        else parsePageRange(rangeText, 1_000_000).getOrThrow()
                        document.withInsertedPages(picked.bytes, at, sourcePages)
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy && source != null,
            )
        },
    ) {
        InfoCard("把另一个 PDF 的页面复制并插入到当前文档中。插入完成后会替换当前打开的文档，可另存为新文件。")
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton("选择源 PDF", onClick = { pickDocument() }, leadingIcon = PdfIcon.Open, height = 30.dp)
            Text(
                source?.displayName ?: "尚未选择源文件",
                fontSize = 12.sp,
                color = if (source != null) Ink else InkSoft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FormField(
                "插入位置（第几页之前，留空=末尾；当前共 $pageCount 页）",
                atText,
                { atText = it },
                modifier = Modifier.weight(1f),
            )
            FormField(
                "源页码（如 1-3,5，留空=全部）",
                rangeText,
                { rangeText = it },
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text("提示：源 PDF 中的批注、表单域与标签会随页面一起复制。", fontSize = 11.sp, color = InkSoft)
        ErrorLine(runner.error)
    }
}

@Composable
private fun ReplacePageDialog(
    document: PdfDocument,
    pageCount: Int,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    var source by remember(document) { mutableStateOf<PickedDocument?>(null) }
    var targetsText by remember(document) { mutableStateOf((currentPage + 1).toString()) }
    var rangeText by remember(document) { mutableStateOf("") }
    val pickDocument = rememberDocumentPicker { picked -> source = picked }
    DialogShell(
        busy = runner.busy,
        title = "替换页面",
        onDismiss = onDismiss,
        width = 600.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "替换页面",
                onClick = {
                    val picked = source
                    runner.run("替换页面") {
                        if (picked == null) throw IllegalArgumentException("请先选择用于替换的源 PDF 文件")
                        val targets = parsePageRange(targetsText, pageCount).getOrThrow()
                        if (targets.isEmpty()) throw IllegalArgumentException("请填写要替换的当前文档页码")
                        val sourcePages = if (rangeText.isBlank()) emptyList()
                        else parsePageRange(rangeText, 1_000_000).getOrThrow()
                        document.withReplacedPages(targets, picked.bytes, sourcePages)
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy && source != null,
            )
        },
    ) {
        InfoCard("用源 PDF 的页面替换当前文档中的指定页面，页面总数保持不变。源页码留空时按顺序取源文档最前面的若干页与目标页一一对应。")
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton("选择源 PDF", onClick = { pickDocument() }, leadingIcon = PdfIcon.Open, height = 30.dp)
            Text(
                source?.displayName ?: "尚未选择源文件",
                fontSize = 12.sp,
                color = if (source != null) Ink else InkSoft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FormField(
                "要替换的当前文档页码（如 2,4-5；共 $pageCount 页）",
                targetsText,
                { targetsText = it },
                modifier = Modifier.weight(1f),
            )
            FormField(
                "源页码（留空=顺序取前几页）",
                rangeText,
                { rangeText = it },
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text("提示：替换后原页面及其批注会被移除，目录、链接与跳转目标会自动指向新页面。", fontSize = 11.sp, color = InkSoft)
        ErrorLine(runner.error)
    }
}
@Composable
private fun ExtractImagesDialog(
    document: PdfDocument,
    currentPage: Int,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val defaultExportDir = rememberDefaultExportDirectory()
    var exportDir by remember(document, defaultExportDir) { mutableStateOf(defaultExportDir) }
    val pickDirectory = rememberDirectoryPicker { exportDir = it }
    var allPages by remember(document) { mutableStateOf(true) }
    var busy by remember(document) { mutableStateOf(false) }
    var error by remember(document) { mutableStateOf<String?>(null) }
    var result by remember(document) { mutableStateOf<String?>(null) }

    DialogShell(
        title = "提取图片",
        onDismiss = onDismiss,
        busy = busy,
        width = 600.dp,
        footer = {
            AppButton("关闭", onDismiss)
            AppButton(
                text = if (busy) "正在提取…" else "提取图片",
                onClick = {
                    if (busy) return@AppButton
                    busy = true
                    error = null
                    result = null
                    scope.launch {
                        val outcome = runCatching {
                            withContext(Dispatchers.Default) {
                                document.extractImages(
                                    pages = if (allPages) emptyList() else listOf(currentPage),
                                    outputDir = exportDir,
                                )
                            }
                        }
                        busy = false
                        outcome.onSuccess { text ->
                            val count = if (text.isBlank()) 0 else text.lines().size
                            result = if (count == 0) "当前范围内没有找到可提取的嵌入图片。"
                            else "已提取 $count 张嵌入图片到：$exportDir"
                        }.onFailure { failure ->
                            error = "提取图片失败：${failure.message ?: failure}"
                        }
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !busy,
            )
        },
    ) {
        InfoCard("提取页面中嵌入的原始图片：JPEG 按原样导出，其他格式解码为 PNG 保存到所选目录。")
        Spacer(Modifier.height(10.dp))
        SectionTitle("保存位置")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                exportDir.ifBlank { "尚未选择目录" },
                fontSize = 12.sp,
                color = Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            AppButton("浏览…", onClick = { pickDirectory() }, leadingIcon = PdfIcon.Folder, height = 32.dp)
        }
        Spacer(Modifier.height(10.dp))
        SectionTitle("提取范围")
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CheckRow("全部页面", allPages) { allPages = it }
            CheckRow("仅当前页（第 ${currentPage + 1} 页）", !allPages) { allPages = !it }
        }
        Spacer(Modifier.height(6.dp))
        Text("文件按 page_页码_img_序号 命名，同一图片在多页使用时只导出一次。", fontSize = 11.sp, color = InkSoft)
        ErrorLine(error)
        if (result != null) {
            Spacer(Modifier.height(8.dp))
            InfoCard(result.orEmpty(), tone = SuccessTone)
        }
    }
}
@Composable
private fun PageNumberDialog(
    document: PdfDocument,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    var startText by remember(document) { mutableStateOf("1") }
    var prefix by remember(document) { mutableStateOf("") }
    var suffix by remember(document) { mutableStateOf("") }
    var digitsText by remember(document) { mutableStateOf("1") }
    var sizeText by remember(document) { mutableStateOf("10") }
    var slotIndex by remember(document) { mutableStateOf(0) }
    var allPages by remember(document) { mutableStateOf(true) }
    val slotLabels = listOf("页脚居中", "页脚居右", "页脚居左", "页眉居中", "页眉居右", "页眉居左")
    val slotValues = listOf("bottom-center", "bottom-right", "bottom-left", "top-center", "top-right", "top-left")

    DialogShell(
        busy = runner.busy,
        title = "插入页码",
        onDismiss = onDismiss,
        width = 600.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "写入页码",
                onClick = {
                    runner.run("插入页码") {
                        val start = startText.trim().toLongOrNull()
                            ?: throw IllegalArgumentException("起始页码必须是整数")
                        if (start < 0) throw IllegalArgumentException("起始页码不能为负数")
                        val digits = (digitsText.trim().toIntOrNull() ?: 1).coerceIn(1, 12)
                        val size = (sizeText.trim().toDoubleOrNull() ?: 10.0).coerceIn(1.0, 200.0)
                        document.withPageNumbers(
                            pages = if (allPages) emptyList() else listOf(currentPage),
                            start = start,
                            prefix = prefix,
                            suffix = suffix,
                            digits = digits,
                            slot = slotValues[slotIndex],
                            size = size,
                        )
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy,
            )
        },
    ) {
        InfoCard("按页面顺序写入连续编号，可添加前缀、后缀并选择位置与位数（例如前缀「P-」、3 位、起始 1 得到 P-001、P-002…）。")
        Spacer(Modifier.height(10.dp))
        SectionTitle("位置")
        SegmentedChoice(
            options = listOf("页脚居中", "页脚居右", "页脚居左", "页眉居中", "页眉居右", "页眉居左"),
            selectedIndex = slotIndex,
            onSelect = { slotIndex = it },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FormField("起始页码", startText, { startText = it }, modifier = Modifier.weight(1f))
            FormField("位数 (1–12)", digitsText, { digitsText = it }, modifier = Modifier.weight(1f))
            FormField("字号 (pt)", sizeText, { sizeText = it }, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FormField("前缀（可空）", prefix, { prefix = it }, modifier = Modifier.weight(1f))
            FormField("后缀（可空）", suffix, { suffix = it }, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CheckRow("全部页面", allPages) { allPages = it }
            CheckRow("仅当前页（第 ${currentPage + 1} 页）", !allPages) { allPages = !it }
        }
        Spacer(Modifier.height(6.dp))
        Text("提示：页码以页面标记写入，可在后续用「移除水印」以外的方式单独管理；编号当前仅支持单个字母/数字的西文字体前缀。", fontSize = 11.sp, color = InkSoft)
        ErrorLine(runner.error)
    }
}

@Composable
private fun BackgroundDialog(
    document: PdfDocument,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    var image by remember(document) { mutableStateOf<PickedDocument?>(null) }
    val pickImage = rememberImagePicker { picked -> image = picked }
    var opacityText by remember(document) { mutableStateOf("100") }
    var hideable by remember(document) { mutableStateOf(true) }
    var allPages by remember(document) { mutableStateOf(true) }
    DialogShell(
        busy = runner.busy,
        title = "页面背景",
        onDismiss = onDismiss,
        width = 560.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "设置背景",
                onClick = {
                    val picked = image
                    runner.run("设置页面背景") {
                        if (picked == null) throw IllegalArgumentException("请先选择背景图片")
                        val opacity = (opacityText.trim().toFloatOrNull() ?: 100f).coerceIn(5f, 100f)
                        document.withImageBackground(
                            imageBytes = picked.bytes,
                            pages = if (allPages) emptyList() else listOf(currentPage),
                            opacity = (opacity / 100f).toDouble(),
                            hideable = hideable,
                        )
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy && image != null,
            )
        },
    ) {
        InfoCard("将 JPG/PNG 图片整页铺满作为页面背景，位于页面内容下方，不遮挡文字。")
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton("选择背景图片", onClick = { pickImage() }, leadingIcon = PdfIcon.Image, height = 30.dp)
            Text(
                image?.displayName ?: "尚未选择图片",
                fontSize = 12.sp,
                color = if (image != null) Ink else InkSoft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(10.dp))
        FormField("不透明度 (5–100%)", opacityText, { opacityText = it }, modifier = Modifier.width(200.dp))
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CheckRow("全部页面", allPages) { allPages = it }
            CheckRow("仅当前页（第 ${currentPage + 1} 页）", !allPages) { allPages = !it }
            CheckRow("可隐藏", hideable) { hideable = it }
        }
        ErrorLine(runner.error)
    }
}
@Composable
private fun CropDialog(
    document: PdfDocument,
    pageCount: Int,
    currentPage: Int,
    selectedPages: Set<Int> = emptySet(),
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    var top by remember(document) { mutableStateOf("0") }
    var right by remember(document) { mutableStateOf("0") }
    var bottom by remember(document) { mutableStateOf("0") }
    var left by remember(document) { mutableStateOf("0") }
    var scope by remember(document) { mutableStateOf(if (selectedPages.isNotEmpty()) 2 else 0) }
    DialogShell(
        busy = runner.busy,
        title = "裁剪页面",
        onDismiss = onDismiss,
        width = 560.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "裁剪页面",
                onClick = {
                    runner.run("裁剪页面") {
                        fun parse(label: String, value: String): Double {
                            val number = value.trim().ifBlank { "0" }.toDoubleOrNull()
                                ?: throw IllegalArgumentException("$label 边距必须是数字（mm）")
                            if (number < 0.0 || number > 500.0) throw IllegalArgumentException("$label 边距必须在 0–500 mm 之间")
                            return number
                        }
                        val t = parse("上", top)
                        val r = parse("右", right)
                        val b = parse("下", bottom)
                        val l = parse("左", left)
                        if (maxOf(t, r, b, l) <= 0.0) throw IllegalArgumentException("请至少填写一个大于 0 的裁剪边距")
                        document.cropped(
                            pages = when (scope) {
                                1 -> listOf(currentPage)
                                2 -> selectedPages.sorted().ifEmpty { listOf(currentPage) }
                                else -> (0 until pageCount).toList()
                            },
                            topMm = t,
                            rightMm = r,
                            bottomMm = b,
                            leftMm = l,
                        )
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy,
            )
        },
    ) {
        InfoCard("按四边边距（毫米）裁剪页面可见区域；页面内容不会被删除，但裁剪后无法在应用内还原，建议另存为新文件。")
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FormField("上边距 mm", top, { top = it }, modifier = Modifier.weight(1f))
            FormField("右边距 mm", right, { right = it }, modifier = Modifier.weight(1f))
            FormField("下边距 mm", bottom, { bottom = it }, modifier = Modifier.weight(1f))
            FormField("左边距 mm", left, { left = it }, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            ChoiceChip("全部页面（共 $pageCount 页）", selected = scope == 0) { scope = 0 }
            ChoiceChip("仅当前页（第 ${currentPage + 1} 页）", selected = scope == 1) { scope = 1 }
            if (selectedPages.isNotEmpty()) {
                ChoiceChip("已选页面（${selectedPages.size} 页）", selected = scope == 2) { scope = 2 }
            }
        }
        if (selectedPages.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text("已选页码：${selectedPages.sorted().joinToString("、") { (it + 1).toString() }}（在左侧缩略图中勾选可多选）", fontSize = 11.sp, color = InkSoft)
        } else {
            Spacer(Modifier.height(4.dp))
            Text("提示：在左侧缩略图右上角勾选多页后，可一次裁剪所选页面。", fontSize = 11.sp, color = InkSoft)
        }
        Spacer(Modifier.height(6.dp))
        Text("提示：边距过大会导致页面可见区域为空或为负，届时会提示错误并保持原文档不变。", fontSize = 11.sp, color = InkSoft)
        ErrorLine(runner.error)
    }
}

@Composable
private fun ExportLongImageDialog(
    document: PdfDocument,
    documentName: String,
    currentPage: Int,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val defaultExportDir = rememberDefaultExportDirectory()
    var exportDir by remember(document, defaultExportDir) { mutableStateOf(defaultExportDir) }
    val pickDirectory = rememberDirectoryPicker { exportDir = it }
    var format by remember(document) { mutableStateOf(1) }
    var dpiText by remember(document) { mutableStateOf("144") }
    var qualityText by remember(document) { mutableStateOf("88") }
    var allPages by remember(document) { mutableStateOf(true) }
    var busy by remember(document) { mutableStateOf(false) }
    var error by remember(document) { mutableStateOf<String?>(null) }
    var result by remember(document) { mutableStateOf<String?>(null) }
    val baseName = documentName.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.').ifBlank { "PagesPDF" }

    DialogShell(
        title = "导出长图",
        onDismiss = onDismiss,
        busy = busy,
        width = 600.dp,
        footer = {
            AppButton("关闭", onDismiss)
            AppButton(
                text = if (busy) "正在拼接…" else "导出长图",
                onClick = {
                    if (busy) return@AppButton
                    busy = true
                    error = null
                    result = null
                    scope.launch {
                        val outcome = runCatching {
                            val dpi = (dpiText.trim().toIntOrNull() ?: 144).coerceIn(72, 600)
                            val quality = (qualityText.trim().toIntOrNull() ?: 88).coerceIn(1, 100)
                            withContext(Dispatchers.Default) {
                                document.exportLongImage(
                                    format = if (format == 0) "png" else "jpeg",
                                    dpi = dpi,
                                    quality = quality,
                                    outputDir = exportDir,
                                    prefix = baseName,
                                )
                            }
                        }
                        busy = false
                        outcome.onSuccess { text ->
                            val parts = text.split('\t')
                            val path = parts.getOrNull(0).orEmpty()
                            val size = parts.getOrNull(1)?.toLongOrNull() ?: 0L
                            result = "已导出长图：$path（${size / 1024} KB）"
                        }.onFailure { failure ->
                            error = "导出长图失败：${failure.message ?: failure}"
                        }
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !busy,
            )
        },
    ) {
        InfoCard("把整篇文档按页顺序纵向拼接为一张长图，适合同步到手机或社交平台阅读。拼接后高度上限 30000 像素，过高时请降低 DPI。")
        Spacer(Modifier.height(10.dp))
        SectionTitle("格式")
        SegmentedChoice(
            options = listOf("PNG（无损）", "JPEG（体积小）"),
            selectedIndex = format,
            onSelect = { format = it },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FormField("DPI (72–600)", dpiText, { dpiText = it }, modifier = Modifier.weight(1f))
            if (format == 1) {
                FormField("JPEG 质量 (1–100)", qualityText, { qualityText = it }, modifier = Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(10.dp))
        SectionTitle("保存位置")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                exportDir.ifBlank { "尚未选择目录" },
                fontSize = 12.sp,
                color = Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            AppButton("浏览…", onClick = { pickDirectory() }, leadingIcon = PdfIcon.Folder, height = 32.dp)
        }
        Spacer(Modifier.height(10.dp))
        CheckRow("全部页面（共 ${document.pageCount} 页，按顺序纵向拼接）", allPages) { allPages = it }
        Spacer(Modifier.height(6.dp))
        Text("输出文件名：${baseName}-长图.${if (format == 0) "png" else "jpg"}", fontSize = 11.sp, color = InkSoft)
        ErrorLine(error)
        if (result != null) {
            Spacer(Modifier.height(8.dp))
            InfoCard(result.orEmpty(), tone = SuccessTone)
        }
    }
}

@Composable
private fun BatchConvertDialog(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val defaultExportDir = rememberDefaultExportDirectory()
    var exportDir by remember { mutableStateOf(defaultExportDir) }
    val pickDirectory = rememberDirectoryPicker { exportDir = it }
    var files by remember { mutableStateOf<List<PickedDocument>>(emptyList()) }
    val pickDocuments = rememberDocumentPicker { picked -> files = files + picked }
    var action by remember { mutableStateOf(0) }
    var dpiText by remember { mutableStateOf("144") }
    var qualityText by remember { mutableStateOf("88") }
    var lossless by remember { mutableStateOf(false) }
    var watermarkText by remember { mutableStateOf("内部资料 请勿外传") }
    var userPassword by remember { mutableStateOf("") }
    var ownerPassword by remember { mutableStateOf("") }
    var ocrLanguage by remember { mutableStateOf("zh-cn") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<String>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    val actionLabels = listOf("PNG 图片", "JPEG 图片", "长图 JPEG", "长图 PNG", "TXT 文本", "HTML 文本", "压缩 PDF", "文字水印", "加密 PDF", "OCR 可搜索")
    val needsRaster = action == 0 || action == 1 || action == 2 || action == 3 || (action == 6 && !lossless)
    val needsQuality = action == 0 || action == 1 || action == 2 || (action == 6 && !lossless)
    val needsDpi = needsRaster

    DialogShell(
        title = "批量处理",
        onDismiss = onDismiss,
        busy = busy,
        width = 700.dp,
        footer = {
            AppButton("关闭", onDismiss)
            AppButton(
                text = if (busy) "正在处理…" else "开始处理（${files.size} 个文件）",
                onClick = {
                    if (busy || files.isEmpty()) return@AppButton
                    val wm = watermarkText.trim()
                    if (action == 7 && wm.isBlank()) {
                        error = "请填写要添加的水印文字。"
                        return@AppButton
                    }
                    if (action == 8 && userPassword.isBlank() && ownerPassword.isBlank()) {
                        error = "请至少填写打开密码或权限密码。"
                        return@AppButton
                    }
                    busy = true
                    error = null
                    results = emptyList()
                    progress = "准备开始…"
                    val snapshot = files
                    val targetDir = exportDir.trim()
                    val chosenAction = action
                    val targetDpi = (dpiText.trim().toIntOrNull() ?: 144).coerceIn(72, 600)
                    val quality = (qualityText.trim().toIntOrNull() ?: 88).coerceIn(1, 100)
                    val targetLossless = lossless
                    val targetUserPw = userPassword
                    val targetOwnerPw = ownerPassword
                    val targetOcrLang = ocrLanguage
                    scope.launch {
                        val lines = mutableListOf<String>()
                        val used = mutableSetOf<String>()
                        var success = 0
                        var failed = 0
                        snapshot.forEachIndexed { index, file ->
                            progress = "正在处理 ${index + 1}/${snapshot.size}：${file.displayName}"
                            val outcome = runCatching {
                                withContext(Dispatchers.Default) {
                                    val doc = PdfDocument.openBytes(file.bytes)
                                    try {
                                        val rawName = file.displayName.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.').ifBlank { "document" }
                                        var candidate = rawName
                                        var suffix = 2
                                        while (!used.add(candidate)) {
                                            candidate = "${rawName}_$suffix"
                                            suffix += 1
                                        }
                                        when (chosenAction) {
                                            0 -> doc.exportImages(emptyList(), "png", targetDpi.toDouble(), quality, targetDir, candidate)
                                            1 -> doc.exportImages(emptyList(), "jpeg", targetDpi.toDouble(), quality, targetDir, candidate)
                                            2 -> doc.exportLongImage("jpeg", targetDpi, quality, targetDir, candidate)
                                            3 -> doc.exportLongImage("png", targetDpi, quality, targetDir, candidate)
                                            4 -> doc.exportTextFile("txt", targetDir, candidate)
                                            5 -> doc.exportTextFile("html", targetDir, candidate)
                                            6 -> {
                                                if (targetDir.isBlank()) error("请先选择输出目录")
                                                val updated = if (targetLossless) doc.compressed("lossless") else doc.compressed("raster", targetDpi.toDouble().coerceIn(72.0, 300.0), quality.coerceIn(30, 95))
                                                val outPath = writeBytesToDirectory(targetDir, "$candidate.pdf", updated.bytes())
                                                runCatching { updated.close() }
                                                outPath
                                            }
                                            7 -> {
                                                if (targetDir.isBlank()) error("请先选择输出目录")
                                                val updated = doc.watermarked(text = wm, pages = emptyList(), size = 48.0, opacity = 0.25, angle = 45.0, hideable = true)
                                                val outPath = writeBytesToDirectory(targetDir, "$candidate.pdf", updated.bytes())
                                                runCatching { updated.close() }
                                                outPath
                                            }
                                            8 -> {
                                                if (targetDir.isBlank()) error("请先选择输出目录")
                                                val updated = doc.encrypted(targetUserPw, targetOwnerPw, EncryptPolicy())
                                                val outPath = writeBytesToDirectory(targetDir, "$candidate-encrypted.pdf", updated.bytes())
                                                runCatching { updated.close() }
                                                outPath
                                            }
                                            else -> {
                                                if (targetDir.isBlank()) error("请先选择输出目录")
                                                val updated = doc.withOcrLayer(pages = emptyList(), dpi = 300.0, language = targetOcrLang, threshold = 0.6, corrections = emptyList())
                                                val outPath = writeBytesToDirectory(targetDir, "$candidate-ocr.pdf", updated.bytes())
                                                runCatching { updated.close() }
                                                outPath
                                            }
                                        }
                                    } finally {
                                        runCatching { doc.close() }
                                    }
                                }
                            }
                            outcome.onSuccess {
                                success += 1
                                lines += "成功：${file.displayName}"
                            }.onFailure { failure ->
                                failed += 1
                                lines += "失败：${file.displayName} — ${failure.message ?: failure}"
                            }
                            results = lines.toList()
                        }
                        progress = "完成：成功 $success 个，失败 $failed 个。输出目录：$targetDir"
                        busy = false
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !busy && files.isNotEmpty(),
            )
        },
    ) {
        InfoCard("统一的批量处理中心：一次选择多个 PDF，可批量导出图片 / 长图 / 文本 / HTML，或批量压缩、加水印、加密、OCR 生成可搜索 PDF。单个文件失败不会中断其他文件。")
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton("添加 PDF 文件", onClick = { pickDocuments() }, leadingIcon = PdfIcon.Open, height = 30.dp)
            if (files.isNotEmpty()) {
                AppButton("清空列表", onClick = { files = emptyList(); results = emptyList(); error = null }, style = AppButtonStyle.Ghost, height = 30.dp)
            }
            Text("已选择 ${files.size} 个文件", fontSize = 12.sp, color = InkSoft)
        }
        if (files.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Box(Modifier.fillMaxWidth().heightIn(max = 88.dp).border(1.dp, DividerColor, RoundedCornerShape(4.dp)).padding(6.dp)) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(files) { file ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(file.displayName, fontSize = 11.5.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text("${file.bytes.size / 1024} KB", fontSize = 10.5.sp, color = InkSoft)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        SectionTitle("处理方式")
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                actionLabels.take(5).forEachIndexed { index, label ->
                    ChoiceChip(label, action == index) { action = index; error = null }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                actionLabels.drop(5).forEachIndexed { offset, label ->
                    val index = offset + 5
                    ChoiceChip(label, action == index) { action = index; error = null }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        when (action) {
            6 -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ChoiceChip("无损压缩", lossless) { lossless = true }
                    ChoiceChip("栅格压缩（丢文字层）", !lossless) { lossless = false }
                }
            }
            7 -> {
                FormField("水印文字", watermarkText, { watermarkText = it }, modifier = Modifier.fillMaxWidth())
            }
            8 -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FormField("打开密码（可选）", userPassword, { userPassword = it }, modifier = Modifier.weight(1f))
                    FormField("权限密码（可选）", ownerPassword, { ownerPassword = it }, modifier = Modifier.weight(1f))
                }
            }
            9 -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("识别语言：", fontSize = 12.sp, color = InkSoft)
                    ChoiceChip("简体中文", ocrLanguage == "zh-cn") { ocrLanguage = "zh-cn" }
                    ChoiceChip("繁体中文", ocrLanguage == "zh-tw") { ocrLanguage = "zh-tw" }
                    Text("按 300 DPI 识别全部页面并写入不可见文字层。", fontSize = 10.5.sp, color = InkSoft)
                }
            }
        }
        if (needsRaster || needsDpi || needsQuality) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (needsDpi) FormField("DPI (72–600)", dpiText, { dpiText = it }, modifier = Modifier.weight(1f))
                if (needsQuality) FormField("JPEG 质量 (1–100)", qualityText, { qualityText = it }, modifier = Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(10.dp))
        SectionTitle("输出目录")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                exportDir.ifBlank { "尚未选择目录" },
                fontSize = 12.sp,
                color = Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            AppButton("浏览…", onClick = { pickDirectory() }, leadingIcon = PdfIcon.Folder, height = 32.dp)
        }
        if (progress.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(progress, fontSize = 11.5.sp, color = if (progress.startsWith("完成") && progress.contains("失败 0 个")) SuccessTone else Accent)
        }
        ErrorLine(error)
        if (results.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().heightIn(max = 110.dp).border(1.dp, DividerColor, RoundedCornerShape(4.dp)).background(PaperDeep).padding(8.dp)) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(results) { line ->
                        Text(line, fontSize = 11.sp, color = if (line.startsWith("失败")) Seal else Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun HandSignatureDialog(
    document: PdfDocument,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    var mode by remember(document) { mutableStateOf(0) }
    var strokes by remember(document) { mutableStateOf<List<List<Offset>>>(emptyList()) }
    var image by remember(document) { mutableStateOf<PickedDocument?>(null) }
    val pickImage = rememberImagePicker { picked -> image = picked }
    var anchorIndex by remember(document) { mutableStateOf(1) }
    var widthText by remember(document) { mutableStateOf("50") }
    var heightText by remember(document) { mutableStateOf("18") }
    var marginText by remember(document) { mutableStateOf("15") }
    val anchorLabels = listOf("左下角", "右下角", "底部居中", "左上角", "右上角", "顶部居中", "居中")
    val anchorValues = listOf("bottom-left", "bottom-right", "bottom-center", "top-left", "top-right", "top-center", "center")

    DialogShell(
        busy = runner.busy,
        title = "手写 / 图片签名",
        onDismiss = onDismiss,
        width = 660.dp,
        footer = {
            AppButton("取消", onDismiss)
            if (mode == 0) {
                AppButton(
                    text = "写入签名",
                    onClick = {
                        runner.run("手写签名") {
                            val strokesText = strokes
                                .filter { it.size >= 2 }
                                .joinToString("\n") { stroke -> stroke.joinToString(" ") { "${it.x},${it.y}" } }
                            if (strokesText.isBlank()) throw IllegalArgumentException("请先在画板上手写签名")
                            val width = (widthText.trim().toDoubleOrNull() ?: 50.0).coerceIn(10.0, 300.0)
                            val height = (heightText.trim().toDoubleOrNull() ?: 18.0).coerceIn(5.0, 200.0)
                            val margin = (marginText.trim().toDoubleOrNull() ?: 15.0).coerceIn(0.0, 100.0)
                            document.withInkSignature(
                                pageIndex = currentPage,
                                strokes = strokesText,
                                widthMm = width,
                                heightMm = height,
                                anchor = anchorValues[anchorIndex],
                                marginMm = margin,
                            )
                        }
                    },
                    style = AppButtonStyle.Primary,
                    enabled = !runner.busy && strokes.any { it.size >= 2 },
                )
            } else {
                AppButton(
                    text = "写入签名",
                    onClick = {
                        val picked = image
                        runner.run("图片签名") {
                            if (picked == null) throw IllegalArgumentException("请先选择签名图片（建议透明底 PNG）")
                            val width = (widthText.trim().toDoubleOrNull() ?: 50.0).coerceIn(10.0, 300.0)
                            val height = (heightText.trim().toDoubleOrNull() ?: 18.0).coerceIn(5.0, 200.0)
                            val margin = (marginText.trim().toDoubleOrNull() ?: 15.0).coerceIn(0.0, 100.0)
                            document.withImageSignature(
                                pageIndex = currentPage,
                                imageBytes = picked.bytes,
                                widthMm = width,
                                heightMm = height,
                                anchor = anchorValues[anchorIndex],
                                marginMm = margin,
                            )
                        }
                    },
                    style = AppButtonStyle.Primary,
                    enabled = !runner.busy && image != null,
                )
            }
        },
    ) {
        SegmentedChoice(
            options = listOf("手写签名", "图片签名"),
            selectedIndex = mode,
            onSelect = { mode = it },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        if (mode == 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("在第 ${currentPage + 1} 页的签名板上用鼠标/触屏书写签名（矢量笔画，放大不失真）", fontSize = 11.5.sp, color = InkSoft, modifier = Modifier.weight(1f))
                AppButton("清除重写", onClick = { strokes = emptyList() }, style = AppButtonStyle.Ghost, height = 26.dp)
            }
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier.fillMaxWidth().height(168.dp).background(Color.White)
                    .border(1.dp, DividerColor, RoundedCornerShape(4.dp))
                    .pointerInput(document) {
                        detectDragGestures(
                            onDragStart = { position ->
                                val nx = (position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                val ny = (position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                strokes = strokes + listOf(listOf(Offset(nx, ny)))
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                val position = change.position
                                val nx = (position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                val ny = (position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                val current = strokes
                                if (current.isNotEmpty()) {
                                    val last = current.last()
                                    val updatedStroke: List<Offset> = last + Offset(nx, ny)
                                    strokes = current.dropLast(1) + listOf(updatedStroke)
                                }
                            },
                        )
                    },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    strokes.forEach { stroke ->
                        if (stroke.size >= 2) {
                            val path = Path()
                            stroke.forEachIndexed { index, point ->
                                val x = point.x * size.width
                                val y = point.y * size.height
                                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                            }
                            drawPath(path, color = Color(0xFF101018), style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round))
                        }
                    }
                }
                if (strokes.isEmpty()) {
                    Text("请在此处手写签名", fontSize = 13.sp, color = InkFaint, modifier = Modifier.align(Alignment.Center))
                }
            }
            Spacer(Modifier.height(6.dp))
            Text("笔画将转换为矢量折线写入页面，可无限放大而不模糊；签名为真实内容，请注意留存原始文件。", fontSize = 11.sp, color = InkSoft)
        } else {
            InfoCard("选择一张手写签名的照片或透明底 PNG（JPG/PNG），按指定尺寸与位置直接放置在页面内容上方。建议使用白底或透明底、深色笔迹的图片。")
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("选择图片", onClick = { pickImage() }, leadingIcon = PdfIcon.Image, height = 30.dp)
                Text(
                    image?.displayName ?: "尚未选择图片",
                    fontSize = 12.sp,
                    color = if (image != null) Ink else InkSoft,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        SectionTitle("放置位置：第 ${currentPage + 1} 页")
        SegmentedChoice(
            options = anchorLabels,
            selectedIndex = anchorIndex,
            onSelect = { anchorIndex = it },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FormField("宽度 mm", widthText, { widthText = it }, modifier = Modifier.weight(1f))
            FormField("高度 mm", heightText, { heightText = it }, modifier = Modifier.weight(1f))
            FormField("边距 mm", marginText, { marginText = it }, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(6.dp))
        Text("从纸张边缘计算边距；签名尺寸超过页面可用范围时会提示错误。", fontSize = 11.sp, color = InkSoft)
        ErrorLine(runner.error)
    }
}
@Composable
private fun DecryptDialog(
    document: PdfDocument,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    var password by remember(document) { mutableStateOf("") }
    DialogShell(
        busy = runner.busy,
        title = "解除密码保护",
        onDismiss = onDismiss,
        width = 520.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "解除密码保护",
                onClick = {
                    runner.run("解除密码保护") { document.decrypted(password) }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy,
            )
        },
    ) {
        InfoCard("移除文档的打开密码与权限限制，另存为未加密 PDF。请输入打开密码或所有者密码；仅限制编辑/打印的文档可留空密码直接解除。")
        Spacer(Modifier.height(10.dp))
        FormField("密码（打开密码或所有者密码）", password, { password = it }, modifier = Modifier.fillMaxWidth(), password = true)
        Spacer(Modifier.height(6.dp))
        Text("解除后请通过「另存为」保存为新文件，原加密文件不会被改写。", fontSize = 11.sp, color = InkSoft)
        ErrorLine(runner.error)
    }
}
@Composable
private fun HeaderFooterDialog(
    document: PdfDocument,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    var slots by remember(document) { mutableStateOf(List(6) { "" }) }
    var activeSlot by remember(document) { mutableStateOf(4) }
    var folioSize by remember(document) { mutableStateOf("9") }
    var allPages by remember(document) { mutableStateOf(true) }
    val labels = listOf("页眉 · 左", "页眉 · 中", "页眉 · 右", "页脚 · 左", "页脚 · 中", "页脚 · 右")
    val placeholders = listOf(
        "{page}" to "当前页码",
        "{pages}" to "总页数",
        "{label}" to "页标签",
        "{date}" to "当前日期",
        "{file}" to "文件名",
    )
    fun updateSlot(index: Int, value: String) {
        slots = slots.toMutableList().also { it[index] = value }
    }
    fun preview(value: String): String = value
        .replace("{page}", "1")
        .replace("{pages}", "13")
        .replace("{label}", "1")
        .replace("{date}", "2026-12-30")
        .replace("{file}", "文档.pdf")

    DialogShell(
        busy = runner.busy,
        title = "页眉页脚",
        onDismiss = onDismiss,
        width = 640.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "写入页眉页脚",
                onClick = {
                    val fontSize = (folioSize.toDoubleOrNull() ?: 9.0).coerceIn(1.0, 500.0)
                    runner.run("写入页眉页脚") {
                        document.withHeaderFooter(
                            slots = slots,
                            pages = if (allPages) emptyList() else listOf(currentPage),
                            size = fontSize,
                        )
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy && slots.any { it.isNotBlank() },
            )
        },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Column(Modifier.weight(1f)) {
                SectionTitle("页眉 · 页脚内容")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (index in 0..2) {
                        FormField(
                            label = labels[index],
                            value = slots[index],
                            onValueChange = { updateSlot(index, it) },
                            onFocus = { activeSlot = index },
                            highlighted = activeSlot == index,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (index in 3..5) {
                        FormField(
                            label = labels[index],
                            value = slots[index],
                            onValueChange = { updateSlot(index, it) },
                            onFocus = { activeSlot = index },
                            highlighted = activeSlot == index,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("点击输入框后，把占位符插入到当前栏：", fontSize = 11.sp, color = InkSoft)
                Spacer(Modifier.height(5.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    placeholders.forEach { (token, label) ->
                        ChoiceChip("$label $token", selected = false) {
                            updateSlot(activeSlot, slots[activeSlot] + token)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                    FormField("字号 (pt)", folioSize, { folioSize = it }, modifier = Modifier.width(110.dp))
                    SegmentedChoice(
                        options = listOf("全部页面", "仅当前页（第 ${currentPage + 1} 页）"),
                        selectedIndex = if (allPages) 0 else 1,
                        onSelect = { allPages = it == 0 },
                        modifier = Modifier.weight(1f),
                    )
                }
                ErrorLine(runner.error)
            }
            Column(Modifier.width(172.dp)) {
                SectionTitle("页面预览")
                Box(
                    modifier = Modifier.width(172.dp).height(224.dp).background(PaperDeep).padding(8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize().background(Color.White)
                            .border(1.dp, DividerColor, RoundedCornerShape(2.dp))
                            .padding(horizontal = 7.dp, vertical = 6.dp),
                    ) {
                        Row(Modifier.fillMaxWidth()) {
                            for (index in 0..2) {
                                Text(
                                    text = preview(slots[index]).ifBlank { " " },
                                    fontSize = 7.5.sp,
                                    lineHeight = 10.sp,
                                    color = InkSoft,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = when (index) {
                                        0 -> TextAlign.Start
                                        1 -> TextAlign.Center
                                        else -> TextAlign.End
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        Box(Modifier.weight(1f))
                        Row(Modifier.fillMaxWidth()) {
                            for (index in 3..5) {
                                Text(
                                    text = preview(slots[index]).ifBlank { " " },
                                    fontSize = 7.5.sp,
                                    lineHeight = 10.sp,
                                    color = InkSoft,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = when (index) {
                                        3 -> TextAlign.Start
                                        4 -> TextAlign.Center
                                        else -> TextAlign.End
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "页眉页脚会随页面尺寸统一等比缩放。",
                    fontSize = 10.5.sp,
                    lineHeight = 15.sp,
                    color = InkSoft,
                )
            }
        }
    }
}

private data class PaperOption(
    val id: String,
    val name: String,
    val dimension: String,
    val widthMm: Float,
    val heightMm: Float,
)

@Composable
private fun PageSizeDialog(
    document: PdfDocument,
    currentPage: Int,
    pageWidthPt: Float?,
    pageHeightPt: Float?,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    val papers = remember {
        listOf(
            PaperOption("a4", "A4", "210 × 297 mm", 210f, 297f),
            PaperOption("a5", "A5", "148 × 210 mm", 148f, 210f),
            PaperOption("a6", "A6", "105 × 148 mm", 105f, 148f),
            PaperOption("a3", "A3", "297 × 420 mm", 297f, 420f),
            PaperOption("letter", "Letter", "216 × 279 mm", 216f, 279f),
            PaperOption("legal", "Legal", "216 × 356 mm", 216f, 356f),
        )
    }
    val currentLandscape = pageWidthPt != null && pageHeightPt != null && pageWidthPt > pageHeightPt
    val detectedId = remember(pageWidthPt, pageHeightPt) {
        if (pageWidthPt == null || pageHeightPt == null) {
            "a4"
        } else {
            val pw = minOf(pageWidthPt, pageHeightPt) / 72f * 25.4f
            val ph = maxOf(pageWidthPt, pageHeightPt) / 72f * 25.4f
            papers.minByOrNull { abs(it.widthMm - pw) + abs(it.heightMm - ph) }?.id ?: "a4"
        }
    }
    var selected by remember(document) { mutableStateOf(detectedId) }
    var landscape by remember(document) { mutableStateOf(currentLandscape) }
    var allPages by remember(document) { mutableStateOf(true) }
    val paper = papers.firstOrNull { it.id == selected } ?: papers.first()
    val selectedName = if (landscape) "$selected-landscape" else selected
    val previewW = if (landscape) paper.heightMm else paper.widthMm
    val previewH = if (landscape) paper.widthMm else paper.heightMm
    val scale = minOf(118f / previewW, 92f / previewH)
    DialogShell(
        busy = runner.busy,
        title = "统一页面尺寸",
        onDismiss = onDismiss,
        width = 640.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "统一为 ${paper.name}${if (landscape) " 横向" else " 纵向"}",
                onClick = {
                    runner.run("统一页面尺寸") {
                        document.withPageSize(
                            sizeName = selectedName,
                            pages = if (allPages) emptyList() else listOf(currentPage),
                        )
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy,
            )
        },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Column(Modifier.weight(1f)) {
                InfoCard("原页面内容会等比缩放并居中到新纸张；水印、页眉页脚也会同步缩放，不会裁切。")
                Spacer(Modifier.height(10.dp))
                SectionTitle("纸张尺寸")
                for (row in papers.chunked(3)) {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        row.forEach { option ->
                            val isSelected = selected == option.id
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .appClickable(
                                        onClick = { selected = option.id },
                                        shape = RoundedCornerShape(4.dp),
                                        selected = isSelected,
                                        selectedColor = AccentSoft,
                                        baseColor = Color.White,
                                        hoverColor = Hover,
                                    )
                                    .border(
                                        if (isSelected) 1.5.dp else 1.dp,
                                        if (isSelected) Accent else FieldBorder,
                                        RoundedCornerShape(4.dp),
                                    )
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    option.name,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isSelected) Accent else Ink,
                                )
                                Spacer(Modifier.height(1.dp))
                                Text(option.dimension, fontSize = 10.5.sp, color = InkSoft)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                SectionTitle("方向与应用范围")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SegmentedChoice(
                        options = listOf("纵向", "横向"),
                        selectedIndex = if (landscape) 1 else 0,
                        onSelect = { landscape = it == 1 },
                        modifier = Modifier.weight(0.8f),
                    )
                    SegmentedChoice(
                        options = listOf("全部页面", "仅第 ${currentPage + 1} 页"),
                        selectedIndex = if (allPages) 0 else 1,
                        onSelect = { allPages = it == 0 },
                        modifier = Modifier.weight(1f),
                    )
                }
                ErrorLine(runner.error)
            }
            Column(Modifier.width(148.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                SectionTitle("效果预览")
                Box(
                    modifier = Modifier.width(148.dp).height(150.dp).background(PaperDeep)
                        .border(1.dp, DividerColor, RoundedCornerShape(4.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .width((previewW * scale).dp)
                            .height((previewH * scale).dp)
                            .background(Color.White)
                            .border(1.dp, DividerColor, RoundedCornerShape(1.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "${paper.name}${if (landscape) " 横向" else ""}",
                            fontSize = 10.sp,
                            color = InkSoft,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    if (pageWidthPt != null && pageHeightPt != null) {
                        val wMm = pageWidthPt / 72f * 25.4f
                        val hMm = pageHeightPt / 72f * 25.4f
                        "当前页约 %.0f × %.0f mm，已自动预选最接近的纸张。".format(wMm, hMm)
                    } else {
                        "未读取到当前页尺寸，默认预选 A4。"
                    },
                    fontSize = 10.5.sp,
                    color = InkSoft,
                    lineHeight = 15.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun PrintDialog(
    document: PdfDocument,
    pageCount: Int,
    currentPage: Int,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var scopeMode by remember(document) { mutableStateOf(0) }
    var rangeText by remember(document) { mutableStateOf("1-$pageCount") }
    var copiesText by remember(document) { mutableStateOf("1") }
    var layoutIndex by remember(document) { mutableStateOf(0) }
    var grayscale by remember(document) { mutableStateOf(false) }
    var reverse by remember(document) { mutableStateOf(false) }
    var busy by remember(document) { mutableStateOf(false) }
    var status by remember(document) { mutableStateOf<String?>(null) }
    var statusError by remember(document) { mutableStateOf(false) }
    var statusOk by remember(document) { mutableStateOf(false) }
    val parsed = remember(rangeText, pageCount) { parsePageRange(rangeText, pageCount) }
    val pages = when (scopeMode) {
        0 -> (0 until pageCount).toList()
        1 -> listOf(currentPage)
        else -> parsed.getOrNull().orEmpty()
    }
    val copies = (copiesText.toIntOrNull() ?: 1).coerceIn(1, 99)
    val layoutLabels = listOf("单页", "2 合 1", "4 合 1", "6 合 1", "9 合 1", "小册子")
    val nUpValues = listOf(1, 2, 4, 6, 9, 2)
    val printOptions = PrintOptions(
        nUp = nUpValues[layoutIndex],
        booklet = layoutIndex == 5,
        grayscale = grayscale,
        reverseOrder = reverse,
    )
    val sheetCount = when {
        layoutIndex == 5 -> ((pages.size + 3) / 4) * 2
        nUpValues[layoutIndex] > 1 -> (pages.size + nUpValues[layoutIndex] - 1) / nUpValues[layoutIndex]
        else -> pages.size
    }
    val rangeHint = when {
        scopeMode == 2 && parsed.isFailure -> parsed.exceptionOrNull()?.message ?: "页面范围格式不正确"
        pages.isEmpty() -> "请输入至少一个页码"
        else -> "已选择 ${pages.size} 页，共 $copies 份；按当前排版约需 $sheetCount 张纸" +
            if (layoutIndex == 5) "（小册子建议在系统打印对话框中选择横向纸张）。" else "。"
    }

    DialogShell(
        title = "打印",
        onDismiss = onDismiss,
        busy = busy,
        width = 600.dp,
        footer = {
            AppButton("关闭", onDismiss)
            AppButton(
                text = if (busy) "正在准备打印…" else "打印",
                onClick = {
                    if (busy || pages.isEmpty()) return@AppButton
                    busy = true
                    status = null
                    statusError = false
                    statusOk = false
                    val targetPages = pages
                    val targetCopies = copies
                    val targetOptions = printOptions
                    scope.launch {
                        val result = printPdfPages(document, targetPages, targetCopies, targetOptions)
                        result.onSuccess {
                            status = "已发送到打印机：第 ${formatPageSelection(targetPages)} 页，共 $targetCopies 份，${layoutLabels[layoutIndex]}排版" +
                                (if (grayscale) "，灰度" else "") + (if (reverse) "，逆序" else "") + "。"
                            statusError = false
                            statusOk = true
                        }.onFailure { failure ->
                            val cancelled = failure.message == "已取消打印"
                            statusError = !cancelled
                            statusOk = false
                            status = if (cancelled) "已取消打印。" else "打印失败：${failure.message ?: failure}"
                        }
                        busy = false
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !busy && pages.isNotEmpty(),
                leadingIcon = PdfIcon.Print,
            )
        },
    ) {
        InfoCard("点击「打印」后打开系统打印对话框，可选择打印机、纸张与方向；支持多页合并、小册子、灰度与逆序打印。如需输出为 PDF 虚拟打印，请在系统对话框中选择「Microsoft Print to PDF」（Windows 自带，无需另装驱动）。")
        Spacer(Modifier.height(10.dp))
        SectionTitle("打印范围")
        SegmentedChoice(
            options = listOf("全部页面", "当前页（第 ${currentPage + 1} 页）", "自定义范围"),
            selectedIndex = scopeMode,
            onSelect = { scopeMode = it; status = null },
            modifier = Modifier.fillMaxWidth(),
        )
        if (scopeMode == 2) {
            Spacer(Modifier.height(8.dp))
            FormField(
                label = "页码范围（共 $pageCount 页）",
                value = rangeText,
                onValueChange = { rangeText = it; status = null },
                placeholder = "例如 1-3,5,8-10",
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(10.dp))
        SectionTitle("排版方式")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            layoutLabels.forEachIndexed { index, label ->
                ChoiceChip(label, index == layoutIndex) { layoutIndex = index; status = null }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
            CheckRow("灰度打印", grayscale) { grayscale = it }
            CheckRow("逆序打印（从最后一页开始）", reverse) { reverse = it }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
            FormField(
                label = "打印份数（1–99）",
                value = copiesText,
                onValueChange = { copiesText = it.filter { ch -> ch.isDigit() }.take(2) },
                modifier = Modifier.width(160.dp),
            )
            Text(
                "× $copies 份",
                fontSize = 12.sp,
                color = InkSoft,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        InfoCard(
            rangeHint,
            tone = when {
                scopeMode == 2 && parsed.isFailure -> Seal
                scopeMode == 2 && pages.isEmpty() -> WarningTone
                else -> InfoTone
            },
        )
        if (status != null) {
            Spacer(Modifier.height(8.dp))
            InfoCard(status.orEmpty(), tone = when { statusError -> Seal; statusOk -> SuccessTone; else -> InfoTone })
        }
    }
}

@Composable
private fun MergeDialog(
    document: PdfDocument,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    var includeCurrent by remember(document) { mutableStateOf(true) }
    var items by remember(document) { mutableStateOf<List<PickedDocument>>(emptyList()) }
    val pickDocument = rememberDocumentPicker { picked -> items = items + picked }
    val listState = rememberLazyListState()
    val totalInputs = items.size + if (includeCurrent) 1 else 0

    DialogShell(
        busy = runner.busy,
        title = "合并 PDF",
        onDismiss = onDismiss,
        width = 600.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "合并并替换当前文档",
                onClick = {
                    val order = items
                    runner.run("合并 PDF") {
                        val inputs = buildList {
                            if (includeCurrent) add(document.bytes())
                            order.forEach { add(it.bytes) }
                        }
                        PdfDocument.mergeDocuments(inputs)
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy && totalInputs >= 1 && (items.isNotEmpty() || !includeCurrent),
            )
        },
    ) {
        InfoCard("按列表顺序合并为一个新文档：当前文档可放在最前，随后是选择的 PDF 文件。合并完成后会替换当前打开的文档，可另存为新文件。")
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton("添加 PDF 文件", onClick = { pickDocument() }, leadingIcon = PdfIcon.Open, height = 30.dp)
            Spacer(Modifier.weight(1f))
            Text("已添加 ${items.size} 个文件", fontSize = 11.sp, color = InkSoft)
        }
        Spacer(Modifier.height(8.dp))
        CheckRow("合并顺序中包含当前文档（放在最前）", includeCurrent) { includeCurrent = it }
        Spacer(Modifier.height(8.dp))
        SectionTitle("合并顺序")
        Box(
            Modifier.fillMaxWidth().height(180.dp)
                .border(1.dp, FieldBorder, RoundedCornerShape(4.dp))
                .background(Color.White),
        ) {
            if (items.isEmpty()) {
                Text(
                    "还没有添加其他 PDF 文件。",
                    fontSize = 12.sp,
                    color = InkSoft,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(count = items.size, key = { index -> "${items[index].displayName}-$index" }) { index ->
                        val item = items[index]
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${index + 1 + if (includeCurrent) 1 else 0}.",
                                fontSize = 11.sp,
                                color = InkSoft,
                                modifier = Modifier.width(26.dp),
                            )
                            Text(
                                item.displayName,
                                fontSize = 12.sp,
                                color = Ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            AppButton(
                                "上移",
                                onClick = {
                                    if (index > 0) {
                                        items = items.toMutableList().also { list ->
                                            val tmp = list[index]
                                            list[index] = list[index - 1]
                                            list[index - 1] = tmp
                                        }
                                    }
                                },
                                enabled = index > 0,
                                style = AppButtonStyle.Ghost,
                                height = 24.dp,
                            )
                            AppButton(
                                "下移",
                                onClick = {
                                    if (index < items.lastIndex) {
                                        items = items.toMutableList().also { list ->
                                            val tmp = list[index]
                                            list[index] = list[index + 1]
                                            list[index + 1] = tmp
                                        }
                                    }
                                },
                                enabled = index < items.lastIndex,
                                style = AppButtonStyle.Ghost,
                                height = 24.dp,
                            )
                            AppButton(
                                "移除",
                                onClick = { items = items.filterIndexed { i, _ -> i != index } },
                                style = AppButtonStyle.Ghost,
                                height = 24.dp,
                            )
                        }
                    }
                }
                Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
                    PlatformLazyVerticalScrollbar(listState, Modifier.fillMaxHeight())
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "提示：可将多个 PDF 按任意顺序合并；合并后原文档不会自动覆盖磁盘文件。",
            fontSize = 10.5.sp,
            color = InkSoft,
        )
        ErrorLine(runner.error)
    }
}

@Composable
private fun PageRangeDialog(
    document: PdfDocument,
    pageCount: Int,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    var input by remember(document) { mutableStateOf((currentPage + 1).toString()) }
    var mode by remember(document) { mutableStateOf(0) }
    val parsed = remember(input, pageCount) { parsePageRange(input, pageCount) }
    val indices = parsed.getOrNull()
    val validCount = indices?.size ?: 0
    val canApply = indices != null && indices.isNotEmpty() && (mode == 0 || indices.size < pageCount)

    DialogShell(
        busy = runner.busy,
        title = "提取或删除页面",
        onDismiss = onDismiss,
        width = 520.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = if (mode == 0) "提取为新文档" else "删除所选页面",
                onClick = {
                    val target = indices ?: return@AppButton
                    if (mode == 0) {
                        runner.run("提取页面") { document.extracted(target) }
                    } else {
                        runner.run("删除页面") { document.deleted(target) }
                    }
                },
                style = if (mode == 0) AppButtonStyle.Primary else AppButtonStyle.Danger,
                enabled = !runner.busy && canApply,
            )
        },
    ) {
        SectionTitle("页面范围（共 $pageCount 页）")
        FormField(
            label = "",
            value = input,
            onValueChange = { input = it },
            placeholder = "例如 1-3,5,8-10",
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        val hint = when {
            parsed.isFailure -> parsed.exceptionOrNull()?.message ?: "页面范围格式不正确"
            indices.isNullOrEmpty() -> "请输入至少一个页码"
            mode == 1 && indices.size >= pageCount -> "不能删除全部页面，至少保留 1 页"
            else -> "已选择 $validCount 页：${formatPageSelection(indices)}"
        }
        InfoCard(
            hint,
            tone = when {
                parsed.isFailure -> Seal
                mode == 1 && indices != null && indices.size >= pageCount -> WarningTone
                else -> InfoTone
            },
        )
        Spacer(Modifier.height(10.dp))
        SectionTitle("操作方式")
        SegmentedChoice(
            options = listOf("提取为新文档", "从当前文档删除"),
            selectedIndex = mode,
            onSelect = { mode = it },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (mode == 0) "提取后只保留所选页面，原文档内容不变，可另存为新文件。"
            else "删除后其余页面保持原顺序；建议操作前先另存备份。",
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = InkSoft,
        )
        ErrorLine(runner.error)
    }
}

private fun parsePageRange(text: String, pageCount: Int): Result<List<Int>> {
    val cleaned = text.trim().replace('，', ',').replace('、', ',').replace(' ', ',')
    if (cleaned.isEmpty()) return Result.success(emptyList())
    val picked = LinkedHashSet<Int>()
    for (part in cleaned.split(',').filter { it.isNotBlank() }) {
        if (part.contains('-')) {
            val bounds = part.split('-')
            if (bounds.size != 2) return Result.failure(IllegalArgumentException("无法识别“$part”，请使用 3-7 这样的范围"))
            val start = bounds[0].trim().toIntOrNull()
            val end = bounds[1].trim().toIntOrNull()
            if (start == null || end == null) return Result.failure(IllegalArgumentException("无法识别“$part”，页码必须是数字"))
            if (start > end) return Result.failure(IllegalArgumentException("范围“$part”的起始页不能大于结束页"))
            if (start < 1 || end > pageCount) return Result.failure(IllegalArgumentException("页码超出范围（1–$pageCount）"))
            for (page in start..end) picked += page - 1
        } else {
            val page = part.trim().toIntOrNull()
                ?: return Result.failure(IllegalArgumentException("无法识别“$part”，页码必须是数字"))
            if (page < 1 || page > pageCount) return Result.failure(IllegalArgumentException("页码超出范围（1–$pageCount）"))
            picked += page - 1
        }
    }
    return Result.success(picked.toList())
}

private fun formatPageSelection(indices: List<Int>): String {
    if (indices.isEmpty()) return "无"
    val preview = indices.take(12).joinToString("、") { (it + 1).toString() }
    return if (indices.size > 12) "$preview 等" else preview
}

@Composable
private fun RedactDialog(
    document: PdfDocument,
    currentPage: Int,
    pageWidthPt: Float?,
    pageHeightPt: Float?,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    var x by remember(document) { mutableStateOf("72") }
    var y by remember(document) { mutableStateOf("72") }
    var w by remember(document) { mutableStateOf("300") }
    var h by remember(document) { mutableStateOf("24") }
    val values = listOf(x, y, w, h).map { it.trim().toFloatOrNull() }
    val valid = values.all { it != null && it.isFinite() } && (values[2] ?: 0f) > 0f && (values[3] ?: 0f) > 0f

    DialogShell(
        busy = runner.busy,
        title = "密文涂黑（第 ${currentPage + 1} 页）",
        onDismiss = onDismiss,
        width = 640.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "永久涂黑该区域",
                onClick = {
                    val (rx, ry, rw, rh) = values.map { it ?: 0f }
                    runner.run("密文涂黑") { document.redacted(currentPage, rx, ry, rw, rh) }
                },
                style = AppButtonStyle.Danger,
                enabled = !runner.busy && valid,
            )
        },
    ) {
        InfoCard(
            "涂黑会永久移除本页该区域内容：本页将转为高分辨率图像，被遮住的内容无法再复制或搜索，且不能还原。",
            tone = WarningTone,
        )
        Spacer(Modifier.height(10.dp))
        SectionTitle("涂黑区域（单位 pt，坐标原点在页面左上角）")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FormField("X", x, { x = it }, modifier = Modifier.weight(1f))
            FormField("Y", y, { y = it }, modifier = Modifier.weight(1f))
            FormField("宽", w, { w = it }, modifier = Modifier.weight(1f))
            FormField("高", h, { h = it }, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        if (pageWidthPt != null && pageHeightPt != null) {
            Text(
                "当前页尺寸约 %.0f × %.0f pt；例如要涂黑顶部标题栏，可取 X=0、Y=0、宽=页面宽度。".format(pageWidthPt, pageHeightPt),
                fontSize = 11.sp,
                color = InkSoft,
                lineHeight = 16.sp,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text("建议先另存一份副本，再对当前文档执行涂黑。", fontSize = 11.sp, color = InkSoft)
        ErrorLine(runner.error)
    }
}

private fun collectRedactionTargets(
    document: PdfDocument,
    pages: List<Int>,
    keyword: String,
    regexMode: Boolean,
    caseSensitive: Boolean,
): List<Pair<Int, List<FloatArray>>> {
    val pattern: Regex? = if (regexMode) runCatching { Regex(keyword) }.getOrNull() else null
    if (regexMode && pattern == null) return emptyList()
    val targets = mutableListOf<Pair<Int, List<FloatArray>>>()
    pages.forEach { pageIndex ->
        val rects = mutableListOf<FloatArray>()
        document.pageLines(pageIndex).forEach { box ->
            val matched = if (regexMode) {
                pattern!!.containsMatchIn(box.text)
            } else {
                box.text.contains(keyword, ignoreCase = !caseSensitive)
            }
            if (matched) {
                val w = (box.x1 - box.x0).coerceAtLeast(4f) + 2f
                val h = (box.y1 - box.y0).coerceAtLeast(6f) + 2f
                rects += floatArrayOf(box.x0 - 1f, box.y0 - 1f, w, h)
            }
        }
        if (rects.isNotEmpty()) targets += pageIndex to rects
    }
    return targets
}

@Composable
private fun KeywordRedactDialog(
    document: PdfDocument,
    pageCount: Int,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val runner = rememberRunner(document, onApplied)
    var keyword by remember(document) { mutableStateOf("") }
    var regexMode by remember(document) { mutableStateOf(false) }
    var caseSensitive by remember(document) { mutableStateOf(false) }
    var allPages by remember(document) { mutableStateOf(true) }
    var preview by remember(document) { mutableStateOf<String?>(null) }
    var previewBusy by remember(document) { mutableStateOf(false) }
    val patternValid = !regexMode || runCatching { Regex(keyword) }.isSuccess

    LaunchedEffect(document, keyword, regexMode, caseSensitive, allPages, currentPage) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) {
            preview = null
            previewBusy = false
            return@LaunchedEffect
        }
        previewBusy = true
        preview = withContext(Dispatchers.Default) {
            val targets = runCatching {
                collectRedactionTargets(
                    document,
                    if (allPages) (0 until pageCount).toList() else listOf(currentPage),
                    trimmed,
                    regexMode,
                    caseSensitive,
                )
            }.getOrNull()
            if (targets == null) {
                "正在扫描页面文字…"
            } else {
                val total = targets.sumOf { it.second.size }
                if (total == 0) "未找到匹配文字" else "匹配 $total 行，分布在 ${targets.size} 页：${targets.joinToString("、") { "第 ${it.first + 1} 页(${it.second.size} 行)" }}"
            }
        }
        previewBusy = false
    }

    DialogShell(
        busy = runner.busy,
        title = "关键词密文涂黑",
        onDismiss = onDismiss,
        width = 640.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "永久涂黑匹配内容",
                onClick = {
                    val trimmed = keyword.trim()
                    if (trimmed.isBlank() || !patternValid) return@AppButton
                    runner.run("关键词密文涂黑") {
                        val pages = if (allPages) (0 until pageCount).toList() else listOf(currentPage)
                        val targets = collectRedactionTargets(
                            document, pages, trimmed, regexMode, caseSensitive,
                        )
                        if (targets.isEmpty()) throw IllegalArgumentException("未找到匹配的文字，请检查关键词或范围")
                        var current = document
                        targets.forEach { (pageIndex, rects) ->
                            current = current.redactedRects(pageIndex, rects)
                        }
                        current
                    }
                },
                style = AppButtonStyle.Danger,
                enabled = !runner.busy && keyword.isNotBlank() && patternValid,
            )
        },
    ) {
        InfoCard(
            "在页面文字层中查找关键词或正则表达式，并把匹配到的整行文字区域永久涂黑：被涂黑的页面会栅格化，原文字无法再复制或搜索，且不能还原。",
            tone = WarningTone,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ChoiceChip("关键词", !regexMode) { regexMode = false }
            ChoiceChip("正则表达式", regexMode) { regexMode = true }
            ChoiceChip(if (caseSensitive) "区分大小写" else "忽略大小写", caseSensitive) { caseSensitive = !caseSensitive }
        }
        Spacer(Modifier.height(8.dp))
        FormField(
            label = if (regexMode) "正则表达式（例如 身份证[:：]?\\d{17}[\\dXx]）" else "要涂黑的关键词（例如 身份证号 / 手机号）",
            value = keyword,
            onValueChange = { keyword = it },
            modifier = Modifier.fillMaxWidth(),
        )
        if (!patternValid) {
            Spacer(Modifier.height(4.dp))
            Text("正则表达式格式不正确。", fontSize = 11.sp, color = Seal)
        }
        Spacer(Modifier.height(10.dp))
        SectionTitle("查找范围")
        SegmentedChoice(
            options = listOf("全部页面（$pageCount 页）", "当前页（第 ${currentPage + 1} 页）"),
            selectedIndex = if (allPages) 0 else 1,
            onSelect = { allPages = it == 0 },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        InfoCard(
            when {
                keyword.isBlank() -> "输入关键词后会自动扫描匹配结果。"
                previewBusy -> "正在扫描匹配结果…"
                else -> preview ?: "等待扫描…"
            },
            tone = if (preview == "未找到匹配文字") WarningTone else InfoTone,
        )
        Spacer(Modifier.height(6.dp))
        Text("提示：涂黑范围覆盖整行文字区域；确认前建议先另存副本。", fontSize = 11.sp, color = InkSoft)
        ErrorLine(runner.error)
    }
}

@Composable
private fun CompressDialog(
    document: PdfDocument,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    var preset by remember(document) { mutableStateOf(1) }
    var dpi by remember(document) { mutableStateOf("150") }
    var quality by remember(document) { mutableStateOf("75") }
    var estimate by remember(document) { mutableStateOf<String?>(null) }
    val originalBytes = remember(document) { runCatching { document.bytes().size }.getOrDefault(0) }
    LaunchedEffect(document, preset, dpi, quality) {
        estimate = "正在估算压缩后体积…"
        delay(260)
        val outcome = runCatching {
            withContext(Dispatchers.Default) {
                val d = (dpi.toDoubleOrNull() ?: 150.0).coerceIn(72.0, 300.0)
                val q = (quality.toIntOrNull() ?: 75).coerceIn(30, 95)
                val compressed = if (preset == 0) document.compressed("lossless") else document.compressed("raster", d, q)
                try { compressed.bytes().size } finally { runCatching { compressed.close() } }
            }
        }
        estimate = outcome.fold(
            onSuccess = { size ->
                val ratio = if (originalBytes > 0) (size * 100 / originalBytes) else 100
                "预计输出约 ${"%.2f".format(size / 1024.0 / 1024.0)} MB（约为原文件的 $ratio%，实际以执行结果为准）"
            },
            onFailure = { "无法预估：${it.message ?: it}" },
        )
    }
    val presetLabels = listOf("无损压缩", "推荐 (150dpi / 75)", "最小体积 (110dpi / 55)", "高清 (220dpi / 88)", "自定义")
    val applyPreset: (Int) -> Unit = { index ->
        preset = index
        when (index) {
            1 -> { dpi = "150"; quality = "75" }
            2 -> { dpi = "110"; quality = "55" }
            3 -> { dpi = "220"; quality = "88" }
        }
    }
    DialogShell(
        busy = runner.busy,
        title = "文档压缩",
        onDismiss = onDismiss,
        width = 600.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = if (preset == 0) "无损压缩" else "开始压缩",
                onClick = {
                    if (preset == 0) {
                        runner.run("无损压缩") { document.compressed("lossless") }
                    } else {
                        val targetDpi = (dpi.toDoubleOrNull() ?: 150.0).coerceIn(72.0, 300.0)
                        val targetQuality = (quality.toIntOrNull() ?: 75).coerceIn(30, 95)
                        runner.run("压缩文档") { document.compressed("raster", targetDpi, targetQuality) }
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy,
            )
        },
    ) {
        InfoCard("当前文档大小约 ${"%.1f".format(originalBytes / 1024.0 / 1024.0)} MB。选择压缩预设后执行，压缩结果会在完成后替换当前文档，可另存为新文件保留原件。")
        Spacer(Modifier.height(10.dp))
        SectionTitle("压缩预设")
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                presetLabels.take(3).forEachIndexed { index, label ->
                    ChoiceChip(label, index == preset) { applyPreset(index) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                presetLabels.drop(3).forEachIndexed { offset, label ->
                    val index = offset + 3
                    ChoiceChip(label, index == preset) { applyPreset(index) }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        if (preset == 0) {
            InfoCard("无损压缩只整理重复对象与未使用资源，文字层和画质保持不变，适合正式文档归档。")
        } else {
            InfoCard(
                if (preset == 4) "自定义栅格压缩：按指定 DPI 与 JPEG 质量重新渲染每一页。"
                else "栅格压缩会把每页重新渲染为 JPEG 图片，文字层会被丢弃、无法选中复制；适合以图片为主的扫描件。",
                tone = WarningTone,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FormField("DPI (72–300)", dpi, { dpi = it; if (preset != 4) preset = 4 }, modifier = Modifier.weight(1f))
                FormField("JPEG 质量 (30–95)", quality, { quality = it; if (preset != 4) preset = 4 }, modifier = Modifier.weight(1f))
            }
        }
        estimate?.let {
            Spacer(Modifier.height(8.dp))
            InfoCard(it, tone = InfoTone)
        }
        ErrorLine(runner.error)
    }
}

@Composable
private fun EncryptDialog(
    document: PdfDocument,
    onDismiss: () -> Unit,
    onEncrypt: (EncryptionRequest) -> Unit,
) {
    var userPassword by remember(document) { mutableStateOf("") }
    var ownerPassword by remember(document) { mutableStateOf("") }
    var allowPrint by remember(document) { mutableStateOf(true) }
    var allowHighRes by remember(document) { mutableStateOf(true) }
    var allowCopy by remember(document) { mutableStateOf(true) }
    var allowFillForms by remember(document) { mutableStateOf(true) }
    var allowComment by remember(document) { mutableStateOf(true) }
    var allowAssemble by remember(document) { mutableStateOf(true) }
    DialogShell(
        title = "文档加密",
        onDismiss = onDismiss,
        width = 560.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "加密文档",
                onClick = {
                    onEncrypt(
                        EncryptionRequest(
                            userPassword = userPassword,
                            ownerPassword = ownerPassword,
                            policy = EncryptPolicy(
                                allowPrint = allowPrint,
                                highResolutionPrint = allowPrint && allowHighRes,
                                allowCopy = allowCopy,
                                allowFillForms = allowFillForms,
                                allowComment = allowComment,
                                allowAssemble = allowAssemble,
                            ),
                        ),
                    )
                },
                style = AppButtonStyle.Primary,
                enabled = userPassword.isNotEmpty() || ownerPassword.isNotEmpty(),
            )
        },
    ) {
        InfoCard("设置加密后，当前文档仍可继续预览与编辑；点击「另存为」时会按这里的设置生成 AES-256 加密 PDF。打开密码用于打开文档，权限密码用于修改权限；请牢记密码，遗失后无法恢复。")
        Spacer(Modifier.height(12.dp))
        SectionTitle("密码设置")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FormField(
                label = "打开密码（为空表示打开不需要密码）",
                value = userPassword,
                onValueChange = { userPassword = it },
                password = true,
                placeholder = "设置打开密码",
                modifier = Modifier.weight(1f),
            )
            FormField(
                label = "权限密码（为空则自动生成）",
                value = ownerPassword,
                onValueChange = { ownerPassword = it },
                password = true,
                placeholder = "设置权限密码",
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text("点击密码框右侧「显示」可查看已输入内容。", fontSize = 11.sp, color = InkSoft)
        Spacer(Modifier.height(10.dp))
        SectionTitle("权限设置")
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                CheckRow("允许打印", allowPrint) { allowPrint = it }
                CheckRow("允许高分辨率打印", allowHighRes) { allowHighRes = it }
                CheckRow("允许复制内容", allowCopy) { allowCopy = it }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                CheckRow("允许填写表单", allowFillForms) { allowFillForms = it }
                CheckRow("允许批注与签名", allowComment) { allowComment = it }
                CheckRow("允许组装页面", allowAssemble) { allowAssemble = it }
            }
        }
    }
}

@Composable
private fun PropertiesDialog(
    document: PdfDocument,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    var loaded by remember(document) { mutableStateOf(false) }
    var loadError by remember(document) { mutableStateOf<String?>(null) }
    var producer by remember(document) { mutableStateOf("") }
    var title by remember(document) { mutableStateOf("") }
    var authors by remember(document) { mutableStateOf("") }
    var subject by remember(document) { mutableStateOf("") }
    var keywords by remember(document) { mutableStateOf("") }
    var creator by remember(document) { mutableStateOf("") }

    LaunchedEffect(document) {
        runCatching { withContext(Dispatchers.Default) { document.metadata() } }
            .onSuccess { meta: DocumentMeta ->
                producer = meta.producer
                title = meta.title
                authors = meta.authors.joinToString("; ")
                subject = meta.subject
                keywords = meta.keywords
                creator = meta.creator
            }
            .onFailure { loadError = it.message ?: it.toString() }
        loaded = true
    }

    DialogShell(
        busy = runner.busy,
        title = "文档属性",
        onDismiss = onDismiss,
        width = 640.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "保存属性",
                onClick = {
                    runner.run("保存文档属性") {
                        document.withMetadata(
                            title = title,
                            authors = authors.split(';').map { it.trim() }.filter { it.isNotEmpty() },
                            subject = subject,
                            keywords = keywords,
                            creator = creator,
                        )
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy && loaded && loadError == null,
            )
        },
    ) {
        when {
            loadError != null -> InfoCard("读取属性失败：$loadError", tone = Seal)
            !loaded -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), color = Accent, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("正在读取文档属性…", fontSize = 12.sp, color = InkSoft)
            }
            else -> {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FormField("标题", title, { title = it }, modifier = Modifier.weight(1.3f))
                    FormField("创建程序", creator, { creator = it }, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FormField("作者（多个用分号隔开）", authors, { authors = it }, modifier = Modifier.weight(1f))
                    FormField("关键词", keywords, { keywords = it }, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                FormField("主题", subject, { subject = it }, modifier = Modifier.fillMaxWidth())
                if (producer.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text("生成程序：$producer", fontSize = 11.sp, color = InkSoft)
                }
                ErrorLine(runner.error)
            }
        }
    }
}

private data class VerifyReportUi(
    val fieldName: String,
    val valid: Boolean,
    val signer: String,
    val signedAt: String,
    val trust: String,
    val detail: String,
)

private fun middleEllipsis(text: String, maxChars: Int = 52): String {
    if (text.length <= maxChars) return text
    val head = (maxChars - 1) / 2
    val tail = maxChars - 1 - head
    return text.take(head).trimEnd() + "…" + text.takeLast(tail).trimStart()
}

@Composable
private fun FilePickRow(
    label: String,
    value: String,
    buttonText: String,
    enabled: Boolean,
    onPick: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 11.5.sp, lineHeight = 15.sp, color = InkSoft)
            Spacer(Modifier.height(3.dp))
            Text(
                text = if (value.isBlank()) "未选择" else middleEllipsis(value),
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = if (value.isBlank()) InkSoft else Ink,
                maxLines = 1,
                overflow = TextOverflow.Clip,
            )
        }
        Spacer(Modifier.width(10.dp))
        AppButton(buttonText, onPick, enabled = enabled, height = 32.dp)
    }
}

@Composable
private fun SignatureDialog(
    document: PdfDocument,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val runner = rememberRunner(document, onApplied)
    var section by remember(document) { mutableStateOf(0) }
    var keyName by remember(document) { mutableStateOf("") }
    var keyBytes by remember(document) { mutableStateOf<ByteArray?>(null) }
    var certName by remember(document) { mutableStateOf("") }
    var certBytes by remember(document) { mutableStateOf<ByteArray?>(null) }
    var reason by remember(document) { mutableStateOf("") }
    var location by remember(document) { mutableStateOf("") }
    var contact by remember(document) { mutableStateOf("") }
    var anchorName by remember(document) { mutableStateOf("") }
    var anchorBytes by remember(document) { mutableStateOf<ByteArray?>(null) }
    var verifying by remember(document) { mutableStateOf(false) }
    var verifyError by remember(document) { mutableStateOf<String?>(null) }
    var reports by remember(document) { mutableStateOf<List<VerifyReportUi>?>(null) }
    val verifyScroll = rememberScrollState()

    val pickKey = rememberDocumentPicker { picked ->
        keyName = picked.displayName
        keyBytes = picked.bytes
    }
    val pickCert = rememberDocumentPicker { picked ->
        certName = picked.displayName
        certBytes = picked.bytes
    }
    val pickAnchor = rememberDocumentPicker { picked ->
        anchorName = picked.displayName
        anchorBytes = picked.bytes
    }

    DialogShell(
        busy = runner.busy,
        title = "数字签名",
        onDismiss = onDismiss,
        width = 640.dp,
        footer = {
            if (section == 0) {
                AppButton("取消", onDismiss)
                AppButton(
                    text = "签名文档",
                    onClick = {
                        val key = keyBytes
                        val cert = certBytes
                        if (key != null && cert != null) {
                            runner.run("数字签名") {
                                document.signed(
                                    pageIndex = currentPage,
                                    keyBytes = key,
                                    certBytes = cert,
                                    reason = reason.trim(),
                                    location = location.trim(),
                                    contact = contact.trim(),
                                )
                            }
                        }
                    },
                    style = AppButtonStyle.Primary,
                    enabled = !runner.busy && keyBytes != null && certBytes != null,
                )
            } else {
                AppButton("关闭", onDismiss, style = AppButtonStyle.Primary)
            }
        },
    ) {
        SegmentedChoice(
            options = listOf("签名文档", "验证签名"),
            selectedIndex = section,
            onSelect = { section = it },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        if (section == 0) {
            InfoCard("数字签名会使用所选私钥在文档中写入不可见签名域（不遮挡页面内容，PAdES B-B）；请选择 PKCS#8 私钥（PEM/DER）和对应 X.509 证书。私钥仅在本机使用，不会上传。")
            Spacer(Modifier.height(10.dp))
            FilePickRow("私钥文件（PKCS#8 PEM/DER）", keyName, "选择私钥", !runner.busy) { pickKey() }
            Spacer(Modifier.height(8.dp))
            FilePickRow("证书文件（PEM/DER）", certName, "选择证书", !runner.busy) { pickCert() }
            Spacer(Modifier.height(10.dp))
            FormField("签名原因（可选）", reason, { reason = it }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FormField("地点（可选）", location, { location = it }, modifier = Modifier.weight(1f))
                FormField("联系方式（可选）", contact, { contact = it }, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Text("签名作用在第 ${currentPage + 1} 页。", fontSize = 11.sp, color = InkSoft)
            ErrorLine(runner.error)
        } else {
            FilePickRow("信任根证书（可选）", anchorName.ifBlank { "未指定（仅校验签名与完整性）" }, "选择证书", !verifying) { pickAnchor() }
            Spacer(Modifier.height(10.dp))
            AppButton(
                text = if (verifying) "正在验证…" else "验证全部签名",
                onClick = {
                    if (verifying) return@AppButton
                    verifying = true
                    verifyError = null
                    val anchor = anchorBytes ?: ByteArray(0)
                    scope.launch {
                        val result = runCatching {
                            withContext(Dispatchers.Default) { document.signatures(nowUnix = 0L, anchorBytes = anchor) }
                        }
                        result.onSuccess { list ->
                            reports = list.map { report ->
                                VerifyReportUi(
                                    fieldName = report.fieldName,
                                    valid = report.valid,
                                    signer = report.signer,
                                    signedAt = report.signedAt,
                                    trust = report.trust,
                                    detail = report.detail,
                                )
                            }
                        }.onFailure { failure ->
                            if (failure is CancellationException) throw failure
                            verifyError = failure.message ?: failure.toString()
                        }
                        verifying = false
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !verifying,
            )
            Spacer(Modifier.height(10.dp))
            when {
                verifyError != null -> InfoCard("验证失败：$verifyError", tone = Seal)
                reports == null -> Text("点击「验证全部签名」检查文档中的数字签名与完整性。", fontSize = 12.sp, color = InkSoft)
                reports.orEmpty().isEmpty() -> InfoCard("未发现数字签名", tone = WarningTone)
                else -> Box(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                    Column(
                        modifier = Modifier.fillMaxWidth().verticalScroll(verifyScroll),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        reports.orEmpty().forEach { report ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(4.dp),
                                color = if (report.valid) SuccessSoft else DangerSoft,
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (report.valid) SuccessBorder else DangerBorder,
                                ),
                            ) {
                                Column(Modifier.padding(10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        PdfIcon(
                                            if (report.valid) PdfIcon.Shield else PdfIcon.Warning,
                                            tint = if (report.valid) SuccessTone else Seal,
                                            size = 16.dp,
                                        )
                                        Spacer(Modifier.width(7.dp))
                                        Text(
                                            "${report.fieldName} · ${if (report.valid) "签名有效" else "签名无效"}",
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (report.valid) SuccessTone else Seal,
                                        )
                                    }
                                    if (report.signer.isNotBlank()) {
                                        Spacer(Modifier.height(4.dp))
                                        Text("签名人：${report.signer}", fontSize = 11.5.sp, color = Ink)
                                    }
                                    if (report.signedAt.isNotBlank()) {
                                        Spacer(Modifier.height(2.dp))
                                        Text("签名时间：${report.signedAt}", fontSize = 11.5.sp, color = InkSoft)
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(report.trust, fontSize = 11.5.sp, color = InkSoft)
                                    if (report.detail.isNotBlank()) {
                                        Spacer(Modifier.height(2.dp))
                                        Text(report.detail, fontSize = 11.5.sp, color = InkSoft)
                                    }
                                }
                            }
                        }
                    }
                    PlatformVerticalScrollbar(verifyScroll, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                }
            }
        }
    }
}

private data class IndexedOcrLine(val line: OcrTextLine, val lineIndex: Int, val percent: Int, val tone: Color)

@Composable
private fun OcrDialog(
    document: PdfDocument,
    pageCount: Int,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val runner = rememberRunner(document, onApplied)
    var scanSummary by remember(document) { mutableStateOf<String?>(null) }
    var language by remember(document) { mutableStateOf("zh-cn") }
    var dpi by remember(document) { mutableStateOf("300") }
    var threshold by remember(document) { mutableStateOf("0.6") }
    var allPages by remember(document) { mutableStateOf(true) }
    var lines by remember(document) { mutableStateOf<List<OcrTextLine>?>(null) }
    var edits by remember(document) { mutableStateOf<Map<Pair<Int, Int>, String>>(emptyMap()) }
    var ocrStatus by remember(document) { mutableStateOf<String?>(null) }
    var ocrBusy by remember(document) { mutableStateOf(false) }

    LaunchedEffect(document) {
        runCatching { withContext(Dispatchers.Default) { document.scanReport() } }
            .onSuccess { report ->
                val scanned = report.needsOcrPages.size
                val layered = report.ocrLayerPages.size
                scanSummary = when {
                    report.pages.isEmpty() -> "未能读取页面信息"
                    scanned > 0 -> "检测到 $scanned 页扫描件（无文字层），建议做 OCR；$layered 页已有文字层"
                    layered > 0 -> "$layered 页已有 OCR 文字层，共 ${report.pages.size} 页"
                    else -> "共 ${report.pages.size} 页，均含可用文字层"
                }
            }
            .onFailure { scanSummary = "扫描检测失败：${it.message ?: it}" }
    }

    val indexedLines = remember(lines) {
        val recognized = lines ?: return@remember emptyList()
        val counters = mutableMapOf<Int, Int>()
        recognized.map { line ->
            val index = counters.getOrPut(line.pageIndex) { 0 }
            counters[line.pageIndex] = index + 1
            val percent = (line.confidence * 100).toInt().coerceIn(0, 100)
            val tone = when {
                line.confidence >= 0.85f -> SuccessTone
                line.confidence >= 0.6f -> WarningTone
                else -> Seal
            }
            IndexedOcrLine(line, index, percent, tone)
        }
    }
    val resultListState = rememberLazyListState()

    DialogShell(
        busy = ocrBusy,
        title = "OCR 识别与校对",
        onDismiss = onDismiss,
        width = 640.dp,
        footer = {
            AppButton("关闭", onDismiss)
            AppButton(
                text = if (ocrBusy) "正在识别…" else "识别文字",
                onClick = {
                    if (ocrBusy) return@AppButton
                    ocrBusy = true
                    ocrStatus = "正在识别文字，请稍候…"
                    lines = null
                    edits = emptyMap()
                    val targetDpi = (dpi.toDoubleOrNull() ?: 300.0).coerceIn(72.0, 600.0)
                    val targetThreshold = (threshold.toDoubleOrNull() ?: 0.6).coerceIn(0.0, 1.0)
                    val pages = if (allPages) emptyList() else listOf(currentPage)
                    scope.launch {
                        val result = runCatching {
                            withContext(Dispatchers.Default) { document.ocrText(pages, targetDpi, language, targetThreshold) }
                        }
                        result.onSuccess { recognized ->
                            lines = recognized
                            val low = recognized.count { it.lowConfidence }
                            ocrStatus = "识别到 ${recognized.size} 行" + if (low > 0) "，其中 $low 行低置信度需校对" else ""
                        }.onFailure { failure ->
                            if (failure is CancellationException) throw failure
                            ocrStatus = "识别失败：${failure.message ?: failure}"
                        }
                        ocrBusy = false
                    }
                },
                enabled = !ocrBusy && !runner.busy,
            )
            AppButton(
                text = "生成可搜索 PDF",
                onClick = {
                    val targetDpi = (dpi.toDoubleOrNull() ?: 300.0).coerceIn(72.0, 600.0)
                    val targetThreshold = (threshold.toDoubleOrNull() ?: 0.6).coerceIn(0.0, 1.0)
                    val pages = if (allPages) emptyList() else listOf(currentPage)
                    val currentLines = lines
                    val corrections = if (currentLines == null) {
                        emptyList()
                    } else {
                        val counters = mutableMapOf<Int, Int>()
                        currentLines.map { line ->
                            val index = counters.getOrPut(line.pageIndex) { 0 }
                            counters[line.pageIndex] = index + 1
                            OcrCorrection(
                                pageIndex = line.pageIndex,
                                lineIndex = index,
                                text = edits[line.pageIndex to index] ?: line.text,
                            )
                        }
                    }
                    runner.run("生成可搜索 PDF") {
                        document.withOcrLayer(
                            pages = pages,
                            dpi = targetDpi,
                            language = language,
                            threshold = targetThreshold,
                            corrections = corrections,
                        )
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !ocrBusy && !runner.busy,
            )
        },
    ) {
        InfoCard(scanSummary ?: "正在检测扫描页…")
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                SectionTitle("识别语言")
                SegmentedChoice(
                    options = listOf("简体中文", "繁体中文"),
                    selectedIndex = if (language == "zh-cn") 0 else 1,
                    onSelect = { language = if (it == 0) "zh-cn" else "zh-tw" },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Column(Modifier.weight(1f)) {
                SectionTitle("应用范围")
                SegmentedChoice(
                    options = listOf("全部页面（$pageCount 页）", "当前页（第 ${currentPage + 1} 页）"),
                    selectedIndex = if (allPages) 0 else 1,
                    onSelect = { allPages = it == 0 },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FormField("OCR DPI (72–600)", dpi, { dpi = it }, modifier = Modifier.weight(1f))
            FormField("低置信阈值 (0–1)", threshold, { threshold = it }, modifier = Modifier.weight(1f))
        }
        ocrStatus?.let { message ->
            Spacer(Modifier.height(8.dp))
            InfoCard(message, tone = if (message.startsWith("识别失败")) Seal else if (message.startsWith("识别到")) SuccessTone else InfoTone)
        }
        if (lines != null) {
            Spacer(Modifier.height(10.dp))
            SectionTitle("识别结果（绿色高置信 / 橙色中 / 红色低，修改后生成可搜索 PDF）")
            Box(
                Modifier.fillMaxWidth().height(240.dp)
                    .border(1.dp, DividerColor, RoundedCornerShape(4.dp))
                    .background(Color.White),
            ) {
                if (indexedLines.isEmpty()) {
                    Text("没有识别到文字。", fontSize = 12.sp, color = InkSoft, modifier = Modifier.align(Alignment.Center))
                } else {
                    LazyColumn(
                        state = resultListState,
                        modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(indexedLines) { item ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "P${item.line.pageIndex + 1} · ${item.percent}%",
                                    fontSize = 10.5.sp,
                                    color = item.tone,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.width(70.dp),
                                )
                                FormField(
                                    label = "",
                                    value = edits[item.line.pageIndex to item.lineIndex] ?: item.line.text,
                                    onValueChange = { value ->
                                        edits = edits + (item.line.pageIndex to item.lineIndex to value)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                    PlatformLazyVerticalScrollbar(resultListState, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                }
            }
        }
        ErrorLine(runner.error)
    }
}

@Composable
private fun ExportImageDialog(
    document: PdfDocument,
    currentPage: Int,
    documentName: String,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val defaultExportDir = rememberDefaultExportDirectory()
    var exportDir by remember(document, defaultExportDir) { mutableStateOf(defaultExportDir) }
    val pickDirectory = rememberDirectoryPicker { exportDir = it }
    var format by remember(document) { mutableStateOf("jpeg") }
    var dpi by remember(document) { mutableStateOf("150") }
    var quality by remember(document) { mutableStateOf("88") }
    var allPages by remember(document) { mutableStateOf(true) }
    var prefix by remember(document, documentName) {
        mutableStateOf(documentName.substringBeforeLast('.').ifBlank { "page" })
    }
    var busy by remember(document) { mutableStateOf(false) }
    var error by remember(document) { mutableStateOf<String?>(null) }
    var result by remember(document) { mutableStateOf<String?>(null) }

    DialogShell(
        title = "导出图片",
        onDismiss = onDismiss,
        busy = busy,
        width = 640.dp,
        footer = {
            AppButton("关闭", onDismiss)
            AppButton(
                text = if (busy) "正在导出…" else "导出图片",
                onClick = {
                    if (busy || exportDir.isBlank()) return@AppButton
                    busy = true
                    error = null
                    result = null
                    val targetDpi = (dpi.toDoubleOrNull() ?: 150.0).coerceIn(72.0, 600.0)
                    val targetQuality = (quality.toIntOrNull() ?: 88).coerceIn(1, 100)
                    val pages = if (allPages) emptyList() else listOf(currentPage)
                    val dir = exportDir.trim()
                    val namePrefix = prefix.trim().ifBlank { "page" }
                    scope.launch {
                        val outcome = runCatching {
                            withContext(Dispatchers.Default) {
                                document.exportImages(pages, format, targetDpi, targetQuality, dir, namePrefix)
                            }
                        }
                        outcome.onSuccess { files ->
                            val total = files.sumOf { it.sizeBytes } / 1024
                            result = "已导出 ${files.size} 张图片（共 $total KB）到 $dir"
                        }.onFailure { failure ->
                            if (failure is CancellationException) throw failure
                            error = "导出图片失败：${failure.message ?: failure}"
                        }
                        busy = false
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !busy && exportDir.isNotBlank(),
            )
        },
    ) {
        SectionTitle("图片格式")
        SegmentedChoice(
            options = listOf("JPEG", "PNG"),
            selectedIndex = if (format == "jpeg") 0 else 1,
            onSelect = { format = if (it == 0) "jpeg" else "png" },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FormField("DPI (72–600)", dpi, { dpi = it }, modifier = Modifier.weight(1f))
            FormField(
                if (format == "jpeg") "JPEG 质量 (1–100)" else "JPEG 质量（PNG 忽略）",
                quality,
                { quality = it },
                enabled = format == "jpeg",
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))
        SegmentedChoice(
            options = listOf("全部页面", "仅当前页（第 ${currentPage + 1} 页）"),
            selectedIndex = if (allPages) 0 else 1,
            onSelect = { allPages = it == 0 },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FormField("输出目录", exportDir, { exportDir = it }, modifier = Modifier.weight(1f))
            AppButton("浏览…", onClick = { pickDirectory() }, height = 32.dp)
            AppButton(
                "打开目录",
                onClick = { if (!openFolder(exportDir.trim())) error = "无法打开目录：${exportDir.trim()}" },
                height = 32.dp,
                enabled = exportDir.isNotBlank(),
            )
        }
        Spacer(Modifier.height(8.dp))
        FormField("文件名前缀", prefix, { prefix = it }, modifier = Modifier.width(240.dp))
        ErrorLine(error)
        if (result != null) {
            Spacer(Modifier.height(8.dp))
            InfoCard(result.orEmpty(), tone = SuccessTone)
        }
    }
}

@Composable
private fun ExportTextDialog(
    document: PdfDocument,
    documentName: String,
    onDismiss: () -> Unit,
    onSave: (String, ByteArray) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var format by remember(document) { mutableStateOf("txt") }
    var busy by remember(document) { mutableStateOf(false) }
    var error by remember(document) { mutableStateOf<String?>(null) }
    var result by remember(document) { mutableStateOf<String?>(null) }
    DialogShell(
        title = "导出文本 / HTML",
        onDismiss = onDismiss,
        busy = busy,
        width = 460.dp,
        footer = {
            AppButton("关闭", onDismiss)
            AppButton(
                text = if (busy) "正在导出…" else "导出",
                onClick = {
                    if (busy) return@AppButton
                    busy = true
                    error = null
                    result = null
                    val stem = documentName.substringBeforeLast('.').ifBlank { "document" }
                    val chosen = format
                    scope.launch {
                        val outcome = runCatching {
                            withContext(Dispatchers.Default) { document.exportText(chosen) }
                        }
                        busy = false
                        outcome.onSuccess { text ->
                            onSave("$stem.$chosen", text.encodeToByteArray())
                            result = "已导出 ${stem}.$chosen（${text.length} 字符），可继续导出其他格式。"
                        }.onFailure { failure ->
                            if (failure is CancellationException) throw failure
                            error = "导出文本失败：${failure.message ?: failure}"
                        }
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !busy,
            )
        },
    ) {
        SectionTitle("导出格式")
        SegmentedChoice(
            options = listOf("纯文本 TXT", "网页 HTML"),
            selectedIndex = if (format == "txt") 0 else 1,
            onSelect = {
                format = if (it == 0) "txt" else "html"
                result = null
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        InfoCard(
            if (format == "txt") "按页提取页面文字并输出为 UTF-8 纯文本，适合复制到其他程序。"
            else "输出为 UTF-8 HTML 文档，保留分页与基础排版，可直接用浏览器打开。",
        )
        ErrorLine(error)
        if (result != null) {
            Spacer(Modifier.height(8.dp))
            InfoCard(result.orEmpty(), tone = SuccessTone)
        }
    }
}

@Composable
private fun ImagesToPdfDialog(
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunnerForNewDocument(onApplied)
    var items by remember { mutableStateOf<List<PickedDocument>>(emptyList()) }
    var paper by remember { mutableStateOf(0) }
    var margin by remember { mutableStateOf("0") }
    val pickImages = rememberImagePicker(multiple = true) { picked -> items = items + picked }
    val listState = rememberLazyListState()

    DialogShell(
        busy = runner.busy,
        title = "图片转 PDF",
        onDismiss = onDismiss,
        width = 640.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "生成 PDF",
                onClick = {
                    val bytes = items.map { it.bytes }
                    val targetPaper = if (paper == 0) "a4" else "image"
                    val targetMargin = (margin.toDoubleOrNull() ?: 0.0).coerceIn(0.0, 100.0)
                    runner.run("图片转 PDF") { PdfDocument.imagesToPdf(bytes, targetPaper, targetMargin, 96.0) }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy && items.isNotEmpty(),
            )
        },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            AppButton("添加图片（可多选）", onClick = { pickImages() }, leadingIcon = PdfIcon.Image)
            Spacer(Modifier.weight(1f))
            Text("已选 ${items.size} 张", fontSize = 11.sp, color = InkSoft)
        }
        Spacer(Modifier.height(8.dp))
        if (items.isEmpty()) {
            InfoCard("还没有选择图片。支持一次选择 JPG、PNG 等多张图片，按选择顺序生成页面。")
        } else {
            Box(
                Modifier.fillMaxWidth().heightIn(max = 170.dp)
                    .border(1.dp, FieldBorder, RoundedCornerShape(4.dp))
                    .background(Color.White),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(count = items.size) { index ->
                        val item = items[index]
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("${index + 1}.", fontSize = 11.sp, color = InkSoft, modifier = Modifier.width(24.dp))
                            Text(
                                item.displayName,
                                fontSize = 12.sp,
                                color = Ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            AppButton(
                                "移除",
                                onClick = { items = items.filterIndexed { i, _ -> i != index } },
                                style = AppButtonStyle.Ghost,
                                height = 24.dp,
                            )
                        }
                    }
                }
                PlatformLazyVerticalScrollbar(listState, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
            Spacer(Modifier.height(4.dp))
            Text("提示：点击「添加图片」可继续追加，生成顺序即列表顺序。", fontSize = 10.5.sp, color = InkSoft)
        }
        Spacer(Modifier.height(10.dp))
        SectionTitle("页面设置")
        SegmentedChoice(
            options = listOf("适配 A4 纸张", "按图片原始尺寸"),
            selectedIndex = paper,
            onSelect = { paper = it },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        FormField(
            "页边距 (mm，仅适配 A4 时生效)",
            margin,
            { margin = it },
            enabled = paper == 0,
            modifier = Modifier.width(240.dp),
        )
        ErrorLine(runner.error)
    }
}

@Composable
private fun rememberRunnerForNewDocument(onApplied: (PdfDocument, String) -> Unit): OperationRunner {
    val scope = rememberCoroutineScope()
    return remember { OperationRunner(scope, onApplied) }
}

internal data class SettingsDraft(
    val zoomRatio: String = "自动",
    val pageLayout: String = "自动",
    val hidePageGaps: Boolean = false,
    val loadEffect: String = "淡出",
    val scrollLinesMode: Boolean = true,
    val scrollLines: String = "3",
    val cursorType: String = "根据文件类型自动",
    val backgroundColor: String = "默认",
    val rememberPosition: Boolean = true,
    val recordCloseSettings: Boolean = false,
    val defaultPdfReader: Boolean = false,
    val compatibleThirdParty: Boolean = true,
    val verifySignatureOnOpen: Boolean = true,
    val askWhenVerifyAll: Boolean = true,
    val proxyType: String = "不使用代理",
    val proxyHost: String = "",
    val proxyPort: String = "",
    val proxyUser: String = "",
    val proxyPassword: String = "",
)

private const val SETTINGS_SEPARATOR = "\u001F"

private fun SettingsDraft.encodeSettings(): String = listOf(
    zoomRatio, pageLayout, hidePageGaps.toString(), loadEffect, scrollLinesMode.toString(), scrollLines,
    cursorType, backgroundColor, rememberPosition.toString(), recordCloseSettings.toString(),
    defaultPdfReader.toString(), compatibleThirdParty.toString(), verifySignatureOnOpen.toString(),
    askWhenVerifyAll.toString(), proxyType, proxyHost, proxyPort, proxyUser, proxyPassword,
).joinToString(SETTINGS_SEPARATOR)

private fun decodeSettings(raw: String?): SettingsDraft? {
    val parts = raw?.split(SETTINGS_SEPARATOR) ?: return null
    if (parts.size != 19) return null
    val defaults = SettingsDraft()
    return SettingsDraft(
        zoomRatio = parts[0],
        pageLayout = parts[1],
        hidePageGaps = parts[2].toBooleanStrictOrNull() ?: defaults.hidePageGaps,
        loadEffect = parts[3],
        scrollLinesMode = parts[4].toBooleanStrictOrNull() ?: defaults.scrollLinesMode,
        scrollLines = parts[5],
        cursorType = parts[6],
        backgroundColor = parts[7],
        rememberPosition = parts[8].toBooleanStrictOrNull() ?: defaults.rememberPosition,
        recordCloseSettings = parts[9].toBooleanStrictOrNull() ?: defaults.recordCloseSettings,
        defaultPdfReader = parts[10].toBooleanStrictOrNull() ?: defaults.defaultPdfReader,
        compatibleThirdParty = parts[11].toBooleanStrictOrNull() ?: defaults.compatibleThirdParty,
        verifySignatureOnOpen = parts[12].toBooleanStrictOrNull() ?: defaults.verifySignatureOnOpen,
        askWhenVerifyAll = parts[13].toBooleanStrictOrNull() ?: defaults.askWhenVerifyAll,
        proxyType = parts[14],
        proxyHost = parts[15],
        proxyPort = parts[16],
        proxyUser = parts[17],
        proxyPassword = parts[18],
    )
}

internal object PagesPdfSettings {
    var current by mutableStateOf(decodeSettings(loadPreference("settings.v1")) ?: SettingsDraft())

    fun commit(draft: SettingsDraft) {
        current = draft
        savePreference("settings.v1", draft.encodeSettings())
    }
}

@Composable
private fun SettingsSelect(
    value: String,
    options: List<String>,
    modifier: Modifier = Modifier,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            modifier = Modifier.fillMaxWidth().height(32.dp)
                .clip(RoundedCornerShape(4.dp)).background(Color.White)
                .border(1.dp, FieldBorder, RoundedCornerShape(4.dp))
                .appClickable(onClick = { open = true }, shape = RoundedCornerShape(4.dp), baseColor = Color.White, hoverColor = Hover)
                .padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(value, fontSize = 12.sp, color = Ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            PdfIcon(PdfIcon.ChevronDown, tint = InkSoft, size = 12.dp, description = "展开选项")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            option,
                            fontSize = 12.sp,
                            color = if (option == value) Accent else Ink,
                            fontWeight = if (option == value) FontWeight.Medium else FontWeight.Normal,
                        )
                    },
                    onClick = {
                        open = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun SettingsRadio(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.appClickable(onClick = onClick, shape = RoundedCornerShape(3.dp)).padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(15.dp).clip(CircleShape)
                .background(Color.White)
                .border(1.dp, if (selected) Accent else FieldBorder, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(Accent))
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(text, fontSize = 12.5.sp, color = Ink)
    }
}

@Composable
private fun SettingsDivider() {
    Spacer(Modifier.height(14.dp))
    Box(Modifier.fillMaxWidth().height(1.dp).background(DividerSoft))
    Spacer(Modifier.height(14.dp))
}

@Composable
private fun SettingsDialog(onDismiss: () -> Unit) {
    val tabs = listOf("阅读设置", "常规设置", "签名", "代理设置")
    var tab by remember { mutableStateOf(0) }
    var draft by remember { mutableStateOf(PagesPdfSettings.current) }
    var proxyTestMessage by remember { mutableStateOf<String?>(null) }
    DialogShell(
        title = "自定义设置",
        onDismiss = onDismiss,
        width = 740.dp,
        footer = {
            AppButton("恢复默认设置", { draft = SettingsDraft(); proxyTestMessage = null })
            Spacer(Modifier.weight(1f))
            AppButton(
                "确定",
                {
                    PagesPdfSettings.commit(draft)
                    onDismiss()
                },
                style = AppButtonStyle.Primary,
            )
            AppButton("取消", onDismiss)
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(408.dp)
                .clip(RoundedCornerShape(4.dp))
                .border(1.dp, DividerColor, RoundedCornerShape(4.dp)),
        ) {
            Column(Modifier.width(150.dp).fillMaxHeight().background(Color(0xFFF1F3F5))) {
                tabs.forEachIndexed { index, label ->
                    val selected = index == tab
                    Row(
                        modifier = Modifier.fillMaxWidth().height(46.dp)
                            .background(if (selected) Color(0xFFFAFBFC) else Color.Transparent)
                            .appClickable(onClick = { tab = index }, shape = RoundedCornerShape(0.dp), hoverColor = Color(0xFFE7EAEE))
                            .padding(start = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.width(3.dp).height(26.dp).clip(RoundedCornerShape(2.dp))
                                .background(if (selected) Accent else Color.Transparent),
                        )
                        Spacer(Modifier.width(20.dp))
                        Text(
                            label,
                            fontSize = 12.5.sp,
                            color = if (selected) Ink else InkSoft,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(DividerColor))
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight()
                    .background(Color(0xFFFAFBFC))
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 16.dp),
            ) {
                when (tab) {
                    0 -> {
                        Text("默认页面布局和缩放比", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("缩放比例：", fontSize = 12.5.sp, color = Ink, modifier = Modifier.width(94.dp))
                            SettingsSelect(
                                draft.zoomRatio,
                                listOf("自动", "适合宽度", "适合页面", "实际大小", "100%", "125%", "150%"),
                                Modifier.width(156.dp),
                            ) { draft = draft.copy(zoomRatio = it) }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("页面排列：", fontSize = 12.5.sp, color = Ink, modifier = Modifier.width(94.dp))
                            SettingsSelect(
                                draft.pageLayout,
                                listOf("自动", "单页", "连续滚动", "双页"),
                                Modifier.width(150.dp),
                            ) { draft = draft.copy(pageLayout = it) }
                            Spacer(Modifier.width(18.dp))
                            CheckRow("隐藏页面间隙", draft.hidePageGaps) { draft = draft.copy(hidePageGaps = it) }
                        }
                        SettingsDivider()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("页面加载效果：", fontSize = 12.5.sp, color = Ink, modifier = Modifier.width(110.dp))
                            SettingsSelect(
                                draft.loadEffect,
                                listOf("淡出", "直接显示"),
                                Modifier.width(150.dp),
                            ) { draft = draft.copy(loadEffect = it) }
                        }
                        SettingsDivider()
                        Text("滚轮滚动速度", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                        Spacer(Modifier.height(4.dp))
                        SettingsRadio("单齿格滚动指定高度", draft.scrollLinesMode) {
                            draft = draft.copy(scrollLinesMode = true)
                        }
                        Row(
                            modifier = Modifier.padding(start = 23.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FormField(
                                label = "",
                                value = draft.scrollLines,
                                onValueChange = { input ->
                                    draft = draft.copy(scrollLines = input.filter { it.isDigit() }.take(2))
                                },
                                modifier = Modifier.width(58.dp),
                                enabled = draft.scrollLinesMode,
                            )
                            Spacer(Modifier.width(7.dp))
                            Text("行（可设置 1-60 行，最大滚动距离为一屏）", fontSize = 11.5.sp, color = InkSoft)
                        }
                        SettingsRadio("一次滚动一屏", !draft.scrollLinesMode) {
                            draft = draft.copy(scrollLinesMode = false)
                        }
                    }
                    1 -> {
                        Text("光标设置", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("默认光标类型：", fontSize = 12.5.sp, color = Ink, modifier = Modifier.width(108.dp))
                            SettingsSelect(
                                draft.cursorType,
                                listOf("根据文件类型自动", "选择工具", "手型工具"),
                                Modifier.width(166.dp),
                            ) { draft = draft.copy(cursorType = it) }
                        }
                        SettingsDivider()
                        Text("偏好设置", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("背景色：", fontSize = 12.5.sp, color = Ink, modifier = Modifier.width(108.dp))
                            SettingsSelect(
                                draft.backgroundColor,
                                listOf("默认", "护眼绿", "柔和灰", "夜间"),
                                Modifier.width(150.dp),
                            ) { draft = draft.copy(backgroundColor = it) }
                        }
                        Spacer(Modifier.height(12.dp))
                        Text("关闭选项", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                        Spacer(Modifier.height(4.dp))
                        CheckRow("记住上次阅读位置", draft.rememberPosition) { draft = draft.copy(rememberPosition = it) }
                        CheckRow("记录文档关闭时的设置（缩放比、页面排版等）", draft.recordCloseSettings) {
                            draft = draft.copy(recordCloseSettings = it)
                        }
                        SettingsDivider()
                        Text("通用设置", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                        Spacer(Modifier.height(4.dp))
                        CheckRow("设置为默认 PDF 阅读器", draft.defaultPdfReader) { draft = draft.copy(defaultPdfReader = it) }
                        Text(
                            "安装程序已为 .pdf 注册默认打开方式；此处开关仅记录本机偏好。",
                            fontSize = 10.5.sp,
                            lineHeight = 14.sp,
                            color = InkSoft,
                            modifier = Modifier.padding(start = 24.dp, bottom = 2.dp),
                        )
                        CheckRow("兼容第三方系统和软件", draft.compatibleThirdParty) {
                            draft = draft.copy(compatibleThirdParty = it)
                        }
                    }
                    2 -> {
                        Text("数字签名", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                        Spacer(Modifier.height(8.dp))
                        CheckRow("打开文档时验证签名(V)", draft.verifySignatureOnOpen) {
                            draft = draft.copy(verifySignatureOnOpen = it)
                        }
                        Spacer(Modifier.height(14.dp))
                        Text("验证所有签名时是否询问：", fontSize = 12.5.sp, color = Ink)
                        Spacer(Modifier.height(4.dp))
                        SettingsRadio("总是询问(A)", draft.askWhenVerifyAll) { draft = draft.copy(askWhenVerifyAll = true) }
                        SettingsRadio("不询问(N)", !draft.askWhenVerifyAll) { draft = draft.copy(askWhenVerifyAll = false) }
                        Spacer(Modifier.height(18.dp))
                        InfoCard("签名验证使用内置证书链与本地信任锚，不会上传文档或联网查询证书状态。")
                    }
                    3 -> {
                        val proxyEnabled = draft.proxyType != "不使用代理"
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("类型：", fontSize = 12.5.sp, color = Ink, modifier = Modifier.width(72.dp))
                            SettingsSelect(
                                draft.proxyType,
                                listOf("不使用代理", "HTTP 代理", "SOCKS5 代理"),
                                Modifier.width(174.dp),
                            ) {
                                draft = draft.copy(proxyType = it)
                                proxyTestMessage = null
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Column(Modifier.width(248.dp)) {
                                Text("地址：", fontSize = 11.5.sp, color = InkSoft, modifier = Modifier.padding(bottom = 4.dp))
                                FormField(
                                    label = "",
                                    value = draft.proxyHost,
                                    onValueChange = { draft = draft.copy(proxyHost = it) },
                                    placeholder = "例如 127.0.0.1",
                                    enabled = proxyEnabled,
                                )
                            }
                            Column(Modifier.width(120.dp)) {
                                Text("端口：", fontSize = 11.5.sp, color = InkSoft, modifier = Modifier.padding(bottom = 4.dp))
                                FormField(
                                    label = "",
                                    value = draft.proxyPort,
                                    onValueChange = { input -> draft = draft.copy(proxyPort = input.filter { it.isDigit() }.take(5)) },
                                    placeholder = "8080",
                                    enabled = proxyEnabled,
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Column(Modifier.width(248.dp)) {
                                Text("用户名：", fontSize = 11.5.sp, color = InkSoft, modifier = Modifier.padding(bottom = 4.dp))
                                FormField(
                                    label = "",
                                    value = draft.proxyUser,
                                    onValueChange = { draft = draft.copy(proxyUser = it) },
                                    enabled = proxyEnabled,
                                )
                            }
                            Column(Modifier.width(120.dp)) {
                                Text("密码：", fontSize = 11.5.sp, color = InkSoft, modifier = Modifier.padding(bottom = 4.dp))
                                FormField(
                                    label = "",
                                    value = draft.proxyPassword,
                                    onValueChange = { draft = draft.copy(proxyPassword = it) },
                                    password = proxyEnabled,
                                    enabled = proxyEnabled,
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AppButton(
                                "测试",
                                {
                                    proxyTestMessage = "PagesPDF 完全离线，不发起网络请求；代理设置仅保存在本机。"
                                },
                                enabled = proxyEnabled,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(proxyTestMessage.orEmpty(), fontSize = 11.5.sp, color = InkSoft)
                        }
                        Spacer(Modifier.height(18.dp))
                        InfoCard("PagesPDF 为离线应用：代理设置仅保存偏好，不会发起任何网络连接。")
                    }
                }
            }
        }
    }
}

private fun parseSplitGroups(input: String, pageCount: Int): Result<List<List<Int>>> = runCatching {
    val segments = input.split(',', '，', ';', '；').map { it.trim() }.filter { it.isNotEmpty() }
    if (segments.isEmpty()) error("请输入页面范围")
    segments.map { segment ->
        parsePageRange(segment, pageCount).getOrElse { throw IllegalArgumentException("“$segment”不是有效的页码范围：${it.message ?: "格式错误"}") }
    }.also { groups ->
        val seen = mutableSetOf<Int>()
        groups.flatten().forEach { page ->
            if (!seen.add(page)) error("第 ${page + 1} 页在多个分组中重复出现")
        }
    }
}

@Composable
private fun SplitPagesDialog(
    document: PdfDocument,
    pageCount: Int,
    documentName: String,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val defaultExportDir = rememberDefaultExportDirectory()
    var exportDir by remember { mutableStateOf(defaultExportDir) }
    val pickDirectory = rememberDirectoryPicker { exportDir = it }
    var mode by remember { mutableStateOf(0) }
    var rangeText by remember { mutableStateOf("1-$pageCount") }
    var everyText by remember { mutableStateOf("1") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<String>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    val baseName = documentName.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.').ifBlank { "document" }
    val groups: Result<List<List<Int>>> = if (mode == 0) {
        parseSplitGroups(rangeText, pageCount)
    } else {
        runCatching {
            val every = everyText.trim().toIntOrNull() ?: error("请输入每份页数")
            if (every !in 1..pageCount) error("每份页数需在 1–$pageCount 之间")
            (0 until pageCount).chunked(every)
        }
    }

    DialogShell(
        title = "拆分页面",
        onDismiss = onDismiss,
        busy = busy,
        width = 640.dp,
        footer = {
            AppButton("关闭", onDismiss)
            AppButton(
                text = if (busy) "正在拆分…" else "开始拆分",
                onClick = {
                    val parsed = groups.getOrNull() ?: return@AppButton
                    if (busy || parsed.isEmpty() || exportDir.isBlank()) return@AppButton
                    busy = true
                    error = null
                    results = emptyList()
                    progress = "准备开始…"
                    val targetDir = exportDir.trim()
                    val snapshot = parsed
                    scope.launch {
                        val lines = mutableListOf<String>()
                        var success = 0
                        var failed = 0
                        snapshot.forEachIndexed { index, pages ->
                            progress = "正在生成第 ${index + 1}/${snapshot.size} 个文件…"
                            val outcome = runCatching {
                                withContext(Dispatchers.Default) {
                                    val part = document.extracted(pages)
                                    try {
                                        val label = if (pages.size == 1) "${pages.first() + 1}" else "${pages.first() + 1}-${pages.last() + 1}"
                                        val fileName = "${baseName}_${label}页.pdf"
                                        writeBytesToDirectory(targetDir, fileName, part.bytes())
                                    } finally {
                                        runCatching { part.close() }
                                    }
                                }
                            }
                            outcome.onSuccess { path ->
                                success += 1
                                lines += "成功：${path.substringAfterLast('\\').substringAfterLast('/')}"
                            }.onFailure { failure ->
                                failed += 1
                                lines += "失败：第 ${pages.first() + 1}-${pages.last() + 1} 页 — ${failure.message ?: failure}"
                            }
                            results = lines.toList()
                        }
                        progress = "完成：生成 $success 个文件，失败 $failed 个。输出目录：$targetDir"
                        busy = false
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !busy && groups.isSuccess && groups.getOrNull()?.isNotEmpty() == true && exportDir.isNotBlank(),
            )
        },
    ) {
        InfoCard("把当前文档（共 $pageCount 页）按范围或固定页数拆分为多个 PDF 文件，原文档保持不变。每个文件自动命名为“原名_起止页.pdf”，重名时覆盖同名旧文件。")
        Spacer(Modifier.height(10.dp))
        SectionTitle("拆分方式")
        SegmentedChoice(
            options = listOf("按页码范围分组", "每 N 页一份"),
            selectedIndex = mode,
            onSelect = { mode = it; error = null },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        if (mode == 0) {
            FormField(
                label = "页码范围（逗号分隔的每个范围生成一个文件，例如 1-3,4-6,7）",
                value = rangeText,
                onValueChange = { rangeText = it },
                placeholder = "例如 1-3,4-6",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            Text("共 $pageCount 页；每个范围之间用英文或中文逗号分隔。", fontSize = 11.sp, color = InkSoft)
        } else {
            FormField(
                label = "每份页数（1–$pageCount）",
                value = everyText,
                onValueChange = { everyText = it.filter { ch -> ch.isDigit() }.take(3) },
                modifier = Modifier.width(180.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        val preview = groups.getOrNull()
        InfoCard(
            when {
                groups.isFailure -> groups.exceptionOrNull()?.message ?: "页码范围格式不正确"
                preview.isNullOrEmpty() -> "没有可拆分的页面"
                else -> "将拆分为 ${preview.size} 个 PDF 文件：${preview.take(8).joinToString("；") { group -> "第 ${group.first() + 1}" + (if (group.size > 1) "-${group.last() + 1}" else "") + " 页" }}${if (preview.size > 8) " 等" else ""}"
            },
            tone = if (groups.isFailure) Seal else InfoTone,
        )
        Spacer(Modifier.height(10.dp))
        SectionTitle("输出目录")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                exportDir.ifBlank { "尚未选择目录" },
                fontSize = 12.sp,
                color = Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            AppButton("浏览…", onClick = { pickDirectory() }, leadingIcon = PdfIcon.Folder, height = 32.dp)
        }
        if (progress.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(progress, fontSize = 11.5.sp, color = if (progress.startsWith("完成") && progress.contains("失败 0 个")) SuccessTone else Accent)
        }
        ErrorLine(error)
        if (results.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().heightIn(max = 110.dp).border(1.dp, DividerColor, RoundedCornerShape(4.dp)).background(PaperDeep).padding(8.dp)) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(results) { line ->
                        Text(line, fontSize = 11.sp, color = if (line.startsWith("失败")) Seal else Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

private data class DiffRow(val left: String?, val right: String?, val kind: Int)

private data class ComparePageDiff(
    val pageIndex: Int,
    val leftExists: Boolean,
    val rightExists: Boolean,
    val rows: List<DiffRow>,
    val removed: Int,
    val added: Int,
)

private fun diffLines(left: List<String>, right: List<String>): List<DiffRow> {
    val a = left.take(800)
    val b = right.take(800)
    val n = a.size
    val m = b.size
    val lcs = Array(n + 1) { IntArray(m + 1) }
    for (i in n - 1 downTo 0) {
        for (j in m - 1 downTo 0) {
            lcs[i][j] = if (a[i].trim() == b[j].trim()) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
        }
    }
    val rows = mutableListOf<DiffRow>()
    var i = 0
    var j = 0
    while (i < n && j < m) {
        if (a[i].trim() == b[j].trim()) {
            rows += DiffRow(a[i], b[j], 0)
            i++
            j++
        } else if (lcs[i + 1][j] >= lcs[i][j + 1]) {
            rows += DiffRow(a[i], null, 1)
            i++
        } else {
            rows += DiffRow(null, b[j], 2)
            j++
        }
    }
    while (i < n) { rows += DiffRow(a[i], null, 1); i++ }
    while (j < m) { rows += DiffRow(null, b[j], 2); j++ }
    return rows
}

@Composable
private fun CompareDialog(
    document: PdfDocument,
    pageCount: Int,
    documentName: String,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var otherName by remember { mutableStateOf("") }
    var otherBytes by remember { mutableStateOf<ByteArray?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var diffs by remember { mutableStateOf<List<ComparePageDiff>?>(null) }
    var selectedPage by remember { mutableStateOf(0) }
    val pickOther = rememberDocumentPicker(onError = { error = it }) { picked ->
        otherName = picked.displayName
        otherBytes = picked.bytes
    }

    fun runCompare(bytes: ByteArray) {
        if (loading) return
        loading = true
        error = null
        diffs = null
        scope.launch {
            val outcome = runCatching {
                withContext(Dispatchers.Default) {
                    val other = PdfDocument.openBytes(bytes)
                    try {
                        val otherCount = other.pageCount
                        val total = maxOf(pageCount, otherCount)
                        val leftLines = (0 until pageCount).map { page -> document.pageLines(page).map { it.text } }
                        val rightLines = (0 until otherCount).map { page -> other.pageLines(page).map { it.text } }
                        (0 until total).map { pageIndex ->
                            val leftExists = pageIndex < pageCount
                            val rightExists = pageIndex < otherCount
                            val left = leftLines.getOrElse(pageIndex) { emptyList() }
                            val right = rightLines.getOrElse(pageIndex) { emptyList() }
                            val rows = diffLines(left, right)
                            ComparePageDiff(
                                pageIndex = pageIndex,
                                leftExists = leftExists,
                                rightExists = rightExists,
                                rows = rows,
                                removed = rows.count { it.kind == 1 },
                                added = rows.count { it.kind == 2 },
                            )
                        }
                    } finally {
                        runCatching { other.close() }
                    }
                }
            }
            outcome.onSuccess { list ->
                diffs = list
                selectedPage = list.firstOrNull { it.removed > 0 || it.added > 0 }?.pageIndex ?: 0
                loading = false
            }.onFailure { failure ->
                error = "无法比对：${failure.message ?: failure}"
                loading = false
            }
        }
    }

    val result = diffs
    val changedPages = result?.filter { it.removed > 0 || it.added > 0 }.orEmpty()
    val currentDiff = result?.getOrNull(selectedPage)
    DialogShell(
        title = "文档比对",
        onDismiss = onDismiss,
        busy = loading,
        width = 880.dp,
        footer = { AppButton("关闭", onDismiss, style = AppButtonStyle.Primary) },
    ) {
        InfoCard("以当前文档为基准，选择另一份 PDF 进行逐页文字比对；左右并排显示差异（左侧红色为当前文档独有，右侧绿色为对比文档新增）。适合核对合同修订、版本变化。")
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton("选择对比文档", onClick = { pickOther() }, leadingIcon = PdfIcon.Open, height = 30.dp)
            Text(otherName.ifBlank { "尚未选择对比 PDF" }, fontSize = 12.sp, color = if (otherName.isNotBlank()) Ink else InkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            AppButton(
                text = if (loading) "正在比对…" else "开始比对",
                onClick = { otherBytes?.let { runCompare(it) } },
                style = AppButtonStyle.Primary,
                enabled = !loading && otherBytes != null,
                height = 30.dp,
            )
        }
        error?.let { Spacer(Modifier.height(8.dp)); InfoCard(it, tone = Seal) }
        if (result != null) {
            Spacer(Modifier.height(10.dp))
            if (changedPages.isEmpty()) {
                InfoCard("两份文档 ${result.size} 页的文字内容一致，未发现差异。", tone = SuccessTone)
            } else {
                InfoCard(
                    "共比对 ${result.size} 页：${changedPages.size} 页存在差异，合计 ${changedPages.sumOf { it.removed }} 行删除 / ${changedPages.sumOf { it.added }} 行新增。当前文档共 $pageCount 页。",
                    tone = WarningTone,
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton("上一处差异页", onClick = {
                        val prev = changedPages.lastOrNull { it.pageIndex < selectedPage } ?: changedPages.lastOrNull()
                        if (prev != null) selectedPage = prev.pageIndex
                    }, height = 28.dp)
                    AppButton("下一处差异页", onClick = {
                        val next = changedPages.firstOrNull { it.pageIndex > selectedPage } ?: changedPages.firstOrNull()
                        if (next != null) selectedPage = next.pageIndex
                    }, height = 28.dp)
                    Row(modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        result.forEach { pageDiff ->
                            val changed = pageDiff.removed > 0 || pageDiff.added > 0
                            ChoiceChip(
                                "P${pageDiff.pageIndex + 1}" + if (changed) " •" else "",
                                pageDiff.pageIndex == selectedPage,
                            ) { selectedPage = pageDiff.pageIndex }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                if (currentDiff != null) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("当前文档：$documentName（第 ${currentDiff.pageIndex + 1} 页）", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f))
                        Text("对比文档：$otherName（第 ${currentDiff.pageIndex + 1} 页）", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(4.dp))
                    Box(
                        Modifier.fillMaxWidth().height(320.dp)
                            .border(1.dp, DividerColor, RoundedCornerShape(4.dp))
                            .background(Color.White),
                    ) {
                        val leftCount = currentDiff.rows.count { it.left != null || it.kind == 1 }
                        val rightCount = currentDiff.rows.count { it.right != null || it.kind == 2 }
                        if (leftCount == 0 && rightCount == 0) {
                            Text(
                                if (!currentDiff.leftExists) "当前文档没有这一页" else if (!currentDiff.rightExists) "对比文档没有这一页" else "本页没有可提取的文字内容",
                                fontSize = 12.sp,
                                color = InkSoft,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        } else {
                            LazyColumn(Modifier.fillMaxSize().padding(vertical = 6.dp)) {
                                items(currentDiff.rows.size) { rowIndex ->
                                    val row = currentDiff.rows[rowIndex]
                                    val leftBg = when (row.kind) { 1 -> Color(0xFFFFE8E8); else -> Color.Transparent }
                                    val rightBg = when (row.kind) { 2 -> Color(0xFFE6F6EA); else -> Color.Transparent }
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                        Text(
                                            text = row.left ?: when (row.kind) { 2 -> "＋"; else -> "" },
                                            fontSize = 11.5.sp,
                                            lineHeight = 17.sp,
                                            color = when (row.kind) { 1 -> Seal; 2 -> SuccessTone; else -> Ink },
                                            modifier = Modifier.weight(1f).background(leftBg).padding(horizontal = 8.dp, vertical = 2.dp),
                                        )
                                        Box(Modifier.width(1.dp).height(21.dp).background(DividerSoft))
                                        Text(
                                            text = row.right ?: when (row.kind) { 1 -> "－"; else -> "" },
                                            fontSize = 11.5.sp,
                                            lineHeight = 17.sp,
                                            color = when (row.kind) { 2 -> SuccessTone; 1 -> Seal; else -> Ink },
                                            modifier = Modifier.weight(1f).background(rightBg).padding(horizontal = 8.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfToWordDialog(
    document: PdfDocument,
    pageCount: Int,
    documentName: String,
    onDismiss: () -> Unit,
    onSave: (String, ByteArray) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var allPages by remember(document) { mutableStateOf(true) }
    var busy by remember(document) { mutableStateOf(false) }
    var status by remember(document) { mutableStateOf<String?>(null) }
    var error by remember(document) { mutableStateOf<String?>(null) }
    val baseName = documentName.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.').ifBlank { "document" }
    DialogShell(
        title = "PDF 转 Word（基础版）",
        onDismiss = onDismiss,
        busy = busy,
        width = 600.dp,
        footer = {
            AppButton("关闭", onDismiss)
            AppButton(
                text = if (busy) "正在生成…" else "导出为 DOCX",
                onClick = {
                    if (busy) return@AppButton
                    busy = true
                    error = null
                    status = null
                    scope.launch {
                        val outcome = runCatching {
                            withContext(Dispatchers.Default) {
                                val pages = if (allPages) (0 until pageCount).toList() else listOf(0)
                                val texts = pages.map { pageIndex ->
                                    document.pageLines(pageIndex).joinToString("\n") { it.text }
                                }
                                buildTextDocx(baseName, texts)
                            }
                        }
                        outcome.onSuccess { bytes ->
                            onSave("$baseName.docx", bytes)
                            status = "已生成可编辑的 Word 文档（${bytes.size / 1024} KB），请在保存对话框中确认保存位置。"
                        }.onFailure { failure ->
                            error = "生成失败：${failure.message ?: failure}"
                        }
                        busy = false
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !busy,
            )
        },
    ) {
        InfoCard("把 PDF 中的文字内容导出为可编辑的 Word（.docx）文档：按页保留段落与分页，适合修改、批注和二次排版。")
        Spacer(Modifier.height(8.dp))
        InfoCard("基础版仅导出文字内容，不保留原始图片、表格边框和精确版式；扫描件请先执行 OCR 生成可搜索 PDF 后再导出。", tone = WarningTone)
        Spacer(Modifier.height(10.dp))
        SectionTitle("导出范围")
        SegmentedChoice(
            options = listOf("全部页面（$pageCount 页）", "仅第 1 页"),
            selectedIndex = if (allPages) 0 else 1,
            onSelect = { allPages = it == 0; status = null },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Text("输出文件名：$baseName.docx", fontSize = 11.sp, color = InkSoft)
        status?.let { Spacer(Modifier.height(8.dp)); InfoCard(it, tone = SuccessTone) }
        ErrorLine(error)
    }
}

@Composable
private fun PdfToOfficeDialog(
    document: PdfDocument,
    pageCount: Int,
    documentName: String,
    format: String,
    onDismiss: () -> Unit,
    onSave: (String, ByteArray) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val isExcel = format == "Excel"
    val ext = if (isExcel) "xlsx" else "pptx"
    var allPages by remember(document) { mutableStateOf(true) }
    var busy by remember(document) { mutableStateOf(false) }
    var status by remember(document) { mutableStateOf<String?>(null) }
    var error by remember(document) { mutableStateOf<String?>(null) }
    val baseName = documentName.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.').ifBlank { "document" }
    DialogShell(
        title = if (isExcel) "PDF 转 Excel（基础版）" else "PDF 转 PPT（基础版）",
        onDismiss = onDismiss,
        busy = busy,
        width = 600.dp,
        footer = {
            AppButton("关闭", onDismiss)
            AppButton(
                text = if (busy) "正在生成…" else "导出为 ${ext.uppercase()}",
                onClick = {
                    if (busy) return@AppButton
                    busy = true
                    error = null
                    status = null
                    scope.launch {
                        val outcome = runCatching {
                            withContext(Dispatchers.Default) {
                                val pages = if (allPages) (0 until pageCount).toList() else listOf(0)
                                val texts = pages.map { pageIndex ->
                                    document.pageLines(pageIndex).joinToString("\n") { it.text }
                                }
                                if (isExcel) buildTextXlsx(baseName, texts) else buildTextPptx(baseName, texts)
                            }
                        }
                        outcome.onSuccess { bytes ->
                            onSave("$baseName.$ext", bytes)
                            status = "已生成 ${if (isExcel) "Excel 工作簿" else "PPT 演示文稿"}（${bytes.size / 1024} KB），请在保存对话框中确认保存位置。"
                        }.onFailure { failure ->
                            error = "生成失败：${failure.message ?: failure}"
                        }
                        busy = false
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !busy,
            )
        },
    ) {
        InfoCard(
            if (isExcel) "把 PDF 中提取的文字按页拆分为工作表：每行文字写入一行，制表符或多个连续空格分隔的片段拆成多列，便于在 Excel 中筛选和二次计算。"
            else "把 PDF 中提取的文字按页拆分为幻灯片：每页一张，包含标题和最多 12 行正文要点，便于在 PowerPoint 中重新排版。",
        )
        Spacer(Modifier.height(8.dp))
        InfoCard("基础版仅导出文字内容，不保留原始图片、表格线框和精确版式；扫描件请先执行 OCR 后再导出。", tone = WarningTone)
        Spacer(Modifier.height(10.dp))
        SectionTitle("导出范围")
        SegmentedChoice(
            options = listOf("全部页面（$pageCount 页）", "仅第 1 页"),
            selectedIndex = if (allPages) 0 else 1,
            onSelect = { allPages = it == 0; status = null },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Text("输出文件名：$baseName.$ext", fontSize = 11.sp, color = InkSoft)
        status?.let { Spacer(Modifier.height(8.dp)); InfoCard(it, tone = SuccessTone) }
        ErrorLine(error)
    }
}

private data class BookmarkRow(val id: String, val depth: Int, val page: Int, val title: String)

private fun parseBookmarkRows(text: String): List<BookmarkRow> = text.lines().mapNotNull { line ->
    val parts = line.split('\t')
    if (parts.size < 4) return@mapNotNull null
    val id = parts[0]
    val depth = parts[1].toIntOrNull() ?: 0
    val page = parts[2].toIntOrNull() ?: 0
    val title = parts.drop(3).joinToString("\t").trim()
    if (id.isBlank() || title.isBlank()) null else BookmarkRow(id, depth, page, title)
}

@Composable
private fun BookmarksDialog(
    document: PdfDocument,
    pageCount: Int,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
    onGoToPage: (Int) -> Unit = {},
) {
    var working by remember(document) { mutableStateOf(document) }
    var rows by remember(document) { mutableStateOf(runCatching { parseBookmarkRows(document.outlineItems()) }.getOrDefault(emptyList())) }
    var selectedId by remember(document) { mutableStateOf<String?>(null) }
    var editTitle by remember(document) { mutableStateOf("") }
    var newTitle by remember(document) { mutableStateOf("") }
    var newPage by remember(document) { mutableStateOf((currentPage + 1).toString()) }
    var error by remember(document) { mutableStateOf<String?>(null) }
    var status by remember(document) { mutableStateOf<String?>(null) }

    fun commit(updated: PdfDocument, message: String) {
        if (working !== document) runCatching { working.close() }
        working = updated
        rows = runCatching { parseBookmarkRows(updated.outlineItems()) }.getOrDefault(emptyList())
        selectedId = null
        editTitle = ""
        error = null
        status = message
    }
    fun discardAndDismiss() {
        if (working !== document) runCatching { working.close() }
        onDismiss()
    }
    val selected = rows.firstOrNull { it.id == selectedId }

    DialogShell(
        title = "书签编辑",
        onDismiss = { discardAndDismiss() },
        width = 680.dp,
        footer = {
            AppButton("取消", onClick = { discardAndDismiss() })
            AppButton(
                text = if (working !== document) "完成（${rows.size} 个书签）" else "完成",
                onClick = {
                    if (working !== document) onApplied(working, "书签已更新") else onDismiss()
                },
                style = AppButtonStyle.Primary,
            )
        },
    ) {
        InfoCard("管理 PDF 文档大纲书签：可添加当前页书签、修改标题或删除书签；点击右侧“跳转”可关闭本窗口并定位到对应页面（未保存的书签修改不会保留）。")
        Spacer(Modifier.height(10.dp))
        SectionTitle("已有书签（${rows.size}）")
        Box(
            modifier = Modifier.fillMaxWidth().heightIn(max = 210.dp).border(1.dp, DividerColor, RoundedCornerShape(4.dp)).background(PaperDeep),
        ) {
            if (rows.isEmpty()) {
                Text("当前文档还没有书签，可在下方添加。", fontSize = 11.5.sp, color = InkSoft, modifier = Modifier.padding(12.dp))
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 210.dp)) {
                    items(rows) { row ->
                        val isSel = row.id == selectedId
                        Row(
                            modifier = Modifier.fillMaxWidth().height(34.dp)
                                .background(if (isSel) AccentSoft else Color.Transparent)
                                .appClickable(
                                    onClick = {
                                        selectedId = if (isSel) null else row.id
                                        editTitle = row.title
                                        status = null
                                    },
                                    shape = RoundedCornerShape(3.dp),
                                    hoverColor = Hover,
                                )
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Spacer(Modifier.width((row.depth.coerceIn(0, 6) * 14).dp))
                            Text(row.title, fontSize = 12.sp, color = Ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (row.page > 0) {
                                Box(
                                    modifier = Modifier.clip(RoundedCornerShape(3.dp))
                                        .appClickable(
                                            onClick = {
                                                val target = (row.page - 1).coerceIn(0, (pageCount - 1).coerceAtLeast(0))
                                                discardAndDismiss()
                                                onGoToPage(target)
                                            },
                                            shape = RoundedCornerShape(3.dp),
                                            baseColor = AccentSoft,
                                            hoverColor = AccentSoft,
                                        )
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                ) {
                                    Text("跳转", fontSize = 10.5.sp, color = Accent, fontWeight = FontWeight.Medium)
                                }
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(if (row.page > 0) "第 ${row.page} 页" else "无页目标", fontSize = 10.5.sp, color = InkSoft)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FormField("新书签标题", newTitle, { newTitle = it; status = null }, modifier = Modifier.weight(1f))
            FormField("目标页（1–$pageCount）", newPage, { newPage = it.filter { ch -> ch.isDigit() }.take(5); status = null }, modifier = Modifier.width(120.dp))
            AppButton("添加书签", onClick = {
                val title = newTitle.trim()
                val page = newPage.trim().toIntOrNull()
                when {
                    title.isEmpty() -> error = "书签标题不能为空"
                    page == null || page !in 1..pageCount -> error = "目标页需在 1–$pageCount 之间"
                    else -> runCatching { working.withAddedBookmark(title, page - 1) }
                        .onSuccess { updated -> newTitle = ""; commit(updated, "已添加书签“$title”") }
                        .onFailure { error = "添加失败：${it.message ?: it}" }
                }
            }, leadingIcon = PdfIcon.Outline)
        }
        if (selected != null) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FormField("选中书签标题", editTitle, { editTitle = it; status = null }, modifier = Modifier.weight(1f))
                AppButton("重命名", onClick = {
                    val title = editTitle.trim()
                    if (title.isEmpty()) error = "书签标题不能为空" else {
                        val id = selected.id
                        runCatching { working.withRenamedBookmark(id, title) }
                            .onSuccess { commit(it, "书签已重命名为“$title”") }
                            .onFailure { error = "重命名失败：${it.message ?: it}" }
                    }
                })
                AppButton("删除", onClick = {
                    val id = selected.id
                    runCatching { working.withDeletedBookmark(id) }
                        .onSuccess { commit(it, "已删除所选书签") }
                        .onFailure { error = "删除失败：${it.message ?: it}" }
                }, style = AppButtonStyle.Ghost)
            }
        }
        status?.let { Spacer(Modifier.height(6.dp)); Text(it, fontSize = 11.sp, color = SuccessTone) }
        ErrorLine(error)
    }
}

private data class CanvasObject(val id: String, val x0: Double, val y0: Double, val x1: Double, val y1: Double)

private fun parseCanvasObjects(text: String): List<CanvasObject> = text.lines().mapNotNull { line ->
    val parts = line.split('\t')
    if (parts.size < 5) return@mapNotNull null
    val x0 = parts[1].toDoubleOrNull() ?: return@mapNotNull null
    val y0 = parts[2].toDoubleOrNull() ?: return@mapNotNull null
    val x1 = parts[3].toDoubleOrNull() ?: return@mapNotNull null
    val y1 = parts[4].toDoubleOrNull() ?: return@mapNotNull null
    CanvasObject(parts[0], x0, y0, x1, y1)
}

@Composable
private fun ObjectEditorDialog(
    document: PdfDocument,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    var working by remember(document) { mutableStateOf(document) }
    var objects by remember(document) { mutableStateOf(runCatching { parseCanvasObjects(document.addedObjects(currentPage)) }.getOrDefault(emptyList())) }
    var selectedId by remember(document) { mutableStateOf<String?>(null) }
    var error by remember(document) { mutableStateOf<String?>(null) }
    var status by remember(document) { mutableStateOf<String?>(null) }
    val bitmap = remember(working, currentPage) {
        runCatching { decodeImageBitmap(working.render(currentPage, 1f)) }.getOrNull()
    }
    val pageWidthPt = (bitmap?.width ?: 595).toDouble().coerceAtLeast(1.0)
    val pageHeightPt = (bitmap?.height ?: 842).toDouble().coerceAtLeast(1.0)
    val canvasWidth = 420.dp
    val canvasHeight = (420f * (pageHeightPt / pageWidthPt).toFloat()).dp.coerceAtMost(520.dp)
    val density = LocalDensity.current
    val widthPx = with(density) { canvasWidth.toPx() }.coerceAtLeast(1f)
    val heightPx = with(density) { canvasHeight.toPx() }.coerceAtLeast(1f)
    val factor = widthPx / pageWidthPt.toFloat()
    var dragResize by remember { mutableStateOf(false) }
    val selected = objects.firstOrNull { it.id == selectedId }

    fun commit(updated: PdfDocument, message: String) {
        if (working !== document) runCatching { working.close() }
        working = updated
        objects = runCatching { parseCanvasObjects(updated.addedObjects(currentPage)) }.getOrDefault(emptyList())
        selectedId = null
        error = null
        status = message
    }
    fun discardAndDismiss() {
        if (working !== document) runCatching { working.close() }
        onDismiss()
    }

    DialogShell(
        title = "插入对象画布（第 ${currentPage + 1} 页）",
        onDismiss = { discardAndDismiss() },
        width = 820.dp,
        footer = {
            AppButton("取消", onClick = { discardAndDismiss() })
            AppButton(
                text = if (working !== document) "完成（应用修改）" else "完成",
                onClick = {
                    if (working !== document) onApplied(working, "插入对象已更新") else onDismiss()
                },
                style = AppButtonStyle.Primary,
            )
        },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.width(canvasWidth)) {
                InfoCard("画布上可拖动已插入的文本框、图片、形状或签名：拖动框体移动，拖动右下角小方块缩放；点击框体选中后可删除。")
                Spacer(Modifier.height(8.dp))
                if (bitmap == null) {
                    Box(Modifier.fillMaxWidth().height(360.dp).background(PaperDeep), contentAlignment = Alignment.Center) {
                        Text("页面预览加载失败", fontSize = 12.sp, color = InkSoft)
                    }
                } else {
                    Box(Modifier.width(canvasWidth).height(canvasHeight).border(1.dp, DividerColor).background(Color.White)) {
                        Canvas(
                            modifier = Modifier.fillMaxSize().pointerInput(objects, working, pageWidthPt, pageHeightPt, factor) {
                                detectDragGestures(
                                    onDragStart = { pos ->
                                        val hit = objects.lastOrNull { obj ->
                                            val x0 = obj.x0 * factor
                                            val y0 = obj.y0 * factor
                                            val x1 = obj.x1 * factor
                                            val y1 = obj.y1 * factor
                                            pos.x >= x0 - 6f && pos.x <= x1 + 6f && pos.y >= y0 - 6f && pos.y <= y1 + 6f
                                        }
                                        selectedId = hit?.id
                                        dragResize = hit != null && run {
                                            val x1 = hit.x1 * factor
                                            val y1 = hit.y1 * factor
                                            abs(pos.x - x1) <= 16f && abs(pos.y - y1) <= 16f
                                        }
                                    },
                                    onDrag = { change, dragAmount ->
                                        val id = selectedId ?: return@detectDragGestures
                                        change.consume()
                                        val dx = dragAmount.x / factor
                                        val dy = dragAmount.y / factor
                                        objects = objects.map { obj ->
                                            if (obj.id != id) obj else {
                                                if (dragResize) {
                                                    CanvasObject(
                                                        obj.id, obj.x0, obj.y0,
                                                        (obj.x1 + dx).coerceIn(obj.x0 + 12.0, pageWidthPt),
                                                        (obj.y1 + dy).coerceIn(obj.y0 + 12.0, pageHeightPt),
                                                    )
                                                } else {
                                                    val w = obj.x1 - obj.x0
                                                    val h = obj.y1 - obj.y0
                                                    val nx = (obj.x0 + dx).coerceIn(0.0, (pageWidthPt - w).coerceAtLeast(0.0))
                                                    val ny = (obj.y0 + dy).coerceIn(0.0, (pageHeightPt - h).coerceAtLeast(0.0))
                                                    CanvasObject(obj.id, nx, ny, nx + w, ny + h)
                                                }
                                            }
                                        }
                                        status = null
                                    },
                                )
                            },
                        ) {
                            drawImage(
                                image = bitmap,
                                srcOffset = IntOffset.Zero,
                                srcSize = IntSize(bitmap.width, bitmap.height),
                                dstOffset = IntOffset.Zero,
                                dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                                filterQuality = FilterQuality.Medium,
                            )
                            objects.forEach { obj ->
                                val x0 = (obj.x0 * factor).toFloat()
                                val y0 = (obj.y0 * factor).toFloat()
                                val x1 = (obj.x1 * factor).toFloat()
                                val y1 = (obj.y1 * factor).toFloat()
                                val isSel = obj.id == selectedId
                                drawRect(
                                    color = if (isSel) Color(0xFFD93025) else Color(0xFF3D7EFF),
                                    topLeft = Offset(x0, y0),
                                    size = Size((x1 - x0).coerceAtLeast(1f), (y1 - y0).coerceAtLeast(1f)),
                                    style = Stroke(width = if (isSel) 2.5f else 1.5f),
                                )
                                if (isSel) {
                                    drawRect(color = Color.White, topLeft = Offset(x1 - 5f, y1 - 5f), size = Size(10f, 10f))
                                    drawRect(color = Color(0xFFD93025), topLeft = Offset(x1 - 5f, y1 - 5f), size = Size(10f, 10f), style = Stroke(1.5f))
                                }
                            }
                        }
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                SectionTitle("本页已插入对象（${objects.size}）")
                if (objects.isEmpty()) {
                    InfoCard("本页还没有已插入对象。可先在“插入”功能区插入文字、图片、形状或链接，再回到这里拖动、缩放或删除。")
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 200.dp)) {
                        items(objects) { obj ->
                            val isSel = obj.id == selectedId
                            Row(
                                modifier = Modifier.fillMaxWidth().height(32.dp)
                                    .background(if (isSel) AccentSoft else Color.Transparent)
                                    .appClickable(onClick = { selectedId = obj.id; status = null }, shape = RoundedCornerShape(3.dp), hoverColor = Hover)
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(obj.id, fontSize = 11.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text(String.format("%.1f, %.1f mm", obj.x0 * 25.4 / 72, obj.y0 * 25.4 / 72), fontSize = 10.sp, color = InkSoft)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (selected != null) {
                    SectionTitle("选中对象")
                    Text(selected.id, fontSize = 11.sp, color = InkSoft)
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppButton("保存位置与尺寸", onClick = {
                            val obj = selected
                            runCatching {
                                working.withMovedAdded(
                                    currentPage, obj.id,
                                    obj.x0 * 25.4 / 72, obj.y0 * 25.4 / 72,
                                    obj.x1 * 25.4 / 72, obj.y1 * 25.4 / 72,
                                )
                            }.onSuccess { commit(it, "已更新对象位置与尺寸") }
                                .onFailure { error = "更新失败：${it.message ?: it}" }
                        }, style = AppButtonStyle.Primary)
                        AppButton("删除对象", onClick = {
                            runCatching { working.withoutAdded(currentPage, selected.id) }
                                .onSuccess { commit(it, "已删除对象") }
                                .onFailure { error = "删除失败：${it.message ?: it}" }
                        }, style = AppButtonStyle.Ghost)
                    }
                } else {
                    Text("点击画布上的框体或右侧列表选择对象。", fontSize = 11.sp, color = InkSoft)
                }
                status?.let { Spacer(Modifier.height(8.dp)); InfoCard(it, tone = SuccessTone) }
                ErrorLine(error)
            }
        }
    }
}

@Composable
private fun BatchPrintDialog(
    document: PdfDocument,
    pageCount: Int,
    currentPage: Int,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var files by remember { mutableStateOf(listOf<PickedDocument>()) }
    var nUp by remember { mutableStateOf(1) }
    var grayscale by remember { mutableStateOf(false) }
    var copiesText by remember { mutableStateOf("1") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(listOf<String>()) }
    var error by remember { mutableStateOf<String?>(null) }
    val pickDocument = rememberDocumentPicker(onError = { error = it }) { picked ->
        if (files.none { it.displayName == picked.displayName && (it.path == null || it.path == picked.path) }) {
            files = files + picked
        }
    }
    DialogShell(
        title = "批量打印（默认打印机）",
        onDismiss = onDismiss,
        busy = busy,
        width = 660.dp,
        footer = {
            AppButton("关闭", onDismiss)
            AppButton(
                text = if (busy) "正在打印…" else "批量打印到默认打印机",
                onClick = {
                    if (busy || files.isEmpty()) return@AppButton
                    val copies = (copiesText.trim().toIntOrNull() ?: 1).coerceIn(1, 99)
                    val options = PrintOptions(nUp = nUp, grayscale = grayscale)
                    busy = true
                    error = null
                    results = emptyList()
                    scope.launch {
                        var ok = 0
                        var failed = 0
                        files.forEachIndexed { index, picked ->
                            progress = "正在打印 ${index + 1}/${files.size}：${picked.displayName}"
                            val outcome = runCatching {
                                val doc = withContext(Dispatchers.Default) { PdfDocument.openBytes(picked.bytes) }
                                try {
                                    withContext(Dispatchers.Default) { printPdfPagesToDefault(doc, (0 until doc.pageCount).toList(), copies, options).getOrThrow() }
                                } finally {
                                    runCatching { doc.close() }
                                }
                            }
                            outcome.onSuccess {
                                ok++
                                results = results + "成功：${picked.displayName}"
                            }.onFailure { failure ->
                                failed++
                                results = results + "失败：${picked.displayName}（${failure.message ?: failure}）"
                            }
                        }
                        progress = "完成：成功 $ok 个，失败 $failed 个。"
                        busy = false
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !busy && files.isNotEmpty(),
            )
        },
    ) {
        InfoCard("可一次添加多份 PDF，按设置的排版方式直接发送到 Windows 默认打印机（不逐份弹出系统打印对话框）。如需逐份设置打印机或纸张，请使用“打印”功能。")
        InfoCard("当前文档：${pageCount} 页（第 ${currentPage + 1} 页）。也可以点击下方按钮把当前文档加入列表。", tone = InfoTone)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            AppButton("添加 PDF 文件", onClick = {
                pickDocument()
            }, leadingIcon = PdfIcon.Open)
            AppButton("添加当前文档", onClick = {
                if (files.none { it.displayName == "当前文档（$pageCount 页）" }) {
                    val bytes = runCatching { document.bytes() }.getOrNull()
                    if (bytes != null) files = files + PickedDocument("当前文档（$pageCount 页）", bytes)
                }
            })
            if (files.isNotEmpty()) AppButton("清空列表", onClick = { files = emptyList() }, style = AppButtonStyle.Ghost)
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().heightIn(max = 140.dp).border(1.dp, DividerColor, RoundedCornerShape(4.dp)).background(PaperDeep)) {
            if (files.isEmpty()) {
                Text("尚未添加文件。", fontSize = 11.5.sp, color = InkSoft, modifier = Modifier.padding(12.dp))
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 140.dp)) {
                    items(files) { file ->
                        Row(Modifier.fillMaxWidth().height(30.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(file.displayName, fontSize = 11.5.sp, color = Ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${file.bytes.size / 1024} KB", fontSize = 10.5.sp, color = InkSoft)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("排版", fontSize = 11.5.sp, color = InkSoft)
            listOf(1, 2, 4, 6, 9).forEachIndexed { index, value ->
                ChoiceChip(if (value == 1) "单页" else "${value} 合 1", selected = nUp == value) { nUp = value }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CheckRow("灰度打印", grayscale) { grayscale = it }
            FormField("份数", copiesText, { copiesText = it.filter { ch -> ch.isDigit() }.take(2) }, modifier = Modifier.width(96.dp))
        }
        if (progress.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(progress, fontSize = 11.5.sp, color = if (progress.startsWith("完成") && progress.contains("失败 0 个")) SuccessTone else Accent)
        }
        ErrorLine(error)
        if (results.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().heightIn(max = 100.dp).border(1.dp, DividerColor, RoundedCornerShape(4.dp)).background(PaperDeep).padding(8.dp)) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(results) { line ->
                        Text(line, fontSize = 11.sp, color = if (line.startsWith("成功")) SuccessTone else Seal)
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutDialog(onDismiss: () -> Unit) {
    val version = remember { runCatching { NativeBridge.version() }.getOrNull() }
    val openUrl = rememberExternalOpener()
    val clipboard = LocalClipboardManager.current
    DialogShell(
        title = "关于 PagesPDF",
        onDismiss = onDismiss,
        width = 460.dp,
        footer = {
            AppButton("关闭", onDismiss, style = AppButtonStyle.Primary)
        },
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            BrandLogo(62.dp)
            Spacer(Modifier.height(10.dp))
            Text("PagesPDF", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Spacer(Modifier.height(3.dp))
            Text(
                text = if (version != null) "版本 v$version · 开源离线 PDF 工作台" else "开源离线 PDF 工作台",
                fontSize = 11.5.sp,
                color = InkSoft,
            )
            Spacer(Modifier.height(12.dp))
            InfoCard("PagesPDF 是开源、完全离线的 PDF 工作台：不申请网络权限，不上传文档，不内置账号与遥测。")
            Spacer(Modifier.height(10.dp))
            Column(
                Modifier.fillMaxWidth()
                    .border(1.dp, DividerColor, RoundedCornerShape(4.dp))
                    .background(RailSurface)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                AboutLinkRow(
                    icon = PdfIcon.Link,
                    label = "项目主页 / 下载",
                    value = PROJECT_RELEASES_URL,
                    onClick = { openUrl(PROJECT_RELEASES_URL) },
                )
                Box(Modifier.fillMaxWidth().height(1.dp).background(DividerSoft))
                AboutLinkRow(
                    icon = PdfIcon.Mail,
                    label = "联系邮箱",
                    value = CONTACT_EMAIL,
                    onClick = { openUrl("mailto:$CONTACT_EMAIL") },
                )
                Box(Modifier.fillMaxWidth().height(1.dp).background(DividerSoft))
                AboutLinkRow(
                    icon = PdfIcon.Folder,
                    label = "源码仓库",
                    value = PROJECT_URL,
                    onClick = { openUrl(PROJECT_URL) },
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "第三方组件许可见 THIRD_PARTY_NOTICES.md",
                    fontSize = 10.5.sp,
                    color = InkSoft,
                )
                Spacer(Modifier.width(8.dp))
                AppButton(
                    "复制邮箱",
                    onClick = {
                        clipboard.setText(AnnotatedString(CONTACT_EMAIL))
                    },
                    height = 24.dp,
                )
            }
        }
    }
}

@Composable
private fun AboutLinkRow(
    icon: PdfIcon,
    label: String,
    value: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .appClickable(onClick = onClick, shape = RoundedCornerShape(3.dp), hoverColor = Hover)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PdfIcon(icon, tint = Accent, size = 15.dp)
        Spacer(Modifier.width(7.dp))
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 10.5.sp, lineHeight = 13.sp, color = InkSoft)
            Text(
                value,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                color = Accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        PdfIcon(PdfIcon.ChevronRight, tint = InkFaint, size = 14.dp)
    }
}

// ===== 第二批：表单 / 插入内容 / 原生文本编辑 对话框 =====

private val anchorLabels7 = listOf("左下角", "右下角", "底部居中", "左上角", "右上角", "顶部居中", "居中")
private val anchorValues7 = listOf("bottom-left", "bottom-right", "bottom-center", "top-left", "top-right", "top-center", "center")

@Composable
private fun AnchorPicker(selected: Int, onSelect: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (index in 0..3) ChoiceChip(anchorLabels7[index], index == selected) { onSelect(index) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (index in 4..6) ChoiceChip(anchorLabels7[index], index == selected) { onSelect(index) }
        }
    }
}

private data class FormFieldRow(
    val id: String,
    val name: String,
    val kind: String,
    val value: String,
    val options: String,
    val page: Int,
)

private fun parseFormFields(raw: String): List<FormFieldRow> = raw.lines().filter { it.isNotBlank() }.mapNotNull { line ->
    val parts = line.split('\t', limit = 10)
    if (parts.size < 5) null else FormFieldRow(parts[0], parts[1], parts[2], parts.getOrElse(3) { "" }, parts.getOrElse(4) { "" }, parts.getOrNull(5)?.toIntOrNull() ?: 0)
}

private fun formKindLabel(kind: String): String = when (kind) {
    "text" -> "文本"
    "checkbox" -> "复选框"
    "radio" -> "单选组"
    "combo" -> "下拉框"
    "list" -> "列表框"
    "button" -> "按钮"
    "signature" -> "签名域"
    else -> kind
}

private fun jsonEscape(text: String): String = buildString {
    append('"')
    text.forEach { ch ->
        when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch.code < 0x20) append(String.format("\\u%04x", ch.code)) else append(ch)
        }
    }
    append('"')
}

@Composable
private fun FormFillDialog(
    document: PdfDocument,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    val fields = remember(document) { runCatching { parseFormFields(document.formFields()) }.getOrDefault(emptyList()) }
    var values by remember(document) { mutableStateOf(fields.associate { it.id to it.value }) }
    DialogShell(
        busy = runner.busy,
        title = "表单填写",
        onDismiss = onDismiss,
        width = 640.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "填写表单",
                onClick = {
                    runner.run("填写表单") {
                        if (fields.isEmpty()) throw IllegalArgumentException("当前文档没有可填写的交互表单字段")
                        val entries = fields.filter { it.kind != "button" && it.kind != "signature" }.mapNotNull { field ->
                            val raw = values[field.id].orEmpty()
                            when (field.kind) {
                                "checkbox" -> field.name to (raw == "true" || raw == "Yes" || raw == "1")
                                "list" -> {
                                    val items = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                                    field.name to items
                                }
                                else -> field.name to raw
                            }
                        }.joinToString(",") { (name, value) ->
                            val jsonValue = when (value) {
                                is Boolean -> value.toString()
                                is List<*> -> value.joinToString(",", "[", "]") { jsonEscape(it.toString()) }
                                else -> jsonEscape(value.toString())
                            }
                            "${jsonEscape(name)}:$jsonValue"
                        }
                        document.filledForm("{\"fields\":{$entries}}")
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy && fields.isNotEmpty(),
            )
        },
    ) {
        if (fields.isEmpty()) {
            InfoCard("当前文档没有检测到交互表单字段。可先使用「创建表单域」为页面添加文本框、复选框、下拉框等，再回来填写。")
        } else {
            InfoCard("修改下方字段的值后点击「填写表单」，值会写入 PDF 的交互表单并生成外观。字段名称为完整限定名（如 applicant.name）。")
            Spacer(Modifier.height(10.dp))
            fields.forEach { field ->
                val current = values[field.id].orEmpty()
                when (field.kind) {
                    "checkbox" -> {
                        CheckRow("${field.name}（复选框）", current == "true" || current == "Yes" || current == "1") { checked ->
                            values = values + (field.id to if (checked) "true" else "false")
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                    "button", "signature" -> {
                        Text("${field.name}（${formKindLabel(field.kind)}，不可填写）", fontSize = 11.5.sp, color = InkSoft)
                        Spacer(Modifier.height(4.dp))
                    }
                    else -> {
                        val hint = if (field.options.isNotBlank()) "可选值：${field.options}" else ""
                        FormField(
                            label = "${field.name}（${formKindLabel(field.kind)}）",
                            value = current,
                            onValueChange = { values = values + (field.id to it) },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = hint.ifBlank { "请输入填写内容" },
                        )
                        if (hint.isNotBlank()) Text(hint, fontSize = 10.5.sp, color = InkSoft, modifier = Modifier.padding(top = 2.dp))
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        }
        ErrorLine(runner.error)
    }
}


@Composable
private fun FormCreateDialog(
    document: PdfDocument,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    val kindLabels = listOf("文本框", "复选框", "单选组", "下拉框", "列表框", "按钮", "签名域")
    val kindValues = listOf("text", "checkbox", "radio", "combo", "list", "button", "signature")
    var kindIndex by remember(document) { mutableStateOf(0) }
    var name by remember(document) { mutableStateOf("field_1") }
    var options by remember(document) { mutableStateOf("") }
    var defaultValue by remember(document) { mutableStateOf("") }
    var anchorIndex by remember(document) { mutableStateOf(3) }
    var widthText by remember(document) { mutableStateOf("70") }
    var heightText by remember(document) { mutableStateOf("10") }
    var marginText by remember(document) { mutableStateOf("20") }
    var fontSizeText by remember(document) { mutableStateOf("12") }
    DialogShell(
        busy = runner.busy,
        title = "创建表单域",
        onDismiss = onDismiss,
        width = 640.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "创建表单域",
                onClick = {
                    runner.run("创建表单域") {
                        val width = widthText.trim().toDoubleOrNull() ?: throw IllegalArgumentException("宽度必须是数字（mm）")
                        val height = heightText.trim().toDoubleOrNull() ?: throw IllegalArgumentException("高度必须是数字（mm）")
                        val margin = marginText.trim().toDoubleOrNull() ?: throw IllegalArgumentException("边距必须是数字（mm）")
                        val fontSize = fontSizeText.trim().toDoubleOrNull() ?: throw IllegalArgumentException("字号必须是数字（pt）")
                        document.withCreatedField(
                            name = name.trim(),
                            kind = kindValues[kindIndex],
                            pageIndex = currentPage,
                            widthMm = width,
                            heightMm = height,
                            anchor = anchorValues7[anchorIndex],
                            marginMm = margin,
                            options = options,
                            defaultValue = defaultValue.trim(),
                            fontSize = fontSize,
                        )
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy,
            )
        },
    ) {
        InfoCard("为第 ${currentPage + 1} 页添加一个可填写的交互表单域。创建后可用「表单填写」填入内容，或用「展平表单」把值固定到页面。")
        Spacer(Modifier.height(10.dp))
        Text("表单域类型", fontSize = 11.5.sp, color = InkSoft)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (index in 0..3) ChoiceChip(kindLabels[index], index == kindIndex) { kindIndex = index }
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (index in 4..6) ChoiceChip(kindLabels[index], index == kindIndex) { kindIndex = index }
        }
        Spacer(Modifier.height(10.dp))
        FormField("字段名称（唯一，可含点号分组，如 applicant.name）", name, { name = it }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        if (kindIndex in listOf(2, 3, 4)) {
            FormField("选项（每行一个；单选组至少两个）", options, { options = it }, modifier = Modifier.fillMaxWidth(), singleLine = false)
            Spacer(Modifier.height(8.dp))
        }
        FormField(
            label = when (kindIndex) {
                0 -> "默认文字（可留空）"
                1 -> "默认勾选（true / false）"
                5 -> "按钮标题（留空用字段名）"
                else -> "默认选中值（可留空）"
            },
            value = defaultValue,
            onValueChange = { defaultValue = it },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FormField("宽度 mm", widthText, { widthText = it }, modifier = Modifier.weight(1f))
            FormField("高度 mm", heightText, { heightText = it }, modifier = Modifier.weight(1f))
            FormField("字号 pt", fontSizeText, { fontSizeText = it }, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Text("放置位置", fontSize = 11.5.sp, color = InkSoft)
        Spacer(Modifier.height(4.dp))
        AnchorPicker(anchorIndex) { anchorIndex = it }
        Spacer(Modifier.height(8.dp))
        FormField("边距 mm", marginText, { marginText = it }, modifier = Modifier.width(160.dp))
        ErrorLine(runner.error)
    }
}

@Composable
private fun InsertTextDialog(
    document: PdfDocument,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    var text by remember(document) { mutableStateOf("") }
    var widthText by remember(document) { mutableStateOf("100") }
    var heightText by remember(document) { mutableStateOf("20") }
    var fontSizeText by remember(document) { mutableStateOf("14") }
    var marginText by remember(document) { mutableStateOf("20") }
    var anchorIndex by remember(document) { mutableStateOf(3) }
    var alignIndex by remember(document) { mutableStateOf(0) }
    var colorIndex by remember(document) { mutableStateOf(0) }
    val colorLabels = listOf("黑色", "红色", "蓝色", "绿色")
    val colorValues = listOf(Triple(0.1, 0.1, 0.1), Triple(0.82, 0.16, 0.18), Triple(0.12, 0.32, 0.75), Triple(0.10, 0.52, 0.25))
    val alignValues = listOf("left", "center", "right")
    DialogShell(
        busy = runner.busy,
        title = "插入文字",
        onDismiss = onDismiss,
        width = 640.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "插入文字",
                onClick = {
                    runner.run("插入文字") {
                        val width = widthText.trim().toDoubleOrNull() ?: throw IllegalArgumentException("宽度必须是数字（mm）")
                        val height = heightText.trim().toDoubleOrNull() ?: throw IllegalArgumentException("高度必须是数字（mm）")
                        val fontSize = fontSizeText.trim().toDoubleOrNull() ?: throw IllegalArgumentException("字号必须是数字（pt）")
                        val margin = marginText.trim().toDoubleOrNull() ?: throw IllegalArgumentException("边距必须是数字（mm）")
                        val color = colorValues[colorIndex]
                        document.withInsertedTextBox(
                            pageIndex = currentPage,
                            text = text,
                            widthMm = width,
                            heightMm = height,
                            anchor = anchorValues7[anchorIndex],
                            marginMm = margin,
                            fontSize = fontSize,
                            red = color.first,
                            green = color.second,
                            blue = color.third,
                            align = alignValues[alignIndex],
                        )
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy && text.isNotBlank(),
            )
        },
    ) {
        InfoCard("把文字作为页面内容写入第 ${currentPage + 1} 页（可复制、可搜索、可打印，不是批注）。文字超出文本框宽度会自动换行并裁剪。")
        Spacer(Modifier.height(10.dp))
        FormField("文字内容（支持多行）", text, { text = it }, modifier = Modifier.fillMaxWidth(), singleLine = false)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FormField("宽度 mm", widthText, { widthText = it }, modifier = Modifier.weight(1f))
            FormField("高度 mm", heightText, { heightText = it }, modifier = Modifier.weight(1f))
            FormField("字号 pt", fontSizeText, { fontSizeText = it }, modifier = Modifier.weight(1f))
            FormField("边距 mm", marginText, { marginText = it }, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Text("对齐方式", fontSize = 11.5.sp, color = InkSoft)
        Spacer(Modifier.height(4.dp))
        SegmentedChoice(listOf("左对齐", "居中", "右对齐"), alignIndex, { alignIndex = it }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Text("文字颜色", fontSize = 11.5.sp, color = InkSoft)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            colorLabels.forEachIndexed { index, label -> ChoiceChip(label, index == colorIndex) { colorIndex = index } }
        }
        Spacer(Modifier.height(8.dp))
        Text("放置位置", fontSize = 11.5.sp, color = InkSoft)
        Spacer(Modifier.height(4.dp))
        AnchorPicker(anchorIndex) { anchorIndex = it }
        ErrorLine(runner.error)
    }
}

@Composable
private fun InsertImageDialog(
    document: PdfDocument,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    var image by remember(document) { mutableStateOf<PickedDocument?>(null) }
    val pickImage = rememberImagePicker { picked -> image = picked }
    var widthText by remember(document) { mutableStateOf("60") }
    var heightText by remember(document) { mutableStateOf("40") }
    var marginText by remember(document) { mutableStateOf("20") }
    var anchorIndex by remember(document) { mutableStateOf(6) }
    DialogShell(
        busy = runner.busy,
        title = "插入图片",
        onDismiss = onDismiss,
        width = 620.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "插入图片",
                onClick = {
                    val picked = image
                    runner.run("插入图片") {
                        if (picked == null) throw IllegalArgumentException("请先选择一张图片（JPG / PNG）")
                        val width = widthText.trim().toDoubleOrNull() ?: throw IllegalArgumentException("宽度必须是数字（mm）")
                        val height = heightText.trim().toDoubleOrNull() ?: throw IllegalArgumentException("高度必须是数字（mm）")
                        val margin = marginText.trim().toDoubleOrNull() ?: throw IllegalArgumentException("边距必须是数字（mm）")
                        document.withInsertedImage(
                            pageIndex = currentPage,
                            imageBytes = picked.bytes,
                            widthMm = width,
                            heightMm = height,
                            anchor = anchorValues7[anchorIndex],
                            marginMm = margin,
                        )
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy && image != null,
            )
        },
    ) {
        InfoCard("把图片（JPG / PNG）作为页面内容嵌入第 ${currentPage + 1} 页，可随 PDF 一起保存、打印与放大。")
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton("选择图片", onClick = { pickImage() }, leadingIcon = PdfIcon.Image, height = 30.dp)
            Text(image?.displayName ?: "尚未选择图片", fontSize = 12.sp, color = if (image != null) Ink else InkSoft, maxLines = 1)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FormField("宽度 mm", widthText, { widthText = it }, modifier = Modifier.weight(1f))
            FormField("高度 mm", heightText, { heightText = it }, modifier = Modifier.weight(1f))
            FormField("边距 mm", marginText, { marginText = it }, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Text("放置位置", fontSize = 11.5.sp, color = InkSoft)
        Spacer(Modifier.height(4.dp))
        AnchorPicker(anchorIndex) { anchorIndex = it }
        ErrorLine(runner.error)
    }
}

@Composable
private fun InsertShapeDialog(
    document: PdfDocument,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    val shapeLabels = listOf("矩形", "圆角矩形", "椭圆", "直线")
    val shapeValues = listOf("rect", "rounded", "ellipse", "line")
    var shapeIndex by remember(document) { mutableStateOf(1) }
    var filled by remember(document) { mutableStateOf(false) }
    var strokeText by remember(document) { mutableStateOf("2") }
    var widthText by remember(document) { mutableStateOf("60") }
    var heightText by remember(document) { mutableStateOf("30") }
    var marginText by remember(document) { mutableStateOf("20") }
    var anchorIndex by remember(document) { mutableStateOf(6) }
    var colorIndex by remember(document) { mutableStateOf(0) }
    val colorLabels = listOf("品牌红", "黑色", "蓝色", "绿色")
    val colorValues = listOf(Triple(0.80, 0.17, 0.19), Triple(0.1, 0.1, 0.1), Triple(0.12, 0.32, 0.75), Triple(0.10, 0.52, 0.25))
    DialogShell(
        busy = runner.busy,
        title = "插入形状",
        onDismiss = onDismiss,
        width = 620.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "插入形状",
                onClick = {
                    runner.run("插入形状") {
                        val width = widthText.trim().toDoubleOrNull() ?: throw IllegalArgumentException("宽度必须是数字（mm）")
                        val height = heightText.trim().toDoubleOrNull() ?: throw IllegalArgumentException("高度必须是数字（mm）")
                        val margin = marginText.trim().toDoubleOrNull() ?: throw IllegalArgumentException("边距必须是数字（mm）")
                        val stroke = strokeText.trim().toDoubleOrNull() ?: throw IllegalArgumentException("线条宽度必须是数字（pt）")
                        val color = colorValues[colorIndex]
                        document.withInsertedShape(
                            pageIndex = currentPage,
                            shape = shapeValues[shapeIndex],
                            widthMm = width,
                            heightMm = height,
                            anchor = anchorValues7[anchorIndex],
                            marginMm = margin,
                            red = color.first,
                            green = color.second,
                            blue = color.third,
                            strokeWidth = stroke,
                            filled = filled,
                        )
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy,
            )
        },
    ) {
        InfoCard("向第 ${currentPage + 1} 页插入矢量形状（矩形、圆角矩形、椭圆或直线），可设置填充、描边颜色与粗细。")
        Spacer(Modifier.height(10.dp))
        Text("形状", fontSize = 11.5.sp, color = InkSoft)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            shapeLabels.forEachIndexed { index, label -> ChoiceChip(label, index == shapeIndex) { shapeIndex = index } }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FormField("宽度 mm", widthText, { widthText = it }, modifier = Modifier.weight(1f))
            FormField("高度 mm", heightText, { heightText = it }, modifier = Modifier.weight(1f))
            FormField("描边宽度 pt（0 仅填充）", strokeText, { strokeText = it }, modifier = Modifier.weight(1f))
            FormField("边距 mm", marginText, { marginText = it }, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CheckRow("填充颜色（直线不填充）", filled) { filled = it }
        }
        Spacer(Modifier.height(8.dp))
        Text("颜色", fontSize = 11.5.sp, color = InkSoft)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            colorLabels.forEachIndexed { index, label -> ChoiceChip(label, index == colorIndex) { colorIndex = index } }
        }
        Spacer(Modifier.height(8.dp))
        Text("放置位置", fontSize = 11.5.sp, color = InkSoft)
        Spacer(Modifier.height(4.dp))
        AnchorPicker(anchorIndex) { anchorIndex = it }
        ErrorLine(runner.error)
    }
}

@Composable
private fun InsertLinkDialog(
    document: PdfDocument,
    pageCount: Int,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    var kindIndex by remember(document) { mutableStateOf(0) }
    var target by remember(document) { mutableStateOf("https://") }
    var widthText by remember(document) { mutableStateOf("40") }
    var heightText by remember(document) { mutableStateOf("10") }
    var marginText by remember(document) { mutableStateOf("20") }
    var anchorIndex by remember(document) { mutableStateOf(3) }
    DialogShell(
        busy = runner.busy,
        title = "插入链接",
        onDismiss = onDismiss,
        width = 620.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "插入链接",
                onClick = {
                    runner.run("插入链接") {
                        val width = widthText.trim().toDoubleOrNull() ?: throw IllegalArgumentException("宽度必须是数字（mm）")
                        val height = heightText.trim().toDoubleOrNull() ?: throw IllegalArgumentException("高度必须是数字（mm）")
                        val margin = marginText.trim().toDoubleOrNull() ?: throw IllegalArgumentException("边距必须是数字（mm）")
                        document.withInsertedLink(
                            pageIndex = currentPage,
                            widthMm = width,
                            heightMm = height,
                            anchor = anchorValues7[anchorIndex],
                            marginMm = margin,
                            linkKind = if (kindIndex == 0) "uri" else "page",
                            target = target.trim(),
                        )
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy && target.isNotBlank(),
            )
        },
    ) {
        InfoCard("在第 ${currentPage + 1} 页的指定区域添加可点击链接（透明热区，不改变页面外观）。可选打开网址，或跳转到本文档的指定页。")
        Spacer(Modifier.height(10.dp))
        SegmentedChoice(listOf("打开网址", "跳转到文档页面"), kindIndex, { kindIndex = it }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        FormField(
            label = if (kindIndex == 0) "网址（以 https:// 或 http:// 开头）" else "目标页码（1–$pageCount）",
            value = target,
            onValueChange = { target = it },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FormField("热区宽度 mm", widthText, { widthText = it }, modifier = Modifier.weight(1f))
            FormField("热区高度 mm", heightText, { heightText = it }, modifier = Modifier.weight(1f))
            FormField("边距 mm", marginText, { marginText = it }, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Text("放置位置", fontSize = 11.5.sp, color = InkSoft)
        Spacer(Modifier.height(4.dp))
        AnchorPicker(anchorIndex) { anchorIndex = it }
        ErrorLine(runner.error)
    }
}

private data class TextRunRow(
    val index: Int,
    val text: String,
    val font: String,
    val size: String,
    val editable: Boolean,
)

private fun parseTextRuns(raw: String): List<TextRunRow> = raw.lines().filter { it.isNotBlank() }.mapNotNull { line ->
    val parts = line.split('\t', limit = 9)
    if (parts.size < 9) null else TextRunRow(
        index = parts[0].toIntOrNull() ?: return@mapNotNull null,
        text = parts[1],
        font = parts[2],
        size = parts[3],
        editable = parts[8] == "1",
    )
}

@Composable
private fun EditTextDialog(
    document: PdfDocument,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    val runs = remember(document, currentPage) { runCatching { parseTextRuns(document.textRuns(currentPage)) }.getOrDefault(emptyList()) }
    var selected by remember(document, currentPage) { mutableStateOf<TextRunRow?>(null) }
    var newText by remember(document, currentPage) { mutableStateOf("") }
    DialogShell(
        busy = runner.busy,
        title = "编辑文字（原生文本）",
        onDismiss = onDismiss,
        width = 680.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                text = "保存修改",
                onClick = {
                    val run = selected ?: throw IllegalArgumentException("请先在列表中选择要修改的文本片段")
                    runner.run("编辑文字") {
                        document.withEditedTextRun(currentPage, run.index, newText)
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy && selected?.editable == true,
            )
        },
    ) {
        InfoCard("直接修改第 ${currentPage + 1} 页已有的文字（保持原字体、字号与位置）。仅支持该片段原字体已包含的字符；若提示缺字，请改用「插入文字」叠加新文本。写入为空可删除该片段。")
        Spacer(Modifier.height(10.dp))
        if (runs.isEmpty()) {
            InfoCard("本页没有找到可编辑的原生文本片段（扫描件或纯图片页请使用 OCR 或「插入文字」）。")
        } else {
            Text("选择文本片段（共 ${runs.size} 段，仅列出本页顶层正文）", fontSize = 11.5.sp, color = InkSoft)
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                runs.take(80).forEach { run ->
                    val isSelected = selected?.index == run.index
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .background(if (isSelected) AccentSoft else Color.White, RoundedCornerShape(4.dp))
                            .border(1.dp, if (isSelected) Accent else DividerColor, RoundedCornerShape(4.dp))
                            .appClickable(onClick = { selected = run; newText = run.text })
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("#${run.index}", fontSize = 10.5.sp, color = InkSoft, modifier = Modifier.width(34.dp))
                        Text(run.text, fontSize = 12.sp, color = if (run.editable) Ink else InkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(if (run.editable) "${run.size}pt" else "不可编辑", fontSize = 10.5.sp, color = if (run.editable) InkSoft else WarningTone)
                    }
                }
            }
            if (runs.size > 80) Text("仅显示前 80 个片段。", fontSize = 10.5.sp, color = InkSoft, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(10.dp))
            val chosen = selected
            if (chosen != null) {
                FormField("修改后的文字（原字体：${chosen.font}，${chosen.size} pt）", newText, { newText = it }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(4.dp))
                Text("提示：保留原片段已有字符最稳妥；整段替换为其它文字若缺字会提示失败并保持原文档不变。", fontSize = 10.5.sp, color = InkSoft)
            }
        }
        ErrorLine(runner.error)
    }
}

private data class AddedObjectRow(val id: String, val bounds: String)

@Composable
private fun AddedObjectsDialog(
    document: PdfDocument,
    currentPage: Int,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberRunner(document, onApplied)
    val objects = remember(document, currentPage) {
        runCatching {
            document.addedObjects(currentPage).lines().filter { it.isNotBlank() }.mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.isEmpty()) null else AddedObjectRow(parts[0], parts.drop(1).joinToString(", "))
            }
        }.getOrDefault(emptyList())
    }
    DialogShell(
        busy = runner.busy,
        title = "管理已插入内容",
        onDismiss = onDismiss,
        width = 620.dp,
        footer = { AppButton("关闭", onDismiss, style = AppButtonStyle.Primary) },
    ) {
        InfoCard("列出第 ${currentPage + 1} 页通过「插入文字 / 图片 / 形状 / 手写签名 / 图片签名」写入的页面内容对象，可按需删除。原生正文、批注与表单域不在此列表中。")
        Spacer(Modifier.height(10.dp))
        if (objects.isEmpty()) {
            Text("本页没有已添加的内容对象。", fontSize = 12.sp, color = InkSoft)
        } else {
            var pendingDelete by remember(document, currentPage) { mutableStateOf<AddedObjectRow?>(null) }
            pendingDelete?.let { target ->
                InfoCard("确认删除 ${target.id}？删除后将改动当前文档，可撤销需要重新打开文档。", tone = Seal)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton("取消", onClick = { pendingDelete = null }, height = 28.dp)
                    AppButton(
                        "确认删除",
                        onClick = {
                            pendingDelete = null
                            runner.run("删除已插入内容") { document.withoutAdded(currentPage, target.id) }
                        },
                        style = AppButtonStyle.Danger,
                        height = 28.dp,
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            objects.forEach { item ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(item.id, fontSize = 11.5.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("位置框（pt）：${item.bounds}", fontSize = 10.5.sp, color = InkSoft)
                    }
                    AppButton("删除", onClick = { pendingDelete = item }, style = AppButtonStyle.Ghost, height = 26.dp)
                }
            }
        }
        ErrorLine(runner.error)
    }
}
data class ToolEntry(
    val dialog: ToolDialog,
    val title: String,
    val description: String,
    val icon: PdfIcon,
)

@Composable
fun ToolsHubPanel(
    onOpenTool: (ToolDialog) -> Unit,
    modifier: Modifier = Modifier,
) {
    val groups = listOf(
        "安全与属性" to listOf(
            ToolEntry(ToolDialog.Encrypt, "文档加密", "设置打开密码、权限密码与操作权限", PdfIcon.Lock),
            ToolEntry(ToolDialog.Decrypt, "解除密码保护", "输入密码移除打开密码与权限限制", PdfIcon.Lock),
            ToolEntry(ToolDialog.Properties, "文档属性", "编辑标题、作者、主题与关键词", PdfIcon.Info),
            ToolEntry(ToolDialog.Signature, "数字签名", "签名文档或验证已有签名", PdfIcon.Sign),
            ToolEntry(ToolDialog.Settings, "设置", "阅读、常规、签名与代理偏好设置", PdfIcon.Wrench),
        ),
        "页面内容" to listOf(
            ToolEntry(ToolDialog.InsertPages, "插入 PDF 页面", "从其他 PDF 复制页面并插入到指定位置", PdfIcon.Pages),
            ToolEntry(ToolDialog.ReplacePage, "替换页面", "用其他 PDF 的页面替换当前文档页面", PdfIcon.Pages),
            ToolEntry(ToolDialog.Watermark, "添加水印", "文字/图片水印、透明度、角度与隐藏", PdfIcon.Watermark),
            ToolEntry(ToolDialog.RemoveWatermark, "移除水印", "删除页面标记方式写入的水印", PdfIcon.Redact),
            ToolEntry(ToolDialog.PageNumber, "插入页码", "连续页码、前缀后缀、位置与位数", PdfIcon.HeaderFooter),
            ToolEntry(ToolDialog.Background, "页面背景", "用图片作为整页背景", PdfIcon.Image),
            ToolEntry(ToolDialog.HeaderFooter, "页眉页脚", "六栏页眉页脚与页码占位符", PdfIcon.HeaderFooter),
            ToolEntry(ToolDialog.Redact, "密文涂黑", "永久涂黑指定区域并栅格化本页", PdfIcon.Redact),
            ToolEntry(ToolDialog.KeywordRedact, "关键词涂黑", "按关键词或正则批量涂黑命中的文字行", PdfIcon.Redact),
            ToolEntry(ToolDialog.SplitPages, "拆分页面", "按范围或每 N 页拆分为多个 PDF", PdfIcon.Pages),
            ToolEntry(ToolDialog.Compare, "文档比对", "与另一份 PDF 逐页比对文字差异", PdfIcon.Pages),
            ToolEntry(ToolDialog.Compress, "文档压缩", "无损压缩或栅格压缩，支持预设", PdfIcon.Compress),
        ),
        "编辑与表单" to listOf(
            ToolEntry(ToolDialog.FormFill, "表单填写", "填写 PDF 中已有的交互表单字段并生成外观", PdfIcon.Text),
            ToolEntry(ToolDialog.FormCreate, "创建表单域", "新建文本框、复选框、单选组、下拉框、列表框、按钮或签名域", PdfIcon.Pages),
            ToolEntry(ToolDialog.InsertText, "插入文字", "以页面内容写入可复制、可打印的文字", PdfIcon.Text),
            ToolEntry(ToolDialog.InsertImage, "插入图片", "把 JPG / PNG 作为页面内容嵌入指定位置", PdfIcon.Image),
            ToolEntry(ToolDialog.InsertShape, "插入形状", "插入矩形、圆角矩形、椭圆或直线", PdfIcon.Pages),
            ToolEntry(ToolDialog.InsertLink, "插入链接", "添加网址链接或文档内页面跳转热区", PdfIcon.Link),
            ToolEntry(ToolDialog.EditText, "编辑文字", "直接修改页面已有原生文本片段", PdfIcon.Text),
            ToolEntry(ToolDialog.AddedObjects, "管理已插入内容", "查看并删除本页已插入的文字、图片、形状与签名", PdfIcon.Delete),
            ToolEntry(ToolDialog.ObjectEditor, "插入对象画布", "在页面画布上拖动、缩放或删除已插入对象", PdfIcon.Hand),
    ToolEntry(ToolDialog.AdvancedCenter, "高级工具中心", "对象检查器、奇偶页旋转、附件、图层、表单数据、批注增强、归档优化、Bates 编号与条码", PdfIcon.Wrench),
            ToolEntry(ToolDialog.Bookmarks, "书签编辑", "添加、重命名、删除 PDF 书签并跳转", PdfIcon.Outline),
        ),
        "转换与导出" to listOf(
            ToolEntry(ToolDialog.Ocr, "OCR 识别与校对", "识别扫描件文字并生成可搜索 PDF", PdfIcon.Ocr),
            ToolEntry(ToolDialog.ExportImage, "导出图片", "按页导出 JPEG / PNG 图片", PdfIcon.Image),
            ToolEntry(ToolDialog.ExtractImages, "提取图片", "导出页面中嵌入的原始图片", PdfIcon.Image),
            ToolEntry(ToolDialog.ExportText, "导出文本 / HTML", "提取全文并保存为 TXT 或 HTML", PdfIcon.Text),
            ToolEntry(ToolDialog.ExportLongImage, "导出长图", "把整篇文档纵向拼接为一张 PNG / JPEG 长图", PdfIcon.Image),
            ToolEntry(ToolDialog.PdfToWord, "PDF 转 Word", "导出为可编辑的 DOCX 文字文档（基础版）", PdfIcon.Text),
            ToolEntry(ToolDialog.PdfToExcel, "PDF 转 Excel", "按页导出为 XLSX 工作表（基础版）", PdfIcon.Pages),
            ToolEntry(ToolDialog.PdfToPpt, "PDF 转 PPT", "按页导出为 PPTX 幻灯片（基础版）", PdfIcon.Pages),
            ToolEntry(ToolDialog.BatchConvert, "批量处理", "批量转换 / 压缩 / 水印 / 加密 / OCR", PdfIcon.Folder),
            ToolEntry(ToolDialog.ImagesToPdf, "图片转 PDF", "把多张图片合并为 PDF", PdfIcon.ImagesToPdf),
            ToolEntry(ToolDialog.Merge, "合并 PDF", "按顺序合并多个 PDF 文档", PdfIcon.Pages),
            ToolEntry(ToolDialog.Print, "打印", "调用系统打印机打印全部或指定页面", PdfIcon.Print),
            ToolEntry(ToolDialog.BatchPrint, "批量打印", "把多份 PDF 直接发送到默认打印机", PdfIcon.Print),
            ToolEntry(ToolDialog.About, "关于 PagesPDF", "版本、开源下载地址与联系邮箱", PdfIcon.About),
        ),
    )
    Column(
        modifier = modifier.fillMaxSize().background(PaperDeep)
            .verticalScroll(rememberScrollState()).padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        groups.forEach { (groupTitle, entries) ->
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(groupTitle, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = InkSoft, modifier = Modifier.padding(horizontal = 2.dp))
                entries.forEach { entry ->
                    val destructive = entry.dialog == ToolDialog.Decrypt ||
                        entry.dialog == ToolDialog.RemoveWatermark ||
                        entry.dialog == ToolDialog.Redact
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)
                            .appClickable(
                                onClick = { onOpenTool(entry.dialog) },
                                shape = RoundedCornerShape(4.dp),
                                baseColor = Color.White,
                                hoverColor = Hover,
                            )
                            .border(1.dp, DividerColor, RoundedCornerShape(4.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier.size(30.dp).clip(RoundedCornerShape(4.dp))
                                .background(if (destructive) DangerSoft else AccentSoft),
                            contentAlignment = Alignment.Center,
                        ) {
                            PdfIcon(entry.icon, tint = if (destructive) Seal else Accent, size = 17.dp, description = entry.title)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(entry.title, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(1.dp))
                            Text(entry.description, fontSize = 10.5.sp, lineHeight = 14.sp, color = InkSoft, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        PdfIcon(PdfIcon.ChevronRight, tint = InkFaint, size = 14.dp, description = "打开")
                    }
                }
            }
        }
    }
}



