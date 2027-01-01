package com.loomix.yejian.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import com.loomix.yejian.AppTooltip
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.loomix.yejian.PickedDocument
import com.loomix.yejian.PlatformHorizontalScrollbar
import com.loomix.yejian.PlatformLazyVerticalScrollbar
import com.loomix.yejian.PlatformVerticalScrollbar
import com.loomix.yejian.decodeImageBitmap
import com.loomix.yejian.loadPreference
import com.loomix.yejian.rememberDocumentPicker
import com.loomix.yejian.savePreference
import com.loomix.yejian.rememberSaveDocumentPicker
import com.loomix.yejian.core.AnnotationItem
import com.loomix.yejian.core.EncryptionRequest
import com.loomix.yejian.core.OutlineEntry
import com.loomix.yejian.core.PdfDocument
import com.loomix.yejian.core.SearchHit
import com.loomix.yejian.core.TextLineBox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val PT_TO_DP = 96f / 72f

private fun initialZoomModeFromSettings(label: String): ZoomMode = when (label) {
    "适合宽度" -> ZoomMode.FitWidth
    "实际大小" -> ZoomMode.Actual
    "100%", "125%", "150%" -> ZoomMode.Percent
    else -> ZoomMode.FitPage
}

private fun initialZoomFromSettings(label: String): Float = when (label) {
    "100%" -> 1f
    "125%" -> 1.25f
    "150%" -> 1.5f
    else -> 1f
}

private fun canvasBackgroundFromSettings(label: String): Color = when (label) {
    "护眼绿" -> Color(0xFFE3EDD9)
    "柔和灰" -> Color(0xFFE2E5E8)
    "夜间" -> Color(0xFF2B2E33)
    else -> PaperDeep
}

private enum class UnsavedPurpose { OpenOther, CloseDocument, OpenDropped }

private data class PendingProtectedOpen(
    val displayName: String,
    val path: String?,
    val bytes: ByteArray?,
)

private fun isPasswordFailure(failure: Throwable): Boolean {
    val text = generateSequence(failure) { it.cause }
        .mapNotNull { it.message }
        .joinToString(" ")
        .lowercase()
    return text.contains("failed to decrypt") ||
        text.contains("decrypt") ||
        text.contains("password") ||
        text.contains("密码")
}

private fun friendlyOpenFailure(displayName: String, failure: Throwable): String {
    val raw = generateSequence(failure) { it.cause }
        .mapNotNull { it.message }
        .firstOrNull()
        ?.trim()
        .orEmpty()
    val detail = when {
        raw.contains("无法解析 PDF") -> {
            val tail = raw.substringAfter("无法解析 PDF：", "").trim()
            if (tail.isEmpty() || tail.contains("failed to", ignoreCase = true) || tail.any { it.code > 127 && it !in '（'..'）' }) {
                "文件可能已损坏，或不是有效的 PDF 文档。"
            } else {
                "文件可能已损坏，或不是有效的 PDF 文档（$tail）"
            }
        }
        raw.contains("No such file", ignoreCase = true) || raw.contains("os error 2") -> "文件不存在，或已被移动 / 删除。"
        raw.contains("Access is denied", ignoreCase = true) || raw.contains("拒绝访问") -> "没有读取权限，或文件正被其他程序占用。"
        raw.contains("无法打开 PDF") -> raw.substringAfter("无法打开 PDF：").take(120)
        else -> raw.take(140).ifBlank { "文件可能已损坏或格式不受支持。" }
    }
    return "无法打开「$displayName」：$detail"
}

private sealed interface PageRenderState {
    data object Loading : PageRenderState
    data class Ready(val bitmap: ImageBitmap) : PageRenderState
    data class Error(val message: String) : PageRenderState
}

private data class RecentDocument(val name: String, val path: String)

@Composable
fun App(
    initialPath: String? = null,
    initialBytes: ByteArray? = null,
    initialName: String? = null,
    incomingDocument: PickedDocument? = null,
    onIncomingConsumed: () -> Unit = {},
    dropNotice: String? = null,
    onDropNoticeConsumed: () -> Unit = {},
    onDirtyChanged: (Boolean) -> Unit = {},
    onDocumentNameChanged: (String) -> Unit = {},
    saveAndExitToken: Int = 0,
    onSaveAndExitResult: (Boolean) -> Unit = {},
) {
    PageLensTheme {
        val scope = rememberCoroutineScope()
        var document by remember { mutableStateOf<PdfDocument?>(null) }
        var documentName by remember { mutableStateOf("") }
        var isOpening by remember { mutableStateOf(false) }
        var errorMessage by remember { mutableStateOf<String?>(null) }
        var noticeMessage by remember { mutableStateOf<String?>(null) }
        var documentEpoch by remember { mutableStateOf(0) }
        var documentDirty by remember { mutableStateOf(false) }
        var encryptionRequest by remember { mutableStateOf<EncryptionRequest?>(null) }
        var saveCurrent by remember { mutableStateOf<(() -> Unit)?>(null) }
        var pendingOpenAction by remember { mutableStateOf<(() -> Unit)?>(null) }
        var showUnsavedOpen by remember { mutableStateOf(false) }
        var unsavedPurpose by remember { mutableStateOf(UnsavedPurpose.OpenOther) }
        var pendingSaveExit by remember { mutableStateOf(false) }
        var pendingPassword by remember { mutableStateOf<PendingProtectedOpen?>(null) }
        var passwordError by remember { mutableStateOf<String?>(null) }
        var recentDocuments by remember { mutableStateOf<List<RecentDocument>>(emptyList()) }
        var undoStack by remember { mutableStateOf<List<ByteArray>>(emptyList()) }
        var redoStack by remember { mutableStateOf<List<ByteArray>>(emptyList()) }

        fun recordRecent(name: String, path: String?) {
            val cleanName = name.ifBlank { "未命名.pdf" }
            val cleanPath = path.orEmpty()
            recentDocuments = (listOf(RecentDocument(cleanName, cleanPath)) +
                recentDocuments.filterNot { it.name == cleanName && it.path == cleanPath })
                .take(12)
        }

        LaunchedEffect(documentDirty) { onDirtyChanged(documentDirty) }
        LaunchedEffect(documentName) { onDocumentNameChanged(documentName) }

        LaunchedEffect(noticeMessage) {
            if (noticeMessage != null) {
                delay(3000)
                noticeMessage = null
            }
        }

        val replaceDocument: (PdfDocument) -> Unit = { opened ->
            val previous = document
            document = opened
            previous?.let { runCatching { it.close() } }
        }
        val captureDocumentBytes: () -> ByteArray? = {
            document?.let { current -> runCatching { current.bytes() }.getOrNull() }
        }
        val onEditApplied: (PdfDocument) -> Unit = { updated ->
            captureDocumentBytes()?.let { snapshot ->
                undoStack = (undoStack + snapshot).takeLast(10)
                redoStack = emptyList()
            }
            documentDirty = true
            replaceDocument(updated)
        }
        val undoDocument: () -> Unit = {
            val snapshot = undoStack.lastOrNull()
            if (snapshot == null) {
                noticeMessage = "没有可撤销的操作"
            } else {
                runCatching { PdfDocument.openBytes(snapshot) }.onSuccess { restored ->
                    captureDocumentBytes()?.let { current -> redoStack = (redoStack + current).takeLast(10) }
                    undoStack = undoStack.dropLast(1)
                    documentDirty = true
                    replaceDocument(restored)
                    noticeMessage = "已撤销上一步操作"
                }.onFailure { errorMessage = "撤销失败：${it.message ?: it}" }
            }
        }
        val redoDocument: () -> Unit = {
            val snapshot = redoStack.lastOrNull()
            if (snapshot == null) {
                noticeMessage = "没有可重做的操作"
            } else {
                runCatching { PdfDocument.openBytes(snapshot) }.onSuccess { restored ->
                    captureDocumentBytes()?.let { current -> undoStack = (undoStack + current).takeLast(10) }
                    redoStack = redoStack.dropLast(1)
                    documentDirty = true
                    replaceDocument(restored)
                    noticeMessage = "已重做上一步操作"
                }.onFailure { errorMessage = "重做失败：${it.message ?: it}" }
            }
        }

        fun finishOpenSuccess(opened: PdfDocument, displayName: String, sourcePath: String? = null) {
            documentEpoch += 1
            documentDirty = false
            undoStack = emptyList()
            redoStack = emptyList()
            encryptionRequest = null
            replaceDocument(opened)
            documentName = displayName
            saveCurrent = null
            recordRecent(displayName, sourcePath)
        }

        fun requestPasswordFor(pending: PendingProtectedOpen) {
            pendingPassword = pending
            passwordError = null
            noticeMessage = null
        }

        fun openPicked(picked: PickedDocument, password: String? = null) {
            if (isOpening) return
            isOpening = true
            errorMessage = null
            scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.Default) {
                        if (password != null) {
                            PdfDocument.openBytesWithPassword(picked.bytes, password)
                        } else {
                            PdfDocument.openBytes(picked.bytes)
                        }
                    }
                }
                isOpening = false
                result.onSuccess { opened ->
                    pendingPassword = null
                    passwordError = null
                    finishOpenSuccess(opened, picked.displayName, picked.path)
                }.onFailure { failure ->
                    if (isPasswordFailure(failure)) {
                        if (password != null) {
                            passwordError = "密码不正确，请重新输入。"
                        } else {
                            requestPasswordFor(PendingProtectedOpen(picked.displayName, null, picked.bytes))
                        }
                    } else if (password != null || pendingPassword != null) {
                        pendingPassword = null
                        passwordError = null
                        errorMessage = friendlyOpenFailure(picked.displayName, failure)
                    } else {
                        errorMessage = friendlyOpenFailure(picked.displayName, failure)
                    }
                }
            }
        }

        fun openProtectedWithPassword(pending: PendingProtectedOpen, password: String) {
            if (isOpening) return
            isOpening = true
            passwordError = null
            scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.Default) {
                        val path = pending.path
                        if (path != null) {
                            PdfDocument.openPathWithPassword(path, password)
                        } else {
                            PdfDocument.openBytesWithPassword(requireNotNull(pending.bytes) { "缺少 PDF 数据" }, password)
                        }
                    }
                }
                isOpening = false
                result.onSuccess { opened ->
                    pendingPassword = null
                    passwordError = null
                    finishOpenSuccess(opened, pending.displayName, pending.path)
                }.onFailure { failure ->
                    if (isPasswordFailure(failure)) {
                        passwordError = "密码不正确，请重新输入。"
                    } else {
                        pendingPassword = null
                        passwordError = null
                        errorMessage = friendlyOpenFailure(pending.displayName, failure)
                    }
                }
            }
        }

        fun handleSaveFailure(message: String) {
            errorMessage = message
            noticeMessage = null
            if (pendingSaveExit) {
                pendingSaveExit = false
                onSaveAndExitResult(false)
            }
            pendingOpenAction = null
        }

        val pickDocument = rememberDocumentPicker(
            onError = { message -> errorMessage = message },
        ) { picked -> openPicked(picked) }

        val saveDocument = rememberSaveDocumentPicker(
            onError = { message -> handleSaveFailure(message) },
        ) { saved ->
            if (saved != null) {
                documentDirty = false
                val savedName = saved.substringAfterLast('/').substringAfterLast('\\')
                if (savedName.isNotBlank()) documentName = savedName
                if (pendingSaveExit) {
                    pendingSaveExit = false
                    onSaveAndExitResult(true)
                } else {
                    val next = pendingOpenAction
                    pendingOpenAction = null
                    if (next != null) {
                        next()
                    } else {
                        noticeMessage = "已保存：$saved"
                    }
                }
            } else {
                noticeMessage = null
                val hadPending = pendingOpenAction != null || pendingSaveExit
                pendingOpenAction = null
                if (pendingSaveExit) {
                    pendingSaveExit = false
                    onSaveAndExitResult(false)
                }
                if (hadPending) noticeMessage = "已取消保存，操作未继续。"
            }
        }

        fun requestOpenPicker() {
            if (documentDirty) {
                unsavedPurpose = UnsavedPurpose.OpenOther
                pendingOpenAction = { pickDocument() }
                showUnsavedOpen = true
            } else {
                pickDocument()
            }
        }

        fun closeDocument() {
            val previous = document
            document = null
            documentName = ""
            documentDirty = false
            encryptionRequest = null
            noticeMessage = null
            saveCurrent = null
            previous?.let { runCatching { it.close() } }
        }

        fun requestCloseDocument() {
            if (documentDirty) {
                unsavedPurpose = UnsavedPurpose.CloseDocument
                pendingOpenAction = { closeDocument() }
                showUnsavedOpen = true
            } else {
                closeDocument()
            }
        }

        fun openRecentDocument(recent: RecentDocument) {
            val path = recent.path
            if (path.isBlank()) {
                requestOpenPicker()
                return
            }
            fun openNow() {
                if (isOpening) return
                isOpening = true
                errorMessage = null
                scope.launch {
                    val result = runCatching {
                        withContext(Dispatchers.Default) { PdfDocument.openPath(path) }
                    }
                    isOpening = false
                    result.onSuccess { opened ->
                        finishOpenSuccess(opened, recent.name, path)
                    }.onFailure { failure ->
                        if (isPasswordFailure(failure)) {
                            requestPasswordFor(PendingProtectedOpen(recent.name, path, null))
                        } else {
                            errorMessage = friendlyOpenFailure(recent.name, failure)
                        }
                    }
                }
            }
            if (documentDirty) {
                unsavedPurpose = UnsavedPurpose.OpenOther
                pendingOpenAction = { openNow() }
                showUnsavedOpen = true
            } else {
                openNow()
            }
        }

        LaunchedEffect(saveAndExitToken) {
            if (saveAndExitToken > 0) {
                val handler = saveCurrent
                if (handler == null) {
                    onSaveAndExitResult(false)
                } else {
                    pendingSaveExit = true
                    handler()
                }
            }
        }

        LaunchedEffect(dropNotice) {
            val message = dropNotice?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
            if (message.contains("仅支持") || message.contains("不是文件")) {
                errorMessage = message
            } else {
                errorMessage = null
                noticeMessage = message
            }
            onDropNoticeConsumed()
        }

        LaunchedEffect(incomingDocument) {
            val dropped = incomingDocument ?: return@LaunchedEffect
            onIncomingConsumed()
            if (documentDirty) {
                unsavedPurpose = UnsavedPurpose.OpenDropped
                pendingOpenAction = { openPicked(dropped) }
                showUnsavedOpen = true
            } else {
                openPicked(dropped)
            }
        }

        LaunchedEffect(initialPath, initialBytes, initialName) {
            val name = initialName?.takeIf { it.isNotBlank() } ?: "文档.pdf"
            if (initialBytes != null) {
                isOpening = true
                errorMessage = null
                val result = runCatching {
                    withContext(Dispatchers.Default) { PdfDocument.openBytes(initialBytes) }
                }
                isOpening = false
                result.onSuccess { opened ->
                    finishOpenSuccess(opened, name)
                }.onFailure { failure ->
                    if (isPasswordFailure(failure)) {
                        requestPasswordFor(PendingProtectedOpen(name, null, initialBytes))
                    } else {
                        errorMessage = friendlyOpenFailure(name, failure)
                    }
                }
                return@LaunchedEffect
            }
            val path = initialPath?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
            val displayName = path.substringAfterLast('/').substringAfterLast('\\').ifBlank { "文档.pdf" }
            isOpening = true
            errorMessage = null
            val result = runCatching {
                withContext(Dispatchers.Default) { PdfDocument.openPath(path) }
            }
            isOpening = false
            result.onSuccess { opened ->
                finishOpenSuccess(opened, displayName, path)
            }.onFailure { failure ->
                if (isPasswordFailure(failure)) {
                    requestPasswordFor(PendingProtectedOpen(displayName, path, null))
                } else {
                    errorMessage = friendlyOpenFailure(displayName, failure)
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Paper)
                .safeDrawingPadding()
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown) {
                        when (event.key) {
                            Key.Tab,
                            Key.DirectionUp,
                            Key.DirectionDown,
                            Key.DirectionLeft,
                            Key.DirectionRight,
                            Key.Enter,
                            Key.NumPadEnter,
                            Key.Spacebar,
                            Key.Escape -> InputModality.keyboardMode = true
                            else -> Unit
                        }
                    }
                    false
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                            if (InputModality.keyboardMode) InputModality.keyboardMode = false
                        }
                    }
                },
        ) {
            val bannerText = errorMessage ?: noticeMessage
            if (bannerText != null) {
                ErrorBanner(
                    text = bannerText,
                    isError = errorMessage != null,
                    onDismiss = {
                        errorMessage = null
                        noticeMessage = null
                    },
                    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp),
                )
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                val current = document
                if (current == null) {
                    EmptyState(isOpening = isOpening, onOpen = pickDocument)
                } else {
                    key(documentEpoch) {
                        ReaderScreen(
                            document = current,
                            documentName = documentName,
                            isDirty = documentDirty,
                            onDocumentReplaced = onEditApplied,
                            onUndo = undoDocument,
                            onRedo = redoDocument,
                            onSave = saveDocument,
                            onOpenDocument = { requestOpenPicker() },
                            onCloseDocument = { requestCloseDocument() },
                            recentDocuments = recentDocuments,
                            onOpenRecent = { openRecentDocument(it) },
                            onSaveHandlerReady = { handler -> saveCurrent = handler },
                            encryptionRequest = encryptionRequest,
                            onEncryptRequested = { request ->
                                encryptionRequest = request
                                documentDirty = true
                            },
                        )
                    }
                }
                if (isOpening && current != null) {
                    Box(
                        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.08f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color.White,
                            shadowElevation = 6.dp,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(color = Accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(10.dp))
                                Text("正在准备文档…", fontSize = 12.5.sp, color = Ink)
                            }
                        }
                    }
                }
            }
        }
        if (showUnsavedOpen) {
            val purpose = unsavedPurpose
            val message = when (purpose) {
                UnsavedPurpose.OpenOther ->
                    "当前文档有未保存的修改。可以先保存再继续打开其他文档，也可以放弃修改直接继续。"
                UnsavedPurpose.CloseDocument ->
                    "当前文档有未保存的修改。可以先保存再关闭当前文档，也可以放弃修改直接关闭。"
                UnsavedPurpose.OpenDropped ->
                    "当前文档有未保存的修改。可以先保存再打开拖入的文档，也可以放弃修改直接打开。"
            }
            DialogShell(
                title = "当前文档尚未保存",
                onDismiss = {
                    showUnsavedOpen = false
                    pendingOpenAction = null
                },
                width = 470.dp,
                footer = {
                    AppButton("取消", {
                        showUnsavedOpen = false
                        pendingOpenAction = null
                    })
                    AppButton("不保存并继续", {
                        showUnsavedOpen = false
                        val next = pendingOpenAction
                        pendingOpenAction = null
                        next?.invoke()
                    }, style = AppButtonStyle.Danger)
                    AppButton("保存并继续", {
                        showUnsavedOpen = false
                        val handler = saveCurrent
                        if (handler != null) {
                            handler()
                        } else {
                            val next = pendingOpenAction
                            pendingOpenAction = null
                            noticeMessage = "当前文档没有可用的保存入口，已取消本次操作。"
                            next?.invoke()
                        }
                    }, style = AppButtonStyle.Primary)
                },
            ) {
                InfoCard(message, tone = WarningTone)
            }
        }
        pendingPassword?.let { protected ->
            var passwordInput by remember(protected) { mutableStateOf("") }
            val submitPassword = {
                if (passwordInput.isBlank()) {
                    passwordError = "请输入打开密码。"
                } else {
                    openProtectedWithPassword(protected, passwordInput)
                }
            }
            DialogShell(
                title = "需要打开密码",
                onDismiss = {
                    if (!isOpening) {
                        pendingPassword = null
                        passwordError = null
                    }
                },
                width = 430.dp,
                busy = isOpening,
                footer = {
                    AppButton("取消", {
                        pendingPassword = null
                        passwordError = null
                    }, enabled = !isOpening)
                    AppButton(
                        text = if (isOpening) "正在打开…" else "打开",
                        onClick = submitPassword,
                        style = AppButtonStyle.Primary,
                        enabled = !isOpening,
                    )
                },
            ) {
                InfoCard("「${protected.displayName}」已加密，需要输入打开密码后才能打开。", tone = WarningTone)
                Spacer(Modifier.height(12.dp))
                FormField(
                    label = "打开密码",
                    value = passwordInput,
                    onValueChange = {
                        passwordInput = it
                        if (passwordError != null) passwordError = null
                    },
                    password = true,
                    enabled = !isOpening,
                    error = passwordError,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "密码只在本机用于解密文档，不会上传或保存。",
                    fontSize = 11.sp,
                    color = InkSoft,
                )
            }
        }
    }
}

