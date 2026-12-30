package com.loomix.yejian.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.loomix.yejian.core.PdfDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 文档整理面板：把内核已经具备的页面整理、清理与安全副本能力暴露给双端界面。
 * 每个操作都会生成一份新文档并交给 [onReplaced]，由外层替换当前文档。
 */
@Composable
fun DocumentToolsPanel(
    document: PdfDocument,
    pageCount: Int,
    currentPage: Int,
    onReplaced: (PdfDocument) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var busy by remember(document) { mutableStateOf(false) }
    var status by remember(document) { mutableStateOf<String?>(null) }

    fun run(label: String, operation: () -> PdfDocument) {
        if (busy) return
        busy = true
        status = "正在$label…"
        scope.launch {
            val result = runCatching { withContext(Dispatchers.Default) { operation() } }
            result.onSuccess { updated ->
                status = "$label 完成"
                onReplaced(updated)
            }.onFailure { failure ->
                if (failure is CancellationException) throw failure
                status = "$label 失败：${failure.message ?: failure}"
            }
            busy = false
        }
    }

    Column(
        modifier
            .fillMaxSize()
            .background(Panel)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(
            text = "第 ${currentPage + 1} / $pageCount 页",
            fontSize = 12.sp,
            color = InkSoft,
        )
        Spacer(Modifier.height(10.dp))

        SectionLabel("页面旋转")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ToolChip("本页 +90°", enabled = !busy) {
                run("旋转本页") { document.rotated(listOf(currentPage), 90) }
            }
            ToolChip("本页 −90°", enabled = !busy) {
                run("旋转本页") { document.rotated(listOf(currentPage), 270) }
            }
        }
        Spacer(Modifier.height(8.dp))
        ToolChip("全部页面 +90°", enabled = !busy) {
            run("旋转全部页面") { document.rotated((0 until pageCount).toList(), 90) }
        }

        Spacer(Modifier.height(14.dp))
        SectionLabel("页面调整")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ToolChip("上移本页", enabled = !busy && currentPage > 0) {
                run("上移本页") {
                    val order = (0 until pageCount).toMutableList()
                    val other = currentPage - 1
                    val a = order[currentPage]
                    order[currentPage] = order[other]
                    order[other] = a
                    document.reordered(order)
                }
            }
            ToolChip("下移本页", enabled = !busy && currentPage < pageCount - 1) {
                run("下移本页") {
                    val order = (0 until pageCount).toMutableList()
                    val other = currentPage + 1
                    val a = order[currentPage]
                    order[currentPage] = order[other]
                    order[other] = a
                    document.reordered(order)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ToolChip("删除本页", enabled = !busy && pageCount > 1) {
                run("删除本页") { document.deleted(listOf(currentPage)) }
            }
            ToolChip("仅提取本页", enabled = !busy && pageCount > 1) {
                run("提取本页") { document.extracted(listOf(currentPage)) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ToolChip("本页前插空白页", enabled = !busy) {
                run("插入空白页") { document.withBlankPages(currentPage, 1) }
            }
            ToolChip("末尾加空白页", enabled = !busy) {
                run("追加空白页") { document.withBlankPages(pageCount, 1) }
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionLabel("文档整理")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ToolChip("展平表单", enabled = !busy) {
                run("展平表单") { document.flattened() }
            }
            ToolChip("安全分享副本", enabled = !busy) {
                run("生成安全分享副本") { document.sanitised() }
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(
            text = "操作作用于新文档副本，原文件不会被改写；处理后可点「另存为」保存。",
            fontSize = 11.sp,
            color = InkSoft,
        )
        status?.let { message ->
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(AccentSoft)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(message, fontSize = 12.sp, color = Accent)
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        color = InkSoft,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.sp,
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

@Composable
private fun ToolChip(text: String, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (enabled) Color.White else PaperDeep.copy(alpha = 0.75f))
            .border(1.dp, if (enabled) DividerColor else Color.Transparent, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            color = if (enabled) Ink else InkSoft.copy(alpha = 0.6f),
            fontWeight = FontWeight.Medium,
        )
    }
}
