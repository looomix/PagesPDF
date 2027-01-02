package com.loomix.yejian

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.loomix.yejian.ui.App
import com.loomix.yejian.ui.AppButton
import com.loomix.yejian.ui.AppButtonStyle
import com.loomix.yejian.ui.Accent
import com.loomix.yejian.ui.DialogShell
import com.loomix.yejian.ui.InfoCard
import com.loomix.yejian.ui.Ink
import com.loomix.yejian.ui.InkSoft
import com.loomix.yejian.ui.PageLensTheme
import com.loomix.yejian.ui.PdfIcon
import com.loomix.yejian.ui.WarningTone
import java.awt.Dimension
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.util.prefs.Preferences
import javax.swing.UIManager
import javax.swing.SwingUtilities
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetAdapter
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.awt.dnd.DropTargetEvent
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.StandardOpenOption
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.system.exitProcess

private val windowPrefs: Preferences? by lazy {
    runCatching { Preferences.userRoot().node("com/loomix/pagespdf") }.getOrNull()
}

private const val IPC_ACTIVATE = "__PAGESPDF_ACTIVATE__"

private class ExternalOpenEvent(val document: PickedDocument?, val activateWindow: Boolean)

private val externalOpenRequests = LinkedBlockingQueue<ExternalOpenEvent>()

/** 第二个进程把打开请求（或仅激活窗口）发送给正在运行的实例。 */
private fun sendOpenRequestToRunningInstance(lockDir: File, pathArg: String?) {
    val portFile = File(lockDir, "open-port")
    repeat(12) {
        val port = runCatching { portFile.readText().trim().toInt() }.getOrNull()
        if (port != null && port in 1..65535) {
            val sent = runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 800)
                    socket.soTimeout = 1200
                    val message = pathArg?.takeIf { it.isNotBlank() } ?: IPC_ACTIVATE
                    socket.getOutputStream().bufferedWriter(Charsets.UTF_8).use { writer ->
                        writer.write(message.replace('\n', ' ').replace('\r', ' '))
                        writer.newLine()
                    }
                }
            }.isSuccess
            if (sent) return
        }
        runCatching { Thread.sleep(90) }
    }
}

/** 主实例监听本机回环端口，接收后续进程传入的 PDF 路径并唤起已有窗口。 */
private fun startOpenRequestServer(lockDir: File): ServerSocket? {
    val server = runCatching { ServerSocket(0, 24, InetAddress.getLoopbackAddress()) }.getOrNull() ?: return null
    runCatching { File(lockDir, "open-port").writeText(server.localPort.toString()) }
    runCatching {
        Thread({
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    socket.use { client ->
                        client.soTimeout = 1500
                        val line = client.getInputStream().bufferedReader(Charsets.UTF_8).readLine()?.trim().orEmpty()
                        if (line.isEmpty() || line == IPC_ACTIVATE) {
                            externalOpenRequests.offer(ExternalOpenEvent(null, true))
                        } else {
                            val file = File(line)
                            if (file.isFile && file.name.endsWith(".pdf", ignoreCase = true)) {
                                val bytes = runCatching { file.readBytes() }.getOrNull()
                                if (bytes != null) {
                                    externalOpenRequests.offer(
                                        ExternalOpenEvent(PickedDocument(file.name, bytes, file.absolutePath), true),
                                    )
                                }
                            } else {
                                externalOpenRequests.offer(ExternalOpenEvent(null, true))
                            }
                        }
                    }
                }
                runCatching { Thread.sleep(30) }
            }
        }, "pagespdf-open-listener").apply { isDaemon = true }.start()
    }
    return server
}

private fun activateExistingWindow() {
    SwingUtilities.invokeLater {
        val frame = Frame.getFrames().firstOrNull { it.isDisplayable && it.title.startsWith("PagesPDF") } ?: return@invokeLater
        if (frame.extendedState and Frame.ICONIFIED != 0) {
            frame.extendedState = frame.extendedState and Frame.ICONIFIED.inv()
        }
        frame.isVisible = true
        frame.toFront()
        frame.requestFocus()
    }
}

private fun screenWorkArea(frame: Frame): Rectangle {
    val gc = frame.graphicsConfiguration
    val bounds = gc.bounds
    val insets = Toolkit.getDefaultToolkit().getScreenInsets(gc)
    return Rectangle(
        bounds.x + insets.left,
        bounds.y + insets.top,
        (bounds.width - insets.left - insets.right).coerceAtLeast(320),
        (bounds.height - insets.top - insets.bottom).coerceAtLeast(240),
    )
}

