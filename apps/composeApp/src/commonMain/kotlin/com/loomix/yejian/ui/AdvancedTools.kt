package com.loomix.yejian.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.loomix.yejian.PickedDocument
import com.loomix.yejian.PlatformLazyVerticalScrollbar
import com.loomix.yejian.PlatformVerticalScrollbar
import com.loomix.yejian.core.PdfDocument
import com.loomix.yejian.rememberDefaultExportDirectory
import com.loomix.yejian.rememberDirectoryPicker
import com.loomix.yejian.rememberDocumentPicker
import com.loomix.yejian.rememberImagePicker
import com.loomix.yejian.writeBytesToDirectory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 高级工具中心：P1/P2 内核能力（对象、页面、签名、批注、附件、表单、图层、归档、水印、Bates、条码）。 */
private object AdvFields {
    const val US = "\u001f"
}

private fun advArg(vararg parts: String): String = parts.joinToString(AdvFields.US)

private fun sanitizeFileComponent(raw: String, fallback: String): String {
    val cleaned = buildString {
        raw.trim().forEach { ch -> append(if (ch.code < 32 || ch in "\\/:*?\"<>|") '_' else ch) }
    }.trim().trimEnd('.').trim()
    return cleaned.ifBlank { fallback }
}

private fun safeFileStem(name: String, fallback: String = "document"): String =
    sanitizeFileComponent(name.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.'), fallback)

private fun safeFileName(name: String, fallback: String = "file"): String {
    val base = name.substringAfterLast('/').substringAfterLast('\\').trim()
    if (base.isBlank()) return fallback
    val dot = base.lastIndexOf('.')
    return if (dot > 0) {
        val stem = sanitizeFileComponent(base.substring(0, dot), fallback.substringBeforeLast('.').ifBlank { "file" })
        val ext = base.substring(dot + 1).filter { it.isLetterOrDigit() || it == '_' || it == '-' }
        if (ext.isBlank()) stem else "$stem.$ext"
    } else {
        sanitizeFileComponent(base, fallback)
    }
}

private class AdvRunner(
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val onApplied: (PdfDocument, String) -> Unit,
) {
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)

    fun run(label: String, block: () -> Pair<PdfDocument, String>) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            val result = runCatching { withContext(Dispatchers.Default) { block() } }
            result.onSuccess { (updated, notice) ->
                onApplied(updated, notice)
            }.onFailure { failure ->
                if (failure is CancellationException) throw failure
                error = "$label 失败：${failure.message ?: failure}"
            }
            busy = false
        }
    }

    fun fail(message: String) {
        error = message
    }
}

@Composable
private fun rememberAdvRunner(document: PdfDocument, onApplied: (PdfDocument, String) -> Unit): AdvRunner {
    val scope = rememberCoroutineScope()
    return remember(document) { AdvRunner(scope, onApplied) }
}

@Composable
private fun AdvError(runner: AdvRunner) {
    runner.error?.let {
        InfoCard(it, tone = Seal, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun AdvTabBar(tabs: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        tabs.forEachIndexed { index, title ->
            val active = index == selected
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (active) AccentSoft else Color.Transparent)
                    .border(1.dp, if (active) Accent else DividerColor, RoundedCornerShape(4.dp))
                    .clickable { onSelect(index) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    title,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) Accent else Ink,
                )
            }
        }
    }
}

private data class AdvRow(val cols: List<String>) {
    operator fun get(index: Int): String = cols.getOrElse(index) { "" }
}

private fun parseAdvRows(payload: String, minCols: Int): List<AdvRow> =
    payload.lineSequence()
        .filter { it.isNotBlank() }
        .map { line -> AdvRow(line.split('\t')) }
        .filter { it.cols.size >= minCols }
        .toList()

private data class AdvListItem(val title: String, val subtitle: String)

