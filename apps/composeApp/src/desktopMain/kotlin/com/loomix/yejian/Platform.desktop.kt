package com.loomix.yejian

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.loomix.yejian.ui.normalizeOutputFileName
import org.jetbrains.skia.Image
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.net.URI
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.concurrent.TimeUnit
import java.util.prefs.Preferences
import javax.swing.JFileChooser

// 文件选择与导出目录记忆：跨会话写入用户偏好，下次打开直接定位到上次位置。
private val desktopPrefs: Preferences? by lazy {
    runCatching { Preferences.userRoot().node("com/loomix/pagespdf") }.getOrNull()
}

private var lastExportDirectory: String? = null
private var lastOpenDirectory: String? = null

private fun storedDirectory(key: String): String? {
    val value = runCatching { desktopPrefs?.get(key, null) }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
    return value.takeIf { File(it).isDirectory }
}

private fun rememberDirectory(key: String, path: String?): String? {
    if (path != null) {
        runCatching { desktopPrefs?.put(key, path) }
        if (key == "openDir") lastOpenDirectory = path
        if (key == "saveDir") lastOpenDirectory = path
    }
    val resolved = path ?: storedDirectory(key)
    if (key == "openDir" || key == "saveDir") lastOpenDirectory = lastOpenDirectory ?: resolved
    if (key == "exportDir") lastExportDirectory = lastExportDirectory ?: resolved
    return resolved
}

/** 以主窗口作为原生对话框的 owner，保证对话框居中、层级正确、最小化时跟随主窗口。 */
private fun activeOwner(): Frame? =
    Frame.getFrames().firstOrNull { it is Frame && it.isVisible && (it.title ?: "").startsWith("PagesPDF") }

/**
 * 原子写入：先写入目标目录下的临时文件并刷盘，成功后再替换目标文件。
 * 覆盖已有文件时即使中途失败（磁盘不足、被中断）也不会把原文件写坏。
 */
