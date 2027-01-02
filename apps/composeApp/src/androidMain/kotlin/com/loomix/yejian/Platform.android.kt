package com.loomix.yejian

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun friendlyAndroidError(error: Throwable): String =
    (error.message ?: error.javaClass.simpleName).trim().take(120).ifBlank { "系统读写失败" }

@Composable
actual fun rememberDocumentPicker(
    onError: (String) -> Unit,
    onPicked: (PickedDocument) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val currentOnPicked = rememberUpdatedState(onPicked)
    val currentOnError = rememberUpdatedState(onError)
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: error("无法读取文件内容")
                        val name = queryDisplayName(context, uri) ?: uri.lastPathSegment ?: "文档.pdf"
                        PickedDocument(name, bytes)
                    }
                }
                result.onSuccess { currentOnPicked.value(it) }
                    .onFailure { currentOnError.value("无法读取所选文档：${friendlyAndroidError(it)}。") }
            }
        }
    }
    return remember(launcher) {
        { launcher.launch(arrayOf("application/pdf")) }
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? =
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) cursor.getString(index) else null
                } else {
                    null
                }
            }
    }.getOrNull()

actual fun decodeImageBitmap(bytes: ByteArray): ImageBitmap? =
    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()

@Composable
actual fun rememberBrandLogo(): ImageBitmap? {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            context.assets.open("app-icon.png").use { decodeImageBitmap(it.readBytes()) }
        }.getOrNull()
    }
}

@Composable
actual fun rememberSaveDocumentPicker(
    onError: (String) -> Unit,
    onResult: (String?) -> Unit,
): (String, ByteArray) -> Unit {
    val context = LocalContext.current
    val currentOnResult = rememberUpdatedState(onResult)
    val currentOnError = rememberUpdatedState(onError)
    val scope = rememberCoroutineScope()
    var pendingBytes by remember { mutableStateOf<ByteArray?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val bytes = pendingBytes
        pendingBytes = null
        if (uri == null || bytes == null) {
            currentOnResult.value(null)
        } else {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                            ?: error("无法打开输出文件")
                        uri.lastPathSegment ?: "文档.pdf"
                    }
                }
                result.onSuccess { currentOnResult.value(it) }
                    .onFailure { currentOnError.value("无法保存文档：${friendlyAndroidError(it)}。") }
            }
        }
    }
    return remember(launcher) {
        { suggestedName, bytes ->
            pendingBytes = bytes
            launcher.launch(suggestedName)
        }
    }
}

private suspend fun readPickedImages(context: Context, uris: List<Uri>): List<Result<PickedDocument>> =
    withContext(Dispatchers.IO) {
        uris.map { uri ->
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("无法读取文件内容")
                val name = queryDisplayName(context, uri) ?: uri.lastPathSegment ?: "图片.png"
                PickedDocument(name, bytes)
            }
        }
    }

@Composable
actual fun rememberImagePicker(
    multiple: Boolean,
    onError: (String) -> Unit,
    onPicked: (PickedDocument) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val currentOnPicked = rememberUpdatedState(onPicked)
    val currentOnError = rememberUpdatedState(onError)
    val scope = rememberCoroutineScope()
    fun deliver(results: List<Result<PickedDocument>>) {
        val failures = mutableListOf<String>()
        results.forEach { result ->
            result.onSuccess { currentOnPicked.value(it) }
                .onFailure { failures += friendlyAndroidError(it) }
        }
        if (failures.isNotEmpty()) {
            currentOnError.value("部分图片读取失败：" + failures.distinct().joinToString("；") + "。")
        }
    }
    val singleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch { deliver(readPickedImages(context, listOf(uri))) }
        }
    }
    val multipleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch { deliver(readPickedImages(context, uris)) }
        }
    }
    return remember(singleLauncher, multipleLauncher, multiple) {
        {
            if (multiple) multipleLauncher.launch("image/*") else singleLauncher.launch("image/*")
        }
    }
}

@Composable
actual fun rememberDefaultExportDirectory(): String {
    val context = LocalContext.current
    return remember(context) {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        java.io.File(base, "exports").absolutePath
    }
}

@Composable
actual fun rememberDirectoryPicker(onPicked: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val currentOnPicked by rememberUpdatedState(onPicked)
    return remember(context) {
        {
            val base = context.getExternalFilesDir(null) ?: context.filesDir
            currentOnPicked(java.io.File(base, "exports").absolutePath)
        }
    }
}

@Composable
actual fun rememberExternalOpener(): (String) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        { url ->
            runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
        }
    }
}

actual fun openFolder(path: String): Boolean = false

@Composable
actual fun AppTooltip(text: String, content: @Composable () -> Unit) {
    content()
}

@Composable
actual fun PlatformVerticalScrollbar(scrollState: ScrollState, modifier: Modifier) = Unit

@Composable
actual fun PlatformHorizontalScrollbar(scrollState: ScrollState, modifier: Modifier) = Unit

@Composable
actual fun PlatformLazyVerticalScrollbar(state: LazyListState, modifier: Modifier) = Unit

private val preferenceFallback = mutableMapOf<String, String>()

actual fun loadPreference(key: String): String? = preferenceFallback[key]

actual fun savePreference(key: String, value: String) {
    preferenceFallback[key] = value
}

actual fun removePreference(key: String) {
    preferenceFallback.remove(key)
}

actual fun isExistingFile(path: String): Boolean =
    path.isNotBlank() && runCatching { java.io.File(path).isFile }.getOrDefault(false)

actual fun requestSetDefaultPdfReader() = Unit

actual fun writeBytesToDirectory(directory: String, fileName: String, bytes: ByteArray): String {
    val dir = java.io.File(directory)
    if (!dir.exists() && !dir.mkdirs()) error("无法创建输出目录：$directory")
    val target = java.io.File(dir, fileName)
    target.writeBytes(bytes)
    return target.absolutePath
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
        body.append("<w:p><w:pPr>")
        if (bold) body.append("<w:rPr><w:b/></w:rPr>")
        body.append("<w:spacing w:after=\"120\"/></w:pPr><w:r><w:rPr>")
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
        if (index != pageTexts.lastIndex) body.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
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