@Composable
private fun EmptyState(isOpening: Boolean, onOpen: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize().background(PaperDeep)
            .verticalScroll(rememberScrollState()).padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = Color.White,
            border = androidx.compose.foundation.BorderStroke(1.dp, DividerColor),
            shadowElevation = 2.dp,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 500.dp).padding(horizontal = 40.dp, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BrandLogo(56.dp)
                Spacer(Modifier.height(13.dp))
                Text("PagesPDF", fontSize = 21.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "完全离线的 PDF 阅读与整理工具",
                    fontSize = 13.sp,
                    color = InkSoft,
                )
                Spacer(Modifier.height(22.dp))
                AppButton(
                    text = if (isOpening) "正在打开…" else "打开 PDF 文件",
                    onClick = onOpen,
                    style = AppButtonStyle.Primary,
                    enabled = !isOpening,
                    height = 36.dp,
                    leadingIcon = PdfIcon.Open,
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "也可以把 PDF 直接拖进窗口打开",
                    fontSize = 12.sp,
                    color = InkSoft,
                    textAlign = TextAlign.Center,
                    lineHeight = 18.sp,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "文档只在本机处理，不上传、无账号、无广告。",
                    fontSize = 12.sp,
                    color = InkSoft,
                    textAlign = TextAlign.Center,
                    lineHeight = 18.sp,
                )
            }
        }
    }
}

@Composable
private fun ErrorBanner(
    text: String,
    isError: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember(text) { mutableStateOf(false) }
    var canExpand by remember(text) { mutableStateOf(false) }
    val background = if (isError) DangerSoft else Color.White
    val border = if (isError) DangerBorder else DividerColor
    val foreground = if (isError) Seal else Ink
    Surface(
        modifier = modifier.widthIn(max = 620.dp),
        shape = RoundedCornerShape(6.dp),
        color = background,
        border = androidx.compose.foundation.BorderStroke(1.dp, border),
        shadowElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            PdfIcon(
                icon = if (isError) PdfIcon.Warning else PdfIcon.Check,
                tint = if (isError) Seal else Accent,
                size = 16.dp,
                modifier = Modifier.padding(top = 1.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = text,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = foreground,
                    maxLines = if (expanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { layout ->
                        if (!expanded) {
                            canExpand = layout.hasVisualOverflow || layout.didOverflowHeight
                        }
                    },
                )
                if (canExpand) {
                    Text(
                        text = if (expanded) "收起" else "展开全文",
                        fontSize = 11.sp,
                        color = Accent,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .padding(top = 3.dp)
                            .appClickable(onClick = { expanded = !expanded }, shape = RoundedCornerShape(3.dp))
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .appClickable(onClick = onDismiss, shape = RoundedCornerShape(4.dp)),
                contentAlignment = Alignment.Center,
            ) {
                PdfIcon(PdfIcon.Close, tint = if (isError) Seal else InkSoft, size = 13.dp, description = "关闭提示")
            }
        }
    }
}

@Composable
private fun DividerLine() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(DividerColor))
}

// ---------------------------------------------------------------------------
// Reader
// ---------------------------------------------------------------------------

private enum class ZoomMode(val label: String) {
    FitWidth("适合宽度"),
    FitPage("适合页面"),
    Actual("实际大小"),
    Percent("百分比"),
}

@Composable
private fun ReaderScreen(
    document: PdfDocument,
    documentName: String,
    isDirty: Boolean = false,
    onDocumentReplaced: (PdfDocument) -> Unit,
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
    onSave: (String, ByteArray) -> Unit,
    onOpenDocument: () -> Unit,
    onCloseDocument: () -> Unit = {},
    recentDocuments: List<RecentDocument> = emptyList(),
    onOpenRecent: (RecentDocument) -> Unit = {},
    onSaveHandlerReady: (() -> Unit) -> Unit = {},
    encryptionRequest: EncryptionRequest? = null,
    onEncryptRequested: (EncryptionRequest) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val pageCount = remember(document) { runCatching { document.pageCount }.getOrDefault(0) }
    val rememberReadingPosition = remember(document) { PagesPdfSettings.current.rememberPosition }
    val restoredPage = remember(document, documentName) {
        if (rememberReadingPosition) {
            loadPreference("lastPage:$documentName")?.toIntOrNull()?.coerceIn(0, (pageCount - 1).coerceAtLeast(0)) ?: 0
        } else {
            0
        }
    }
    var lastPage by remember { mutableStateOf(restoredPage) }
    var toast by remember { mutableStateOf<String?>(null) }
    var activeTool by remember { mutableStateOf<ToolDialog?>(null) }
    var showPageJump by remember { mutableStateOf(false) }
    var presentationMode by remember { mutableStateOf(false) }
    var searchRequest by remember { mutableStateOf(0) }
    // 导出类工具（TXT / HTML / DOCX）使用独立的保存回调：只写出文件，不改动当前文档名称与未保存状态。
    val saveExport = rememberSaveDocumentPicker(
        onError = { message -> toast = "导出失败：$message" },
    ) { saved ->
        if (saved != null) toast = "已导出：$saved"
    }
    LaunchedEffect(toast) {
        if (toast != null) {
            delay(2500)
            toast = null
        }
    }
    val controller = remember(document) {
        ReaderController(
            document = document,
            scope = scope,
            pageCount = pageCount,
            documentName = documentName,
            onDocumentReplaced = onDocumentReplaced,
            onSave = onSave,
            initialPage = lastPage,
            onNotice = { toast = it },
        )
    }
    LaunchedEffect(density.density) {
        controller.updateRenderBase(density.density * PT_TO_DP)
    }
    LaunchedEffect(controller, controller.pageIndex) {
        lastPage = controller.pageIndex
        if (PagesPdfSettings.current.rememberPosition) {
            savePreference("lastPage:$documentName", controller.pageIndex.toString())
        }
    }
    // 打开文档后的后台检查：签名验证与扫描件识别提示（完全离线，不阻塞阅读）。
    LaunchedEffect(document) {
        val settings = PagesPdfSettings.current
        if (settings.verifySignatureOnOpen) {
            val reports = withContext(Dispatchers.Default) {
                runCatching { document.signatures(nowUnix = 0L, anchorBytes = ByteArray(0)) }.getOrNull()
            }
            if (!reports.isNullOrEmpty()) {
                val invalid = reports.count { !it.valid }
                toast = if (invalid == 0) "文档包含 ${reports.size} 个数字签名，均为有效签名"
                else "检测到 $invalid 个无效数字签名，请在「保护 → 数字签名」中查看"
            }
        }
        val scan = withContext(Dispatchers.Default) { runCatching { document.scanReport() }.getOrNull() }
        if (scan != null && scan.needsOcrPages.isNotEmpty()) {
            toast = "检测到 ${scan.needsOcrPages.size} 页扫描件（无文字层），可在「转换 → OCR 识别」整篇识别后搜索复制"
        }
    }
    LaunchedEffect(controller, encryptionRequest) {
        controller.encryptionRequest = encryptionRequest
    }
    LaunchedEffect(controller, documentName) {
        controller.updateDocumentName(documentName)
    }
    LaunchedEffect(controller, isDirty) {
        controller.syncDirty(isDirty)
    }
    LaunchedEffect(controller) {
        onSaveHandlerReady { controller.saveAs() }
    }
    DisposableEffect(controller) {
        onDispose { controller.dispose() }
    }
    if (pageCount <= 0) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("这份文档没有可显示的页面", color = InkSoft, fontSize = 14.sp)
        }
        return
    }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    LaunchedEffect(presentationMode) {
        delay(60)
        runCatching { focusRequester.requestFocus() }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when {
                    event.key == Key.Escape && presentationMode -> {
                        presentationMode = false; true
                    }
                    event.isCtrlPressed && event.key == Key.Z && !event.isShiftPressed -> {
                        onUndo(); true
                    }
                    event.isCtrlPressed && (event.key == Key.Y || (event.key == Key.Z && event.isShiftPressed)) -> {
                        onRedo(); true
                    }
                    event.isCtrlPressed && event.key == Key.O -> {
                        onOpenDocument(); true
                    }
                    event.isCtrlPressed && event.key == Key.S -> {
                        controller.saveAs(); true
                    }
                    event.isCtrlPressed && event.key == Key.P -> {
                        activeTool = ToolDialog.Print; true
                    }
                    event.isCtrlPressed && event.key == Key.G -> {
                        showPageJump = true; true
                    }
                    event.isCtrlPressed && event.key == Key.F -> {
                        searchRequest += 1; true
                    }
                    event.isCtrlPressed && (event.key == Key.Zero || event.key == Key.NumPad0) -> {
                        controller.applyZoomMode(ZoomMode.FitPage); true
                    }
                    event.isCtrlPressed && (event.key == Key.Equals || event.key == Key.Plus || event.key == Key.NumPadAdd) -> {
                        controller.zoomIn(); true
                    }
                    event.isCtrlPressed && (event.key == Key.Minus || event.key == Key.NumPadSubtract) -> {
                        controller.zoomOut(); true
                    }
                    event.key == Key.PageDown -> {
                        controller.goTo(controller.pageIndex + 1); true
                    }
                    event.key == Key.PageUp -> {
                        controller.goTo(controller.pageIndex - 1); true
                    }
                    else -> false
                }
            },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            if (maxWidth >= 760.dp) {
                WideReader(
                    controller = controller,
                    documentName = documentName,
                    onOpenTool = { activeTool = it },
                    onPageJumpRequest = { showPageJump = true },
                    onOpenDocument = onOpenDocument,
                    onCloseDocument = onCloseDocument,
                    recentDocuments = recentDocuments,
                    onOpenRecent = onOpenRecent,
                    searchRequest = searchRequest,
                    onUndo = onUndo,
                    onRedo = onRedo,
                    presentationMode = presentationMode,
                    onPresentationModeChange = { presentationMode = it },
                )
            } else {
                CompactReader(
                    controller = controller,
                    documentName = documentName,
                    onOpenTool = { activeTool = it },
                    onPageJumpRequest = { showPageJump = true },
                    onOpenDocument = onOpenDocument,
                    onCloseDocument = onCloseDocument,
                )
            }
        }
        toast?.let { message ->
            ToastCard(message, Modifier.align(Alignment.BottomCenter).padding(bottom = 38.dp))
        }
        activeTool?.let { tool ->
            DocumentToolDialog(
                tool = tool,
                document = controller.document,
                pageCount = controller.pageCount,
                currentPage = controller.pageIndex,
                selectedPages = controller.selectedPages,
                documentName = controller.documentFileName,
                pageWidthPt = controller.pageWidthPt.takeIf { it > 0f },
                pageHeightPt = controller.pageHeightPt.takeIf { it > 0f },
                onDismiss = { activeTool = null },
                onApplied = { updated, message ->
                    activeTool = null
                    toast = message
                    controller.onDocumentReplacedCallback(updated)
                },
                onSave = saveExport,
                onGoToPage = { page ->
                    activeTool = null
                    controller.goTo(page)
                },
                onEncrypt = { request ->
                    activeTool = null
                    toast = "已设置加密：另存为时写入打开密码"
                    onEncryptRequested(request)
                },
            )
        }
        if (showPageJump) {
            PageJumpDialog(
                pageCount = controller.pageCount,
                currentPage = controller.pageIndex,
                onDismiss = { showPageJump = false },
                onGo = { page ->
                    showPageJump = false
                    controller.goTo(page)
                },
            )
        }
    }
}

@Composable
private fun PageJumpDialog(
    pageCount: Int,
    currentPage: Int,
    onDismiss: () -> Unit,
    onGo: (Int) -> Unit,
) {
    var input by remember { mutableStateOf((currentPage + 1).toString()) }
    val parsed = input.trim().toIntOrNull()
    val valid = parsed != null && parsed in 1..pageCount
    DialogShell(
        title = "跳转页面",
        onDismiss = onDismiss,
        width = 340.dp,
        footer = {
            AppButton("取消", onDismiss)
            AppButton(
                "跳转",
                onClick = { parsed?.let { onGo(it - 1) } },
                style = AppButtonStyle.Primary,
                enabled = valid,
            )
        },
    ) {
        FormField(
            label = "页码（1–$pageCount）",
            value = input,
            onValueChange = { input = it.filter { ch -> ch.isDigit() }.take(6) },
            placeholder = "输入页码",
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (parsed != null && !valid) "请输入 1 到 $pageCount 之间的页码" else "按 Ctrl+G 可随时打开此窗口。",
            fontSize = 11.sp,
            color = if (parsed != null && !valid) Seal else InkSoft,
        )
    }
}