internal fun atomicWrite(target: File, bytes: ByteArray): String {
    val directory = target.absoluteFile.parentFile ?: error("无法确定保存目录")
    if (!directory.exists() && !directory.mkdirs()) error("无法创建保存目录：${directory.path}")
    val temp = Files.createTempFile(directory.toPath(), ".pagespdf-", ".tmp")
    try {
        FileChannel.open(temp, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).use { channel ->
            var offset = 0
            while (offset < bytes.size) {
                offset += channel.write(java.nio.ByteBuffer.wrap(bytes, offset, bytes.size - offset))
            }
            channel.force(true)
        }
        try {
            Files.move(temp, target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(temp, target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        return target.absolutePath
    } catch (failure: Throwable) {
        runCatching { Files.deleteIfExists(temp) }
        throw failure
    }
}

private fun friendlyIoError(error: Throwable): String {
    val raw = (error.message ?: error.javaClass.simpleName).trim()
    return when {
        raw.contains("Access is denied", ignoreCase = true) || raw.contains("拒绝访问") -> "没有访问权限"
        raw.contains("being used by another process", ignoreCase = true) || raw.contains("正由另一程序使用") -> "文件正被其他程序占用"
        raw.contains("No such file", ignoreCase = true) || raw.contains("找不到") -> "文件不存在或已被移动"
        raw.contains("No space left", ignoreCase = true) || raw.contains("磁盘空间不足") -> "磁盘空间不足"
        else -> raw.take(120).ifBlank { "系统读写失败" }
    }
}

@Composable
actual fun rememberDocumentPicker(
    onError: (String) -> Unit,
    onPicked: (PickedDocument) -> Unit,
): () -> Unit {
    val currentOnPicked = rememberUpdatedState(onPicked)
    val currentOnError = rememberUpdatedState(onError)
    val scope = rememberCoroutineScope()
    return remember(scope) {
        {
            scope.launch {
                val dialog = FileDialog(activeOwner(), "选择 PDF", FileDialog.LOAD)
                rememberDirectory("openDir", null)?.let { dialog.directory = it }
                dialog.file = "*.pdf"
                dialog.isVisible = true
                val directory = dialog.directory
                val file = dialog.file
                if (directory != null && file != null) {
                    rememberDirectory("openDir", directory)
                    val chosen = File(directory, file)
                    val result = withContext(Dispatchers.IO) {
                        runCatching { chosen.readBytes() }
                    }
                    result.onSuccess { bytes ->
                        currentOnPicked.value(PickedDocument(chosen.name, bytes, chosen.absolutePath))
                    }.onFailure { failure ->
                        currentOnError.value("无法读取「${chosen.name}」：${friendlyIoError(failure)}。")
                    }
                }
            }
        }
    }
}

actual fun decodeImageBitmap(bytes: ByteArray): ImageBitmap? =
    runCatching { Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()

@Composable
actual fun rememberBrandLogo(): ImageBitmap? = remember {
    runCatching {
        val stream = Thread.currentThread().contextClassLoader?.getResourceAsStream("app-icon.png")
            ?: ClassLoader.getSystemResourceAsStream("app-icon.png")
        stream?.use { decodeImageBitmap(it.readBytes()) }
    }.getOrNull()
}

@Composable
actual fun rememberSaveDocumentPicker(
    onError: (String) -> Unit,
    onResult: (String?) -> Unit,
): (String, ByteArray) -> Unit {
    val currentOnResult = rememberUpdatedState(onResult)
    val currentOnError = rememberUpdatedState(onError)
    val scope = rememberCoroutineScope()
    return remember(scope) {
        { suggestedName, bytes ->
            scope.launch {
                val dialog = FileDialog(activeOwner(), "保存 PDF", FileDialog.SAVE)
                rememberDirectory("saveDir", null)?.let { dialog.directory = it }
                dialog.file = suggestedName
                dialog.isVisible = true
                val directory = dialog.directory
                val file = dialog.file
                if (directory == null || file == null) {
                    currentOnResult.value(null)
                } else {
                    rememberDirectory("saveDir", directory)
                    val target = File(directory, normalizeOutputFileName(file, suggestedName))
                    val outcome = withContext(Dispatchers.IO) {
                        runCatching { atomicWrite(target, bytes) }
                    }
                    outcome.onSuccess { path -> currentOnResult.value(path) }
                        .onFailure { failure ->
                            currentOnError.value("无法保存到「${target.name}」：${friendlyIoError(failure)}。")
                        }
                }
            }
        }
    }
}

@Composable
actual fun rememberImagePicker(
    multiple: Boolean,
    onError: (String) -> Unit,
    onPicked: (PickedDocument) -> Unit,
): () -> Unit {
    val currentOnPicked = rememberUpdatedState(onPicked)
    val currentOnError = rememberUpdatedState(onError)
    val scope = rememberCoroutineScope()
    return remember(scope, multiple) {
        {
            scope.launch {
                val dialog = FileDialog(activeOwner(), if (multiple) "选择图片（可多选）" else "选择图片", FileDialog.LOAD)
                rememberDirectory("imageDir", null)?.let { dialog.directory = it }
                dialog.file = "*.png;*.jpg;*.jpeg;*.webp;*.bmp;*.tif;*.tiff"
                dialog.isMultipleMode = multiple
                dialog.isVisible = true
                val directory = dialog.directory
                val files: List<File> = if (directory == null) emptyList() else {
                    if (multiple) dialog.files?.toList().orEmpty() else listOfNotNull(dialog.file?.let { File(directory, it) })
                }
                if (directory != null && files.isNotEmpty()) {
                    rememberDirectory("imageDir", directory)
                    val loaded = withContext(Dispatchers.IO) {
                        files.map { file ->
                            file to runCatching { file.readBytes() }
                        }
                    }
                    val failures = mutableListOf<String>()
                    for ((file, result) in loaded) {
                        result.onSuccess { bytes -> currentOnPicked.value(PickedDocument(file.name, bytes)) }
                            .onFailure { failure -> failures += "「${file.name}」${friendlyIoError(failure)}" }
                    }
                    if (failures.isNotEmpty()) {
                        currentOnError.value("部分图片读取失败：" + failures.joinToString("；") + "。")
                    }
                }
            }
        }
    }
}

@Composable
actual fun rememberDefaultExportDirectory(): String =
    remember {
        val fallback = File(System.getProperty("user.home") ?: ".", "PagesPDF").absolutePath
        lastExportDirectory ?: rememberDirectory("exportDir", null) ?: fallback
    }

@Composable
actual fun rememberDirectoryPicker(onPicked: (String) -> Unit): () -> Unit {
    val currentOnPicked = rememberUpdatedState(onPicked)
    return remember {
        {
            val chooser = JFileChooser().apply {
                dialogTitle = "选择导出目录"
                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                isAcceptAllFileFilterUsed = false
                approveButtonText = "选择此文件夹"
                val current = lastExportDirectory ?: rememberDirectory("exportDir", null)
                if (current != null) currentDirectory = File(current)
            }
            if (chooser.showOpenDialog(activeOwner()) == JFileChooser.APPROVE_OPTION) {
                chooser.selectedFile?.absolutePath?.let { picked ->
                    lastExportDirectory = picked
                    rememberDirectory("exportDir", picked)
                    currentOnPicked.value(picked)
                }
            }
        }
    }
}

@Composable
actual fun rememberExternalOpener(): (String) -> Unit = remember {
    { url ->
        runCatching {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(url))
            } else {
                ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start()
            }
        }
    }
}

actual fun openFolder(path: String): Boolean = runCatching {
    val dir = File(path)
    if (!dir.exists()) dir.mkdirs()
    if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
        Desktop.getDesktop().open(dir)
        true
    } else {
        false
    }
}.getOrDefault(false)

@OptIn(ExperimentalFoundationApi::class)
@Composable
actual fun AppTooltip(text: String, content: @Composable () -> Unit) {
    TooltipArea(
        tooltip = {
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = Color(0xFF2B2B2B),
                shadowElevation = 2.dp,
            ) {
                Text(
                    text = text,
                    color = Color.White,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Normal,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                )
            }
        },
        delayMillis = 450,
        content = content,
    )
}