/** 首次启动的窗口尺寸（dp）：AWT 逻辑坐标与 Compose 的 dp 一致，按屏幕工作区留出边距。 */
private fun initialWindowSizeDp(): Pair<Double, Double> {
    val env = GraphicsEnvironment.getLocalGraphicsEnvironment()
    val work = runCatching { env.maximumWindowBounds }.getOrNull() ?: return 1280.0 to 840.0
    val width = (work.width - 32.0).coerceIn(680.0, 1280.0)
    val height = (work.height - 32.0).coerceIn(460.0, 840.0)
    return width to height
}

private fun restoreWindowGeometry(frame: Frame) {
    val work = screenWorkArea(frame)
    val prefs = windowPrefs
    val savedW = prefs?.getInt("windowWidth", 0) ?: 0
    val savedH = prefs?.getInt("windowHeight", 0) ?: 0
    val savedX = prefs?.getInt("windowX", Int.MIN_VALUE) ?: Int.MIN_VALUE
    val savedY = prefs?.getInt("windowY", Int.MIN_VALUE) ?: Int.MIN_VALUE
    val restored = savedW >= 400 && savedH >= 300 && savedX != Int.MIN_VALUE && savedY != Int.MIN_VALUE &&
        Rectangle(savedX, savedY, savedW, savedH).intersects(work)
    val width: Int
    val height: Int
    val x: Int
    val y: Int
    val margin = 16
    val maxWidth = (work.width - margin * 2).coerceAtLeast(320)
    val maxHeight = (work.height - margin * 2).coerceAtLeast(240)
    if (restored) {
        width = savedW.coerceAtMost(maxWidth)
        height = savedH.coerceAtMost(maxHeight)
        x = savedX.coerceIn(work.x + margin, work.x + work.width - width - margin)
        y = savedY.coerceIn(work.y + margin, work.y + work.height - height - margin)
    } else {
        width = frame.width.coerceAtMost(maxWidth)
        height = frame.height.coerceAtMost(maxHeight)
        x = work.x + (work.width - width) / 2
        y = work.y + (work.height - height) / 2
    }
    frame.setSize(width, height)
    frame.setLocation(x, y)
}