@Composable
private fun AdvSelectList(
    items: List<AdvListItem>,
    selected: Int,
    onSelect: (Int) -> Unit,
    emptyText: String,
    modifier: Modifier = Modifier,
) {
    val state = rememberLazyListState()
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 110.dp, max = 160.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(Color.White)
            .border(1.dp, DividerColor, RoundedCornerShape(4.dp)),
    ) {
        if (items.isEmpty()) {
            Text(emptyText, fontSize = 12.sp, color = InkSoft, modifier = Modifier.align(Alignment.Center))
        } else {
            LazyColumn(state = state, modifier = Modifier.fillMaxSize().padding(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                itemsIndexed(items) { index, item ->
                    val active = index == selected
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (active) AccentSoft else Color.Transparent)
                            .clickable { onSelect(index) }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                    ) {
                        Text(item.title, fontSize = 12.sp, color = if (active) Accent else Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                        if (item.subtitle.isNotBlank()) {
                            Text(item.subtitle, fontSize = 10.5.sp, color = InkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            PlatformLazyVerticalScrollbar(state, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

@Composable
private fun AdvSectionScroll(content: @Composable () -> Unit) {
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(scroll).padding(end = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { content() }
        PlatformVerticalScrollbar(scroll, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

/** 高级工具中心主对话框，按标签页整合全部高级能力。 */
@Composable
fun AdvancedCenterDialog(
    document: PdfDocument,
    pageCount: Int,
    currentPage: Int,
    documentName: String,
    onDismiss: () -> Unit,
    onApplied: (PdfDocument, String) -> Unit,
    onSave: (String, ByteArray) -> Unit,
) {
    val tabs = listOf("对象", "页面", "签名", "批注", "表单", "附件", "图层", "归档", "水印/Bates", "条码")
    var tab by remember { mutableStateOf(0) }
    DialogShell(
        title = "高级工具中心",
        onDismiss = onDismiss,
        width = 760.dp,
        footer = { AppButton("关闭", onDismiss, style = AppButtonStyle.Primary) },
    ) {
        AdvTabBar(tabs, tab, { tab = it })
        Spacer(Modifier.height(10.dp))
        when (tab) {
            0 -> AdvObjectTab(document, currentPage, onApplied)
            1 -> AdvPageTab(document, pageCount, currentPage, documentName, onApplied)
            2 -> AdvSignatureTab(document, currentPage, onApplied)
            3 -> AdvAnnotationTab(document, currentPage, onApplied)
            4 -> AdvFormTab(document, currentPage, onApplied, onSave, documentName)
            5 -> AdvAttachmentTab(document, onApplied, onSave)
            6 -> AdvLayerTab(document, onApplied)
            7 -> AdvArchiveTab(document, onApplied)
            8 -> AdvWatermarkTab(document, onApplied)
            9 -> AdvBarcodeTab(document, currentPage, onApplied)
        }
    }
}

// ===================== 0 对象检查器 =====================

@Composable
private fun AdvObjectTab(
    document: PdfDocument,
    currentPage: Int,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberAdvRunner(document, onApplied)
    var allPages by remember(document) { mutableStateOf(false) }
    var rows by remember(document) { mutableStateOf<List<AdvRow>>(emptyList()) }
    var loadError by remember(document) { mutableStateOf<String?>(null) }
    var selected by remember(document) { mutableStateOf(-1) }
    var loadKey by remember(document) { mutableStateOf(0) }
    var xText by remember(document) { mutableStateOf("") }
    var yText by remember(document) { mutableStateOf("") }
    var wText by remember(document) { mutableStateOf("") }
    var hText by remember(document) { mutableStateOf("") }

    LaunchedEffect(document, allPages, loadKey) {
        loadError = null
        val arg = if (allPages) "all" else currentPage.toString()
        runCatching { withContext(Dispatchers.Default) { document.advQuery("obj_list", arg) } }
            .onSuccess { rows = parseAdvRows(it, 9); selected = -1 }
            .onFailure { loadError = it.message ?: it.toString(); rows = emptyList() }
    }

    fun selectRow(index: Int) {
        selected = index
        val row = rows.getOrNull(index) ?: return
        xText = row[3]; yText = row[4]; wText = (row[5].toFloatOrNull()?.minus(row[3].toFloatOrNull() ?: 0f) ?: 0f).toString()
        hText = (row[6].toFloatOrNull()?.minus(row[4].toFloatOrNull() ?: 0f) ?: 0f).toString()
    }

    fun apply(action: String) {
        val row = rows.getOrNull(selected) ?: return
        val page0 = (row[0].toIntOrNull() ?: 1) - 1
        val arg = advArg(
            page0.toString(), row[1], action,
            xText.trim().ifBlank { row[3] }, yText.trim().ifBlank { row[4] },
            wText.trim().ifBlank { "1" }, hText.trim().ifBlank { "1" },
        )
        val actionLabel = when (action) {
            "move" -> "移动"
            "rect" -> "调整尺寸"
            "front" -> "置顶"
            "back" -> "置底"
            "delete" -> "删除"
            else -> action
        }
        runner.run("对象操作") { document.advTool("obj_edit", arg) to "已完成页面对象操作：$actionLabel" }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        InfoCard("对象检查器：列出页面中的文本、图片、路径等对象。选中对象后可修改位置与尺寸、调整层级或删除。坐标为页面内容坐标系（pt，与内核一致）。")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SegmentedChoice(
                options = listOf("当前页（第 ${currentPage + 1} 页）", "全部页面"),
                selectedIndex = if (allPages) 1 else 0,
                onSelect = { allPages = it == 1 },
                modifier = Modifier.weight(1f),
            )
            AppButton("刷新", { loadKey++ }, height = 30.dp)
            Text("共 ${rows.size} 个对象", fontSize = 11.5.sp, color = InkSoft)
        }
        loadError?.let { InfoCard("读取对象失败：$it", tone = Seal) }
        AdvSelectList(
            items = rows.map { row ->
                AdvListItem(
                    title = "第 ${row[0]} 页 · ${row[2]} · ${row[8]}",
                    subtitle = "x=${row[3]} y=${row[4]} w=${(row[5].toFloatOrNull()?.minus(row[3].toFloatOrNull() ?: 0f) ?: 0f)} h=${(row[6].toFloatOrNull()?.minus(row[4].toFloatOrNull() ?: 0f) ?: 0f)}${if (row[7] == "1") " · 只读" else ""}",
                )
            },
            selected = selected,
            onSelect = { selectRow(it) },
            emptyText = "当前范围内没有可编辑对象（扫描件或纯矢量）",
        )
        if (selected in rows.indices) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FormField("X", xText, { xText = it }, modifier = Modifier.weight(1f))
                FormField("Y", yText, { yText = it }, modifier = Modifier.weight(1f))
                FormField("宽", wText, { wText = it }, modifier = Modifier.weight(1f))
                FormField("高", hText, { hText = it }, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("移动", { apply("move") }, enabled = !runner.busy, height = 30.dp)
                AppButton("调整尺寸", { apply("rect") }, enabled = !runner.busy, height = 30.dp)
                AppButton("置顶", { apply("front") }, enabled = !runner.busy, height = 30.dp)
                AppButton("置底", { apply("back") }, enabled = !runner.busy, height = 30.dp)
                AppButton("删除对象", { apply("delete") }, style = AppButtonStyle.Danger, enabled = !runner.busy, height = 30.dp)
            }
        }
        AdvError(runner)
    }
}

// ===================== 1 页面管理增强 =====================

private fun parsePageSpec(spec: String, pageCount: Int): List<Int> {
    val result = mutableListOf<Int>()
    spec.split(',', '，', ' ', ';').forEach { tokenRaw ->
        val token = tokenRaw.trim()
        if (token.isEmpty()) return@forEach
        val parts = token.split('-', '~')
        if (parts.size == 2) {
            val from = parts[0].trim().toIntOrNull() ?: return@forEach
            val to = parts[1].trim().toIntOrNull() ?: return@forEach
            val lo = minOf(from, to).coerceIn(1, pageCount)
            val hi = maxOf(from, to).coerceIn(1, pageCount)
            for (p in lo..hi) if (p !in result) result.add(p)
        } else {
            val p = token.toIntOrNull() ?: return@forEach
            if (p in 1..pageCount && p !in result) result.add(p)
        }
    }
    return result.sorted()
}

@Composable
private fun AdvPageTab(
    document: PdfDocument,
    pageCount: Int,
    currentPage: Int,
    documentName: String,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberAdvRunner(document, onApplied)
    val scope = rememberCoroutineScope()
    var status by remember(document) { mutableStateOf<String?>(null) }
    var busy by remember(document) { mutableStateOf(false) }

    var rotateMode by remember(document) { mutableStateOf(0) }
    var rotateSpec by remember(document) { mutableStateOf("") }
    var rotateDegrees by remember(document) { mutableStateOf("90") }

    var moveFrom by remember(document) { mutableStateOf((currentPage + 1).toString()) }
    var moveTo by remember(document) { mutableStateOf("1") }

    var splitMode by remember(document) { mutableStateOf(0) }
    var splitEvery by remember(document) { mutableStateOf("1") }
    var splitSize by remember(document) { mutableStateOf("2") }
    val defaultDir = rememberDefaultExportDirectory()
    var splitDir by remember(document, defaultDir) { mutableStateOf(defaultDir) }
    val pickDir = rememberDirectoryPicker { splitDir = it }

    var rangeSpec by remember(document) { mutableStateOf("1-$pageCount") }
    var extractDir by remember(document, defaultDir) { mutableStateOf(defaultDir) }
    val pickExtractDir = rememberDirectoryPicker { extractDir = it }
    var deleteAfterExtract by remember(document) { mutableStateOf(false) }

    var images by remember(document) { mutableStateOf<List<PickedDocument>>(emptyList()) }
    var insertAt by remember(document) { mutableStateOf((currentPage + 1).coerceIn(1, pageCount + 1).toString()) }
    val pickImage = rememberImagePicker(multiple = true) { picked -> images = images + picked }

    fun rotatePages(pages: List<Int>) {
        if (pages.isEmpty()) { runner.fail("旋转页面：请指定有效页码"); return }
        val deg = rotateDegrees.trim().toIntOrNull() ?: 90
        runner.run("旋转页面") { document.rotated(pages.map { it - 1 }, deg) to "已旋转 ${pages.size} 页" }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AdvSectionScroll {
            SectionTitle("奇数页 / 偶数页 / 自定义页码旋转")
            SegmentedChoice(
                options = listOf("奇数页", "偶数页", "自定义页码"),
                selectedIndex = rotateMode,
                onSelect = { rotateMode = it },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                if (rotateMode == 2) {
                    FormField("页码范围（如 1-3,5）", rotateSpec, { rotateSpec = it }, modifier = Modifier.weight(1f))
                }
                FormField("角度（90/180/270）", rotateDegrees, { rotateDegrees = it }, modifier = Modifier.weight(1f))
                AppButton("旋转所选页", {
                    val pages = when (rotateMode) {
                        0 -> (1..pageCount).filter { it % 2 == 1 }
                        1 -> (1..pageCount).filter { it % 2 == 0 }
                        else -> parsePageSpec(rotateSpec, pageCount)
                    }
                    rotatePages(pages)
                }, enabled = !runner.busy, height = 36.dp)
            }

            SectionTitle("移动页面")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                FormField("从第几页", moveFrom, { moveFrom = it.filter(Char::isDigit) }, modifier = Modifier.weight(1f))
                FormField("移动到第几页", moveTo, { moveTo = it.filter(Char::isDigit) }, modifier = Modifier.weight(1f))
                AppButton("移动", {
                    val from = moveFrom.toIntOrNull()?.coerceIn(1, pageCount) ?: 1
                    val to = moveTo.toIntOrNull()?.coerceIn(1, pageCount) ?: 1
                    if (from == to) {
                        runner.fail("移动页面：起始页与目标页相同")
                    } else {
                        val order = MutableList(pageCount) { it }
                        val item = order.removeAt(from - 1)
                        order.add(to - 1, item)
                        runner.run("移动页面") { document.reordered(order) to "已将第 $from 页移动到第 $to 页" }
                    }
                }, enabled = !runner.busy, height = 36.dp)
            }

            SectionTitle("拆分页面")
            SegmentedChoice(
                options = listOf("按每 N 页拆分", "按文件大小拆分"),
                selectedIndex = splitMode,
                onSelect = { splitMode = it },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                if (splitMode == 0) {
                    FormField("每份页数", splitEvery, { splitEvery = it.filter(Char::isDigit) }, modifier = Modifier.weight(1f))
                } else {
                    FormField("每份最大约 MB", splitSize, { splitSize = it }, modifier = Modifier.weight(1f))
                }
                AppButton("选择输出目录", { pickDir() }, height = 36.dp)
                AppButton("开始拆分", {
                    val dir = splitDir.trim()
                    if (dir.isBlank()) { runner.fail("拆分页面：请先选择输出目录"); return@AppButton }
                    if (busy) return@AppButton
                    busy = true
                    status = "正在拆分文档…"
                    scope.launch {
                        val result = runCatching {
                            withContext(Dispatchers.Default) {
                                val all = (1..pageCount).toList()
                                val groups = mutableListOf<List<Int>>()
                                if (splitMode == 0) {
                                    val n = (splitEvery.toIntOrNull() ?: 1).coerceIn(1, pageCount)
                                    all.chunked(n).forEach { groups.add(it) }
                                } else {
                                    val maxBytes = ((splitSize.toFloatOrNull() ?: 2f).coerceAtLeast(0.1f) * 1024 * 1024).toLong()
                                    var currentGroup = mutableListOf<Int>()
                                    var currentSize = 0L
                                    for (p in all) {
                                        val part = document.extracted(listOf(p - 1))
                                        val size = try { part.bytes().size.toLong() } finally { part.close() }
                                        if (currentGroup.isNotEmpty() && currentSize + size > maxBytes) {
                                            groups.add(currentGroup)
                                            currentGroup = mutableListOf()
                                            currentSize = 0L
                                        }
                                        currentGroup.add(p)
                                        currentSize += size
                                    }
                                    if (currentGroup.isNotEmpty()) groups.add(currentGroup)
                                }
                                val stem = safeFileStem(documentName)
                                groups.forEachIndexed { index, pages ->
                                    val bytes = if (pages.size == pageCount) {
                                        document.bytes()
                                    } else {
                                        val part = document.extracted(pages.map { it - 1 })
                                        try { part.bytes() } finally { part.close() }
                                    }
                                    writeBytesToDirectory(dir, "${stem}-part${index + 1}.pdf", bytes)
                                }
                                groups.size
                            }
                        }
                        result.onSuccess { count -> status = "已拆分并保存到目录：$dir（共 $count 个文件）" }
                            .onFailure { if (it !is CancellationException) status = "拆分失败：${it.message ?: it}" }
                        busy = false
                    }
                }, style = AppButtonStyle.Primary, enabled = !busy, height = 36.dp)
            }
            if (!busy && splitDir.isNotBlank()) Text("输出目录：$splitDir", fontSize = 10.5.sp, color = InkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)

            SectionTitle("按范围提取（可拆成多个文件，或提取后删除原页）")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                FormField("提取范围（如 1-3,5）", rangeSpec, { rangeSpec = it }, modifier = Modifier.weight(1f))
                AppButton("选择输出目录", { pickExtractDir() }, height = 36.dp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CheckRow("提取后删除原页（保留其余页为新文档）", deleteAfterExtract) { deleteAfterExtract = it }
                Spacer(Modifier.weight(1f))
                AppButton("提取为多文件", {
                    val pages = parsePageSpec(rangeSpec, pageCount)
                    val dir = extractDir.trim()
                    if (pages.isEmpty()) { runner.fail("提取页面：页码范围无效"); return@AppButton }
                    if (dir.isBlank()) { runner.fail("提取页面：请先选择输出目录"); return@AppButton }
                    if (busy) return@AppButton
                    busy = true
                    status = "正在提取页面…"
                    val shouldDelete = deleteAfterExtract
                    scope.launch {
                        val result = runCatching {
                            withContext(Dispatchers.Default) {
                                val stem = safeFileStem(documentName)
                                var written = 0
                                pages.forEach { p ->
                                    val part = document.extracted(listOf(p - 1))
                                    val partBytes = try { part.bytes() } finally { part.close() }
                                    writeBytesToDirectory(dir, "${stem}-p$p.pdf", partBytes)
                                    written++
                                }
                                val remaining = (1..pageCount).filter { it !in pages }
                                when {
                                    shouldDelete && remaining.isNotEmpty() ->
                                        Triple<PdfDocument?, Int, Boolean>(document.deleted(pages.map { it - 1 }), written, true)
                                    shouldDelete -> Triple<PdfDocument?, Int, Boolean>(null, written, false)
                                    else -> Triple<PdfDocument?, Int, Boolean>(null, written, true)
                                }
                            }
                        }
                        result.onSuccess { (updated, count, deleted) ->
                            if (updated != null) {
                                onApplied(updated, "已提取 $count 页并从文档删除这 $count 页")
                            } else if (!deleted) {
                                status = "已提取全部 $count 页到：$dir；为避免生成空文档，原文档未删除"
                            } else {
                                status = "已提取 $count 个单页文件到：$dir"
                            }
                        }.onFailure { if (it !is CancellationException) status = "提取失败：${it.message ?: it}" }
                        busy = false
                    }
                }, enabled = !busy, height = 34.dp)
            }
            if (extractDir.isNotBlank()) Text("提取目录：$extractDir", fontSize = 10.5.sp, color = InkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)

            SectionTitle("插入多张图片为页面（每张图片生成一页，插入到指定位置）")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                FormField("插入到第几页之后（1 表示第 1 页后）", insertAt, { insertAt = it.filter(Char::isDigit) }, modifier = Modifier.weight(1f))
                AppButton("添加图片", { pickImage() }, height = 36.dp)
                AppButton("清空", { images = emptyList() }, height = 36.dp)
                AppButton("插入图片页", {
                    if (images.isEmpty()) { runner.fail("插入图片：请先添加图片"); return@AppButton }
                    val at = (insertAt.toIntOrNull() ?: (currentPage + 1)).coerceIn(0, pageCount)
                    runner.run("插入图片页") {
                        var current: PdfDocument? = null
                        var position = at
                        try {
                            images.forEach { picked ->
                                val base = current ?: document
                                val next = base.advBlob("insert_images", position.toString(), picked.bytes)
                                current?.close()
                                current = next
                                position++
                            }
                            (current ?: document) to "已插入 ${images.size} 张图片页"
                        } catch (failure: Throwable) {
                            current?.close()
                            throw failure
                        }
                    }
                }, style = AppButtonStyle.Primary, enabled = !runner.busy && images.isNotEmpty(), height = 36.dp)
            }
            if (images.isNotEmpty()) {
                Text("待插入图片：${images.joinToString("、") { it.displayName }}", fontSize = 11.sp, color = InkSoft, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            status?.let { InfoCard(it, tone = InfoTone) }
        }
        AdvError(runner)
    }
}

// ===================== 2 签名增强 =====================

@Composable
private fun AdvSignatureTab(
    document: PdfDocument,
    currentPage: Int,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberAdvRunner(document, onApplied)
    var kind by remember(document) { mutableStateOf(0) }
    var text by remember(document) { mutableStateOf("") }
    var fontSize by remember(document) { mutableStateOf("20") }
    var widthMm by remember(document) { mutableStateOf("70") }
    var heightMm by remember(document) { mutableStateOf("22") }
    var anchor by remember(document) { mutableStateOf(1) }
    var margin by remember(document) { mutableStateOf("15") }
    val anchorLabels = listOf("左下角", "右下角", "底部居中", "左上角", "右上角", "顶部居中", "居中")
    val anchorValues = listOf("bottom-left", "bottom-right", "bottom-center", "top-left", "top-right", "top-center", "center")
    val scope = rememberCoroutineScope()
    var trustAnchors by remember { mutableStateOf(loadTrustAnchors()) }
    var trustSelected by remember { mutableStateOf(0) }
    var verifying by remember(document) { mutableStateOf(false) }
    var verifyText by remember(document) { mutableStateOf<String?>(null) }
    val pickAnchor = rememberDocumentPicker { picked ->
        if (picked.bytes.isEmpty() || picked.bytes.size > 4096) {
            verifyText = "导入证书失败：证书文件为空或超过 4 KB"
        } else {
            val updated = trustAnchors.filterNot { it.first == picked.displayName } + (picked.displayName to hexEncode(picked.bytes))
            if (runCatching { saveTrustAnchors(updated) }.isSuccess) {
                trustAnchors = updated
                trustSelected = trustAnchors.lastIndex
                verifyText = "已导入信任锚证书：${picked.displayName}"
            } else {
                verifyText = "导入证书失败：无法写入本机偏好设置"
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        InfoCard("数字签名：现有「数字签名」工具使用不可见签名域（不遮挡页面），支持 PAdES B-B 与离线验签；私钥仅在本机使用，不上传。下方可快速写入文字签名 / 姓名缩写，并按页面锚点放置签名外观。")
        AdvSectionScroll {
            SectionTitle("文字签名 / 姓名缩写")
            SegmentedChoice(
                options = listOf("姓名文字签名", "姓名缩写"),
                selectedIndex = kind,
                onSelect = { kind = it },
                modifier = Modifier.fillMaxWidth(),
            )
            FormField(
                if (kind == 0) "签名文字（姓名 / 称谓）" else "姓名缩写（如 WY）",
                text, { text = it },
                placeholder = if (kind == 0) "例如：张三" else "例如：WY",
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FormField("字号", fontSize, { fontSize = it.filter { ch -> ch.isDigit() || ch == '.' } }, modifier = Modifier.weight(1f))
                FormField("宽度 mm", widthMm, { widthMm = it }, modifier = Modifier.weight(1f))
                FormField("高度 mm", heightMm, { heightMm = it }, modifier = Modifier.weight(1f))
                FormField("边距 mm", margin, { margin = it }, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                anchorLabels.forEachIndexed { index, label ->
                    AppButton(
                        label,
                        { anchor = index },
                        style = if (anchor == index) AppButtonStyle.Primary else AppButtonStyle.Secondary,
                        height = 28.dp,
                    )
                }
            }
            AppButton(
                "写入第 ${currentPage + 1} 页",
                {
                    val name = text.trim()
                    if (name.isEmpty()) {
                        runner.fail("文字签名：请先输入签名文字")
                    } else {
                        val size = (fontSize.toFloatOrNull() ?: 20f).coerceIn(8f, 72f).toDouble()
                        runner.run("写入文字签名") {
                            document.withInsertedTextBox(
                                pageIndex = currentPage,
                                text = if (kind == 1) name.uppercase() else name,
                                widthMm = (widthMm.trim().toDoubleOrNull() ?: 70.0).coerceIn(10.0, 250.0),
                                heightMm = (heightMm.trim().toDoubleOrNull() ?: 22.0).coerceIn(6.0, 150.0),
                                anchor = anchorValues[anchor],
                                marginMm = (margin.trim().toDoubleOrNull() ?: 15.0).coerceIn(0.0, 100.0),
                                fontSize = size,
                            ) to "已写入文字签名"
                        }
                    }
                },
                style = AppButtonStyle.Primary,
                enabled = !runner.busy && text.isNotBlank(),
            )
            Text("说明：现有签名证书与验签入口位于「数字签名」工具；签名外观配置支持页面锚点、边距与字号。", fontSize = 11.sp, color = InkSoft)

            SectionTitle("证书管理（离线信任锚）")
            Text("导入 X.509 根证书/签名者证书作为信任锚，保存在本机偏好设置中（不上传、不联网）。验签时可使用所选信任锚判断签名是否可信。", fontSize = 11.sp, color = InkSoft)
            if (trustAnchors.isEmpty()) {
                Text("尚未导入信任锚证书。", fontSize = 11.5.sp, color = InkSoft)
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    trustAnchors.forEachIndexed { index, entry ->
                        AppButton(
                            entry.first,
                            { trustSelected = index },
                            style = if (trustSelected == index) AppButtonStyle.Primary else AppButtonStyle.Secondary,
                            height = 28.dp,
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                AppButton("导入证书", { pickAnchor() }, enabled = !verifying, height = 30.dp)
                AppButton("删除所选", {
                    if (trustSelected in trustAnchors.indices) {
                        val updated = trustAnchors.filterIndexed { i, _ -> i != trustSelected }
                        if (runCatching { saveTrustAnchors(updated) }.isSuccess) {
                            trustAnchors = updated
                            trustSelected = trustAnchors.lastIndex.coerceAtLeast(0)
                            verifyText = "已删除所选信任锚"
                        } else {
                            verifyText = "删除失败：无法写入本机偏好设置"
                        }
                    }
                }, enabled = !verifying && trustAnchors.isNotEmpty(), height = 30.dp)
                AppButton(if (verifying) "正在验证…" else "验证全部签名", {
                    if (verifying) return@AppButton
                    verifying = true
                    verifyText = "正在验证签名…"
                    val anchorBytes = trustAnchors.getOrNull(trustSelected)?.let { hexDecode(it.second) } ?: ByteArray(0)
                    scope.launch {
                        val result = runCatching {
                            withContext(Dispatchers.Default) { document.signatures(nowUnix = 0L, anchorBytes = anchorBytes) }
                        }
                        result.onSuccess { list ->
                            verifyText = if (list.isEmpty()) "未发现数字签名" else {
                                val valid = list.count { it.valid }
                                "共 ${list.size} 个签名，有效 $valid 个：" + list.joinToString("；") {
                                    "${it.fieldName} ${if (it.valid) "有效" else "无效"}（${it.trust}）"
                                }
                            }
                        }.onFailure { failure ->
                            if (failure !is CancellationException) verifyText = "验证失败：${failure.message ?: failure}"
                        }
                        verifying = false
                    }
                }, style = AppButtonStyle.Primary, enabled = !verifying, height = 30.dp)
            }
            verifyText?.let { InfoCard(it, tone = InfoTone) }
        }
        AdvError(runner)
    }
}

// ===================== 3 批注增强 =====================

@Composable
private fun AdvAnnotationTab(
    document: PdfDocument,
    currentPage: Int,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberAdvRunner(document, onApplied)
    var kind by remember(document) { mutableStateOf(0) }
    val kinds = listOf("印章", "文本框", "气泡", "云线", "多边形", "箭头", "距离", "面积", "直线")
    val kindApi = listOf("stamp", "free_text", "callout", "cloud", "polygon", "arrow", "measure_distance", "measure_area", "line")
    val stamps = listOf(
        "草稿", "已批准", "未批准", "机密", "最终", "已审阅", "作废", "供批注",
        "实验", "原样", "已过期", "禁止公开", "已售", "部门", "绝密", "公开",
    )
    var stamp by remember(document) { mutableStateOf("已批准") }
    var text by remember(document) { mutableStateOf("批注内容") }
    var author by remember(document) { mutableStateOf("") }
    var x0 by remember(document) { mutableStateOf("72") }
    var y0 by remember(document) { mutableStateOf("720") }
    var x1 by remember(document) { mutableStateOf("240") }
    var y1 by remember(document) { mutableStateOf("760") }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        InfoCard("批注增强：内置 16 种标准印章，可添加文本框、气泡、云线、多边形线、箭头、距离/面积测量与直线；支持一键压平到页面内容或删除全部批注。坐标原点为页面左下角（PDF 坐标，单位 pt）。")
        AdvSectionScroll {
            SectionTitle("印章库 / 批注类型")
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                kinds.forEachIndexed { index, label ->
                    AppButton(
                        label,
                        { kind = index },
                        style = if (kind == index) AppButtonStyle.Primary else AppButtonStyle.Secondary,
                        height = 28.dp,
                    )
                }
            }
            if (kind == 0) {
                SectionTitle("印章预设")
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    stamps.forEach { name ->
                        AppButton(
                            name,
                            { stamp = name; text = name },
                            style = if (stamp == name) AppButtonStyle.Primary else AppButtonStyle.Secondary,
                            height = 26.dp,
                        )
                    }
                }
            } else {
                FormField("批注文字 / 数量说明", text, { text = it }, modifier = Modifier.fillMaxWidth())
            }
            FormField("作者（可选）", author, { author = it }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FormField("X1", x0, { x0 = it }, modifier = Modifier.weight(1f))
                FormField("Y1", y0, { y0 = it }, modifier = Modifier.weight(1f))
                FormField("X2", x1, { x1 = it }, modifier = Modifier.weight(1f))
                FormField("Y2", y1, { y1 = it }, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("添加批注", {
                    val arg = advArg(
                        currentPage.toString(), kindApi[kind], if (kind == 0) stamp else text.trim(), author.trim(),
                        x0.trim().ifBlank { "72" }, y0.trim().ifBlank { "720" },
                        x1.trim().ifBlank { "240" }, y1.trim().ifBlank { "760" },
                    )
                    runner.run("添加批注") { document.advTool("annot_add", arg) to "已添加${kinds[kind]}批注" }
                }, style = AppButtonStyle.Primary, enabled = !runner.busy, height = 32.dp)
                AppButton("压平全部批注", {
                    runner.run("压平批注") { document.advTool("annot_flatten", "") to "已将全部批注压平到页面" }
                }, enabled = !runner.busy, height = 32.dp)
                AppButton("删除全部批注", {
                    runner.run("删除批注") { document.advTool("annot_delete_all", "") to "已删除全部批注" }
                }, style = AppButtonStyle.Danger, enabled = !runner.busy, height = 32.dp)
            }
            Text("提示：批注会以标准 PDF 标记写入，可被其他阅读器显示；压平后将成为页面固定内容。", fontSize = 11.sp, color = InkSoft)
        }
        AdvError(runner)
    }
}

// ===================== 4 表单进阶 =====================

@Composable
private fun AdvFormTab(
    document: PdfDocument,
    currentPage: Int,
    onApplied: (PdfDocument, String) -> Unit,
    onSave: (String, ByteArray) -> Unit,
    documentName: String,
) {
    val runner = rememberAdvRunner(document, onApplied)
    var rows by remember(document) { mutableStateOf<List<AdvRow>>(emptyList()) }
    var loadError by remember(document) { mutableStateOf<String?>(null) }
    var selected by remember(document) { mutableStateOf(-1) }
    var tooltip by remember(document) { mutableStateOf("") }
    var defaultValue by remember(document) { mutableStateOf("") }
    var readOnly by remember(document) { mutableStateOf(false) }
    var required by remember(document) { mutableStateOf(false) }
    var multiline by remember(document) { mutableStateOf(false) }
    var loadKey by remember(document) { mutableStateOf(0) }

    LaunchedEffect(document, loadKey) {
        loadError = null
        runCatching { withContext(Dispatchers.Default) { document.advQuery("form_info", "") } }
            .onSuccess { payload ->
                rows = payload.lineSequence().filter { it.isNotBlank() }.map { line ->
                    val cols = line.split('\t')
                    AdvRow(cols)
                }.toList()
                selected = -1
            }
            .onFailure { loadError = it.message ?: it.toString(); rows = emptyList() }
    }

    var fdfName by remember(document) { mutableStateOf("") }
    val pickFdf = rememberDocumentPicker { picked ->
        fdfName = picked.displayName
        runner.run("导入 FDF") { document.advBlob("form_import_fdf", "", picked.bytes) to "已导入表单数据：${picked.displayName}" }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        InfoCard("表单进阶：查看/修改字段属性（提示文字、只读、必填、多行、默认值）、重置表单、设置 Tab 顺序，以及导出/导入 FDF 表单数据。也可在下方插入 Code128 条码到当前页。")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("共 ${rows.size} 个字段", fontSize = 11.5.sp, color = InkSoft)
            Spacer(Modifier.weight(1f))
            AppButton("刷新", { loadKey++ }, height = 28.dp)
            AppButton("重置表单", {
                runner.run("重置表单") { document.advTool("form_reset", "") to "已重置全部表单字段" }
            }, enabled = !runner.busy, height = 28.dp)
        }
        loadError?.let { InfoCard("读取表单失败：$it", tone = Seal) }
        AdvSelectList(
            items = rows.map { row ->
                AdvListItem(
                    title = "${row[1].ifBlank { "(未命名字段)" }} · ${row[2]}",
                    subtitle = "值：${row[3].ifBlank { "(空)" }} · 第 ${row[9].ifBlank { "?" }} 页${if (row[11] == "1") " · 只读" else ""}${if (row[12] == "1") " · 必填" else ""}",
                )
            },
            selected = selected,
            onSelect = { index ->
                selected = index
                val row = rows.getOrNull(index) ?: return@AdvSelectList
                tooltip = row[4]
                readOnly = row[11] == "1"
                required = row[12] == "1"
                multiline = row[13] == "1"
                defaultValue = row[14]
            },
            emptyText = "当前文档没有表单字段（可先用「创建表单域」添加）",
        )
        if (selected in rows.indices) {
            val row = rows[selected]
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FormField("提示文字（Tooltip）", tooltip, { tooltip = it }, modifier = Modifier.weight(1f))
                FormField("默认值", defaultValue, { defaultValue = it }, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                CheckRow("只读", readOnly) { readOnly = it }
                CheckRow("必填", required) { required = it }
                CheckRow("多行", multiline) { multiline = it }
                Spacer(Modifier.weight(1f))
                AppButton("保存字段属性", {
                    val arg = advArg(
                        row[0], tooltip, if (readOnly) "1" else "0", if (required) "1" else "0",
                        if (multiline) "1" else "0", defaultValue,
                    )
                    runner.run("更新字段属性") { document.advTool("form_update", arg) to "已更新字段属性：${row[1]}" }
                }, style = AppButtonStyle.Primary, enabled = !runner.busy, height = 32.dp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            AppButton("导出 FDF", {
                val bytes = runCatching { document.advBytes("form_export_fdf", "") }.getOrNull()
                if (bytes == null || bytes.isEmpty()) runner.fail("导出 FDF：文档没有可导出的表单数据") else {
                    val stem = safeFileStem(documentName, "form")
                    onSave("$stem.fdf", bytes)
                }
            }, enabled = !runner.busy && rows.isNotEmpty(), height = 30.dp)
            AppButton("导入 FDF", { pickFdf() }, enabled = !runner.busy, height = 30.dp)
            if (fdfName.isNotBlank()) Text("已选：$fdfName", fontSize = 10.5.sp, color = InkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Tab 顺序：", fontSize = 11.5.sp, color = InkSoft)
            listOf("rows" to "按行", "columns" to "按列", "structure" to "按文档结构").forEach { (mode, label) ->
                AppButton(label, {
                    runner.run("设置 Tab 顺序") { document.advTool("form_tab_order", mode) to "已设置 Tab 顺序：$label" }
                }, enabled = !runner.busy && rows.isNotEmpty(), height = 28.dp)
            }
        }
        AdvError(runner)
    }
}

// ===================== 5 附件管理 =====================

@Composable
private fun AdvAttachmentTab(
    document: PdfDocument,
    onApplied: (PdfDocument, String) -> Unit,
    onSave: (String, ByteArray) -> Unit,
) {
    val runner = rememberAdvRunner(document, onApplied)
    var rows by remember(document) { mutableStateOf<List<AdvRow>>(emptyList()) }
    var loadError by remember(document) { mutableStateOf<String?>(null) }
    var selected by remember(document) { mutableStateOf(-1) }
    var editName by remember(document) { mutableStateOf("") }
    var editMime by remember(document) { mutableStateOf("") }
    var editDesc by remember(document) { mutableStateOf("") }
    var loadKey by remember(document) { mutableStateOf(0) }

    fun reload() { loadKey++ }

    LaunchedEffect(document, loadKey) {
        loadError = null
        runCatching { withContext(Dispatchers.Default) { document.advQuery("attach_list", "") } }
            .onSuccess { payload ->
                rows = payload.lineSequence().filter { it.isNotBlank() }.map { AdvRow(it.split('\t')) }.toList()
                selected = -1
            }
            .onFailure { loadError = it.message ?: it.toString(); rows = emptyList() }
    }

    val pickAttach = rememberDocumentPicker { picked ->
        val mime = when (picked.displayName.substringAfterLast('.', "").lowercase()) {
            "pdf" -> "application/pdf"
            "txt", "md", "csv" -> "text/plain"
            "zip" -> "application/zip"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "xml" -> "application/xml"
            "json" -> "application/json"
            else -> "application/octet-stream"
        }
        runner.run("添加附件") {
            document.advBlob("attach_add", advArg(picked.displayName, mime, ""), picked.bytes) to "已添加附件：${picked.displayName}"
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AdvSectionScroll {
            InfoCard("PDF 附件管理：附件会嵌入 PDF 内部，随文档一起分发。可添加本机任意文件、提取另存、更新名称/类型/说明或删除。")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("共 ${rows.size} 个附件", fontSize = 11.5.sp, color = InkSoft)
                Spacer(Modifier.weight(1f))
                AppButton("添加附件", { pickAttach() }, enabled = !runner.busy, height = 30.dp)
                AppButton("刷新", { reload() }, height = 30.dp)
            }
            loadError?.let { InfoCard("读取附件失败：$it", tone = Seal) }
            AdvSelectList(
                items = rows.map { row ->
                    AdvListItem(
                        title = row[1].ifBlank { "(未命名附件)" },
                        subtitle = "${formatByteSize(row[2].toLongOrNull() ?: 0L)} · ${row[3].ifBlank { "未知类型" }}${if (row[4].isNotBlank()) " · ${row[4]}" else ""}",
                    )
                },
                selected = selected,
                onSelect = { index ->
                    selected = index
                    val row = rows.getOrNull(index) ?: return@AdvSelectList
                    editName = row[1]; editMime = row[3]; editDesc = row[4]
                },
                emptyText = "文档中没有附件",
            )
            if (selected in rows.indices) {
                val row = rows[selected]
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FormField("附件名称", editName, { editName = it }, modifier = Modifier.weight(1.4f))
                    FormField("MIME 类型", editMime, { editMime = it }, modifier = Modifier.weight(1f))
                }
                FormField("说明", editDesc, { editDesc = it }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton("提取另存", {
                        val bytes = runCatching { document.advBytes("attach_bytes", row[0]) }.getOrNull()
                        if (bytes == null) runner.fail("提取附件失败") else onSave(safeFileName(row[1], "attachment.bin"), bytes)
                    }, style = AppButtonStyle.Primary, enabled = !runner.busy, height = 30.dp)
                    AppButton("保存信息", {
                        if (editName.isBlank()) {
                            runner.fail("更新附件：附件名称不能为空")
                        } else {
                            val arg = advArg(row[0], editName.trim(), editMime.trim(), editDesc, if (editDesc.isEmpty()) "1" else "0")
                            runner.run("更新附件") { document.advTool("attach_update", arg) to "已更新附件信息" }
                        }
                    }, enabled = !runner.busy, height = 30.dp)
                    AppButton("清空说明", {
                        val arg = advArg(row[0], editName.trim(), editMime.trim(), "", "1")
                        runner.run("清空附件说明") { document.advTool("attach_update", arg) to "已清空附件说明" }
                    }, enabled = !runner.busy && editDesc.isNotBlank(), height = 30.dp)
                    AppButton("删除附件", {
                        runner.run("删除附件") { document.advTool("attach_delete", row[0]) to "已删除附件：${row[1]}" }
                    }, style = AppButtonStyle.Danger, enabled = !runner.busy, height = 30.dp)
                }
            }
            AdvError(runner)
        }
    }
}

private fun formatByteSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> {
        val tenths = bytes * 10 / (1024L * 1024L)
        val hundredths = bytes * 100 / (1024L * 1024L) % 10
        "${tenths / 10}.${tenths % 10}$hundredths MB"
    }
    bytes >= 1024 -> {
        val tenths = bytes * 10 / 1024L
        "${tenths / 10}.${tenths % 10} KB"
    }
    else -> "$bytes B"
}

// ===================== 6 OCG 图层管理 =====================

@Composable
private fun AdvLayerTab(
    document: PdfDocument,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberAdvRunner(document, onApplied)
    var rows by remember(document) { mutableStateOf<List<AdvRow>>(emptyList()) }
    var loadError by remember(document) { mutableStateOf<String?>(null) }
    var selected by remember(document) { mutableStateOf(-1) }
    var newName by remember(document) { mutableStateOf("") }
    var renameText by remember(document) { mutableStateOf("") }
    var loadKey by remember(document) { mutableStateOf(0) }

    LaunchedEffect(document, loadKey) {
        loadError = null
        runCatching { withContext(Dispatchers.Default) { document.advQuery("ocg_list", "") } }
            .onSuccess { payload ->
                rows = payload.lineSequence().filter { it.isNotBlank() }.map { AdvRow(it.split('\t')) }.toList()
                selected = -1
            }
            .onFailure { loadError = it.message ?: it.toString(); rows = emptyList() }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AdvSectionScroll {
            InfoCard("OCG 可选内容图层管理：新建、重命名、删除、调整顺序和切换默认可见性。图层列表保存在 PDF 的 OCProperties 中，可在支持图层的阅读器中显示/隐藏对应内容。")
            loadError?.let { InfoCard("读取图层失败：$it", tone = Seal) }
            AdvSelectList(
                items = rows.map { row ->
                    AdvListItem(title = row[1].ifBlank { "(未命名图层)" }, subtitle = "${if (row[2] == "1" || row[2].equals("true", true)) "默认可见" else "默认隐藏"} · 标识 ${row[0]}")
                },
                selected = selected,
                onSelect = { index ->
                    selected = index
                    renameText = rows.getOrNull(index)?.get(1) ?: ""
                },
                emptyText = "文档中没有图层（OCG）",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                FormField("新建图层名称", newName, { newName = it }, modifier = Modifier.weight(1f))
                AppButton("新建图层", {
                    if (newName.isBlank()) { runner.fail("新建图层：请输入名称"); return@AppButton }
                    runner.run("新建图层") { document.advTool("ocg_tool", advArg("add", newName.trim())) to "已新建图层：${newName.trim()}" }
                }, style = AppButtonStyle.Primary, enabled = !runner.busy, height = 36.dp)
            }
            if (selected in rows.indices) {
                val row = rows[selected]
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                    FormField("重命名", renameText, { renameText = it }, modifier = Modifier.weight(1f))
                    AppButton("重命名", {
                        if (renameText.isBlank()) { runner.fail("重命名图层：请输入名称"); return@AppButton }
                        runner.run("重命名图层") { document.advTool("ocg_tool", advArg("rename", row[0], renameText.trim())) to "已重命名图层" }
                    }, enabled = !runner.busy, height = 36.dp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val visible = row[2] == "1" || row[2].equals("true", true)
                    AppButton(if (visible) "设为默认隐藏" else "设为默认可见", {
                        runner.run("切换图层可见性") { document.advTool("ocg_tool", advArg("visible", row[0], if (visible) "0" else "1")) to "已切换图层默认可见性" }
                    }, enabled = !runner.busy, height = 30.dp)
                    AppButton("上移", {
                        runner.run("上移图层") { document.advTool("ocg_tool", advArg("move", row[0], "up")) to "已上移图层" }
                    }, enabled = !runner.busy, height = 30.dp)
                    AppButton("下移", {
                        runner.run("下移图层") { document.advTool("ocg_tool", advArg("move", row[0], "down")) to "已下移图层" }
                    }, enabled = !runner.busy, height = 30.dp)
                    AppButton("删除图层", {
                        runner.run("删除图层") { document.advTool("ocg_tool", advArg("delete", row[0])) to "已删除图层" }
                    }, style = AppButtonStyle.Danger, enabled = !runner.busy, height = 30.dp)
                }
            }
            Text("提示：新建图层用于管理 OCProperties 定义；将现有页面内容绑定到新图层需在支持图层的编辑器中进行。", fontSize = 10.5.sp, color = InkSoft)
            AdvError(runner)
        }
    }
}

// ===================== 7 归档 / 优化保存 =====================

@Composable
private fun AdvArchiveTab(
    document: PdfDocument,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberAdvRunner(document, onApplied)
    var estimate by remember(document) { mutableStateOf("") }
    var flattenForms by remember(document) { mutableStateOf(true) }
    var flattenAnnots by remember(document) { mutableStateOf(false) }
    var removeEncryption by remember(document) { mutableStateOf(false) }
    var rasterMode by remember(document) { mutableStateOf(0) }
    var dpi by remember(document) { mutableStateOf("150") }
    var quality by remember(document) { mutableStateOf("70") }

    LaunchedEffect(document) {
        runCatching { withContext(Dispatchers.Default) { document.advQuery("optimize_estimate", "") } }
            .onSuccess { payload ->
                val parts = payload.split('\t')
                val size = parts.getOrNull(0)?.toLongOrNull() ?: 0L
                val pages = parts.getOrNull(1) ?: "?"
                estimate = "当前文档约 ${formatByteSize(size)} · $pages 页"
            }
            .onFailure { estimate = "" }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AdvSectionScroll {
            InfoCard("归档优化：整档重写并移除冗余对象，可选压平表单/批注、去除加密。栅格化为灰度或黑白会显著减小体积，但会丢失文字层（变成扫描图像），请确认后再使用。")
            if (estimate.isNotBlank()) Text(estimate, fontSize = 12.sp, color = InkSoft)
            SectionTitle("整理选项")
            CheckRow("压平表单域（内容固定，不再可填写）", flattenForms) { flattenForms = it }
            CheckRow("压平批注到页面", flattenAnnots) { flattenAnnots = it }
            CheckRow("移除加密（需要文档已解密/可打开）", removeEncryption) { removeEncryption = it }
            SectionTitle("栅格化（可选）")
            SegmentedChoice(
                options = listOf("保留原样", "灰度 JPEG", "黑白（二值）"),
                selectedIndex = rasterMode,
                onSelect = { rasterMode = it },
                modifier = Modifier.fillMaxWidth(),
            )
            if (rasterMode > 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FormField("DPI（72–300）", dpi, { dpi = it.filter { ch -> ch.isDigit() } }, modifier = Modifier.weight(1f))
                    FormField("JPEG 质量（30–95）", quality, { quality = it.filter { ch -> ch.isDigit() } }, modifier = Modifier.weight(1f))
                }
                InfoCard("注意：栅格化会丢失可选中文字与表单/批注，生成的是整页图像 PDF；仅用于归档或打印版。", tone = WarningTone)
            }
            AppButton("执行归档优化", {
                val rasterArg = when (rasterMode) {
                    1 -> "gray:${(dpi.toIntOrNull() ?: 150).coerceIn(72, 300)},${(quality.toIntOrNull() ?: 70).coerceIn(30, 95)}"
                    2 -> "bw:${(dpi.toIntOrNull() ?: 150).coerceIn(72, 300)},${(quality.toIntOrNull() ?: 70).coerceIn(30, 95)}"
                    else -> ""
                }
                val arg = advArg(
                    if (flattenForms) "1" else "0",
                    if (flattenAnnots) "1" else "0",
                    if (removeEncryption) "1" else "0",
                    rasterArg,
                )
                runner.run("归档优化") {
                    val updated = document.advTool("archive_optimize", arg)
                    updated to "归档优化完成，当前大小 ${formatByteSize(updated.bytes().size.toLong())}"
                }
            }, style = AppButtonStyle.Primary, enabled = !runner.busy, height = 34.dp)
            AdvError(runner)
        }
    }
}

// ===================== 8 水印预设 / 批量水印 / Bates =====================

private const val PREF_WATERMARK_PRESETS = "advanced.watermark.presets"

@Composable
private fun AdvWatermarkTab(
    document: PdfDocument,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberAdvRunner(document, onApplied)
    val scope = rememberCoroutineScope()
    var text by remember(document) { mutableStateOf("内部资料 请勿外传") }
    var size by remember(document) { mutableStateOf("48") }
    var opacity by remember(document) { mutableStateOf("25") }
    var angle by remember(document) { mutableStateOf("45") }
    var hideable by remember(document) { mutableStateOf(true) }
    var presetName by remember(document) { mutableStateOf("") }
    var presets by remember(document) { mutableStateOf(loadWatermarkPresets()) }
    val defaultDir = rememberDefaultExportDirectory()
    var batchDocs by remember(document) { mutableStateOf<List<PickedDocument>>(emptyList()) }
    var batchDir by remember(document) { mutableStateOf(defaultDir) }
    var batchStatus by remember(document) { mutableStateOf<String?>(null) }
    var batchBusy by remember(document) { mutableStateOf(false) }
    val pickDoc = rememberDocumentPicker { picked -> batchDocs = batchDocs + picked }
    val pickDir = rememberDirectoryPicker { batchDir = it }

    var batesPrefix by remember(document) { mutableStateOf("PAGES-") }
    var batesStart by remember(document) { mutableStateOf("1") }
    var batesDigits by remember(document) { mutableStateOf("6") }
    var batesSuffix by remember(document) { mutableStateOf("") }
    var batesSlot by remember(document) { mutableStateOf(0) }
    val batesSlots = listOf("bottom-center", "bottom-left", "bottom-right", "top-left", "top-center", "top-right")
    val batesSlotLabels = listOf("底部居中", "左下角", "右下角", "左上角", "顶部居中", "右上角")
    var batesSize by remember(document) { mutableStateOf("10") }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AdvSectionScroll {
            SectionTitle("水印预设与批量多文件水印")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FormField("水印文字", text, { text = it }, modifier = Modifier.weight(1.4f))
                FormField("字号", size, { size = it }, modifier = Modifier.weight(0.6f))
                FormField("不透明度 %", opacity, { opacity = it }, modifier = Modifier.weight(0.7f))
                FormField("角度", angle, { angle = it }, modifier = Modifier.weight(0.7f))
            }
            CheckRow("允许阅读器隐藏水印（可移除水印）", hideable) { hideable = it }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                FormField("预设名称（保存当前水印）", presetName, { presetName = it }, modifier = Modifier.weight(1f))
                AppButton("保存预设", {
                    val name = presetName.trim()
                    if (name.isEmpty()) { runner.fail("保存预设：请输入名称"); return@AppButton }
                    val record = listOf(name, text, size, opacity, angle, if (hideable) "1" else "0").joinToString(AdvFields.US)
                    presets = (presets.filterNot { watermarkPresetColumns(it).firstOrNull() == name } + record).takeLast(12)
                    saveWatermarkPresets(presets)
                    presetName = ""
                }, enabled = text.isNotBlank(), height = 36.dp)
            }
            if (presets.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    presets.forEach { record ->
                        val cols = watermarkPresetColumns(record)
                        if (cols.size >= 6) {
                            AppButton(cols[0], {
                                text = cols[1]; size = cols[2]; opacity = cols[3]; angle = cols[4]; hideable = cols[5] == "1"
                            }, height = 26.dp)
                        }
                    }
                }
            }
            AppButton("将当前水印应用到当前文档", {
                val s = (size.toFloatOrNull() ?: 48f).coerceIn(8f, 96f).toDouble()
                val o = ((opacity.toFloatOrNull() ?: 25f).coerceIn(5f, 95f) / 100.0)
                val a = (angle.toFloatOrNull() ?: 45f).coerceIn(-90f, 90f).toDouble()
                runner.run("批量水印") {
                    document.watermarked(text = text.trim(), pages = emptyList(), size = s, opacity = o, angle = a, hideable = hideable) to "已添加水印到当前文档"
                }
            }, style = AppButtonStyle.Primary, enabled = !runner.busy && text.isNotBlank(), height = 32.dp)
            SectionTitle("批量多文件水印")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                AppButton("添加 PDF 文件", { pickDoc() }, height = 30.dp)
                AppButton("加入当前文档", { batchDocs = batchDocs + PickedDocument("当前文档.pdf", document.bytes()) }, height = 30.dp)
                AppButton("清空列表", { batchDocs = emptyList(); batchStatus = null }, height = 30.dp)
                AppButton("选择输出目录", { pickDir() }, height = 30.dp)
                Text("${batchDocs.size} 个文件", fontSize = 11.5.sp, color = InkSoft)
            }
            if (batchDir.isNotBlank()) Text("输出目录：$batchDir", fontSize = 10.5.sp, color = InkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                AppButton("批量添加水印", {
                    if (batchDocs.isEmpty()) { runner.fail("批量水印：请先添加 PDF 文件"); return@AppButton }
                    if (batchDir.isBlank()) { runner.fail("批量水印：请先选择输出目录"); return@AppButton }
                    if (batchBusy) return@AppButton
                    batchBusy = true; batchStatus = "正在批量添加水印…"
                    val s = (size.toFloatOrNull() ?: 48f).coerceIn(8f, 96f).toDouble()
                    val o = ((opacity.toFloatOrNull() ?: 25f).coerceIn(5f, 95f) / 100.0)
                    val a = (angle.toFloatOrNull() ?: 45f).coerceIn(-90f, 90f).toDouble()
                    scope.launch {
                        val result = runCatching {
                            withContext(Dispatchers.Default) {
                                var ok = 0
                                val failures = mutableListOf<String>()
                                batchDocs.forEachIndexed { index, picked ->
                                    try {
                                        val opened = PdfDocument.openBytes(picked.bytes)
                                        try {
                                            val marked = opened.watermarked(text = text.trim(), pages = emptyList(), size = s, opacity = o, angle = a, hideable = hideable)
                                            try {
                                                val name = "wm-${index + 1}-${safeFileName(picked.displayName, "document.pdf")}"
                                                writeBytesToDirectory(batchDir, name, marked.bytes())
                                                ok++
                                            } finally { marked.close() }
                                        } finally { opened.close() }
                                    } catch (failure: CancellationException) {
                                        throw failure
                                    } catch (failure: Exception) {
                                        failures += "${picked.displayName}: ${failure.message ?: failure}"
                                    }
                                }
                                ok to failures
                            }
                        }
                        result.onSuccess { (count, failures) ->
                            val detail = if (failures.isEmpty()) "" else "；失败 ${failures.size} 个（${failures.take(2).joinToString("；")}${if (failures.size > 2) "…" else ""}）"
                            batchStatus = "批量水印完成：成功 $count / ${batchDocs.size} 个文件$detail，已保存到 $batchDir"
                        }.onFailure { if (it !is CancellationException) batchStatus = "批量水印失败：${it.message ?: it}" }
                        batchBusy = false
                    }
                }, style = AppButtonStyle.Primary, enabled = !batchBusy && batchDocs.isNotEmpty(), height = 32.dp)
                if (batchDocs.isNotEmpty()) Text(batchDocs.joinToString("、") { it.displayName }, fontSize = 10.5.sp, color = InkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            batchStatus?.let { InfoCard(it, tone = InfoTone) }

            SectionTitle("Bates 法律编号（全篇顺序编号）")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FormField("前缀", batesPrefix, { batesPrefix = it }, modifier = Modifier.weight(1.2f))
                FormField("起始编号", batesStart, { batesStart = it.filter(Char::isDigit) }, modifier = Modifier.weight(0.7f))
                FormField("位数", batesDigits, { batesDigits = it.filter(Char::isDigit) }, modifier = Modifier.weight(0.6f))
                FormField("后缀", batesSuffix, { batesSuffix = it }, modifier = Modifier.weight(1f))
                FormField("字号", batesSize, { batesSize = it.filter { ch -> ch.isDigit() || ch == '.' } }, modifier = Modifier.weight(0.6f))
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                batesSlotLabels.forEachIndexed { index, label ->
                    AppButton(label, { batesSlot = index }, style = if (batesSlot == index) AppButtonStyle.Primary else AppButtonStyle.Secondary, height = 28.dp)
                }
            }
            AppButton("写入 Bates 编号", {
                val arg = advArg(
                    batesPrefix, (batesStart.toIntOrNull() ?: 1).coerceAtLeast(0).toString(),
                    (batesDigits.toIntOrNull() ?: 6).coerceIn(1, 20).toString(), batesSuffix,
                    batesSlots[batesSlot], ((batesSize.toFloatOrNull() ?: 10f).coerceIn(5f, 48f)).toString(),
                )
                runner.run("Bates 编号") { document.advTool("bates", arg) to "已写入 Bates 编号" }
            }, enabled = !runner.busy, height = 32.dp)
            AdvError(runner)
        }
    }
}

private fun watermarkPresetColumns(record: String): List<String> {
    val cols = if (record.contains(AdvFields.US)) record.split(AdvFields.US) else record.split('|')
    return if (cols.size >= 6) cols else emptyList()
}

private fun loadWatermarkPresets(): List<String> {
    val raw = com.loomix.yejian.loadPreference(PREF_WATERMARK_PRESETS) ?: return emptyList()
    return raw.split('\n').filter { it.isNotBlank() }
}

private fun saveWatermarkPresets(list: List<String>) {
    com.loomix.yejian.savePreference(PREF_WATERMARK_PRESETS, list.joinToString("\n"))
}

private const val PREF_TRUST_ANCHORS = "advanced.trust.anchors"

private fun loadTrustAnchors(): List<Pair<String, String>> {
    val raw = com.loomix.yejian.loadPreference(PREF_TRUST_ANCHORS) ?: return emptyList()
    return raw.split('\n').mapNotNull { line ->
        val pos = line.indexOf('|')
        if (pos <= 0 || pos >= line.length - 1) null else line.substring(0, pos) to line.substring(pos + 1)
    }
}

private fun saveTrustAnchors(list: List<Pair<String, String>>) {
    com.loomix.yejian.savePreference(PREF_TRUST_ANCHORS, list.joinToString("\n") { "${it.first.replace('|', '_')}|${it.second}" })
}

private fun hexEncode(bytes: ByteArray): String {
    val digits = "0123456789abcdef"
    val out = StringBuilder(bytes.size * 2)
    for (b in bytes) {
        val v = b.toInt() and 0xFF
        out.append(digits[v ushr 4])
        out.append(digits[v and 0x0F])
    }
    return out.toString()
}

private fun hexDecode(text: String): ByteArray {
    val clean = text.trim()
    if (clean.length % 2 != 0) return ByteArray(0)
    val out = ByteArray(clean.length / 2)
    for (i in out.indices) {
        val hi = clean[i * 2].digitToIntOrNull(16) ?: return ByteArray(0)
        val lo = clean[i * 2 + 1].digitToIntOrNull(16) ?: return ByteArray(0)
        out[i] = ((hi shl 4) or lo).toByte()
    }
    return out
}

// ===================== 9 条码字段 =====================

@Composable
private fun AdvBarcodeTab(
    document: PdfDocument,
    currentPage: Int,
    onApplied: (PdfDocument, String) -> Unit,
) {
    val runner = rememberAdvRunner(document, onApplied)
    var text by remember(document) { mutableStateOf("") }
    var x by remember(document) { mutableStateOf("72") }
    var y by remember(document) { mutableStateOf("720") }
    var width by remember(document) { mutableStateOf("200") }
    var height by remember(document) { mutableStateOf("56") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        InfoCard("插入 Code128 一维条码（支持数字、字母与常用 ASCII 符号）到当前页指定位置，作为页面图像对象嵌入。坐标原点为页面左下角（PDF 坐标，单位 pt）。")
        FormField("条码内容", text, { text = it }, placeholder = "例如：PAGES-2026-0001", modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FormField("X", x, { x = it }, modifier = Modifier.weight(1f))
            FormField("Y", y, { y = it }, modifier = Modifier.weight(1f))
            FormField("宽度", width, { width = it }, modifier = Modifier.weight(1f))
            FormField("高度", height, { height = it }, modifier = Modifier.weight(1f))
        }
        AppButton("插入第 ${currentPage + 1} 页", {
            if (text.isBlank()) { runner.fail("插入条码：请输入条码内容"); return@AppButton }
            val arg = advArg(
                currentPage.toString(), text, x.trim().ifBlank { "72" }, y.trim().ifBlank { "720" },
                (width.toFloatOrNull() ?: 200f).coerceIn(30f, 600f).toString(),
                (height.toFloatOrNull() ?: 56f).coerceIn(15f, 300f).toString(),
            )
            runner.run("插入条码") { document.advBlob("barcode_code128", arg, ByteArray(0)) to "已插入 Code128 条码" }
        }, style = AppButtonStyle.Primary, enabled = !runner.busy && text.isNotBlank(), height = 32.dp)
        AdvError(runner)
    }
}