@Composable
actual fun PlatformVerticalScrollbar(scrollState: ScrollState, modifier: Modifier) {
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(scrollState),
        modifier = modifier.width(8.dp),
    )
}

@Composable
actual fun PlatformHorizontalScrollbar(scrollState: ScrollState, modifier: Modifier) {
    HorizontalScrollbar(
        adapter = rememberScrollbarAdapter(scrollState),
        modifier = modifier,
    )
}

@Composable
actual fun PlatformLazyVerticalScrollbar(state: LazyListState, modifier: Modifier) {
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(state),
        modifier = modifier.width(8.dp),
    )
}

private val appPreferences: Preferences by lazy { Preferences.userRoot().node("com/loomix/pagespdf") }

actual fun loadPreference(key: String): String? =
    runCatching { appPreferences.get(key, null) }.getOrNull()

actual fun savePreference(key: String, value: String) {
    runCatching {
        appPreferences.put(key, value)
        appPreferences.flush()
    }
}

actual fun removePreference(key: String) {
    runCatching {
        appPreferences.remove(key)
        appPreferences.flush()
    }
}

actual fun isExistingFile(path: String): Boolean =
    path.isNotBlank() && runCatching { File(path).isFile }.getOrDefault(false)

/** 重新登记 .pdf 打开方式候选，并打开 Windows 默认应用设置页由用户确认。 */
actual fun requestSetDefaultPdfReader() {
    runCatching {
        val exePath = resolveLauncherExePath()
        if (exePath != null) {
            val appDir = File(exePath).parentFile
            val script = File(appDir, "packaging/register-file-associations.ps1")
            if (script.isFile) {
                val process = ProcessBuilder(
                    "powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass",
                    "-File", script.absolutePath, "-ExePath", exePath,
                ).redirectErrorStream(true).start()
                process.waitFor(8, TimeUnit.SECONDS)
            }
        }
    }
    runCatching {
        ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", "ms-settings:defaultapps").start()
    }
}

