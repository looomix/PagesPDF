package com.loomix.yejian.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.loomix.yejian.decodeImageBitmap
import com.loomix.yejian.rememberDocumentPicker
import com.loomix.yejian.rememberSaveDocumentPicker
import com.loomix.yejian.core.AnnotationItem
import com.loomix.yejian.core.NativeBridge
import com.loomix.yejian.core.OutlineEntry
import com.loomix.yejian.core.PdfDocument
import com.loomix.yejian.core.SearchHit
import com.loomix.yejian.core.TextLineBox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.time.TimeSource

@Composable
fun App(
    initialPath: String? = null,
    initialBytes: ByteArray? = null,
    initialName: String? = null,
) {
    PageLensTheme {
        val scope = rememberCoroutineScope()
        var document by remember { mutableStateOf<PdfDocument?>(null) }
        var documentName by remember { mutableStateOf("") }
        var isOpening by remember { mutableStateOf(false) }
        var errorMessage by remember { mutableStateOf<String?>(null) }
        var noticeMessage by remember { mutableStateOf<String?>(null) }

        val saveDocument = rememberSaveDocumentPicker { saved ->
            if (saved != null) noticeMessage = "已保存：$saved" else noticeMessage = null
        }

        val replaceDocument: (PdfDocument) -> Unit = { opened ->
            val previous = document
            document = opened
            previous?.let { runCatching { it.close() } }
        }

        val pickDocument = rememberDocumentPicker { picked ->
            if (!isOpening) {
                isOpening = true
                errorMessage = null
                scope.launch {
                    val result = runCatching {
                        withContext(Dispatchers.Default) { PdfDocument.openBytes(picked.bytes) }
                    }
                    isOpening = false
                    result.onSuccess { opened ->
                        replaceDocument(opened)
                        documentName = picked.displayName
                    }.onFailure { failure ->
                        errorMessage = "无法打开 ${picked.displayName}：${failure.message ?: failure}"
                    }
                }
            }
        }

        LaunchedEffect(initialPath, initialBytes, initialName) {
            if (initialBytes != null) {
                isOpening = true
                val result = runCatching {
                    withContext(Dispatchers.Default) { PdfDocument.openBytes(initialBytes) }
                }
                isOpening = false
                result.onSuccess { opened ->
                    replaceDocument(opened)
                    documentName = initialName?.takeIf { it.isNotBlank() } ?: "文档.pdf"
                }.onFailure { failure ->
                    errorMessage = "无法打开 ${initialName ?: "文档"}：${failure.message ?: failure}"
                }
                return@LaunchedEffect
            }
            val path = initialPath?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
            isOpening = true
            val result = runCatching {
                withContext(Dispatchers.Default) { PdfDocument.openPath(path) }
            }
            isOpening = false
            result.onSuccess { opened ->
                replaceDocument(opened)
                documentName = path.substringAfterLast('/').substringAfterLast('\\')
            }.onFailure { failure ->
                errorMessage = "无法打开 $path：${failure.message ?: failure}"
            }
        }

        Box(Modifier.fillMaxSize().background(Paper).safeDrawingPadding()) {
            Column(Modifier.fillMaxSize()) {
                AppHeader(
                    documentName = documentName,
                    hasDocument = document != null,
                    isOpening = isOpening,
                    onOpen = pickDocument,
                )
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    val current = document
                    if (current == null) {
                        EmptyState(isOpening = isOpening, onOpen = pickDocument)
                    } else {
                        ReaderScreen(
                            document = current,
                            documentName = documentName,
                            onDocumentReplaced = replaceDocument,
                            onSave = saveDocument,
                        )
                    }
                }
            }
            val bannerText = errorMessage ?: noticeMessage
            bannerText?.let { message ->
                ErrorBanner(
                    text = message,
                    onDismiss = {
                        errorMessage = null
                        noticeMessage = null
                    },
                    modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                )
            }
        }
    }
}