private fun persistWindowGeometry(frame: Frame, normalBounds: Rectangle?) {
    val prefs = windowPrefs ?: return
    runCatching {
        val maximized = (frame.extendedState and Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH
        prefs.putBoolean("windowMaximized", maximized)
        val bounds = if (maximized) normalBounds ?: frame.bounds else frame.bounds
        if (bounds.width >= 400 && bounds.height >= 300) {
            prefs.putInt("windowX", bounds.x)
            prefs.putInt("windowY", bounds.y)
            prefs.putInt("windowWidth", bounds.width)
            prefs.putInt("windowHeight", bounds.height)
            prefs.flush()
        }
    }
}

fun main(args: Array<String>) {
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    // 单实例：同一用户会话只允许一个 PagesPDF 窗口，避免两个进程同时改写同一份文件。
    val lockDir = File(
        System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
            ?: (System.getProperty("user.home") ?: ".") + File.separator + ".pagelens",
        if (System.getenv("LOCALAPPDATA") != null) "PageLens" else "",
    )
    runCatching { lockDir.mkdirs() }
    val channel = runCatching {
        FileChannel.open(
            File(lockDir, "instance.lock").toPath(),
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
        )
    }.getOrNull()
    val instanceLock: FileLock? = channel?.let { runCatching { it.tryLock() }.getOrNull() }
    if (channel != null && instanceLock == null) {
        runCatching { channel.close() }
        sendOpenRequestToRunningInstance(lockDir, args.firstOrNull())
        // 已把打开请求交给正在运行的实例；显式退出，避免 AWT 初始化留下的非守护线程让副本进程驻留。
        exitProcess(0)
    }
    val openRequestServer = startOpenRequestServer(lockDir)

    try {
        application {
            var isDirty by remember { mutableStateOf(false) }
            var documentName by remember { mutableStateOf("") }
            var confirmExit by remember { mutableStateOf(false) }
            var incomingDocument by remember { mutableStateOf<PickedDocument?>(null) }
            LaunchedEffect(Unit) {
                while (isActive) {
                    val event = withContext(Dispatchers.IO) {
                        runCatching { externalOpenRequests.poll(200, TimeUnit.MILLISECONDS) }.getOrNull()
                    } ?: continue
                    if (event.activateWindow) activateExistingWindow()
                    event.document?.let { incomingDocument = it }
                }
            }
            var dropNotice by remember { mutableStateOf<String?>(null) }
            var dragging by remember { mutableStateOf(false) }
            var saveExitToken by remember { mutableStateOf(0) }
            var mainFrame by remember { mutableStateOf<Frame?>(null) }
            var normalBounds by remember { mutableStateOf<Rectangle?>(null) }
            val initialSize = remember { initialWindowSizeDp() }
            val state = rememberWindowState(
                width = initialSize.first.dp,
                height = initialSize.second.dp,
                position = WindowPosition(Alignment.Center),
            )
            val title = buildString {
                append("PagesPDF")
                if (documentName.isNotBlank()) append(" - ").append(documentName)
                if (isDirty) append(" *")
            }
            Window(
                onCloseRequest = {
                    mainFrame?.let { persistWindowGeometry(it, normalBounds) }
                    if (isDirty) confirmExit = true else exitApplication()
                },
                title = title,
                state = state,
            ) {
                mainFrame = window
                LaunchedEffect(window) {
                    withFrameNanos { }
                    withFrameNanos { }
                    SwingUtilities.invokeLater { restoreWindowGeometry(window) }
                }
                val density = LocalDensity.current.density
                // AWT 的 Frame 尺寸使用逻辑坐标（与 Compose 的 dp 同单位），不能再次乘以屏幕缩放。
                // 最小宽度需低于 760dp 断点，保证紧凑布局可实际进入且仍保留打开文件入口。
                window.minimumSize = Dimension(680, 460)
                val dropScope = rememberCoroutineScope()
                DisposableEffect(window) {
                    // 首次恢复/夹紧窗口到工作区，避免标题栏或底部越出屏幕；同时记录正常尺寸用于下次恢复。
                    fun rememberNormalBounds() {
                        if (window.extendedState and Frame.MAXIMIZED_BOTH == 0 && window.width >= 400 && window.height >= 300) {
                            normalBounds = Rectangle(window.bounds)
                        }
                    }
                    restoreWindowGeometry(window)
                    // Compose 会在首帧按 Dp 状态重新应用窗口位置/尺寸，因此等首帧落地后再夹紧一次到屏幕工作区。
                    SwingUtilities.invokeLater { restoreWindowGeometry(window) }
                    if (windowPrefs?.getBoolean("windowMaximized", false) == true) {
                        window.extendedState = Frame.MAXIMIZED_BOTH
                    }
                    val geometryListener = object : ComponentAdapter() {
                        override fun componentResized(e: ComponentEvent?) = rememberNormalBounds()
                        override fun componentMoved(e: ComponentEvent?) = rememberNormalBounds()
                    }
                    rememberNormalBounds()
                    window.addComponentListener(geometryListener)
                    val closingListener = object : WindowAdapter() {
                        override fun windowClosing(e: WindowEvent?) {
                            persistWindowGeometry(window, normalBounds)
                        }
                    }
                    window.addWindowListener(closingListener)
                    runCatching {
                        val stream = Thread.currentThread().contextClassLoader?.getResourceAsStream("app-icon.png")
                            ?: ClassLoader.getSystemResourceAsStream("app-icon.png")
                        stream?.use { ImageIO.read(it) }?.let { window.iconImage = it }
                    }
                    val reader = java.util.concurrent.atomic.AtomicBoolean(false)
                    val listener = object : DropTargetAdapter() {
                        override fun dragEnter(dtde: DropTargetDragEvent) {
                            dragging = true
                        }

                        override fun dragOver(dtde: DropTargetDragEvent) {
                            if (!dragging) dragging = true
                        }

                        override fun dragExit(dtde: DropTargetEvent) {
                            dragging = false
                        }

                        override fun drop(event: DropTargetDropEvent) {
                            dragging = false
                            if (!reader.compareAndSet(false, true)) {
                                event.dropComplete(false)
                                return
                            }
                            event.acceptDrop(DnDConstants.ACTION_COPY)
                            val transferable = event.transferable
                            if (!transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                                reader.set(false)
                                event.dropComplete(false)
                                dropNotice = "拖入的内容不是文件，请拖入 .pdf 文档。"
                                return
                            }
                            dropScope.launch {
                                val result = runCatching {
                                    withContext(Dispatchers.IO) {
                                        @Suppress("UNCHECKED_CAST")
                                        val files = transferable.getTransferData(DataFlavor.javaFileListFlavor)
                                            as List<File>
                                        val pdfs = files.filter { it.isFile && it.name.endsWith(".pdf", ignoreCase = true) }
                                        val picked = pdfs.firstOrNull()?.let { file ->
                                            PickedDocument(file.name, file.readBytes(), file.absolutePath)
                                        }
                                        val note = when {
                                            picked == null -> "仅支持打开 PDF 文档，请拖入扩展名为 .pdf 的文件。"
                                            files.size > 1 -> "一次仅打开一个文件，已打开「${picked.displayName}」。"
                                            else -> null
                                        }
                                        picked to note
                                    }
                                }.getOrNull()
                                reader.set(false)
                                val picked = result?.first
                                val note = result?.second
                                if (note != null) dropNotice = note
                                runCatching { event.dropComplete(picked != null) }
                                if (picked != null) incomingDocument = picked
                            }
                        }
                    }
                    val dropTarget = DropTarget(
                        window,
                        DnDConstants.ACTION_COPY,
                        listener,
                        true,
                    )
                    onDispose {
                        runCatching {
                            dropTarget.removeDropTargetListener(listener)
                        }
                        runCatching { window.removeComponentListener(geometryListener) }
                        runCatching { window.removeWindowListener(closingListener) }
                    }
                }
                PageLensTheme {
                    Box(Modifier.fillMaxSize()) {
                        App(
                            initialPath = args.firstOrNull(),
                            incomingDocument = incomingDocument,
                            onIncomingConsumed = { incomingDocument = null },
                            dropNotice = dropNotice,
                            onDropNoticeConsumed = { dropNotice = null },
                            onDirtyChanged = { isDirty = it },
                            onDocumentNameChanged = { documentName = it },
                            saveAndExitToken = saveExitToken,
                            onSaveAndExitResult = { saved ->
                                if (saved) exitApplication()
                            },
                        )
                        if (dragging) {
                            Box(
                                modifier = Modifier.fillMaxSize().background(Color(0xF2FFFFFF))
                                    .padding(18.dp)
                                    .border(2.dp, Accent, RoundedCornerShape(12.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    PdfIcon(PdfIcon.Open, tint = Accent, size = 42.dp, description = "拖放打开 PDF")
                                    Spacer(Modifier.height(12.dp))
                                    Text("松开鼠标打开 PDF 文档", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                                    Spacer(Modifier.height(5.dp))
                                    Text("文档只在本机处理，不会上传", fontSize = 12.sp, color = InkSoft)
                                }
                            }
                        }
                    }
                    if (confirmExit) {
                        ExitConfirmDialog(
                            onCancel = { confirmExit = false },
                            onDiscard = { exitApplication() },
                            onSaveAndExit = { saveExitToken += 1 },
                        )
                    }
                }
            }
        }
    } finally {
        runCatching { openRequestServer?.close() }
        runCatching { File(lockDir, "open-port").delete() }
        runCatching { instanceLock?.release() }
        runCatching { channel?.close() }
    }
}

@Composable
private fun ExitConfirmDialog(onCancel: () -> Unit, onDiscard: () -> Unit, onSaveAndExit: () -> Unit) {
    DialogShell(
        title = "文档尚未保存",
        onDismiss = onCancel,
        width = 520.dp,
        footer = {
            AppButton("取消", onCancel)
            AppButton("不保存并退出", onDiscard, style = AppButtonStyle.Danger)
            AppButton("保存并退出", onSaveAndExit, style = AppButtonStyle.Primary)
        },
    ) {
        InfoCard(
            "当前文档有未保存的修改。选择「保存并退出」会先打开另存为窗口；取消保存则停留在本窗口。选择「不保存并退出」会直接丢弃本次修改。",
            tone = WarningTone,
        )
        Text(
            "PagesPDF 不会在后台驻留，也不会自动上传文档。",
            fontSize = 11.sp,
            color = InkSoft,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}
