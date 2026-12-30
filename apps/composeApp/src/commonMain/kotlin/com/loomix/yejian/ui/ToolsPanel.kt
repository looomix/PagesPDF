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
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.loomix.yejian.core.DocumentMeta
import com.loomix.yejian.core.EncryptPolicy
import com.loomix.yejian.core.PdfDocument
import com.loomix.yejian.rememberDocumentPicker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 文档整理面板：把内核已经具备的页面整理、清理、安全副本、加密与文档属性能力暴露给双端界面。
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

    // 加密表单
    var userPassword by remember(document) { mutableStateOf("") }
    var ownerPassword by remember(document) { mutableStateOf("") }
    var allowPrint by remember(document) { mutableStateOf(true) }
    var allowCopy by remember(document) { mutableStateOf(true) }
    var allowComment by remember(document) { mutableStateOf(true) }

    // 文档属性表单
    var metaLoaded by remember(document) { mutableStateOf(false) }
    var metaError by remember(document) { mutableStateOf<String?>(null) }
    var producer by remember(document) { mutableStateOf("") }
    var title by remember(document) { mutableStateOf("") }
    var authors by remember(document) { mutableStateOf("") }
    var subject by remember(document) { mutableStateOf("") }
    var keywords by remember(document) { mutableStateOf("") }
    var creator by remember(document) { mutableStateOf("") }

    // 水印表单
    var watermarkText by remember(document) { mutableStateOf("内部资料 请勿外传") }
    var watermarkSize by remember(document) { mutableStateOf("48") }
    var watermarkOpacity by remember(document) { mutableStateOf("25") }
    var watermarkAngle by remember(document) { mutableStateOf("45") }
    var watermarkAllPages by remember(document) { mutableStateOf(true) }
    var watermarkHideable by remember(document) { mutableStateOf(true) }

    // 页眉页脚表单
    var headerSlots by remember(document) { mutableStateOf(List(6) { "" }) }
    var folioSize by remember(document) { mutableStateOf("9") }

    // 密文涂黑表单（pt，左上角原点）
    var redactX by remember(document) { mutableStateOf("72") }
    var redactY by remember(document) { mutableStateOf("72") }
    var redactW by remember(document) { mutableStateOf("300") }
    var redactH by remember(document) { mutableStateOf("24") }

    // 压缩表单
    var compressDpi by remember(document) { mutableStateOf("150") }
    var compressQuality by remember(document) { mutableStateOf("75") }

    // 数字签名与验签表单
    var keyName by remember(document) { mutableStateOf("") }
    var keyBytes by remember(document) { mutableStateOf<ByteArray?>(null) }
    var certName by remember(document) { mutableStateOf("") }
    var certBytes by remember(document) { mutableStateOf<ByteArray?>(null) }
    var signReason by remember(document) { mutableStateOf("") }
    var signLocation by remember(document) { mutableStateOf("") }
    var signContact by remember(document) { mutableStateOf("") }
    var anchorName by remember(document) { mutableStateOf("") }
    var anchorBytes by remember(document) { mutableStateOf<ByteArray?>(null) }
    var verifyReport by remember(document) { mutableStateOf<String?>(null) }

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

    LaunchedEffect(document) {
        if (!metaLoaded) {
            val result = runCatching { withContext(Dispatchers.Default) { document.metadata() } }
            result.onSuccess { meta: DocumentMeta ->
                producer = meta.producer
                title = meta.title
                authors = meta.authors.joinToString("; ")
                subject = meta.subject
                keywords = meta.keywords
                creator = meta.creator
            }.onFailure { failure ->
                metaError = failure.message ?: failure.toString()
            }
            metaLoaded = true
        }
    }

    fun run(label: String, showSize: Boolean = false, operation: () -> PdfDocument) {
        if (busy) return
        busy = true
        status = "正在$label…"
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.Default) {
                    val updated = operation()
                    if (showSize) updated to updated.bytes().size else updated to -1
                }
            }
            result.onSuccess { (updated, size) ->
                status = if (size >= 0) {
                    "$label 完成（${size / 1024} KB），可点「另存为」保存"
                } else {
                    "$label 完成，可点「另存为」保存"
                }
                onReplaced(updated)
            }.onFailure { failure ->
                if (failure is CancellationException) throw failure
                status = "$label 失败：${failure.message ?: failure}"
            }
            busy = false
        }
    }

    val slotLabels = listOf("顶部左", "顶部中", "顶部右", "底部左", "底部中", "底部右")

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

        Spacer(Modifier.height(14.dp))
        SectionLabel("文字水印")
        CompactField("水印文字", watermarkText, Modifier.fillMaxWidth()) { watermarkText = it }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CompactField("字号", watermarkSize, Modifier.weight(1f)) { watermarkSize = it }
            CompactField("透明度%", watermarkOpacity, Modifier.weight(1f)) { watermarkOpacity = it }
            CompactField("角度°", watermarkAngle, Modifier.weight(1f)) { watermarkAngle = it }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ToggleChip("全部页面", watermarkAllPages) { watermarkAllPages = !watermarkAllPages }
            ToggleChip("可隐藏", watermarkHideable) { watermarkHideable = !watermarkHideable }
        }
        Spacer(Modifier.height(8.dp))
        ToolChip("添加水印", enabled = !busy && watermarkText.isNotBlank()) {
            val fontSize = (watermarkSize.toDoubleOrNull() ?: 48.0).coerceIn(1.0, 500.0)
            val alpha = ((watermarkOpacity.toDoubleOrNull() ?: 25.0) / 100.0).coerceIn(0.0, 1.0)
            val degrees = (watermarkAngle.toDoubleOrNull() ?: 45.0).coerceIn(-360.0, 360.0)
            run("添加水印") {
                document.watermarked(
                    text = watermarkText.trim(),
                    pages = if (watermarkAllPages) emptyList() else listOf(currentPage),
                    size = fontSize,
                    opacity = alpha,
                    angle = degrees,
                    hideable = watermarkHideable,
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionLabel("页眉页脚")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (index in 0..2) {
                CompactField(slotLabels[index], headerSlots[index], Modifier.weight(1f)) { value ->
                    headerSlots = headerSlots.toMutableList().also { it[index] = value }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (index in 3..5) {
                CompactField(slotLabels[index], headerSlots[index], Modifier.weight(1f)) { value ->
                    headerSlots = headerSlots.toMutableList().also { it[index] = value }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            CompactField("字号", folioSize, Modifier.weight(1f)) { folioSize = it }
            ToolChip("写入页眉页脚", enabled = !busy && headerSlots.any { it.isNotBlank() }) {
                val fontSize = (folioSize.toDoubleOrNull() ?: 9.0).coerceIn(1.0, 500.0)
                run("写入页眉页脚") {
                    document.withHeaderFooter(slots = headerSlots, size = fontSize)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "占位符：{page} 当前页码、{pages} 总页数、{label} 页标签",
            fontSize = 10.sp,
            color = InkSoft,
        )

        Spacer(Modifier.height(14.dp))
        SectionLabel("页面尺寸统一（等比缩放居中）")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (sizeName in listOf("a4", "a5", "a6")) {
                ToolChip(sizeName.uppercase(), enabled = !busy) {
                    run("统一页面尺寸") { document.withPageSize(sizeName = sizeName) }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (sizeName in listOf("a3", "letter", "legal")) {
                ToolChip(sizeName.replaceFirstChar { it.uppercase() }, enabled = !busy) {
                    run("统一页面尺寸") { document.withPageSize(sizeName = sizeName) }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionLabel("密文涂黑（本页）")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CompactField("X (pt)", redactX, Modifier.weight(1f)) { redactX = it }
            CompactField("Y (pt)", redactY, Modifier.weight(1f)) { redactY = it }
            CompactField("宽", redactW, Modifier.weight(1f)) { redactW = it }
            CompactField("高", redactH, Modifier.weight(1f)) { redactH = it }
        }
        Spacer(Modifier.height(6.dp))
        val redactNumbers = listOf(redactX, redactY, redactW, redactH).map { it.trim().toFloatOrNull() }
        val redactValid = redactNumbers.all { it != null && it.isFinite() } &&
            (redactNumbers[2] ?: 0f) > 0f && (redactNumbers[3] ?: 0f) > 0f
        ToolChip("永久涂黑本页该区域", enabled = !busy && redactValid) {
            val (rx, ry, rw, rh) = redactNumbers.map { it ?: 0f }
            run("密文涂黑") { document.redacted(currentPage, rx, ry, rw, rh) }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "涂黑后本页转为高分辨率图像，被涂内容无法复制或搜索；坐标原点在页面左上角。",
            fontSize = 10.sp,
            color = InkSoft,
        )

        Spacer(Modifier.height(14.dp))
        SectionLabel("文档压缩")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CompactField("DPI", compressDpi, Modifier.weight(1f)) { compressDpi = it }
            CompactField("JPEG 质量", compressQuality, Modifier.weight(1f)) { compressQuality = it }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ToolChip("无损压缩", enabled = !busy) {
                run("无损压缩", showSize = true) { document.compressed("lossless") }
            }
            ToolChip("栅格压缩（丢文字层）", enabled = !busy) {
                val dpi = (compressDpi.toDoubleOrNull() ?: 150.0).coerceIn(72.0, 300.0)
                val quality = (compressQuality.toIntOrNull() ?: 75).coerceIn(30, 95)
                run("栅格压缩", showSize = true) { document.compressed("raster", dpi, quality) }
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionLabel("文档加密")
        OutlinedTextField(
            value = userPassword,
            onValueChange = { userPassword = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("打开密码（为空表示不需要密码即可打开）", fontSize = 12.sp) },
            textStyle = TextStyle(fontSize = 12.sp),
            visualTransformation = PasswordVisualTransformation(),
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = ownerPassword,
            onValueChange = { ownerPassword = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("权限密码（为空则自动生成）", fontSize = 12.sp) },
            textStyle = TextStyle(fontSize = 12.sp),
            visualTransformation = PasswordVisualTransformation(),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ToggleChip("允许打印", allowPrint) { allowPrint = !allowPrint }
            ToggleChip("允许复制", allowCopy) { allowCopy = !allowCopy }
            ToggleChip("允许批注", allowComment) { allowComment = !allowComment }
        }
        Spacer(Modifier.height(8.dp))
        ToolChip(
            "加密文档",
            enabled = !busy && (userPassword.isNotEmpty() || ownerPassword.isNotEmpty()),
        ) {
            run("加密文档") {
                document.encrypted(
                    userPassword = userPassword,
                    ownerPassword = ownerPassword,
                    policy = EncryptPolicy(
                        allowPrint = allowPrint,
                        highResolutionPrint = allowPrint,
                        allowCopy = allowCopy,
                        allowFillForms = allowCopy,
                        allowComment = allowComment,
                        allowAssemble = allowComment,
                    ),
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionLabel("文档属性")
        when {
            metaError != null -> Text(
                text = "读取属性失败：$metaError",
                fontSize = 11.sp,
                color = Seal,
            )
            !metaLoaded -> Text("正在读取文档属性…", fontSize = 11.sp, color = InkSoft)
            else -> {
                MetaField("标题", title) { title = it }
                Spacer(Modifier.height(6.dp))
                MetaField("作者（多个用分号隔开）", authors) { authors = it }
                Spacer(Modifier.height(6.dp))
                MetaField("主题", subject) { subject = it }
                Spacer(Modifier.height(6.dp))
                MetaField("关键词", keywords) { keywords = it }
                Spacer(Modifier.height(6.dp))
                MetaField("创建程序", creator) { creator = it }
                if (producer.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text("生成程序：$producer", fontSize = 11.sp, color = InkSoft)
                }
                Spacer(Modifier.height(8.dp))
                ToolChip("保存属性", enabled = !busy) {
                    run("保存文档属性") {
                        document.withMetadata(
                            title = title,
                            authors = authors.split(';').map { it.trim() }.filter { it.isNotEmpty() },
                            subject = subject,
                            keywords = keywords,
                            creator = creator,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionLabel("数字签名")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ToolChip("选择私钥（PKCS#8 PEM/DER）", enabled = !busy) { pickKey() }
            ToolChip("选择证书（PEM/DER）", enabled = !busy) { pickCert() }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "私钥：${keyName.ifBlank { "未选择" }}；证书：${certName.ifBlank { "未选择" }}",
            fontSize = 10.sp,
            color = InkSoft,
        )
        Spacer(Modifier.height(6.dp))
        CompactField("签名原因（可选）", signReason, Modifier.fillMaxWidth()) { signReason = it }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CompactField("地点（可选）", signLocation, Modifier.weight(1f)) { signLocation = it }
            CompactField("联系方式（可选）", signContact, Modifier.weight(1f)) { signContact = it }
        }
        Spacer(Modifier.height(8.dp))
        ToolChip("签名文档", enabled = !busy && keyBytes != null && certBytes != null) {
            val key = keyBytes
            val cert = certBytes
            if (key != null && cert != null) {
                run("数字签名") {
                    document.signed(
                        pageIndex = currentPage,
                        keyBytes = key,
                        certBytes = cert,
                        reason = signReason.trim(),
                        location = signLocation.trim(),
                        contact = signContact.trim(),
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionLabel("签名验证")
        ToolChip("选择信任根证书（可选）", enabled = !busy) { pickAnchor() }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "信任根证书：${anchorName.ifBlank { "未指定（仅校验签名与完整性）" }}",
            fontSize = 10.sp,
            color = InkSoft,
        )
        Spacer(Modifier.height(8.dp))
        ToolChip("验证全部签名", enabled = !busy) {
            if (busy) return@ToolChip
            busy = true
            verifyReport = null
            status = "正在验证签名…"
            scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.Default) {
                        document.signatures(nowUnix = 0L, anchorBytes = anchorBytes ?: ByteArray(0))
                    }
                }
                result.onSuccess { reports ->
                    verifyReport = if (reports.isEmpty()) {
                        "未发现数字签名"
                    } else {
                        reports.joinToString("\n") { report ->
                            val verdict = if (report.valid) "有效" else "无效"
                            buildString {
                                append("${report.fieldName}：$verdict")
                                if (report.signer.isNotBlank()) append("；签名人 ${report.signer}")
                                if (report.signedAt.isNotBlank()) append("；时间 ${report.signedAt}")
                                append("\n  ${report.trust}")
                                if (report.detail.isNotBlank()) append("\n  ${report.detail}")
                            }
                        }
                    }
                    status = "验证完成"
                }.onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    status = "验证失败：${failure.message ?: failure}"
                }
                busy = false
            }
        }
        verifyReport?.let { report ->
            Spacer(Modifier.height(6.dp))
            Text(report, fontSize = 11.sp, color = Ink)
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
private fun MetaField(label: String, value: String, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        placeholder = { Text(label, fontSize = 12.sp) },
        textStyle = TextStyle(fontSize = 12.sp),
    )
}

@Composable
private fun CompactField(
    placeholder: String,
    value: String,
    modifier: Modifier = Modifier,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        singleLine = true,
        placeholder = { Text(placeholder, fontSize = 11.sp) },
        textStyle = TextStyle(fontSize = 11.sp),
    )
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
private fun ToggleChip(text: String, checked: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (checked) AccentSoft else Color.White)
            .border(1.dp, if (checked) Accent else DividerColor, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            color = if (checked) Accent else InkSoft,
            fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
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