@Composable
private fun AppHeader(
    documentName: String,
    hasDocument: Boolean,
    isOpening: Boolean,
    onOpen: () -> Unit,
) {
    val version = remember { runCatching { NativeBridge.version() }.getOrNull() }
    Column {
        BoxWithConstraints(Modifier.fillMaxWidth().background(Panel)) {
            val compact = maxWidth < 600.dp
            Row(
                modifier = Modifier.fillMaxWidth().padding(
                    horizontal = if (compact) 14.dp else 20.dp,
                    vertical = if (compact) 9.dp else 11.dp,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BrandMark()
                Spacer(Modifier.width(10.dp))
                Column {
                    Text("页见", fontWeight = FontWeight.Bold, fontSize = if (compact) 16.sp else 17.sp, color = Ink)
                    if (!compact) {
                        Text("PageLens", fontSize = 10.sp, color = InkSoft, letterSpacing = 1.2.sp)
                    }
                }
                if (compact) {
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = if (hasDocument) documentName else "本地 PDF 工作台",
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontSize = 12.sp,
                        color = if (hasDocument) Ink else InkSoft,
                    )
                } else {
                    Spacer(Modifier.width(18.dp))
                    Box(Modifier.width(1.dp).height(22.dp).background(DividerColor))
                    Spacer(Modifier.width(18.dp))
                    Text(
                        text = if (hasDocument) documentName else "本地 PDF 工作台",
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontSize = 13.sp,
                        color = if (hasDocument) Ink else InkSoft,
                    )
                    if (version != null) {
                        VersionPill("M0 · v$version")
                        Spacer(Modifier.width(10.dp))
                    }
                }
                PillButton(
                    text = when {
                        isOpening -> if (compact) "打开中" else "打开中…"
                        compact -> "打开"
                        else -> "打开 PDF"
                    },
                    onClick = onOpen,
                    primary = true,
                    enabled = !isOpening,
                    compact = compact,
                )
            }
        }
        DividerLine()
    }
}

@Composable
private fun BrandMark() {
    Box(
        modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(Accent),
        contentAlignment = Alignment.Center,
    ) {
        Text("页", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
    }
}

@Composable
private fun VersionPill(text: String) {
    Surface(shape = RoundedCornerShape(999.dp), color = AccentSoft) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            fontSize = 11.sp,
            color = Accent,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun EmptyState(isOpening: Boolean, onOpen: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.widthIn(max = 720.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(28.dp))
            Surface(shape = RoundedCornerShape(999.dp), color = AccentSoft) {
                Text(
                    text = "开源 · 离线优先 · 中文优先",
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    fontSize = 12.sp,
                    color = Accent,
                    fontWeight = FontWeight.Medium,
                )
            }
            Spacer(Modifier.height(22.dp))
            Text(
                text = "每一页，都看得见、改得动。",
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                color = Ink,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = "页见 PageLens 把 PDF 的阅读、批注、整理与转换留在本机：无账号、无广告、无遥测。",
                fontSize = 14.sp,
                color = InkSoft,
                textAlign = TextAlign.Center,
                lineHeight = 22.sp,
                modifier = Modifier.widthIn(max = 540.dp),
            )
            Spacer(Modifier.height(24.dp))
            PillButton(
                text = if (isOpening) "正在打开…" else "打开一份 PDF",
                onClick = onOpen,
                primary = true,
                enabled = !isOpening,
            )
            Spacer(Modifier.height(32.dp))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth < 560.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        FeatureCard("Rust 内核", "纯 Rust 解析与渲染，不依赖商业引擎", Modifier.fillMaxWidth())
                        FeatureCard("本地处理", "文档不离开设备，无账号与遥测", Modifier.fillMaxWidth())
                        FeatureCard("双端同源", "Windows 与 Android 共用一套界面", Modifier.fillMaxWidth())
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        FeatureCard("Rust 内核", "纯 Rust 解析与渲染，不依赖商业引擎", Modifier.weight(1f))
                        FeatureCard("本地处理", "文档不离开设备，无账号与遥测", Modifier.weight(1f))
                        FeatureCard("双端同源", "Windows 与 Android 共用一套界面", Modifier.weight(1f))
                    }
                }
            }
            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun FeatureCard(title: String, description: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = Panel,
        border = BorderStroke(1.dp, DividerColor),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = Ink)
            Spacer(Modifier.height(4.dp))
            Text(description, fontSize = 12.sp, color = InkSoft, lineHeight = 18.sp)
        }
    }
}

@Composable
private fun ErrorBanner(text: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF3A1F1B),
        contentColor = Color.White,
        shadowElevation = 8.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, fontSize = 13.sp, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(14.dp))
            Text(
                "知道了",
                modifier = Modifier.clickable(onClick = onDismiss),
                color = Color(0xFFFFC9B8),
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
            )
        }
    }
}