@Stable
private class ReaderController(
    val document: PdfDocument,
    private val scope: CoroutineScope,
    val pageCount: Int,
    documentName: String,
    private val onDocumentReplaced: (PdfDocument) -> Unit,
    private val onSave: (String, ByteArray) -> Unit,
    initialPage: Int = 0,
    private val onNotice: (String) -> Unit = {},
) {
    var pageIndex by mutableStateOf(0)
        private set
    var selectedPages by mutableStateOf<Set<Int>>(emptySet())
        private set

    fun togglePageSelection(index: Int) {
        if (index !in 0 until pageCount) return
        selectedPages = if (index in selectedPages) selectedPages - index else selectedPages + index
    }

    fun clearPageSelection() {
        selectedPages = emptySet()
    }

    /** 缩略图拖拽排序：把 [from] 页移动到 [to] 页位置。 */
    fun movePage(from: Int, to: Int) {
        if (from == to || from !in 0 until pageCount || to !in 0 until pageCount) return
        val order = (0 until pageCount).toMutableList()
        val moved = order.removeAt(from)
        order.add(to, moved)
        scope.launch {
            val outcome = withContext(Dispatchers.Default) {
                runCatching { document.reordered(order) }
            }
            outcome.onSuccess { updated ->
                onDocumentReplaced(updated)
                onNotice("已将第 ${from + 1} 页移动到第 ${to + 1} 页")
            }.onFailure { failure ->
                onNotice("调整页序失败：${failure.message ?: failure}")
            }
        }
    }

    /** 待写入的加密设置；另存为时按此生成加密 PDF，预览本身保持可读。 */
    var encryptionRequest: EncryptionRequest? = null

    var documentName by mutableStateOf(documentName)
        private set
    var isDirty by mutableStateOf(false)
        private set

    val onDocumentReplacedCallback: (PdfDocument) -> Unit = onDocumentReplaced
    val documentFileName: String
        get() = documentName
    val saveDocumentCallback: (String, ByteArray) -> Unit
        get() = onSave

    private val initialSettings = PagesPdfSettings.current
    var pageColumns by mutableStateOf(if (initialSettings.pageLayout == "双页") 2 else 1)
        private set
    var zoom by mutableStateOf(initialZoomFromSettings(initialSettings.zoomRatio))
        private set
    var zoomMode by mutableStateOf(initialZoomModeFromSettings(initialSettings.zoomRatio))
        private set
    var pageWidthPt by mutableStateOf(0f)
        private set
    var pageHeightPt by mutableStateOf(0f)
        private set

    /** 文档各页显示尺寸（宽、高 pt，已包含旋转）。 */
    var pageSizes by mutableStateOf<List<Pair<Float, Float>>>(emptyList())
        private set

    data class ZoomAnchor(val page: Int, val fractionY: Float, val fractionX: Float)

    /** 缩放前捕获的视口锚点；PageCanvas 在缩放后消费它并恢复到同一阅读位置。 */
    var pendingAnchor by mutableStateOf<ZoomAnchor?>(null)
        private set
    private var viewportAnchor: ZoomAnchor? = null

    private var renderBase = PT_TO_DP
    private var viewportWidth = 0f
    private var viewportHeight = 0f
    private var pageSizeReady = false
    private var pageSizeJob: Job? = null

    val renderScale: Float
        get() = (zoom * renderBase).coerceIn(0.1f, 5.0f)

    /** 当前页尺寸；混合尺寸文档中每页单独取真实尺寸，避免强行拉伸。 */
    fun pageSize(index: Int): Pair<Float, Float> =
        pageSizes.getOrNull(index) ?: pageSizes.firstOrNull() ?: (595f to 842f)

    val fitsSinglePage: Boolean
        get() = zoomMode == ZoomMode.FitPage

    var text by mutableStateOf<String?>(null)
        private set
    var textLoading by mutableStateOf(false)
        private set
    var textError by mutableStateOf<String?>(null)
        private set

    var query by mutableStateOf("")
    var hits by mutableStateOf<List<SearchHit>>(emptyList())
        private set
    var searching by mutableStateOf(false)
        private set
    var hasSearched by mutableStateOf(false)
        private set
    var searchError by mutableStateOf<String?>(null)
        private set

    var outline by mutableStateOf<List<OutlineEntry>?>(null)
        private set
    var outlineError by mutableStateOf<String?>(null)
        private set

    var annotations by mutableStateOf<List<AnnotationItem>?>(null)
        private set
    var annotationsError by mutableStateOf<String?>(null)
        private set

    var pageLines by mutableStateOf<List<TextLineBox>?>(null)
        private set
    var linesPage by mutableStateOf(-1)
        private set
    var linesError by mutableStateOf<String?>(null)
        private set

    var annotating by mutableStateOf(false)
        private set
    var toolsBusy by mutableStateOf(false)
        private set

    private var outlineJob: Job? = null
    private var annotationsJob: Job? = null
    private var linesJob: Job? = null
    private var saveJob: Job? = null
    private var textJob: Job? = null
    private var searchJob: Job? = null

    init {
        if (pageCount > 0) {
            pageIndex = initialPage.coerceIn(0, pageCount - 1)
            loadPageSize()
        }
    }

    private fun loadPageSize() {
        pageSizeJob?.cancel()
        pageSizeJob = scope.launch {
            val sizes = withContext(Dispatchers.Default) {
                runCatching {
                    document.pageSizes().takeIf { it.isNotEmpty() }
                }.getOrNull() ?: runCatching {
                    val bitmap = decodeImageBitmap(document.render(0, 0.25f))
                    if (bitmap != null && bitmap.width > 0 && bitmap.height > 0) {
                        listOf(bitmap.width / 0.25f to bitmap.height / 0.25f)
                    } else {
                        null
                    }
                }.getOrNull() ?: listOf(595f to 842f)
            }
            pageSizes = sizes
            pageSizeReady = true
            syncCurrentPageSize()
            applyFit()
        }
    }

    private fun syncCurrentPageSize() {
        val size = pageSize(pageIndex)
        pageWidthPt = size.first
        pageHeightPt = size.second
    }

    fun updateDocumentName(name: String) {
        val cleaned = name.trim()
        if (cleaned.isNotBlank() && cleaned != documentName) documentName = cleaned
    }

    fun syncDirty(dirty: Boolean) {
        isDirty = dirty
    }

    fun reportViewportAnchor(page: Int, fractionY: Float, fractionX: Float) {
        val target = page.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        viewportAnchor = ZoomAnchor(target, fractionY.coerceIn(0f, 1f), fractionX.coerceIn(0f, 1f))
    }

    fun consumePendingAnchor() {
        pendingAnchor = null
    }

    private fun captureAnchor(): ZoomAnchor? {
        val anchor = viewportAnchor ?: if (pageCount > 0) {
            ZoomAnchor(pageIndex.coerceIn(0, pageCount - 1), 0.5f, 0f)
        } else {
            null
        }
        return anchor
    }

    private fun applyZoomValue(newMode: ZoomMode, newZoom: Float, anchor: ZoomAnchor?) {
        zoomMode = newMode
        zoom = newZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (anchor != null) pendingAnchor = anchor
    }

    fun updateRenderBase(base: Float) {
        renderBase = base.coerceIn(0.5f, 4f)
    }

    fun updateViewport(widthDp: Float, heightDp: Float) {
        viewportWidth = widthDp
        viewportHeight = heightDp
        applyFit()
    }

    fun updatePageColumns(columns: Int) {
        val target = columns.coerceIn(1, 2)
        if (target != pageColumns) {
            pageColumns = target
            applyFit()
        }
    }

    private fun applyFit() {
        if (!pageSizeReady || viewportWidth <= 0f || viewportHeight <= 0f) return
        when (zoomMode) {
            ZoomMode.FitPage, ZoomMode.FitWidth -> {
                val anchor = captureAnchor()
                val availableW = ((viewportWidth - 48f) / pageColumns - 14f).coerceAtLeast(120f)
                val availableH = (viewportHeight - 48f).coerceAtLeast(120f)
                val current = pageSize(pageIndex)
                val widthZoom = availableW / (current.first * PT_TO_DP)
                val heightZoom = availableH / (current.second * PT_TO_DP)
                val fit = if (zoomMode == ZoomMode.FitPage) minOf(widthZoom, heightZoom) else widthZoom
                applyZoomValue(zoomMode, fit, anchor)
            }
            ZoomMode.Actual -> applyZoomValue(ZoomMode.Actual, 1f, captureAnchor())
            ZoomMode.Percent -> Unit
        }
    }

    fun goTo(index: Int) {
        val target = index.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        if (target != pageIndex) {
            pageIndex = target
            syncCurrentPageSize()
            refitForCurrentPage()
        }
    }

    fun setVisiblePage(index: Int) {
        val target = index.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        if (target != pageIndex) {
            pageIndex = target
            syncCurrentPageSize()
            refitForCurrentPage()
        }
    }

    /** 适合页面/适合宽度模式下切换页面后，按新页面真实尺寸重新计算缩放，避免横竖混排页偏小。 */
    private fun refitForCurrentPage() {
        if (!pageSizeReady || viewportWidth <= 0f || viewportHeight <= 0f) return
        if (zoomMode != ZoomMode.FitPage && zoomMode != ZoomMode.FitWidth) return
        val availableW = ((viewportWidth - 48f) / pageColumns - 14f).coerceAtLeast(120f)
        val availableH = (viewportHeight - 48f).coerceAtLeast(120f)
        val current = pageSize(pageIndex)
        val widthZoom = availableW / (current.first * PT_TO_DP)
        val heightZoom = availableH / (current.second * PT_TO_DP)
        val fit = if (zoomMode == ZoomMode.FitPage) minOf(widthZoom, heightZoom) else widthZoom
        zoom = fit.coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    fun applyZoomMode(mode: ZoomMode) {
        val anchor = captureAnchor()
        if (mode == ZoomMode.Actual) {
            applyZoomValue(ZoomMode.Actual, 1f, anchor)
            return
        }
        if (mode == ZoomMode.Percent) {
            zoomMode = ZoomMode.Percent
            return
        }
        zoomMode = mode
        applyFitWithAnchor(anchor)
    }

    private fun applyFitWithAnchor(anchor: ZoomAnchor?) {
        if (!pageSizeReady || viewportWidth <= 0f || viewportHeight <= 0f) return
        if (zoomMode == ZoomMode.FitPage || zoomMode == ZoomMode.FitWidth) {
            val availableW = ((viewportWidth - 48f) / pageColumns - 14f).coerceAtLeast(120f)
            val availableH = (viewportHeight - 48f).coerceAtLeast(120f)
            val current = pageSize(pageIndex)
            val widthZoom = availableW / (current.first * PT_TO_DP)
            val heightZoom = availableH / (current.second * PT_TO_DP)
            val fit = if (zoomMode == ZoomMode.FitPage) minOf(widthZoom, heightZoom) else widthZoom
            applyZoomValue(zoomMode, fit, anchor)
        }
    }

    fun setPercent(percent: Int) {
        val anchor = captureAnchor()
        applyZoomValue(ZoomMode.Percent, percent / 100f, anchor)
    }

    fun zoomIn() {
        val base = if (zoomMode == ZoomMode.Actual) 1f else zoom
        val anchor = captureAnchor()
        applyZoomValue(ZoomMode.Percent, base * 1.15f, anchor)
    }

    fun zoomOut() {
        val base = if (zoomMode == ZoomMode.Actual) 1f else zoom
        val anchor = captureAnchor()
        applyZoomValue(ZoomMode.Percent, base / 1.15f, anchor)
    }

    /** 底部缩放滑块连续拖动：实时更新缩放百分比，不反复触发锚点跳动。 */
    fun setZoomFromSlider(value: Float) {
        zoomMode = ZoomMode.Percent
        zoom = value.coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    fun zoomLabel(): String = when (zoomMode) {
        ZoomMode.FitWidth -> "适合宽度"
        ZoomMode.FitPage -> "适合页面"
        ZoomMode.Actual -> "实际大小"
        ZoomMode.Percent -> "${(zoom * 100f).roundToInt()}%"
    }

    fun announce(message: String) = onNotice(message)

    fun ensureText() {
        if (text != null || textLoading) return
        textLoading = true
        textError = null
        textJob = scope.launch {
            try {
                text = withContext(Dispatchers.Default) {
                    val plain = document.extractText()
                    if (plain.isNotBlank()) {
                        plain
                    } else {
                        // 扫描件自动回退：对无文字层的页面做一次较轻量的离线 OCR，供文本面板直接查看。
                        val scannedPages = runCatching { document.scanReport().needsOcrPages }.getOrDefault(emptyList()).take(50)
                        val ocr = if (scannedPages.isEmpty()) emptyList() else runCatching {
                            document.ocrText(scannedPages, 200.0, "zh-cn", 0.5)
                        }.getOrDefault(emptyList())
                        if (ocr.isEmpty()) plain else ocr.groupBy { it.pageIndex }.toSortedMap().entries.joinToString("\n\n") { (page, lines) ->
                            "—— 第 ${page + 1} 页（OCR 自动识别）——\n" + lines.joinToString("\n") { it.text }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                textError = failure.message ?: failure.toString()
            } finally {
                textLoading = false
            }
        }
    }

    fun retryText() {
        textError = null
        ensureText()
    }

    fun submitSearch() {
        val term = query.trim()
        searchJob?.cancel()
        if (term.isEmpty()) {
            hits = emptyList()
            hasSearched = true
            searchError = null
            searching = false
            return
        }
        searching = true
        searchError = null
        searchJob = scope.launch {
            try {
                hits = withContext(Dispatchers.Default) {
                    val direct = document.search(term)
                    if (direct.isNotEmpty()) {
                        direct
                    } else {
                        // 扫描件自动回退：对无文字层页面做离线 OCR 后按关键词过滤，让扫描件也能直接搜索。
                        val scannedPages = runCatching { document.scanReport().needsOcrPages }.getOrDefault(emptyList()).take(50)
                        if (scannedPages.isEmpty()) {
                            direct
                        } else {
                            runCatching {
                                document.ocrText(scannedPages, 200.0, "zh-cn", 0.45)
                                    .filter { it.text.contains(term, ignoreCase = true) }
                                    .map { SearchHit(it.pageIndex, it.text) }
                            }.getOrDefault(direct)
                        }
                    }
                }
                hasSearched = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                hits = emptyList()
                hasSearched = true
                searchError = failure.message ?: failure.toString()
            } finally {
                searching = false
            }
        }
    }

    fun ensureOutline() {
        if (outline != null || outlineJob?.isActive == true) return
        outlineError = null
        outlineJob = scope.launch {
            try {
                outline = withContext(Dispatchers.Default) { document.outline() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                outlineError = failure.message ?: failure.toString()
            }
        }
    }

    fun refreshAnnotations() {
        annotationsJob?.cancel()
        annotationsError = null
        annotationsJob = scope.launch {
            try {
                annotations = withContext(Dispatchers.Default) { document.annotations() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                annotations = emptyList()
                annotationsError = failure.message ?: failure.toString()
            }
        }
    }

    fun ensurePageLines() {
        if (linesPage == pageIndex && (pageLines != null || linesJob?.isActive == true)) return
        linesJob?.cancel()
        val target = pageIndex
        linesPage = target
        linesError = null
        pageLines = null
        linesJob = scope.launch {
            try {
                val loaded = withContext(Dispatchers.Default) { document.pageLines(target) }
                if (target == linesPage) pageLines = loaded
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                if (target == linesPage) linesError = failure.message ?: failure.toString()
            }
        }
    }

    fun requestAnnotation(kind: String, line: TextLineBox, comment: String) {
        if (annotating) return
        annotating = true
        val page = pageIndex
        val bounds = when (kind) {
            "note" -> floatArrayOf(line.x1 + 6f, line.y0, line.x1 + 30f, line.y1)
            else -> floatArrayOf(line.x0, line.y0, line.x1, line.y1)
        }
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.Default) {
                    document.withAnnotation(page, kind, bounds[0], bounds[1], bounds[2], bounds[3], comment)
                }
            }
            result.onSuccess { updated ->
                onNotice("已添加批注")
                onDocumentReplaced(updated)
            }.onFailure { failure ->
                onNotice("添加批注失败：${failure.message ?: failure}")
            }
            annotating = false
        }
    }

    fun annotationAction(label: String, operation: () -> PdfDocument) {
        if (toolsBusy) return
        toolsBusy = true
        scope.launch {
            val result = runCatching { withContext(Dispatchers.Default) { operation() } }
            result.onSuccess { updated ->
                onNotice("$label 完成")
                onDocumentReplaced(updated)
            }.onFailure { failure ->
                if (failure is CancellationException) throw failure
                onNotice("$label 失败：${failure.message ?: failure}")
            }
            toolsBusy = false
        }
    }

    fun exportAnnotations() {
        val items = annotations.orEmpty()
        if (items.isEmpty()) {
            onNotice("当前文档没有可导出的批注")
            return
        }
        val stateLabel = mapOf(
            "Accepted" to "已通过", "Rejected" to "已退回", "Completed" to "已完成",
            "Cancelled" to "已取消", "Marked" to "已标记", "Unmarked" to "未标记", "None" to "无",
        )
        val lines = buildList {
            add("文档：${documentName.ifBlank { "未命名.pdf" }}")
            add("批注总数：${items.size}")
            add("")
            items.forEachIndexed { index, item ->
                add("${index + 1}. 第 ${item.pageIndex + 1} 页 · ${annotationLabel(item.subtype)}${if (item.hidden) " · 已隐藏" else ""}")
                if (item.state.isNotBlank()) add("   状态：${stateLabel[item.state] ?: item.state}")
                if (item.replyTo.isNotBlank()) add("   回复批注：${item.replyTo}")
                add("   内容：${item.contents.ifBlank { "（无文字）" }}")
                add("")
            }
        }
        val base = documentName.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.')
        onSave("${base.ifBlank { "PagesPDF" }}-批注.txt", lines.joinToString("\n").toByteArray(Charsets.UTF_8))
    }
    fun runPageOperation(label: String, operation: () -> PdfDocument) {
        if (toolsBusy) return
        toolsBusy = true
        scope.launch {
            val result = runCatching { withContext(Dispatchers.Default) { operation() } }
            result.onSuccess { updated ->
                onNotice("$label 完成")
                onDocumentReplaced(updated)
            }.onFailure { failure ->
                if (failure is CancellationException) throw failure
                onNotice("$label 失败：${failure.message ?: failure}")
            }
            toolsBusy = false
        }
    }

    fun saveAs() {
        if (saveJob?.isActive == true) return
        saveJob = scope.launch {
            val result = runCatching {
                withContext(Dispatchers.Default) {
                    val request = encryptionRequest
                    if (request == null) {
                        document.bytes()
                    } else {
                        val encrypted = document.encrypted(
                            userPassword = request.userPassword,
                            ownerPassword = request.ownerPassword,
                            policy = request.policy,
                        )
                        try {
                            encrypted.bytes()
                        } finally {
                            runCatching { encrypted.close() }
                        }
                    }
                }
            }
            result.onSuccess { bytes ->
                val base = documentName.substringAfterLast('/').substringAfterLast('\\')
                val stem = base.removeSuffix(".pdf").removeSuffix(".PDF").ifBlank { "document" }
                val suffix = when {
                    encryptionRequest != null -> "-已加密"
                    isDirty -> "-已编辑"
                    else -> "-副本"
                }
                val suggested = "$stem$suffix.pdf"
                onSave(suggested, bytes)
            }.onFailure { failure ->
                onNotice("读取文档失败：${failure.message ?: failure}")
            }
        }
    }

    fun dispose() {
        outlineJob?.cancel()
        annotationsJob?.cancel()
        linesJob?.cancel()
        saveJob?.cancel()
        pageSizeJob?.cancel()
        textJob?.cancel()
        searchJob?.cancel()
        runCatching { document.close() }
    }

    companion object {
        const val MIN_ZOOM = 0.25f
        const val MAX_ZOOM = 4.0f
    }
}

@Composable
private fun WideReader(
    controller: ReaderController,
    documentName: String,
    onOpenTool: (ToolDialog) -> Unit,
    onPageJumpRequest: () -> Unit,
    onOpenDocument: () -> Unit,
    onCloseDocument: () -> Unit = {},
    recentDocuments: List<RecentDocument> = emptyList(),
    onOpenRecent: (RecentDocument) -> Unit = {},
    searchRequest: Int = 0,
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
    presentationMode: Boolean = false,
    onPresentationModeChange: (Boolean) -> Unit = {},
) {
    var ribbonTab by remember { mutableStateOf(RibbonTab.Start) }
    var sideTab by remember { mutableStateOf(SidePanel.Pages) }
    var sidebarVisible by remember { mutableStateOf(true) }
    var handTool by remember { mutableStateOf(PagesPdfSettings.current.cursorType == "手型工具") }
    var fileBackstageOpen by remember { mutableStateOf(false) }
    var autoScroll by remember { mutableStateOf(false) }
    if (presentationMode) {
        val presentationFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            delay(60)
            runCatching { presentationFocus.requestFocus() }
        }
        Box(
            Modifier.fillMaxSize().background(Color.Black)
                .focusRequester(presentationFocus)
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                        onPresentationModeChange(false)
                        autoScroll = false
                        true
                    } else {
                        false
                    }
                },
        ) {
            PageCanvas(
                controller,
                Modifier.fillMaxSize(),
                panWithHand = true,
                autoScroll = autoScroll,
                presentation = true,
            )
            Row(
                modifier = Modifier.align(Alignment.TopEnd).padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppButton(
                    text = if (autoScroll) "停止自动滚动" else "自动滚动",
                    onClick = { autoScroll = !autoScroll },
                    style = AppButtonStyle.Ghost,
                    height = 30.dp,
                )
                AppButton(
                    text = "退出演示 (Esc)",
                    onClick = { onPresentationModeChange(false); autoScroll = false },
                    height = 30.dp,
                )
            }
        }
        return
    }
    LaunchedEffect(searchRequest) {
        if (searchRequest > 0) {
            fileBackstageOpen = false
            sideTab = SidePanel.Search
            sidebarVisible = true
        }
    }
    Column(Modifier.fillMaxSize().background(Panel)) {
        DocumentTabStrip(
            documentName = documentName,
            dirty = controller.isDirty,
            onOpenDocument = onOpenDocument,
            onCloseDocument = onCloseDocument,
        )
        if (fileBackstageOpen) {
            FileBackstagePanel(
                controller = controller,
                documentName = documentName,
                recentDocuments = recentDocuments,
                onDismiss = { fileBackstageOpen = false },
                onOpenDocument = {
                    fileBackstageOpen = false
                    onOpenDocument()
                },
                onOpenTool = { tool ->
                    fileBackstageOpen = false
                    onOpenTool(tool)
                },
                onOpenConvert = {
                    fileBackstageOpen = false
                    ribbonTab = RibbonTab.Convert
                },
                onCloseDocument = {
                    fileBackstageOpen = false
                    onCloseDocument()
                },
                onOpenRecent = { recent ->
                    fileBackstageOpen = false
                    onOpenRecent(recent)
                },
            )
        } else {
            RibbonBar(
                controller = controller,
                ribbonTab = ribbonTab,
                onRibbonTabChange = { ribbonTab = it },
                handTool = handTool,
                onHandToolChange = { handTool = it },
                sideTab = sideTab,
                onSideTabChange = {
                    sideTab = it
                    sidebarVisible = true
                },
                sidebarVisible = sidebarVisible,
                onToggleSidebar = { sidebarVisible = !sidebarVisible },
                onOpenTool = onOpenTool,
                onPageJumpRequest = onPageJumpRequest,
                onOpenDocument = onOpenDocument,
                onCloseDocument = onCloseDocument,
                onOpenFileMenu = { fileBackstageOpen = true },
                autoScroll = autoScroll,
                onAutoScrollChange = { autoScroll = it },
                onPresentation = {
                    onPresentationModeChange(true)
                    handTool = true
                    controller.applyZoomMode(ZoomMode.FitPage)
                },
                onUndo = onUndo,
                onRedo = onRedo,
            )
            DividerLine()
            Row(Modifier.fillMaxWidth().weight(1f)) {
                if (sidebarVisible) {
                    LeftNavigation(
                        controller = controller,
                        sideTab = sideTab,
                        onSideTabChange = { sideTab = it },
                        onClose = { sidebarVisible = false },
                        modifier = Modifier.width(292.dp).fillMaxHeight(),
                    )
                    Box(Modifier.width(1.dp).fillMaxHeight().background(DividerColor))
                }
                PageCanvas(controller, Modifier.weight(1f).fillMaxHeight(), panWithHand = handTool, autoScroll = autoScroll)
            }
            DividerLine()
            StatusBar(
                controller = controller,
                sidebarVisible = sidebarVisible,
                onToggleSidebar = { sidebarVisible = !sidebarVisible },
                onPageClick = onPageJumpRequest,
            )
        }
    }
}

/** 顶部文档标签栏：深色底栏 + 品牌标签 + 当前文档标签 + 新建/打开按钮。 */
@Composable
private fun DocumentTabStrip(
    documentName: String,
    dirty: Boolean,
    onOpenDocument: () -> Unit,
    onCloseDocument: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(36.dp).background(Color(0xFF2D3036)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.fillMaxHeight().background(Accent).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BrandLogo(18.dp)
            Spacer(Modifier.width(6.dp))
            Text("PagesPDF", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
        }
        Spacer(Modifier.width(2.dp))
        Row(
            modifier = Modifier.height(36.dp).widthIn(min = 170.dp, max = 320.dp).background(Color(0xFFF4F5F7))
                .padding(start = 10.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BrandLogo(16.dp)
            Spacer(Modifier.width(7.dp))
            Text(
                text = documentName.substringAfterLast('/').substringAfterLast('\\').ifBlank { "未命名.pdf" },
                fontSize = 12.5.sp,
                color = Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (dirty) {
                Spacer(Modifier.width(2.dp))
                Text("*", fontSize = 12.5.sp, color = Accent, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.width(4.dp))
            AppTooltip("关闭文档") {
                Box(
                    modifier = Modifier.size(28.dp)
                        .appClickable(onClick = onCloseDocument, shape = RoundedCornerShape(4.dp), hoverColor = Color(0xFFE5E8EC)),
                    contentAlignment = Alignment.Center,
                ) {
                    PdfIcon(PdfIcon.Close, tint = InkSoft, size = 13.dp, description = "关闭文档")
                }
            }
        }
        Spacer(Modifier.width(4.dp))
        AppTooltip("打开 PDF（Ctrl+O）") {
            Box(
                modifier = Modifier.size(28.dp)
                    .appClickable(onClick = onOpenDocument, shape = RoundedCornerShape(4.dp), hoverColor = Color(0xFF3C4048)),
                contentAlignment = Alignment.Center,
            ) {
                PdfIcon(PdfIcon.Plus, tint = Color(0xFFD5D8DD), size = 15.dp, description = "打开 PDF")
            }
        }
    }
}

/** 金山式「文件」后台面板：左侧纵向菜单栏 + 右侧最近使用文档列表。 */
@Composable
private fun FileBackstagePanel(
    controller: ReaderController,
    documentName: String,
    recentDocuments: List<RecentDocument>,
    onDismiss: () -> Unit,
    onOpenDocument: () -> Unit,
    onOpenTool: (ToolDialog) -> Unit,
    onOpenConvert: () -> Unit,
    onCloseDocument: () -> Unit,
    onOpenRecent: (RecentDocument) -> Unit,
) {
    Row(Modifier.fillMaxSize().background(Color(0xFFFBFBFC))) {
        Column(
            modifier = Modifier.width(204.dp).fillMaxHeight().background(Color(0xFFF1F3F5))
                .padding(top = 6.dp, bottom = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().height(46.dp).padding(start = 18.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("文件", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f))
                AppTooltip("返回文档") {
                    Box(
                        modifier = Modifier.size(28.dp)
                            .appClickable(onClick = onDismiss, shape = RoundedCornerShape(4.dp), hoverColor = Color(0xFFE3E6EA)),
                        contentAlignment = Alignment.Center,
                    ) {
                        PdfIcon(PdfIcon.Close, tint = InkSoft, size = 13.dp, description = "返回文档")
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            BackstageMenuItem("打开(O)", PdfIcon.Open) { onOpenDocument() }
            BackstageMenuItem("保存(S)", PdfIcon.Save, enabled = controller.isDirty) { controller.saveAs() }
            BackstageMenuItem("另存为(E)", PdfIcon.Save) { controller.saveAs() }
            BackstageMenuDivider()
            BackstageMenuItem("减小 PDF 大小", PdfIcon.Compress) { onOpenTool(ToolDialog.Compress) }
            BackstageMenuItem("打印(P)", PdfIcon.Print) { onOpenTool(ToolDialog.Print) }
            BackstageMenuItem("导出 PDF 为", PdfIcon.ImagesToPdf, trailingChevron = true) { onOpenConvert() }
            BackstageMenuDivider()
            BackstageMenuItem("文档属性(I)", PdfIcon.Info) { onOpenTool(ToolDialog.Properties) }
            BackstageMenuItem("设置(C)", PdfIcon.Wrench) { onOpenTool(ToolDialog.Settings) }
            BackstageMenuItem("帮助(H)", PdfIcon.About) { onOpenTool(ToolDialog.About) }
            Spacer(Modifier.weight(1f))
            BackstageMenuDivider()
            BackstageMenuItem("关闭当前文档", PdfIcon.Close) { onCloseDocument() }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(DividerColor))
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Row(
                modifier = Modifier.fillMaxWidth().height(50.dp).padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("最近使用", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f))
                Text("本地文档 · 仅保存在本机", fontSize = 11.sp, color = InkSoft)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(DividerSoft))
            if (recentDocuments.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("暂无最近使用文档", fontSize = 12.sp, color = InkSoft)
                }
            } else {
                val listState = rememberLazyListState()
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        items(recentDocuments) { recent ->
                            BackstageRecentRow(
                                recent = recent,
                                current = recent.name == documentName.substringAfterLast('/').substringAfterLast('\\'),
                                onClick = { onOpenRecent(recent) },
                            )
                        }
                    }
                    PlatformLazyVerticalScrollbar(
                        state = listState,
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun BackstageMenuItem(
    label: String,
    icon: PdfIcon,
    enabled: Boolean = true,
    trailingChevron: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(40.dp)
            .appClickable(
                onClick = onClick,
                enabled = enabled,
                shape = RoundedCornerShape(0.dp),
                hoverColor = Color(0xFFE3E6EA),
                pressedColor = Color(0xFFDCE0E5),
            )
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PdfIcon(icon, tint = if (enabled) InkSoft else InkFaint.copy(alpha = 0.55f), size = 17.dp, description = label)
        Spacer(Modifier.width(11.dp))
        Text(
            text = label,
            fontSize = 12.5.sp,
            color = if (enabled) Ink else InkFaint.copy(alpha = 0.55f),
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        if (trailingChevron) {
            PdfIcon(PdfIcon.ChevronRight, tint = InkSoft, size = 12.dp, description = "更多")
        }
    }
}

@Composable
private fun BackstageMenuDivider() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).height(1.dp).background(DividerSoft))
}

@Composable
private fun BackstageRecentRow(
    recent: RecentDocument,
    current: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(62.dp)
            .appClickable(onClick = onClick, shape = RoundedCornerShape(0.dp), hoverColor = Color(0xFFF0F4F8))
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(34.dp).clip(RoundedCornerShape(4.dp)).background(Color.White)
                .border(1.dp, DividerColor, RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center,
        ) {
            BrandLogo(24.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = recent.name,
                    fontSize = 12.5.sp,
                    color = Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (current) {
                    Spacer(Modifier.width(7.dp))
                    Box(
                        modifier = Modifier.clip(RoundedCornerShape(3.dp)).background(AccentSoft)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    ) {
                        Text("当前文档", fontSize = 9.5.sp, color = Accent, fontWeight = FontWeight.Medium)
                    }
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = recent.path.ifBlank { "本地文件 · 未记录完整路径" },
                fontSize = 10.5.sp,
                color = InkSoft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(12.dp))
        Text("今天", fontSize = 10.5.sp, color = InkSoft)
    }
}

/** 功能区最左侧固定的「手型 / 选择」工具栏，与金山一致的上下两行布局。 */
@Composable
private fun RibbonToolModeRail(handTool: Boolean, onHandToolChange: (Boolean) -> Unit) {
    Column(
        modifier = Modifier.width(48.dp).fillMaxHeight().background(RibbonSurface)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        RibbonToolModeButton("手型", PdfIcon.Hand, selected = handTool) { onHandToolChange(true) }
        RibbonToolModeButton("选择", PdfIcon.Select, selected = !handTool) { onHandToolChange(false) }
    }
    Box(Modifier.width(1.dp).fillMaxHeight().background(DividerColor))
}

@Composable
private fun RibbonToolModeButton(label: String, icon: PdfIcon, selected: Boolean, onClick: () -> Unit) {
    AppTooltip(if (label == "手型") "手型（拖动平移页面）" else "选择") {
        Column(
            modifier = Modifier.width(42.dp).height(28.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(if (selected) Color(0xFFECEEF1) else Color.Transparent)
                .appClickable(
                    onClick = onClick,
                    shape = RoundedCornerShape(4.dp),
                    selected = selected,
                    selectedColor = Color(0xFFECEEF1),
                    baseColor = Color.Transparent,
                    hoverColor = Hover,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            PdfIcon(icon, tint = if (selected) Ink else InkSoft, size = 15.dp, description = label)
            Text(label, fontSize = 9.5.sp, lineHeight = 11.sp, color = if (selected) Ink else InkSoft, maxLines = 1)
        }
    }
}

private enum class RibbonTab(val label: String) {
    Start("开始"),
    Insert("插入"),
    Annot("批注"),
    Edit("编辑"),
    Pages("页面"),
    Protect("保护"),
    Convert("转换"),
    Aux("辅助工具"),
}

private enum class SidePanel(val label: String, val icon: PdfIcon) {
    Pages("页面", PdfIcon.Pages),
    Outline("书签", PdfIcon.Outline),
    Annot("批注", PdfIcon.Annot),
    Search("搜索", PdfIcon.Search),
    Text("文本", PdfIcon.Text),
}

@Composable
private fun TopQuickAction(label: String, icon: PdfIcon, onClick: () -> Unit) {
    AppTooltip(label) {
        Box(
            modifier = Modifier.size(28.dp)
                .appClickable(onClick = onClick, shape = RoundedCornerShape(4.dp), hoverColor = Hover),
            contentAlignment = Alignment.Center,
        ) {
            PdfIcon(icon, tint = InkSoft, size = 16.dp, description = label)
        }
    }
}

@Composable
private fun RibbonBar(
    controller: ReaderController,
    ribbonTab: RibbonTab,
    onRibbonTabChange: (RibbonTab) -> Unit,
    handTool: Boolean = false,
    onHandToolChange: (Boolean) -> Unit = {},
    sideTab: SidePanel,
    onSideTabChange: (SidePanel) -> Unit,
    sidebarVisible: Boolean,
    onToggleSidebar: () -> Unit,
    onOpenTool: (ToolDialog) -> Unit,
    onPageJumpRequest: () -> Unit,
    onOpenDocument: () -> Unit,
    onCloseDocument: () -> Unit = {},
    onOpenFileMenu: () -> Unit = {},
    autoScroll: Boolean = false,
    onAutoScrollChange: (Boolean) -> Unit = {},
    onPresentation: () -> Unit = {},
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
) {
    val pageIndex = controller.pageIndex
    val pageCount = controller.pageCount
    val busy = controller.toolsBusy
    var confirmDeletePage by remember { mutableStateOf(false) }

    fun openSide(panel: SidePanel) {
        if (sidebarVisible && sideTab == panel) onToggleSidebar() else onSideTabChange(panel)
    }

    Column(Modifier.fillMaxWidth().background(Panel)) {
        Row(
            modifier = Modifier.fillMaxWidth().height(38.dp).padding(start = 6.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.height(30.dp)
                    .appClickable(
                        onClick = onOpenFileMenu,
                        shape = RoundedCornerShape(4.dp),
                        hoverColor = Hover,
                    )
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PdfIcon(PdfIcon.Menu, tint = InkSoft, size = 16.dp, description = "文件")
                Spacer(Modifier.width(4.dp))
                Text("文件", fontSize = 12.5.sp, color = Ink, fontWeight = FontWeight.Medium)
            }
            TopQuickAction("打开 PDF", PdfIcon.Open, onOpenDocument)
            TopQuickAction("另存为", PdfIcon.Save, { controller.saveAs() })
            TopQuickAction("打印", PdfIcon.Print, { onOpenTool(ToolDialog.Print) })
            Spacer(Modifier.width(2.dp))
            Box(Modifier.width(1.dp).height(18.dp).background(DividerColor))
            Spacer(Modifier.width(6.dp))
            Row(
                modifier = Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                RibbonTab.entries.forEach { tab ->
                    val selected = tab == ribbonTab
                    Box(
                        modifier = Modifier.height(26.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(if (selected) Accent else Color.Transparent)
                            .appClickable(
                                onClick = { onRibbonTabChange(tab) },
                                shape = RoundedCornerShape(13.dp),
                                baseColor = if (selected) Accent else Color.Transparent,
                                hoverColor = if (selected) Accent else Hover,
                            )
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = tab.label,
                            fontSize = 12.5.sp,
                            lineHeight = 16.sp,
                            color = if (selected) Color.White else Ink,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(DividerColor))
        key(ribbonTab) {
            val scroll = rememberScrollState()
            val scrollScope = rememberCoroutineScope()
            val canScrollLeft by remember { derivedStateOf { scroll.value > 0 } }
            val canScrollRight by remember { derivedStateOf { scroll.value < scroll.maxValue } }
            Box(Modifier.fillMaxWidth().height(70.dp).background(RibbonSurface)) {
                // 左右翻页箭头只在命令溢出时占用独立宽度，不再覆盖或压住最后一个命令。
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    RibbonToolModeRail(handTool, onHandToolChange)
                    if (canScrollLeft) {
                        Box(
                            modifier = Modifier.width(26.dp).height(56.dp).padding(start = 2.dp)
                                .shadow(1.dp, RoundedCornerShape(4.dp)).background(RibbonSurface)
                                .appClickable(
                                    onClick = { scrollScope.launch { scroll.animateScrollTo((scroll.value - 360).coerceAtLeast(0)) } },
                                    shape = RoundedCornerShape(4.dp),
                                    baseColor = RibbonSurface,
                                    hoverColor = Hover,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            PdfIcon(PdfIcon.ChevronLeft, tint = Ink, size = 16.dp, description = "向左查看更多命令")
                        }
                    }
                    Row(
                        modifier = Modifier.weight(1f).fillMaxHeight().horizontalScroll(scroll)
                            .padding(start = 16.dp, end = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                    when (ribbonTab) {
                        RibbonTab.Start -> {
                            RibbonGroup("缩放") {
                                RibbonCommand("缩小", PdfIcon.ZoomOut, { controller.zoomOut() }, enabled = controller.zoom > ReaderController.MIN_ZOOM, shortcut = "Ctrl+-")
                                RibbonCommand("适合宽度", PdfIcon.FitWidth, { controller.applyZoomMode(ZoomMode.FitWidth) }, active = controller.zoomMode == ZoomMode.FitWidth)
                                RibbonCommand("适合页面", PdfIcon.Fit, { controller.applyZoomMode(ZoomMode.FitPage) }, active = controller.zoomMode == ZoomMode.FitPage, shortcut = "Ctrl+0")
                                RibbonCommand("实际大小", PdfIcon.ActualSize, { controller.applyZoomMode(ZoomMode.Actual) }, active = controller.zoomMode == ZoomMode.Actual)
                                RibbonCommand("放大", PdfIcon.ZoomIn, { controller.zoomIn() }, enabled = controller.zoom < ReaderController.MAX_ZOOM, shortcut = "Ctrl+=")
                            }
                            RibbonSeparator()
                            RibbonGroup("页面") {
                                RibbonCommand("上一页", PdfIcon.ChevronLeft, { controller.goTo(pageIndex - 1) }, enabled = pageIndex > 0, shortcut = "PageUp")
                                RibbonCommand("跳转", PdfIcon.Pages, { onPageJumpRequest() }, shortcut = "Ctrl+G")
                                RibbonCommand("下一页", PdfIcon.ChevronRight, { controller.goTo(pageIndex + 1) }, enabled = pageIndex < pageCount - 1, shortcut = "PageDown")
                            }
                            RibbonSeparator()
                            RibbonGroup("阅读与撤销") {
                                RibbonCommand("撤销", PdfIcon.ChevronLeft, { onUndo() }, shortcut = "Ctrl+Z")
                                RibbonCommand("重做", PdfIcon.ChevronRight, { onRedo() }, shortcut = "Ctrl+Y")
                                RibbonCommand("演示", PdfIcon.Fit, { onPresentation() })
                                RibbonCommand("自动滚动", PdfIcon.ArrowDown, { onAutoScrollChange(!autoScroll) }, active = autoScroll)
                            }
                            RibbonSeparator()
                            RibbonGroup("页面处理") {
                                RibbonCommand("背景", PdfIcon.Image, { onOpenTool(ToolDialog.Background) })
                                RibbonCommand("压缩", PdfIcon.Compress, { onOpenTool(ToolDialog.Compress) })
                                RibbonCommand("查找", PdfIcon.Search, { openSide(SidePanel.Search) }, active = sidebarVisible && sideTab == SidePanel.Search, shortcut = "Ctrl+F")
                            }
                            RibbonSeparator()
                            RibbonGroup("侧栏") {
                                RibbonCommand("侧栏", PdfIcon.Sidebar, { onToggleSidebar() }, active = sidebarVisible)
                                SidePanel.entries.forEach { panel ->
                                    RibbonCommand(panel.label, panel.icon, {
                                        onSideTabChange(panel)
                                        if (!sidebarVisible) onToggleSidebar()
                                    }, active = sidebarVisible && sideTab == panel)
                                }
                            }
                            RibbonSeparator()
                            RibbonGroup("文档") {
                                RibbonCommand("打开 PDF", PdfIcon.Open, { onOpenDocument() }, shortcut = "Ctrl+O")
                                RibbonCommand("另存为", PdfIcon.Save, { controller.saveAs() }, shortcut = "Ctrl+S")
                                RibbonCommand("打印", PdfIcon.Print, { onOpenTool(ToolDialog.Print) }, shortcut = "Ctrl+P")
                                RibbonCommand("设置", PdfIcon.Wrench, { onOpenTool(ToolDialog.Settings) })
                            }
                        }
                        RibbonTab.Insert -> {
                            RibbonGroup("插入内容") {
                                RibbonCommand("插入文字", PdfIcon.Text, { onOpenTool(ToolDialog.InsertText) })
                                RibbonCommand("插入图片", PdfIcon.Image, { onOpenTool(ToolDialog.InsertImage) })
                                RibbonCommand("插入形状", PdfIcon.Pages, { onOpenTool(ToolDialog.InsertShape) })
                                RibbonCommand("插入链接", PdfIcon.Link, { onOpenTool(ToolDialog.InsertLink) })
                            }
                            RibbonSeparator()
                            RibbonGroup("页面") {
                                RibbonCommand("插入页面", PdfIcon.Pages, { onOpenTool(ToolDialog.InsertPages) })
                                RibbonCommand("替换页面", PdfIcon.Pages, { onOpenTool(ToolDialog.ReplacePage) })
                                RibbonCommand("页码", PdfIcon.HeaderFooter, { onOpenTool(ToolDialog.PageNumber) })
                                RibbonCommand("页眉页脚", PdfIcon.HeaderFooter, { onOpenTool(ToolDialog.HeaderFooter) })
                            }
                            RibbonSeparator()
                            RibbonGroup("背景与水印") {
                                RibbonCommand("背景", PdfIcon.Image, { onOpenTool(ToolDialog.Background) })
                                RibbonCommand("水印", PdfIcon.Watermark, { onOpenTool(ToolDialog.Watermark) })
                                RibbonCommand("移除水印", PdfIcon.Redact, { onOpenTool(ToolDialog.RemoveWatermark) }, danger = true)
                            }
                            RibbonSeparator()
                            RibbonGroup("签名") {
                                RibbonCommand("手写签名", PdfIcon.Sign, { onOpenTool(ToolDialog.HandSignature) })
                                RibbonCommand("数字签名", PdfIcon.Sign, { onOpenTool(ToolDialog.Signature) })
                            }
                        }
                        RibbonTab.Annot -> {
                            RibbonGroup("批注工具") {
                                RibbonCommand("批注列表", PdfIcon.Annot, { openSide(SidePanel.Annot) }, active = sidebarVisible && sideTab == SidePanel.Annot)
                                RibbonCommand("添加批注", PdfIcon.Annot, { openSide(SidePanel.Annot) })
                                RibbonCommand("文本内容", PdfIcon.Text, { openSide(SidePanel.Text) }, active = sidebarVisible && sideTab == SidePanel.Text)
                                RibbonCommand("全文搜索", PdfIcon.Search, { openSide(SidePanel.Search) }, active = sidebarVisible && sideTab == SidePanel.Search, shortcut = "Ctrl+F")
                            }
                            RibbonSeparator()
                            RibbonGroup("说明") {
                                Text(
                                    "打开左侧「批注」面板，选择本页文本行后\n可添加高亮、下划线、删除线或便签。",
                                    fontSize = 11.sp,
                                    lineHeight = 17.sp,
                                    color = InkSoft,
                                    modifier = Modifier.width(230.dp).padding(horizontal = 8.dp),
                                )
                            }
                        }
                        RibbonTab.Edit -> {
                            RibbonGroup("内容编辑") {
                                RibbonCommand("编辑文字", PdfIcon.Text, { onOpenTool(ToolDialog.EditText) })
                                RibbonCommand("管理插入", PdfIcon.Delete, { onOpenTool(ToolDialog.AddedObjects) })
                                RibbonCommand("对象画布", PdfIcon.Hand, { onOpenTool(ToolDialog.ObjectEditor) })
                                RibbonCommand("裁剪页面", PdfIcon.Pages, { onOpenTool(ToolDialog.Crop) }, enabled = !busy)
                                RibbonCommand("高级工具", PdfIcon.Wrench, { onOpenTool(ToolDialog.AdvancedCenter) })
                            }
                            RibbonSeparator()
                            RibbonGroup("页面装饰") {
                                RibbonCommand("页眉页脚", PdfIcon.HeaderFooter, { onOpenTool(ToolDialog.HeaderFooter) })
                                RibbonCommand("背景", PdfIcon.Image, { onOpenTool(ToolDialog.Background) })
                                RibbonCommand("水印", PdfIcon.Watermark, { onOpenTool(ToolDialog.Watermark) })
                                RibbonCommand("形状", PdfIcon.Pages, { onOpenTool(ToolDialog.InsertShape) })
                                RibbonCommand("链接", PdfIcon.Link, { onOpenTool(ToolDialog.InsertLink) })
                            }
                            RibbonSeparator()
                            RibbonGroup("表单") {
                                RibbonCommand("填写表单", PdfIcon.Text, { onOpenTool(ToolDialog.FormFill) })
                                RibbonCommand("创建表单", PdfIcon.Pages, { onOpenTool(ToolDialog.FormCreate) })
                            }
                        }
                        RibbonTab.Pages -> {
                            RibbonGroup("整理文档") {
                                RibbonCommand("合并 PDF", PdfIcon.ImagesToPdf, { onOpenTool(ToolDialog.Merge) }, enabled = !busy)
                                RibbonCommand("提取页面", PdfIcon.Pages, { onOpenTool(ToolDialog.PageRange) }, enabled = !busy)
                                RibbonCommand("拆分页面", PdfIcon.Extract, { onOpenTool(ToolDialog.SplitPages) }, enabled = !busy)
                                RibbonCommand("插入页面", PdfIcon.Pages, { onOpenTool(ToolDialog.InsertPages) })
                                RibbonCommand("替换页面", PdfIcon.Pages, { onOpenTool(ToolDialog.ReplacePage) })
                                RibbonCommand("删除本页", PdfIcon.Delete, {
                                    confirmDeletePage = true
                                }, enabled = !busy && pageCount > 1, danger = true)
                                RibbonCommand("裁剪页面", PdfIcon.Pages, { onOpenTool(ToolDialog.Crop) }, enabled = !busy)
                                RibbonCommand("页面尺寸", PdfIcon.PageSize, { onOpenTool(ToolDialog.PageSize) })
                                RibbonCommand("展平表单", PdfIcon.Flatten, {
                                    controller.runPageOperation("展平表单") { controller.document.flattened() }
                                }, enabled = !busy)
                            }
                            RibbonSeparator()
                            RibbonGroup("旋转与排序") {
                                RibbonCommand("上移本页", PdfIcon.ArrowUp, {
                                    if (pageIndex > 0) {
                                        val order = MutableList(pageCount) { it }
                                        val tmp = order[pageIndex]
                                        order[pageIndex] = order[pageIndex - 1]
                                        order[pageIndex - 1] = tmp
                                        controller.runPageOperation("上移本页") { controller.document.reordered(order) }
                                    }
                                }, enabled = !busy && pageIndex > 0)
                                RibbonCommand("下移本页", PdfIcon.ArrowDown, {
                                    if (pageIndex < pageCount - 1) {
                                        val order = MutableList(pageCount) { it }
                                        val tmp = order[pageIndex]
                                        order[pageIndex] = order[pageIndex + 1]
                                        order[pageIndex + 1] = tmp
                                        controller.runPageOperation("下移本页") { controller.document.reordered(order) }
                                    }
                                }, enabled = !busy && pageIndex < pageCount - 1)
                                RibbonCommand("左转 90°", PdfIcon.RotateLeft, {
                                    controller.runPageOperation("逆时针旋转") {
                                        controller.document.rotated(listOf(pageIndex), -90)
                                    }
                                }, enabled = !busy)
                                RibbonCommand("右转 90°", PdfIcon.RotateRight, {
                                    controller.runPageOperation("顺时针旋转") {
                                        controller.document.rotated(listOf(pageIndex), 90)
                                    }
                                }, enabled = !busy)
                                RibbonCommand("全部右转", PdfIcon.RotateRight, {
                                    controller.runPageOperation("旋转全部页面") {
                                        controller.document.rotated((0 until pageCount).toList(), 90)
                                    }
                                }, enabled = !busy)
                            }
                            RibbonSeparator()
                            RibbonGroup("多选操作") {
                                val selected = controller.selectedPages
                                val selectedList = selected.sorted()
                                RibbonCommand("批量左转", PdfIcon.RotateLeft, {
                                    controller.runPageOperation("批量左转所选页") { controller.document.rotated(selectedList, -90) }
                                }, enabled = !busy && selected.isNotEmpty())
                                RibbonCommand("批量右转", PdfIcon.RotateRight, {
                                    controller.runPageOperation("批量右转所选页") { controller.document.rotated(selectedList, 90) }
                                }, enabled = !busy && selected.isNotEmpty())
                                RibbonCommand("批量裁剪", PdfIcon.Pages, { onOpenTool(ToolDialog.Crop) }, enabled = !busy && selected.isNotEmpty())
                                RibbonCommand("删除所选", PdfIcon.Delete, {
                                    if (selectedList.size < pageCount) {
                                        controller.clearPageSelection()
                                        controller.runPageOperation("删除所选页面") { controller.document.deleted(selectedList) }
                                    }
                                }, enabled = !busy && selected.isNotEmpty() && selected.size < pageCount, danger = true)
                                RibbonCommand("清空选择", PdfIcon.Close, { controller.clearPageSelection() }, enabled = selected.isNotEmpty())
                            }
                            RibbonSeparator()
                            RibbonGroup("空白页与提取") {
                                RibbonCommand("前插空页", PdfIcon.BlankPage, {
                                    controller.runPageOperation("插入空白页") { controller.document.withBlankPages(pageIndex, 1) }
                                }, enabled = !busy)
                                RibbonCommand("末尾添加", PdfIcon.BlankPage, {
                                    controller.runPageOperation("添加空白页") { controller.document.withBlankPages(pageCount, 1) }
                                }, enabled = !busy)
                                RibbonCommand("提取本页", PdfIcon.Extract, {
                                    controller.runPageOperation("提取本页") { controller.document.extracted(listOf(pageIndex)) }
                                }, enabled = !busy)
                            }
                        }
                        RibbonTab.Protect -> {
                            RibbonGroup("文档安全") {
                                RibbonCommand("文档加密", PdfIcon.Lock, { onOpenTool(ToolDialog.Encrypt) })
                                RibbonCommand("解除密码", PdfIcon.Lock, { onOpenTool(ToolDialog.Decrypt) }, danger = true)
                                RibbonCommand("安全副本", PdfIcon.Shield, {
                                    controller.runPageOperation("生成安全分享副本") { controller.document.sanitised() }
                                }, enabled = !busy)
                            }
                            RibbonSeparator()
                            RibbonGroup("签名与验证") {
                                RibbonCommand("数字签名", PdfIcon.Sign, { onOpenTool(ToolDialog.Signature) })
                                RibbonCommand("手写签名", PdfIcon.Sign, { onOpenTool(ToolDialog.HandSignature) })
                            }
                            RibbonSeparator()
                            RibbonGroup("内容保护") {
                                RibbonCommand("密文涂黑", PdfIcon.Redact, { onOpenTool(ToolDialog.Redact) }, danger = true)
                                RibbonCommand("批量涂黑", PdfIcon.Redact, { onOpenTool(ToolDialog.KeywordRedact) }, danger = true)
                                RibbonCommand("文档压缩", PdfIcon.Compress, { onOpenTool(ToolDialog.Compress) })
                            }
                        }
                        RibbonTab.Convert -> {
                            RibbonGroup("PDF 转图片") {
                                RibbonCommand("导出图片", PdfIcon.Image, { onOpenTool(ToolDialog.ExportImage) })
                                RibbonCommand("提取图片", PdfIcon.Image, { onOpenTool(ToolDialog.ExtractImages) })
                                RibbonCommand("导出长图", PdfIcon.Image, { onOpenTool(ToolDialog.ExportLongImage) })
                            }
                            RibbonSeparator()
                            RibbonGroup("提取与识别") {
                                RibbonCommand("导出文本", PdfIcon.Text, { onOpenTool(ToolDialog.ExportText) })
                                RibbonCommand("转Word", PdfIcon.Text, { onOpenTool(ToolDialog.PdfToWord) })
                                RibbonCommand("转Excel", PdfIcon.Pages, { onOpenTool(ToolDialog.PdfToExcel) })
                                RibbonCommand("转PPT", PdfIcon.Pages, { onOpenTool(ToolDialog.PdfToPpt) })
                                RibbonCommand("OCR 识别", PdfIcon.Ocr, { onOpenTool(ToolDialog.Ocr) })
                            }
                            RibbonSeparator()
                            RibbonGroup("转换为 PDF") {
                                RibbonCommand("图片转PDF", PdfIcon.ImagesToPdf, { onOpenTool(ToolDialog.ImagesToPdf) })
                                RibbonCommand("批量处理", PdfIcon.Folder, { onOpenTool(ToolDialog.BatchConvert) })
                            }
                            RibbonSeparator()
                            RibbonGroup("打印") {
                                RibbonCommand("打印", PdfIcon.Print, { onOpenTool(ToolDialog.Print) }, shortcut = "Ctrl+P")
                                RibbonCommand("批量打印", PdfIcon.Print, { onOpenTool(ToolDialog.BatchPrint) })
                            }
                        }
                        RibbonTab.Aux -> {
                            RibbonGroup("文档辅助") {
                                RibbonCommand("文档属性", PdfIcon.Info, { onOpenTool(ToolDialog.Properties) })
                                RibbonCommand("书签编辑", PdfIcon.Outline, { onOpenTool(ToolDialog.Bookmarks) })
                                RibbonCommand("文档比对", PdfIcon.Pages, { onOpenTool(ToolDialog.Compare) })
                                RibbonCommand("移除水印", PdfIcon.Watermark, { onOpenTool(ToolDialog.RemoveWatermark) }, danger = true)
                                RibbonCommand("关于", PdfIcon.About, { onOpenTool(ToolDialog.About) })
                            }
                        }
                    }
                    }
                    if (canScrollRight) {
                        Box(
                            modifier = Modifier.width(26.dp).height(56.dp).padding(end = 2.dp)
                                .shadow(1.dp, RoundedCornerShape(4.dp)).background(RibbonSurface)
                                .appClickable(
                                    onClick = { scrollScope.launch { scroll.animateScrollTo((scroll.value + 360).coerceAtMost(scroll.maxValue)) } },
                                    shape = RoundedCornerShape(4.dp),
                                    baseColor = RibbonSurface,
                                    hoverColor = Hover,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            PdfIcon(PdfIcon.ChevronRight, tint = Ink, size = 16.dp, description = "向右查看更多命令")
                        }
                    }
                }
            }
        }
    }
    if (confirmDeletePage) {
        ConfirmDialog(
            title = "删除本页",
            message = "确定删除第 ${pageIndex + 1} 页吗？删除会立即修改当前文档；可点击顶部「撤销」恢复，或在另存为前不保存关闭以保留原文件。",
            confirmText = "删除本页",
            busy = busy,
            onConfirm = {
                confirmDeletePage = false
                controller.runPageOperation("删除本页") { controller.document.deleted(listOf(pageIndex)) }
            },
            onDismiss = { confirmDeletePage = false },
        )
    }
}

@Composable
private fun LeftNavigation(
    controller: ReaderController,
    sideTab: SidePanel,
    onSideTabChange: (SidePanel) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(sideTab, controller, controller.pageIndex) {
        when (sideTab) {
            SidePanel.Text -> controller.ensureText()
            SidePanel.Outline -> controller.ensureOutline()
            SidePanel.Annot -> {
                controller.refreshAnnotations()
                controller.ensurePageLines()
            }
            SidePanel.Pages, SidePanel.Search -> Unit
        }
    }
    var thumbScale by remember { mutableStateOf(1f) }
    Row(modifier.background(Panel)) {
        Column(
            modifier = Modifier.width(44.dp).fillMaxHeight().background(Color(0xFFF2F3F5))
                .padding(top = 8.dp, bottom = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SidePanel.entries.forEach { panel ->
                val selected = panel == sideTab
                AppTooltip(panel.label) {
                    Box(
                        modifier = Modifier.size(36.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (selected) Color(0xFFE2E5E9) else Color.Transparent)
                            .appClickable(
                                onClick = { onSideTabChange(panel) },
                                shape = RoundedCornerShape(5.dp),
                                baseColor = if (selected) Color(0xFFE2E5E9) else Color.Transparent,
                                hoverColor = Color(0xFFEAECEF),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        PdfIcon(panel.icon, tint = if (selected) Ink else InkSoft, size = 19.dp, description = panel.label)
                    }
                }
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(DividerColor))
        Column(Modifier.weight(1f).fillMaxHeight()) {
            val panelTitle = when (sideTab) {
                SidePanel.Pages -> "缩略图"
                else -> sideTab.label
            }
            Row(
                modifier = Modifier.fillMaxWidth().height(38.dp).padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(panelTitle, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = Ink)
                Spacer(Modifier.width(6.dp))
                when (sideTab) {
                    SidePanel.Pages -> Text("${controller.pageCount} 页", fontSize = 10.5.sp, color = InkSoft)
                    SidePanel.Text -> controller.text?.let { Text("${it.length} 字符", fontSize = 10.5.sp, color = InkSoft) }
                    SidePanel.Annot -> controller.annotations?.let { Text("${it.size} 条", fontSize = 10.5.sp, color = InkSoft) }
                    SidePanel.Search -> controller.hits.takeIf { it.isNotEmpty() }?.let { Text("${it.size} 页命中", fontSize = 10.5.sp, color = InkSoft) }
                    else -> Unit
                }
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier.size(32.dp).appClickable(onClick = onClose, shape = RoundedCornerShape(4.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    PdfIcon(PdfIcon.Close, tint = InkSoft, size = 14.dp, description = "关闭侧栏")
                }
            }
            if (sideTab == SidePanel.Pages) {
                Row(
                    modifier = Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PdfIcon(PdfIcon.FitWidth, tint = InkSoft, size = 15.dp, description = "缩小缩略图")
                    Slider(
                        value = thumbScale,
                        onValueChange = { thumbScale = it },
                        valueRange = 0.72f..1.28f,
                        modifier = Modifier.weight(1f).height(24.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = Accent,
                            activeTrackColor = Accent,
                            inactiveTrackColor = DividerColor,
                        ),
                    )
                    PdfIcon(PdfIcon.ActualSize, tint = InkSoft, size = 15.dp, description = "放大缩略图")
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(DividerSoft))
            Box(Modifier.fillMaxSize()) {
                when (sideTab) {
                    SidePanel.Pages -> ThumbnailList(controller, thumbScale)
                    SidePanel.Outline -> OutlinePanel(controller)
                    SidePanel.Annot -> AnnotationsPanel(controller)
                    SidePanel.Search -> SearchPanel(controller)
                    SidePanel.Text -> TextPanel(controller)
                }
            }
        }
    }
}

@Composable
private fun ThumbnailList(controller: ReaderController, thumbScale: Float = 1f) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = controller.pageIndex.coerceAtLeast(0))
    val dragThresholdPx = with(LocalDensity.current) { 46.dp.toPx() }
    LaunchedEffect(controller.pageIndex) {
        if (listState.firstVisibleItemIndex != controller.pageIndex) {
            listState.animateScrollToItem(controller.pageIndex)
        }
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item(key = "thumb-hint") {
                Text(
                    text = "勾选可多选页面；长按缩略图上下拖动可调整顺序",
                    fontSize = 10.sp,
                    color = InkSoft,
                    lineHeight = 14.sp,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
            items(count = controller.pageCount, key = { it }) { index ->
                val selected = index == controller.pageIndex
                val checked = index in controller.selectedPages
                var dragDelta by remember(index) { mutableStateOf(0f) }
                val dragSteps = (dragDelta / dragThresholdPx).roundToInt()
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .graphicsLayer { translationY = dragDelta; alpha = if (dragSteps != 0) 0.82f else 1f }
                        .pointerInput(index, controller.pageCount) {
                            detectDragGesturesAfterLongPress(
                                onDragEnd = {
                                    val target = (index + (dragDelta / dragThresholdPx).roundToInt())
                                        .coerceIn(0, controller.pageCount - 1)
                                    dragDelta = 0f
                                    if (target != index) controller.movePage(index, target)
                                },
                                onDragCancel = { dragDelta = 0f },
                                onDrag = { change, amount ->
                                    change.consume()
                                    dragDelta += amount.y
                                },
                            )
                        }
                        .appClickable(
                            onClick = { if (controller.selectedPages.isNotEmpty()) controller.togglePageSelection(index) else controller.goTo(index) },
                            shape = RoundedCornerShape(4.dp),
                            selected = selected || checked,
                            selectedColor = if (checked) AccentSoft.copy(alpha = 0.45f) else AccentSoft.copy(alpha = 0.32f),
                            hoverColor = Hover,
                        )
                        .padding(vertical = 4.dp, horizontal = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val (thumbWidthPt, thumbHeightPt) = controller.pageSize(index)
                    val thumbWidth = (132f * thumbScale).dp
                    val thumbHeight = (132f * thumbScale * thumbHeightPt / thumbWidthPt.coerceAtLeast(1f))
                        .coerceIn(84f * thumbScale, 224f * thumbScale).dp
                    Box(
                        modifier = Modifier.width(thumbWidth).height(thumbHeight),
                    ) {
                        Box(
                            modifier = Modifier.fillMaxSize()
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color.White)
                                .border(
                                    if (checked) 1.5.dp else if (selected) 1.5.dp else 1.dp,
                                    if (checked) Accent else if (selected) Accent else DividerColor,
                                    RoundedCornerShape(3.dp),
                                )
                                .padding(4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            PageThumbnail(
                                document = controller.document,
                                pageIndex = index,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Box(
                            modifier = Modifier.align(Alignment.TopEnd).padding(5.dp).size(18.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (checked) Accent else Color.White.copy(alpha = 0.92f))
                                .border(1.dp, if (checked) Accent else DividerColor, RoundedCornerShape(4.dp))
                                .clickable { controller.togglePageSelection(index) },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (checked) {
                                PdfIcon(PdfIcon.Check, tint = Color.White, size = 11.dp, description = "已选中第 ${index + 1} 页")
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (checked) Accent else if (selected) AccentSoft else Color.Transparent)
                            .padding(horizontal = 7.dp, vertical = 1.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${index + 1}",
                            fontSize = 10.5.sp,
                            lineHeight = 13.sp,
                            color = if (checked) Color.White else if (selected) Accent else InkSoft,
                            fontWeight = if (selected || checked) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
        PlatformLazyVerticalScrollbar(listState, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
private fun PageThumbnail(document: PdfDocument, pageIndex: Int, modifier: Modifier = Modifier) {
    val thumbnail by produceState<ImageBitmap?>(initialValue = null, document, pageIndex) {
        value = withContext(Dispatchers.Default) {
            runCatching { decodeImageBitmap(document.render(pageIndex, 0.24f)) }.getOrNull()
        }
    }
    Box(modifier.background(Color.White), contentAlignment = Alignment.Center) {
        val image = thumbnail
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = "第 ${pageIndex + 1} 页缩略图",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(Modifier.fillMaxSize().background(Color(0xFFF7F8FA)))
        }
    }
}

@Composable
private fun StatusIconButton(
    icon: PdfIcon,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    active: Boolean = false,
) {
    AppTooltip(label) {
        Box(
            modifier = Modifier.size(28.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(if (active) Color(0xFFE9ECEF) else Color.Transparent)
                .appClickable(
                    onClick = onClick,
                    enabled = enabled,
                    shape = RoundedCornerShape(4.dp),
                    selected = active,
                    selectedColor = Color(0xFFE9ECEF),
                    baseColor = Color.Transparent,
                    hoverColor = Hover,
                ),
            contentAlignment = Alignment.Center,
        ) {
            PdfIcon(
                icon,
                tint = when {
                    !enabled -> InkFaint.copy(alpha = 0.5f)
                    active -> Ink
                    else -> InkSoft
                },
                size = 15.dp,
                description = label,
            )
        }
    }
}

/** 底部状态栏：左侧首页/翻页/页码输入框与适配按钮，右侧侧栏/保存/实际大小/缩放百分比、滑块与加减。 */
@Composable
private fun StatusBar(
    controller: ReaderController,
    sidebarVisible: Boolean,
    onToggleSidebar: () -> Unit,
    onPageClick: () -> Unit,
) {
    var zoomMenuOpen by remember { mutableStateOf(false) }
    val pageIndex = controller.pageIndex
    val pageCount = controller.pageCount
    Column(Modifier.background(Panel)) {
        DividerLine()
        Row(
            modifier = Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusIconButton(PdfIcon.FirstPage, "首页（第 1 页）", { controller.goTo(0) }, enabled = pageIndex > 0)
            StatusIconButton(PdfIcon.ChevronLeft, "上一页（PageUp）", { controller.goTo(pageIndex - 1) }, enabled = pageIndex > 0)
            Spacer(Modifier.width(3.dp))
            Row(
                modifier = Modifier.height(24.dp).width(76.dp)
                    .clip(RoundedCornerShape(4.dp)).background(Color.White)
                    .border(1.dp, FieldBorder, RoundedCornerShape(4.dp))
                    .appClickable(onClick = onPageClick, shape = RoundedCornerShape(4.dp), baseColor = Color.White, hoverColor = Hover)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = "${pageIndex + 1}/$pageCount",
                    fontSize = 11.5.sp,
                    color = Ink,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(3.dp))
            StatusIconButton(PdfIcon.ChevronRight, "下一页（PageDown）", { controller.goTo(pageIndex + 1) }, enabled = pageIndex < pageCount - 1)
            StatusIconButton(PdfIcon.LastPage, "最后一页（第 $pageCount 页）", { controller.goTo(pageCount - 1) }, enabled = pageIndex < pageCount - 1)
            Spacer(Modifier.width(5.dp))
            Box(Modifier.width(1.dp).height(18.dp).background(DividerColor))
            Spacer(Modifier.width(5.dp))
            StatusIconButton(PdfIcon.FitWidth, "适合宽度", { controller.applyZoomMode(ZoomMode.FitWidth) }, active = controller.zoomMode == ZoomMode.FitWidth)
            StatusIconButton(PdfIcon.Fit, "适合页面（Ctrl+0）", { controller.applyZoomMode(ZoomMode.FitPage) }, active = controller.zoomMode == ZoomMode.FitPage)
            Spacer(Modifier.weight(1f))
            StatusIconButton(PdfIcon.Sidebar, if (sidebarVisible) "隐藏侧栏" else "显示侧栏", onToggleSidebar, active = sidebarVisible)
            StatusIconButton(PdfIcon.Save, "另存为（Ctrl+S）", { controller.saveAs() })
            Spacer(Modifier.width(4.dp))
            Box(Modifier.width(1.dp).height(18.dp).background(DividerColor))
            Spacer(Modifier.width(4.dp))
            StatusIconButton(PdfIcon.ActualSize, "实际大小 1:1", { controller.applyZoomMode(ZoomMode.Actual) }, active = controller.zoomMode == ZoomMode.Actual)
            Spacer(Modifier.width(4.dp))
            Box {
                Row(
                    modifier = Modifier.height(24.dp).width(68.dp)
                        .clip(RoundedCornerShape(4.dp)).background(Color.White)
                        .border(1.dp, FieldBorder, RoundedCornerShape(4.dp))
                        .appClickable(onClick = { zoomMenuOpen = true }, shape = RoundedCornerShape(4.dp), baseColor = Color.White, hoverColor = Hover)
                        .padding(start = 8.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${(controller.zoom * 100f).roundToInt()}%",
                        fontSize = 11.5.sp,
                        color = Ink,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                    )
                    PdfIcon(PdfIcon.ChevronDown, tint = InkSoft, size = 12.dp, description = "缩放比例")
                }
                DropdownMenu(expanded = zoomMenuOpen, onDismissRequest = { zoomMenuOpen = false }) {
                    val options = listOf(
                        "适合宽度" to { controller.applyZoomMode(ZoomMode.FitWidth) },
                        "适合页面" to { controller.applyZoomMode(ZoomMode.FitPage) },
                        "实际大小 100%" to { controller.applyZoomMode(ZoomMode.Actual) },
                        "50%" to { controller.setPercent(50) },
                        "75%" to { controller.setPercent(75) },
                        "100%" to { controller.setPercent(100) },
                        "125%" to { controller.setPercent(125) },
                        "150%" to { controller.setPercent(150) },
                        "200%" to { controller.setPercent(200) },
                        "300%" to { controller.setPercent(300) },
                    )
                    options.forEach { (label, action) ->
                        DropdownMenuItem(
                            text = { Text(label, fontSize = 12.sp, color = Ink) },
                            onClick = {
                                zoomMenuOpen = false
                                action()
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.width(4.dp))
            StatusIconButton(PdfIcon.ZoomOut, "缩小（Ctrl+-）", { controller.zoomOut() }, enabled = controller.zoom > ReaderController.MIN_ZOOM)
            Slider(
                value = controller.zoom,
                onValueChange = { controller.setZoomFromSlider(it) },
                valueRange = ReaderController.MIN_ZOOM..ReaderController.MAX_ZOOM,
                modifier = Modifier.width(96.dp).height(24.dp),
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = InkSoft,
                    inactiveTrackColor = DividerColor,
                ),
            )
            StatusIconButton(PdfIcon.ZoomIn, "放大（Ctrl+=）", { controller.zoomIn() }, enabled = controller.zoom < ReaderController.MAX_ZOOM)
        }
    }
}

@Composable
private fun CompactReader(
    controller: ReaderController,
    documentName: String,
    onOpenTool: (ToolDialog) -> Unit,
    onPageJumpRequest: () -> Unit,
    onOpenDocument: () -> Unit = {},
    onCloseDocument: () -> Unit = {},
) {
    var tab by remember { mutableStateOf(CompactTab.Read) }
    LaunchedEffect(tab, controller) {
        when (tab) {
            CompactTab.Text -> controller.ensureText()
            CompactTab.Annot -> {
                controller.refreshAnnotations()
                controller.ensurePageLines()
            }
            else -> Unit
        }
    }
    Column(Modifier.fillMaxSize().background(Panel)) {
        Row(
            modifier = Modifier.fillMaxWidth().height(42.dp).background(Panel).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = documentName.ifBlank { "文档" },
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.Medium,
                fontSize = 12.5.sp,
                color = Ink,
            )
            AppButton(
                text = "打开",
                onClick = onOpenDocument,
                style = AppButtonStyle.Ghost,
                height = 26.dp,
                leadingIcon = PdfIcon.Open,
            )
            Spacer(Modifier.width(2.dp))
            AppButton(
                text = "${controller.pageIndex + 1} / ${controller.pageCount}",
                onClick = onPageJumpRequest,
                style = AppButtonStyle.Ghost,
                height = 26.dp,
            )
            Spacer(Modifier.width(2.dp))
            AppButton(text = "另存为", onClick = { controller.saveAs() }, height = 26.dp)
            Spacer(Modifier.width(2.dp))
            AppButton(text = "关闭", onClick = onCloseDocument, style = AppButtonStyle.Ghost, height = 26.dp)
        }
        DividerLine()
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when (tab) {
                CompactTab.Read -> Column(Modifier.fillMaxSize()) {
                    PageCanvas(controller, Modifier.fillMaxWidth().weight(1f))
                    DividerLine()
                    Row(
                        modifier = Modifier.fillMaxWidth().background(Panel).padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppButton(
                            text = "上一页",
                            onClick = { controller.goTo(controller.pageIndex - 1) },
                            enabled = controller.pageIndex > 0,
                            height = 26.dp,
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(controller.zoomLabel(), fontSize = 11.sp, color = InkSoft)
                        Spacer(Modifier.width(12.dp))
                        AppButton(
                            text = "下一页",
                            onClick = { controller.goTo(controller.pageIndex + 1) },
                            enabled = controller.pageIndex < controller.pageCount - 1,
                            height = 26.dp,
                        )
                    }
                }
                CompactTab.Pages -> ThumbnailList(controller)
                CompactTab.Text -> TextPanel(controller)
                CompactTab.Search -> SearchPanel(controller)
                CompactTab.Annot -> AnnotationsPanel(controller)
                CompactTab.Tools -> ToolsHubPanel(onOpenTool = onOpenTool)
            }
        }
        DividerLine()
        Row(
            modifier = Modifier.fillMaxWidth().height(50.dp).background(Panel),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompactTab.entries.forEach { entry ->
                val selected = tab == entry
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight()
                        .appClickable(
                            onClick = {
                                tab = entry
                                if (entry == CompactTab.Text) controller.ensureText()
                            },
                            shape = RoundedCornerShape(0.dp),
                            selected = selected,
                            selectedColor = Color.Transparent,
                            hoverColor = Hover,
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    PdfIcon(entry.icon, tint = if (selected) Accent else InkSoft, size = 19.dp)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = entry.label,
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                        color = if (selected) Accent else InkSoft,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

private enum class CompactTab(val label: String, val icon: PdfIcon) {
    Read("阅读", PdfIcon.Sidebar),
    Pages("页面", PdfIcon.Pages),
    Text("文本", PdfIcon.Text),
    Annot("批注", PdfIcon.Annot),
    Search("搜索", PdfIcon.Search),
    Tools("工具", PdfIcon.Wrench),
}

@Composable
private fun PageCanvas(
    controller: ReaderController,
    modifier: Modifier = Modifier,
    panWithHand: Boolean = false,
    autoScroll: Boolean = false,
    presentation: Boolean = false,
) {
    val listState = rememberLazyListState()
    val horizontal = rememberScrollState()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(controller.pageIndex, controller.fitsSinglePage, controller.pageColumns) {
        if (controller.pageCount > 0 && controller.pageSizes.isNotEmpty()) {
            val target = controller.pageIndex.coerceIn(0, controller.pageCount - 1)
            val row = target / controller.pageColumns.coerceAtLeast(1)
            if (listState.firstVisibleItemIndex != row) {
                runCatching { listState.scrollToItem(row, 0) }
            }
        }
    }
    LaunchedEffect(listState, controller) {
        snapshotFlow { listState.firstVisibleItemIndex }.collect { row ->
            controller.setVisiblePage(row * controller.pageColumns.coerceAtLeast(1))
        }
    }
    val readerSettings = PagesPdfSettings.current
    val canvasBackground = canvasBackgroundFromSettings(readerSettings.backgroundColor)
    val scrollBoost = if (readerSettings.scrollLinesMode) ((readerSettings.scrollLines.toIntOrNull() ?: 3).coerceIn(1, 20) / 3f) else 1f
    LaunchedEffect(readerSettings.pageLayout) {
        if (readerSettings.pageLayout == "单页") {
            controller.updatePageColumns(1)
            if (controller.zoomMode != ZoomMode.FitPage) controller.applyZoomMode(ZoomMode.FitPage)
        } else {
            controller.updatePageColumns(if (readerSettings.pageLayout == "双页") 2 else 1)
        }
    }
    LaunchedEffect(autoScroll, controller.pageCount) {
        if (!autoScroll) return@LaunchedEffect
        while (isActive && controller.pageCount > 0) {
            if (!listState.canScrollForward) break
            listState.dispatchRawDelta(1.8f)
            delay(16)
        }
    }
    BoxWithConstraints(
        modifier = modifier.background(if (presentation) Color.Black else canvasBackground).pointerInput(controller, panWithHand) {
            if (panWithHand) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    listState.dispatchRawDelta(dragAmount.y)
                    horizontal.dispatchRawDelta(dragAmount.x)
                }
            }
        }.pointerInput(controller, scrollBoost) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type == PointerEventType.Scroll) {
                        val change = event.changes.firstOrNull() ?: continue
                        val delta = change.scrollDelta.y
                        if (event.keyboardModifiers.isCtrlPressed) {
                            if (delta > 0f) controller.zoomOut() else if (delta < 0f) controller.zoomIn()
                            event.changes.forEach { it.consume() }
                        } else if (scrollBoost != 1f) {
                            listState.dispatchRawDelta(delta * scrollBoost)
                            change.consume()
                        }
                    }
                }
            }
        },
    ) {
        val viewportW = maxWidth.value
        val viewportH = maxHeight.value
        val viewportHeightDp = maxHeight
        val viewportWpx = with(density) { maxWidth.toPx() }
        val viewportHpx = with(density) { maxHeight.toPx() }
        LaunchedEffect(controller, viewportW, viewportH) {
            controller.updateViewport(viewportW, viewportH)
        }
        if (controller.pageSizes.isEmpty()) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(color = Accent, strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
                Spacer(Modifier.height(10.dp))
                Text("正在准备页面…", fontSize = 12.sp, color = InkSoft)
            }
        } else {
            val fits = controller.fitsSinglePage
            val hideGaps = readerSettings.hidePageGaps
            val pagePad = if (fits || hideGaps) 0.dp else 12.dp
            val pageSpacing = if (fits || hideGaps) 0.dp else 12.dp
            val columns = controller.pageColumns
            val maxPageWidthDp = ((controller.pageSizes.maxOfOrNull { it.first } ?: 595f) * PT_TO_DP * controller.zoom).dp
            val contentWidth = if (columns > 1) maxWidth else maxOf(maxWidth, maxPageWidthDp + 48.dp)
            // 缩放/切换适配模式后，按缩放前记录的锚点恢复阅读位置（而不是跳回顶部）。
            LaunchedEffect(controller.pendingAnchor, controller.zoom, fits, viewportWpx, viewportHpx) {
                val anchor = controller.pendingAnchor ?: return@LaunchedEffect
                withFrameNanos { }
                withFrameNanos { }
                val targetPage = anchor.page.coerceIn(0, controller.pageCount - 1)
                val (_, hpt) = controller.pageSize(targetPage)
                val itemHpx = hpt * PT_TO_DP * controller.zoom * density.density
                val offset = if (fits) {
                    0
                } else {
                    (anchor.fractionY * itemHpx - viewportHpx / 2f).roundToInt()
                }
                runCatching { listState.scrollToItem(targetPage / controller.pageColumns.coerceAtLeast(1), offset) }
                val maxH = horizontal.maxValue
                if (maxH > 0) runCatching { horizontal.scrollTo((maxH * anchor.fractionX).roundToInt()) }
                controller.consumePendingAnchor()
            }
            LaunchedEffect(controller, listState, horizontal, viewportHpx, density) {
                snapshotFlow {
                    Triple(
                        listState.firstVisibleItemIndex,
                        listState.firstVisibleItemScrollOffset,
                        horizontal.value,
                    )
                }.collect { (index, offset, horizontalValue) ->
                    if (controller.pendingAnchor != null) return@collect
                    val page = index.coerceIn(0, (controller.pageCount - 1).coerceAtLeast(0))
                    if (fits) {
                        controller.reportViewportAnchor(page, 0.5f, 0f)
                        return@collect
                    }
                    val (_, hpt) = controller.pageSize(page)
                    val itemHpx = (hpt * PT_TO_DP * controller.zoom * density.density).coerceAtLeast(1f)
                    val fractionY = ((offset + viewportHpx / 2f) / itemHpx).coerceIn(0f, 1f)
                    val maxH = horizontal.maxValue
                    val fractionX = if (maxH > 0) horizontalValue.toFloat() / maxH else 0f
                    controller.reportViewportAnchor(page, fractionY, fractionX)
                }
            }
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().horizontalScroll(horizontal, enabled = !panWithHand)) {
                    Box(Modifier.width(contentWidth).fillMaxHeight()) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            userScrollEnabled = !panWithHand && !autoScroll,
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(pageSpacing),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(top = pagePad, bottom = pagePad),
                        ) {
                            if (columns > 1) {
                                items(count = (controller.pageCount + 1) / columns, key = { it }) { rowIndex ->
                                    Row(
                                        modifier = if (fits) Modifier.fillMaxWidth().height(viewportHeightDp) else Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(if (hideGaps) 0.dp else 12.dp, Alignment.CenterHorizontally),
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        for (offset in 0 until columns) {
                                            val index = rowIndex * columns + offset
                                            if (index < controller.pageCount) {
                                                Box(
                                                    modifier = (if (fits) Modifier.weight(1f).fillMaxHeight() else Modifier.weight(1f))
                                                        .padding(horizontal = 12.dp),
                                                    contentAlignment = if (fits) Alignment.Center else Alignment.TopCenter,
                                                ) {
                                                    PageItem(
                                                        controller = controller,
                                                        pageIndex = index,
                                                        fadeIn = readerSettings.loadEffect == "淡出",
                                                    )
                                                }
                                            } else {
                                                Spacer(Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }
                            } else {
                                items(count = controller.pageCount, key = { it }) { index ->
                                    if (fits) {
                                        Box(
                                            modifier = Modifier.fillMaxWidth().height(viewportHeightDp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            PageItem(
                                                controller = controller,
                                                pageIndex = index,
                                                fadeIn = readerSettings.loadEffect == "淡出",
                                                modifier = Modifier.padding(horizontal = 24.dp),
                                            )
                                        }
                                    } else {
                                        PageItem(
                                            controller = controller,
                                            pageIndex = index,
                                            fadeIn = readerSettings.loadEffect == "淡出",
                                            modifier = Modifier.padding(horizontal = 24.dp),
                                        )
                                    }
                                }
                            }
                        }
                        PlatformLazyVerticalScrollbar(listState, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                    }
                }
                PlatformHorizontalScrollbar(
                    horizontal,
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(8.dp),
                )
                if (controller.toolsBusy) {
                    val swallowInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.58f))
                            .clickable(
                                interactionSource = swallowInteraction,
                                indication = null,
                                onClick = { },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color.White,
                            border = androidx.compose.foundation.BorderStroke(1.dp, DividerColor),
                            shadowElevation = 6.dp,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(color = Accent, strokeWidth = 2.5.dp, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(10.dp))
                                Text("正在处理，请稍候…", fontSize = 12.5.sp, color = Ink)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PageItem(
    controller: ReaderController,
    pageIndex: Int,
    modifier: Modifier = Modifier,
    fadeIn: Boolean = true,
) {
    var attempt by remember(pageIndex) { mutableStateOf(0) }
    val targetScale = controller.renderScale
    // 连续 Ctrl+滚轮缩放时防抖，保留旧位图直到新位图渲染完成，避免每档闪烁。
    var settledScale by remember(pageIndex) { mutableStateOf(targetScale) }
    LaunchedEffect(targetScale) {
        if (settledScale != targetScale) {
            delay(90)
            settledScale = targetScale
        }
    }
    var rendered by remember(pageIndex) { mutableStateOf<PageRenderState>(PageRenderState.Loading) }
    LaunchedEffect(controller.document, pageIndex, settledScale, attempt) {
        if (rendered !is PageRenderState.Ready) rendered = PageRenderState.Loading
        rendered = withContext(Dispatchers.Default) {
            runCatching {
                val bitmap = decodeImageBitmap(controller.document.render(pageIndex, settledScale))
                if (bitmap != null) PageRenderState.Ready(bitmap) else PageRenderState.Error("无法解码渲染结果")
            }.getOrElse { failure ->
                if (failure is CancellationException) throw failure
                PageRenderState.Error(failure.message ?: failure.toString())
            }
        }
    }
    val (widthPt, heightPt) = controller.pageSize(pageIndex)
    val pageWidth = (widthPt * PT_TO_DP * controller.zoom).dp
    val pageHeight = (heightPt * PT_TO_DP * controller.zoom).dp
    var revealed by remember(pageIndex, rendered) { mutableStateOf(false) }
    LaunchedEffect(rendered) {
        if (rendered is PageRenderState.Ready) revealed = true
    }
    val readyAlpha by animateFloatAsState(
        targetValue = if (!fadeIn || revealed) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "pageFade",
    )
    when (val current = rendered) {
        PageRenderState.Loading -> Box(
            modifier = modifier
                .width(pageWidth)
                .height(pageHeight)
                .shadow(4.dp, RoundedCornerShape(3.dp))
                .background(Color.White)
                .border(1.dp, DividerColor, RoundedCornerShape(3.dp)),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(color = Accent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
        }
        is PageRenderState.Error -> Box(
            modifier = modifier
                .width(pageWidth)
                .height(pageHeight)
                .shadow(4.dp, RoundedCornerShape(3.dp))
                .background(Color.White)
                .border(1.dp, DangerBorder, RoundedCornerShape(3.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(16.dp)) {
                Text("第 ${pageIndex + 1} 页渲染失败", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Seal)
                Spacer(Modifier.height(6.dp))
                Text(current.message, fontSize = 11.sp, color = InkSoft, textAlign = TextAlign.Center, maxLines = 3)
                Spacer(Modifier.height(10.dp))
                AppButton("重试", onClick = { attempt += 1 }, height = 28.dp)
            }
        }
        is PageRenderState.Ready -> Box(
            modifier = modifier
                .width(pageWidth)
                .height(pageHeight)
                .graphicsLayer { alpha = readyAlpha }
                .shadow(4.dp, RoundedCornerShape(3.dp))
                .background(Color.White)
                .border(1.dp, DividerColor, RoundedCornerShape(3.dp)),
        ) {
            Image(
                bitmap = current.bitmap,
                contentDescription = "第 ${pageIndex + 1} 页",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun OutlinePanel(controller: ReaderController) {
    val entries = controller.outline
    when {
        controller.outlineError != null -> Box(Modifier.fillMaxSize().padding(14.dp)) {
            Text("读取大纲失败：${controller.outlineError}", fontSize = 12.sp, color = Seal)
        }
        entries == null -> Row(
            modifier = Modifier.fillMaxSize().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(15.dp), color = Accent, strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text("正在读取大纲…", fontSize = 12.sp, color = InkSoft)
        }
        entries.isEmpty() -> Box(Modifier.fillMaxSize().padding(14.dp)) {
            Text("这份文档没有书签大纲。", fontSize = 12.sp, color = InkSoft, lineHeight = 18.sp)
        }
        else -> {
            val listState = rememberLazyListState()
            Box(Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    items(entries) { entry ->
                        val target = entry.pageIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .appClickable(
                                    onClick = { target?.let { controller.goTo(it) } },
                                    enabled = target != null,
                                    shape = RoundedCornerShape(4.dp),
                                )
                                .padding(start = (8 + entry.depth * 12).dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = entry.title,
                                modifier = Modifier.weight(1f),
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                color = if (target != null) Ink else InkSoft,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            target?.let { page ->
                                Spacer(Modifier.width(6.dp))
                                Text("${page + 1}", fontSize = 10.5.sp, color = Accent)
                            }
                        }
                    }
                }
                PlatformLazyVerticalScrollbar(listState, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun AnnotationsPanel(controller: ReaderController) {
    var comment by remember(controller) { mutableStateOf("") }
    var replyFor by remember(controller) { mutableStateOf<String?>(null) }
    var replyText by remember(controller) { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("添加批注", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Spacer(Modifier.weight(1f))
            Text("第 ${controller.pageIndex + 1} 页", fontSize = 10.5.sp, color = InkSoft)
        }
        Spacer(Modifier.height(5.dp))
        FormField(
            label = "",
            value = comment,
            onValueChange = { comment = it },
            placeholder = "批注文字（可选）",
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Text("点选本页的一行文本添加批注：", fontSize = 11.sp, color = InkSoft)
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().height(126.dp)) {
            val lines = controller.pageLines
            when {
                controller.linesError != null -> Text(
                    "读取文本行失败：${controller.linesError}",
                    fontSize = 11.sp,
                    color = Seal,
                )
                lines == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(13.dp), color = Accent, strokeWidth = 2.dp)
                    Spacer(Modifier.width(7.dp))
                    Text("正在读取文本行…", fontSize = 11.sp, color = InkSoft)
                }
                lines.isEmpty() -> Text("本页没有可标注的文本行（可能是扫描页）。", fontSize = 11.sp, color = InkSoft)
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize().border(1.dp, DividerColor, RoundedCornerShape(4.dp))
                        .padding(4.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    items(lines) { line ->
                        Column(
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .background(RailSurface)
                                .padding(horizontal = 7.dp, vertical = 5.dp),
                        ) {
                            Text(
                                line.text,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = Ink,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(2.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                listOf("highlight" to "高亮", "underline" to "下划线", "strikeout" to "删除线", "note" to "便签")
                                    .forEach { (kind, label) ->
                                        Text(
                                            text = label,
                                            fontSize = 10.5.sp,
                                            color = if (controller.annotating) InkFaint else Accent,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier
                                                .appClickable(
                                                    onClick = {
                                                        if (!controller.annotating) controller.requestAnnotation(kind, line, comment)
                                                    },
                                                    enabled = !controller.annotating,
                                                    shape = RoundedCornerShape(3.dp),
                                                )
                                                .padding(horizontal = 4.dp, vertical = 2.dp),
                                        )
                                    }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("已有批注", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Spacer(Modifier.weight(1f))
            val count = controller.annotations?.size
            if (!controller.annotations.isNullOrEmpty()) {
                Text(
                    text = "导出",
                    fontSize = 10.5.sp,
                    color = Accent,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.appClickable(
                        onClick = { controller.exportAnnotations() },
                        shape = RoundedCornerShape(3.dp),
                    ).padding(horizontal = 4.dp, vertical = 2.dp),
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(if (count == null) "…" else "$count 条", fontSize = 10.5.sp, color = InkSoft)
        }
        Spacer(Modifier.height(4.dp))
        when {
            controller.annotationsError != null -> Text(
                "读取批注失败：${controller.annotationsError}",
                fontSize = 11.sp,
                color = Seal,
            )
            controller.annotations == null -> Text("正在读取批注…", fontSize = 11.sp, color = InkSoft)
            controller.annotations.orEmpty().isEmpty() -> Text("文档里还没有批注。", fontSize = 11.sp, color = InkSoft)
            else -> LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                items(controller.annotations.orEmpty()) { annotation ->
                    Column(
                        modifier = Modifier.fillMaxWidth()
                            .appClickable(
                                onClick = { controller.goTo(annotation.pageIndex) },
                                shape = RoundedCornerShape(4.dp),
                                baseColor = Color.White,
                                hoverColor = Hover,
                            )
                            .border(1.dp, DividerColor, RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Text(
                            "第 ${annotation.pageIndex + 1} 页 · ${annotationLabel(annotation.subtype)}",
                            fontSize = 10.5.sp,
                            color = Accent,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            annotation.contents.ifBlank { "（无文字）" },
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = if (annotation.hidden) InkFaint else Ink,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val badge = buildList {
                            if (annotation.state.isNotBlank()) add(reviewStateLabel(annotation.state))
                            if (annotation.hidden) add("已隐藏")
                            if (annotation.replyTo.isNotBlank()) add("回复")
                        }
                        if (badge.isNotEmpty()) {
                            Spacer(Modifier.height(2.dp))
                            Text(badge.joinToString(" · "), fontSize = 10.sp, color = Accent)
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            AnnotAction("回复") { replyFor = if (replyFor == annotation.id) null else annotation.id }
                            AnnotAction(if (annotation.hidden) "显示" else "隐藏") {
                                controller.annotationAction(if (annotation.hidden) "显示批注" else "隐藏批注") {
                                    controller.document.withAnnotationVisibility(annotation.id, annotation.hidden)
                                }
                            }
                            AnnotAction("删除") {
                                controller.annotationAction("删除批注") {
                                    controller.document.withoutAnnotation(annotation.id)
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            listOf("通过" to "accepted", "退回" to "rejected", "完成" to "completed", "清除状态" to "none")
                                .forEach { (label, state) ->
                                    AnnotAction(label) {
                                        controller.annotationAction("设置批注状态") {
                                            controller.document.withAnnotationState(annotation.id, state)
                                        }
                                    }
                                }
                        }
                        if (replyFor == annotation.id) {
                            Spacer(Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                FormField(
                                    label = "",
                                    value = replyText,
                                    onValueChange = { replyText = it },
                                    placeholder = "输入回复内容",
                                    modifier = Modifier.weight(1f),
                                )
                                AnnotAction("发送") {
                                    val content = replyText.trim()
                                    if (content.isNotEmpty()) {
                                        controller.annotationAction("回复批注") {
                                            controller.document.withAnnotationReply(annotation.id, content)
                                        }
                                        replyText = ""
                                        replyFor = null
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
private fun AnnotAction(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        fontSize = 10.sp,
        color = Accent,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .appClickable(onClick = onClick, shape = RoundedCornerShape(3.dp))
            .padding(horizontal = 3.dp, vertical = 2.dp),
    )
}

private fun reviewStateLabel(state: String): String = when (state) {
    "Accepted" -> "已通过"
    "Rejected" -> "已退回"
    "Completed" -> "已完成"
    "Cancelled" -> "已取消"
    "Marked" -> "已标记"
    "Unmarked" -> "未标记"
    "None" -> "无状态"
    else -> state
}
private fun annotationLabel(subtype: String): String = when (subtype) {
    "Highlight" -> "高亮"
    "Underline" -> "下划线"
    "StrikeOut" -> "删除线"
    "Squiggly" -> "波浪线"
    "Text" -> "便签"
    "FreeText" -> "文本框"
    "Ink" -> "手绘"
    else -> subtype
}

@Composable
private fun TextPanel(controller: ReaderController) {
    val clipboard = LocalClipboardManager.current
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) {
        when {
            controller.textLoading -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(15.dp), color = Accent, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("正在提取文本…", fontSize = 12.sp, color = InkSoft)
            }
            controller.textError != null -> Column {
                Text("提取失败", fontSize = 12.5.sp, color = Seal, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(controller.textError.orEmpty(), fontSize = 12.sp, color = InkSoft, lineHeight = 18.sp)
                Spacer(Modifier.height(10.dp))
                AppButton("重试", onClick = { controller.retryText() }, height = 28.dp)
            }
            controller.text != null -> {
                val content = controller.text.orEmpty()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("全文文本", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    Spacer(Modifier.width(6.dp))
                    Text("${content.length} 字符", fontSize = 10.5.sp, color = InkSoft)
                    Spacer(Modifier.weight(1f))
                    AppButton(
                        text = "复制全文",
                        onClick = {
                            clipboard.setText(AnnotatedString(content))
                            controller.announce("已复制全文文本")
                        },
                        height = 26.dp,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Box(Modifier.weight(1f).border(1.dp, DividerColor, RoundedCornerShape(4.dp))) {
                    Box(Modifier.fillMaxSize().verticalScroll(scroll).padding(8.dp)) {
                        SelectionContainer {
                            Text(content, fontSize = 12.5.sp, lineHeight = 20.sp, color = Ink)
                        }
                    }
                    PlatformVerticalScrollbar(scroll, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                }
            }
            else -> Text("正在准备文本提取…", fontSize = 12.sp, color = InkSoft)
        }
    }
}

@Composable
private fun SearchPanel(controller: ReaderController) {
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FormField(
                label = "",
                value = controller.query,
                onValueChange = { controller.query = it },
                placeholder = "搜索全文",
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            AppButton(
                text = "搜索",
                onClick = { controller.submitSearch() },
                style = AppButtonStyle.Primary,
                enabled = !controller.searching,
                height = 32.dp,
            )
        }
        Spacer(Modifier.height(10.dp))
        when {
            controller.searching -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(15.dp), color = Accent, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("正在搜索…", fontSize = 12.sp, color = InkSoft)
            }
            controller.searchError != null -> Column {
                Text("搜索失败", fontSize = 12.5.sp, color = Seal, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(controller.searchError.orEmpty(), fontSize = 12.sp, color = InkSoft)
            }
            controller.hasSearched && controller.hits.isEmpty() -> Text(
                text = "没有找到“${controller.query.trim()}”",
                fontSize = 12.sp,
                color = InkSoft,
            )
            controller.hits.isNotEmpty() -> {
                val listState = rememberLazyListState()
                Text(
                    text = "共 ${controller.hits.size} 页命中",
                    fontSize = 10.5.sp,
                    color = InkSoft,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
                Box(Modifier.weight(1f)) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(controller.hits, key = { it.page }) { hit ->
                            SearchHitRow(hit = hit, onClick = { controller.goTo(hit.page - 1) })
                        }
                    }
                    PlatformLazyVerticalScrollbar(listState, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                }
            }
            else -> Text(
                text = "输入关键词搜索整篇文档，点击结果可跳转到对应页面。",
                fontSize = 12.sp,
                color = InkSoft,
                lineHeight = 18.sp,
            )
        }
    }
}

@Composable
private fun SearchHitRow(hit: SearchHit, onClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth()
            .appClickable(
                onClick = onClick,
                shape = RoundedCornerShape(4.dp),
                baseColor = Color.White,
                hoverColor = Hover,
            )
            .border(1.dp, DividerColor, RoundedCornerShape(4.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text("第 ${hit.page} 页", fontSize = 10.5.sp, color = Accent, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(3.dp))
        Text(
            text = hit.snippet,
            fontSize = 12.sp,
            color = Ink,
            lineHeight = 17.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