private fun resolveLauncherExePath(): String? {
    val jpackagePath = System.getProperty("jpackage.app-path")?.takeIf { File(it).isFile }
    if (jpackagePath != null) return File(jpackagePath).absolutePath
    val candidates = buildList {
        val command = ProcessHandle.current().info().command().orElse("")
        if (command.isNotBlank()) add(File(command).parentFile)
        System.getProperty("user.dir")?.let { add(File(it)) }
    }
    for (base in candidates) {
        var dir: File? = base
        repeat(6) {
            val current = dir ?: return@repeat
            val candidate = File(current, "PagesPDF.exe")
            if (candidate.isFile) return candidate.absolutePath
            dir = current.parentFile
        }
    }
    return null
}

actual fun writeBytesToDirectory(directory: String, fileName: String, bytes: ByteArray): String {
    val dir = File(directory)
    if (!dir.exists() && !dir.mkdirs()) error("无法创建输出目录：$directory")
    return atomicWrite(File(dir, fileName), bytes)
}

private fun xmlEscape(value: String): String = buildString(value.length + 16) {
    for (ch in value) {
        when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            '\t' -> append(" ")
            else -> if (ch.code < 0x20 && ch != '\n' && ch != '\r') append(' ') else append(ch)
        }
    }
}

actual fun buildTextDocx(title: String, pageTexts: List<String>): ByteArray {
    val body = StringBuilder()
    fun paragraph(text: String, bold: Boolean = false, sizeHalfPt: Int = 21, pageBreakAfter: Boolean = false) {
        body.append("<w:p>")
        body.append("<w:pPr>")
        if (bold) body.append("<w:rPr><w:b/></w:rPr>")
        body.append("<w:spacing w:after=\"120\"/>")
        body.append("</w:pPr>")
        body.append("<w:r><w:rPr>")
        if (bold) body.append("<w:b/>")
        body.append("<w:sz w:val=\"").append(sizeHalfPt).append("\"/><w:szCs w:val=\"").append(sizeHalfPt).append("\"/>")
        body.append("<w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:eastAsia=\"Microsoft YaHei\"/>")
        body.append("</w:rPr><w:t xml:space=\"preserve\">").append(xmlEscape(text)).append("</w:t></w:r>")
        if (pageBreakAfter) body.append("<w:r><w:br w:type=\"page\"/></w:r>")
        body.append("</w:p>")
    }
    paragraph(title.ifBlank { "PagesPDF 导出文档" }, bold = true, sizeHalfPt = 32)
    pageTexts.forEachIndexed { index, text ->
        if (pageTexts.size > 1) paragraph("第 ${index + 1} 页", bold = true, sizeHalfPt = 22)
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        if (lines.all { it.isBlank() }) {
            paragraph("（本页未检测到可提取文字，可使用 OCR 识别后再导出）")
        } else {
            lines.forEach { line -> paragraph(line.trimEnd()) }
        }
        if (index != pageTexts.lastIndex) {
            body.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
        }
    }
    val documentXml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
        "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>" +
        body + "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\"/></w:sectPr></w:body></w:document>"
    val contentTypes = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
        "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
        "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
        "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
        "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
        "</Types>"
    val rels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
        "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
        "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>" +
        "</Relationships>"
    val out = java.io.ByteArrayOutputStream()
    java.util.zip.ZipOutputStream(out).use { zip ->
        fun put(name: String, content: String) {
            zip.putNextEntry(java.util.zip.ZipEntry(name))
            zip.write(content.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        put("[Content_Types].xml", contentTypes)
        put("_rels/.rels", rels)
        put("word/document.xml", documentXml)
    }
    return out.toByteArray()
}

actual fun buildTextXlsx(title: String, pageTexts: List<String>): ByteArray = buildTextXlsxImpl(title, pageTexts)

actual fun buildTextPptx(title: String, pageTexts: List<String>): ByteArray = buildTextPptxImpl(title, pageTexts)