@Composable
private fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    active: Boolean = false,
    compact: Boolean = false,
) {
    val shape = RoundedCornerShape(999.dp)
    val background = when {
        !enabled -> PaperDeep.copy(alpha = 0.75f)
        primary -> Accent
        active -> AccentSoft
        else -> Panel
    }
    val foreground = when {
        !enabled -> InkSoft.copy(alpha = 0.6f)
        primary -> Color.White
        active -> Accent
        else -> Ink
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = shape,
        color = background,
        border = if (!primary && enabled && !active) BorderStroke(1.dp, DividerColor) else null,
    ) {
        Box(
            modifier = Modifier.padding(
                horizontal = if (compact) 11.dp else 15.dp,
                vertical = if (compact) 6.dp else 8.dp,
            ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                color = foreground,
                fontSize = if (compact) 12.sp else 13.sp,
                fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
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

@Composable
private fun ReaderScreen(
    document: PdfDocument,
    documentName: String,
    onDocumentReplaced: (PdfDocument) -> Unit,
    onSave: (String, ByteArray) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val pageCount = remember(document) { runCatching { document.pageCount }.getOrDefault(0) }
    val controller = remember(document) { ReaderController(document, scope, pageCount, documentName, onDocumentReplaced, onSave) }
    DisposableEffect(controller) {
        onDispose { controller.dispose() }
    }
    if (pageCount <= 0) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("这份文档没有可显示的页面", color = InkSoft, fontSize = 14.sp)
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= 900.dp) {
            WideReader(controller, documentName)
        } else {
            CompactReader(controller, documentName)
        }
    }
}

@Stable
private class ReaderController(
    val document: PdfDocument,
    private val scope: CoroutineScope,
    val pageCount: Int,
    private val documentName: String,
    private val onDocumentReplaced: (PdfDocument) -> Unit,
    private val onSave: (String, ByteArray) -> Unit,
) {
    var pageIndex by mutableStateOf(0)
        private set

    val onDocumentReplacedCallback: (PdfDocument) -> Unit = onDocumentReplaced
    val documentFileName: String
        get() = documentName
    val saveDocumentCallback: (String, ByteArray) -> Unit
        get() = onSave

    var scale by mutableStateOf(1.0f)
        private set
    var bitmap by mutableStateOf<ImageBitmap?>(null)
        private set
    var rendering by mutableStateOf(false)
        private set
    var renderMillis by mutableStateOf<Long?>(null)
        private set
    var renderError by mutableStateOf<String?>(null)
        private set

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
    var notice by mutableStateOf<String?>(null)
        private set

    private var outlineJob: Job? = null
    private var annotationsJob: Job? = null
    private var linesJob: Job? = null
    private var saveJob: Job? = null
    private var renderJob: Job? = null
    private var textJob: Job? = null
    private var searchJob: Job? = null
    private var renderToken = 0

    init {
        if (pageCount > 0) scheduleRender()
    }

    fun goTo(index: Int) {
        val target = index.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        if (target != pageIndex) {
            pageIndex = target
            scheduleRender()
        }
    }

    fun zoomBy(delta: Float) = updateScale(scale + delta)

    fun updateScale(value: Float) {
        val next = ((value * 100f).roundToInt() / 100f).coerceIn(MIN_SCALE, MAX_SCALE)
        if (next != scale) {
            scale = next
            scheduleRender()
        }
    }

    fun retryRender() = scheduleRender()

    private fun scheduleRender() {
        val token = ++renderToken
        renderJob?.cancel()
        rendering = true
        renderError = null
        val page = pageIndex
        val currentScale = scale
        renderJob = scope.launch {
            val mark = TimeSource.Monotonic.markNow()
            try {
                val png = withContext(Dispatchers.Default) { document.render(page, currentScale) }
                val decoded = withContext(Dispatchers.Default) { decodeImageBitmap(png) }
                    ?: error("无法解码渲染结果")
                if (token != renderToken) return@launch
                bitmap = decoded
                renderMillis = mark.elapsedNow().inWholeMilliseconds
                rendering = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                if (token == renderToken) {
                    renderError = failure.message ?: failure.toString()
                    rendering = false
                }
            }
        }
    }

    fun ensureText() {
        if (text != null || textLoading) return
        textLoading = true
        textError = null
        textJob = scope.launch {
            try {
                text = withContext(Dispatchers.Default) { document.extractText() }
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
                hits = withContext(Dispatchers.Default) { document.search(term) }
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
        notice = null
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
                notice = "已添加批注，正在保存到文档…"
                onDocumentReplaced(updated)
            }.onFailure { failure ->
                notice = "添加批注失败：${failure.message ?: failure}"
            }
            annotating = false
        }
    }

    fun saveAs() {
        if (saveJob?.isActive == true) return
        notice = "正在准备另存为…"
        saveJob = scope.launch {
            val result = runCatching {
                withContext(Dispatchers.Default) { document.bytes() }
            }
            result.onSuccess { bytes ->
                val base = documentName.substringAfterLast('/').substringAfterLast('\\')
                val suggested = if (base.endsWith(".pdf", ignoreCase = true)) base else "${base.ifBlank { "document" }}.pdf"
                onSave(suggested, bytes)
            }.onFailure { failure ->
                notice = "读取文档失败：${failure.message ?: failure}"
            }
        }
    }

    fun dispose() {
        outlineJob?.cancel()
        annotationsJob?.cancel()
        linesJob?.cancel()
        saveJob?.cancel()
        renderJob?.cancel()
        textJob?.cancel()
        searchJob?.cancel()
        runCatching { document.close() }
    }

    companion object {
        const val MIN_SCALE = 0.5f
        const val MAX_SCALE = 4.0f
    }
}

@Composable
private fun WideReader(controller: ReaderController, documentName: String) {
    var panel by remember { mutableStateOf(RightPanel.Text) }
    Column(Modifier.fillMaxSize()) {
        ReaderToolbar(controller, compact = false)
        DividerLine()
        Row(Modifier.fillMaxWidth().weight(1f)) {
            PageSidebar(controller, documentName, Modifier.width(188.dp).fillMaxHeight())
            Box(Modifier.width(1.dp).fillMaxHeight().background(DividerColor))
            PageCanvas(controller, Modifier.weight(1f).fillMaxHeight())
            Box(Modifier.width(1.dp).fillMaxHeight().background(DividerColor))
            RightPanelPane(
                controller = controller,
                panel = panel,
                onPanelChange = { panel = it },
                modifier = Modifier.width(330.dp).fillMaxHeight(),
            )
        }
    }
}

@Composable
private fun CompactReader(controller: ReaderController, documentName: String) {
    var tab by remember { mutableStateOf(CompactTab.Read) }
    LaunchedEffect(tab, controller) {
        if (tab == CompactTab.Text) controller.ensureText()
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().background(Panel).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = documentName.ifBlank { "文档" },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                    color = Ink,
                )
                Text(
                    text = "第 ${controller.pageIndex + 1} / ${controller.pageCount} 页",
                    fontSize = 11.sp,
                    color = InkSoft,
                )
            }
            ZoomControls(controller)
            Spacer(Modifier.width(4.dp))
            PillButton(text = "保存", onClick = { controller.saveAs() }, compact = true)
        }
        DividerLine()
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when (tab) {
                CompactTab.Read -> Column(Modifier.fillMaxSize()) {
                    PageCanvas(controller, Modifier.fillMaxWidth().weight(1f))
                    DividerLine()
                    Row(
                        modifier = Modifier.fillMaxWidth().background(Panel).padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PillButton(
                            text = "上一页",
                            onClick = { controller.goTo(controller.pageIndex - 1) },
                            enabled = controller.pageIndex > 0,
                            compact = true,
                        )
                        Spacer(Modifier.width(16.dp))
                        Text(
                            "${controller.pageIndex + 1} / ${controller.pageCount}",
                            fontSize = 12.sp,
                            color = InkSoft,
                        )
                        Spacer(Modifier.width(16.dp))
                        PillButton(
                            text = "下一页",
                            onClick = { controller.goTo(controller.pageIndex + 1) },
                            enabled = controller.pageIndex < controller.pageCount - 1,
                            compact = true,
                        )
                    }
                }
                CompactTab.Text -> Box(Modifier.fillMaxSize().background(Panel)) {
                    TextPanel(controller)
                }
                CompactTab.Search -> Box(Modifier.fillMaxSize().background(Panel)) {
                    SearchPanel(controller)
                }
                CompactTab.Tools -> Box(Modifier.fillMaxSize().background(Panel)) {
                    ToolsPanel(controller)
                }
            }
        }
        DividerLine()
        Row(
            modifier = Modifier.fillMaxWidth().background(Panel).padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            CompactTab.entries.forEach { entry ->
                TabButton(
                    label = entry.label,
                    selected = tab == entry,
                    onClick = {
                        tab = entry
                        if (entry == CompactTab.Text) controller.ensureText()
                    },
                )
            }
        }
    }
}

private enum class CompactTab(val label: String) {
    Read("阅读"),
    Text("文本"),
    Search("搜索"),
    Tools("整理"),
}

@Composable
private fun TabButton(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) AccentSoft else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            color = if (selected) Accent else InkSoft,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
private fun ReaderToolbar(controller: ReaderController, compact: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().background(Panel).padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PillButton(
            text = "上一页",
            onClick = { controller.goTo(controller.pageIndex - 1) },
            enabled = controller.pageIndex > 0,
            compact = true,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = "${controller.pageIndex + 1} / ${controller.pageCount}",
            fontSize = 13.sp,
            color = Ink,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.width(10.dp))
        PillButton(
            text = "下一页",
            onClick = { controller.goTo(controller.pageIndex + 1) },
            enabled = controller.pageIndex < controller.pageCount - 1,
            compact = true,
        )
        if (!compact) {
            Spacer(Modifier.width(16.dp))
            controller.renderMillis?.let { millis ->
                Text("渲染 ${millis} ms", fontSize = 11.sp, color = InkSoft)
            }
        }
        Spacer(Modifier.weight(1f))
        ZoomControls(controller)
        if (!compact) {
            Spacer(Modifier.width(8.dp))
            PillButton(text = "另存为", onClick = { controller.saveAs() }, compact = true)
        }
    }
}

@Composable
private fun ZoomControls(controller: ReaderController) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        PillButton(
            text = "−",
            onClick = { controller.zoomBy(-0.25f) },
            enabled = controller.scale > ReaderController.MIN_SCALE,
            compact = true,
        )
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .clickable { controller.updateScale(1f) }
                .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            Text(
                text = "${(controller.scale * 100f).roundToInt()}%",
                fontSize = 12.sp,
                color = Ink,
                fontWeight = FontWeight.Medium,
            )
        }
        PillButton(
            text = "+",
            onClick = { controller.zoomBy(0.25f) },
            enabled = controller.scale < ReaderController.MAX_SCALE,
            compact = true,
        )
    }
}

@Composable
private fun PageSidebar(controller: ReaderController, documentName: String, modifier: Modifier = Modifier) {
    Column(modifier.background(Panel).padding(12.dp)) {
        Text(
            "页面",
            fontSize = 11.sp,
            color = InkSoft,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.sp,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
        )
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(count = controller.pageCount) { index ->
                val selected = index == controller.pageIndex
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) AccentSoft else Color.Transparent)
                        .clickable { controller.goTo(index) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${index + 1}",
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) Accent else InkSoft,
                        modifier = Modifier.width(26.dp),
                    )
                    Text(
                        text = "第 ${index + 1} 页",
                        fontSize = 12.sp,
                        color = if (selected) Accent else InkSoft,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        DividerLine()
        Column(Modifier.padding(top = 10.dp, start = 4.dp, end = 4.dp)) {
            Text(
                text = documentName.ifBlank { "未命名文档" },
                fontSize = 11.sp,
                color = Ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text("共 ${controller.pageCount} 页", fontSize = 11.sp, color = InkSoft)
            controller.renderMillis?.let { millis ->
                Text("渲染 $millis ms", fontSize = 11.sp, color = InkSoft)
            }
        }
    }
}

@Composable
private fun PageCanvas(controller: ReaderController, modifier: Modifier = Modifier) {
    val horizontal = rememberScrollState()
    val vertical = rememberScrollState()
    Box(modifier.background(PaperDeep)) {
        val bitmap = controller.bitmap
        when {
            controller.renderError != null -> Column(
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("渲染失败", fontWeight = FontWeight.SemiBold, color = Seal, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = controller.renderError.orEmpty(),
                    color = InkSoft,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(14.dp))
                PillButton("重试", onClick = { controller.retryRender() }, compact = true)
            }
            bitmap == null -> CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = Accent,
                strokeWidth = 3.dp,
            )
            else -> {
                Box(
                    modifier = Modifier.fillMaxSize().verticalScroll(vertical).horizontalScroll(horizontal),
                    contentAlignment = Alignment.TopStart,
                ) {
                    val density = LocalDensity.current
                    val widthDp: Dp = with(density) { (bitmap.width / density.density).toDp() }
                    val heightDp: Dp = with(density) { (bitmap.height / density.density).toDp() }
                    Box(
                        modifier = Modifier
                            .padding(28.dp)
                            .shadow(8.dp, RoundedCornerShape(3.dp))
                            .background(Color.White),
                    ) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = "第 ${controller.pageIndex + 1} 页",
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.size(width = widthDp, height = heightDp),
                        )
                    }
                }
                if (controller.rendering) {
                    Surface(
                        modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                        shape = RoundedCornerShape(999.dp),
                        color = Panel,
                        shadowElevation = 2.dp,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                color = Accent,
                                strokeWidth = 1.5.dp,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("渲染中", fontSize = 11.sp, color = InkSoft)
                        }
                    }
                }
            }
        }
    }
}

private enum class RightPanel(val label: String) {
    Text("文本"),
    Outline("大纲"),
    Annot("批注"),
    Search("搜索"),
    Tools("整理"),
}

@Composable
private fun RightPanelPane(
    controller: ReaderController,
    panel: RightPanel,
    onPanelChange: (RightPanel) -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(panel, controller, controller.pageIndex) {
        when (panel) {
            RightPanel.Text -> controller.ensureText()
            RightPanel.Outline -> controller.ensureOutline()
            RightPanel.Annot -> {
                controller.refreshAnnotations()
                controller.ensurePageLines()
            }
            RightPanel.Search -> Unit
            RightPanel.Tools -> Unit
        }
    }
    Column(modifier.background(Panel)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RightPanel.entries.forEach { entry ->
                val selected = entry == panel
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (selected) AccentSoft else Color.Transparent)
                        .clickable {
                            onPanelChange(entry)
                            if (entry == RightPanel.Text) controller.ensureText()
                        }
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = entry.label,
                        fontSize = 12.sp,
                        color = if (selected) Accent else InkSoft,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
        DividerLine()
        Box(Modifier.fillMaxSize()) {
            when (panel) {
                RightPanel.Text -> TextPanel(controller)
                RightPanel.Outline -> OutlinePanel(controller)
                RightPanel.Annot -> AnnotationsPanel(controller)
                RightPanel.Search -> SearchPanel(controller)
                RightPanel.Tools -> ToolsPanel(controller)
            }
        }
    }
}

@Composable
private fun ToolsPanel(controller: ReaderController) {
    DocumentToolsPanel(
        document = controller.document,
        pageCount = controller.pageCount,
        currentPage = controller.pageIndex,
        documentName = controller.documentFileName,
        onReplaced = controller.onDocumentReplacedCallback,
        onSave = controller.saveDocumentCallback,
    )
}


@Composable
private fun OutlinePanel(controller: ReaderController) {
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp)) {
        val entries = controller.outline
        when {
            controller.outlineError != null -> Text(
                text = "读取大纲失败：${controller.outlineError}",
                fontSize = 12.sp,
                color = Seal,
            )
            entries == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Accent, strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("正在读取大纲…", fontSize = 12.sp, color = InkSoft)
            }
            entries.isEmpty() -> Text(
                text = "这份文档没有书签大纲。",
                fontSize = 12.sp,
                color = InkSoft,
                lineHeight = 18.sp,
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(entries) { entry ->
                    val target = entry.pageIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = target != null) { target?.let { controller.goTo(it) } }
                            .padding(start = (10 + entry.depth * 14).dp, end = 10.dp, top = 7.dp, bottom = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = entry.title,
                            modifier = Modifier.weight(1f),
                            fontSize = 12.sp,
                            color = if (target != null) Ink else InkSoft,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        target?.let { page ->
                            Spacer(Modifier.width(8.dp))
                            Text("${page + 1}", fontSize = 11.sp, color = Accent)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnnotationsPanel(controller: ReaderController) {
    var comment by remember(controller) { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp)) {
        Text("添加批注", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = comment,
            onValueChange = { comment = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("批注文字（可选）", fontSize = 12.sp) },
            textStyle = TextStyle(fontSize = 12.sp),
        )
        Spacer(Modifier.height(8.dp))
        Text("点选第 ${controller.pageIndex + 1} 页的一行文本：", fontSize = 11.sp, color = InkSoft)
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().height(168.dp)) {
            val lines = controller.pageLines
            when {
                controller.linesError != null -> Text(
                    "读取文本行失败：${controller.linesError}",
                    fontSize = 11.sp,
                    color = Seal,
                )
                lines == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), color = Accent, strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("正在读取文本行…", fontSize = 11.sp, color = InkSoft)
                }
                lines.isEmpty() -> Text("本页没有可标注的文本行（可能是扫描页）。", fontSize = 11.sp, color = InkSoft)
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    items(lines) { line ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(Paper)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        ) {
                            Text(
                                line.text,
                                fontSize = 11.sp,
                                color = Ink,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(3.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                listOf("highlight" to "高亮", "underline" to "下划线", "strikeout" to "删除线", "note" to "便签")
                                    .forEach { (kind, label) ->
                                        Text(
                                            text = label,
                                            fontSize = 11.sp,
                                            color = Accent,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .clickable(enabled = !controller.annotating) {
                                                    controller.requestAnnotation(kind, line, comment)
                                                }
                                                .padding(horizontal = 6.dp, vertical = 3.dp),
                                        )
                                    }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        DividerLine()
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("已有批注", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Spacer(Modifier.weight(1f))
            val count = controller.annotations?.size
            Text(
                text = if (count == null) "…" else "$count 条",
                fontSize = 11.sp,
                color = InkSoft,
            )
        }
        Spacer(Modifier.height(6.dp))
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
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(controller.annotations.orEmpty()) { annotation ->
                    Surface(
                        onClick = { controller.goTo(annotation.pageIndex) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                        color = Paper,
                        border = BorderStroke(1.dp, DividerColor),
                    ) {
                        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                            Text(
                                "第 ${annotation.pageIndex + 1} 页 · ${annotationLabel(annotation.subtype)}",
                                fontSize = 11.sp,
                                color = Accent,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                annotation.contents.ifBlank { "（无文字）" },
                                fontSize = 11.sp,
                                color = Ink,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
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
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp)) {
        when {
            controller.textLoading -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Accent, strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("正在提取文本…", fontSize = 12.sp, color = InkSoft)
            }
            controller.textError != null -> Column {
                Text("提取失败", fontSize = 13.sp, color = Seal, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(controller.textError.orEmpty(), fontSize = 12.sp, color = InkSoft, lineHeight = 18.sp)
                Spacer(Modifier.height(12.dp))
                PillButton("重试", onClick = { controller.retryText() }, compact = true)
            }
            controller.text != null -> {
                val content = controller.text.orEmpty()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("全文文本", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    Spacer(Modifier.weight(1f))
                    Text("${content.length} 字符", fontSize = 11.sp, color = InkSoft)
                }
                Spacer(Modifier.height(8.dp))
                Box(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    SelectionContainer {
                        Text(content, fontSize = 13.sp, lineHeight = 21.sp, color = Ink)
                    }
                }
            }
            else -> Text("正在准备文本提取…", fontSize = 12.sp, color = InkSoft)
        }
    }
}

@Composable
private fun SearchPanel(controller: ReaderController) {
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = controller.query,
                onValueChange = { controller.query = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("搜索全文", fontSize = 13.sp) },
                textStyle = TextStyle(fontSize = 13.sp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { controller.submitSearch() }),
            )
            Spacer(Modifier.width(8.dp))
            PillButton(
                text = "搜索",
                onClick = { controller.submitSearch() },
                primary = true,
                enabled = !controller.searching,
                compact = true,
            )
        }
        Spacer(Modifier.height(12.dp))
        when {
            controller.searching -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Accent, strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("正在搜索…", fontSize = 12.sp, color = InkSoft)
            }
            controller.searchError != null -> Column {
                Text("搜索失败", fontSize = 13.sp, color = Seal, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(controller.searchError.orEmpty(), fontSize = 12.sp, color = InkSoft)
            }
            controller.hasSearched && controller.hits.isEmpty() -> Text(
                text = "没有找到“${controller.query.trim()}”",
                fontSize = 12.sp,
                color = InkSoft,
            )
            controller.hits.isNotEmpty() -> {
                Text(
                    text = "共 ${controller.hits.size} 页命中",
                    fontSize = 11.sp,
                    color = InkSoft,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(controller.hits, key = { it.page }) { hit ->
                        SearchHitRow(hit = hit, onClick = { controller.goTo(hit.page - 1) })
                    }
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
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = Paper,
        border = BorderStroke(1.dp, DividerColor),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text("第 ${hit.page} 页", fontSize = 11.sp, color = Accent, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                text = hit.snippet,
                fontSize = 12.sp,
                color = Ink,
                lineHeight = 18.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
