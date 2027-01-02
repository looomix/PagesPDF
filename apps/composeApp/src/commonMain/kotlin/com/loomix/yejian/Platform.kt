package com.loomix.yejian

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap

/** 用户通过系统选择器选中的文档。 */
class PickedDocument(
    val displayName: String,
    val bytes: ByteArray,
    val path: String? = null,
)

/**
 * 打开系统文件选择器；返回一个触发函数，选中文件后回调 [onPicked]。
 * 读取失败时回调 [onError]（附带用户可读的说明）；用户取消选择不触发任何回调。
 */
@Composable
expect fun rememberDocumentPicker(
    onError: (String) -> Unit = {},
    onPicked: (PickedDocument) -> Unit,
): () -> Unit

/** 将 Rust 内核输出的 PNG 字节解码为 Compose 图像。 */
expect fun decodeImageBitmap(bytes: ByteArray): ImageBitmap?

/** 读取与桌面快捷方式一致的应用 LOGO；桌面从 classpath、Android 从 assets 读取 app-icon.png。 */
@Composable
expect fun rememberBrandLogo(): ImageBitmap?

/**
 * 保存文档：触发函数接收建议文件名与字节内容，由各端调用系统保存对话框写出 PDF。
 * 若用户取消保存，[onResult] 收到 null；写出失败时回调 [onError] 且不调用 [onResult]。
 */
@Composable
expect fun rememberSaveDocumentPicker(
    onError: (String) -> Unit = {},
    onResult: (String?) -> Unit,
): (String, ByteArray) -> Unit

/** 打开系统图片选择器；[multiple] 为 true 时可多选，每选中一张图片回调一次。 */
@Composable
expect fun rememberImagePicker(
    multiple: Boolean = false,
    onError: (String) -> Unit = {},
    onPicked: (PickedDocument) -> Unit,
): () -> Unit

/** 默认导出目录（桌面为「文档/PagesPDF」，Android 为应用外部文件目录下 exports）。 */
@Composable
expect fun rememberDefaultExportDirectory(): String

/** 选择导出目录；桌面使用系统目录选择器，Android 返回默认导出目录。 */
@Composable
expect fun rememberDirectoryPicker(onPicked: (String) -> Unit): () -> Unit

/** 用系统浏览器打开外部链接（关于页的下载地址），不申请应用网络权限。 */
@Composable
expect fun rememberExternalOpener(): (String) -> Unit

/** 用系统文件管理器打开文件夹（如导出目录）。 */
expect fun openFolder(path: String): Boolean

/** 读取/保存本机偏好设置（桌面端写入 Preferences，Android 端保存在进程内）。 */
expect fun loadPreference(key: String): String?
expect fun savePreference(key: String, value: String)
expect fun removePreference(key: String)

/** 判断本机路径是否是仍然存在的文件（用于最近文档列表标识失效项）。 */
expect fun isExistingFile(path: String): Boolean

/** 把 PagesPDF 登记为 .pdf 打开方式候选，并打开系统默认应用设置供用户确认。 */
expect fun requestSetDefaultPdfReader()

/** 鼠标悬停提示：桌面端延迟显示小气泡，Android 端为无操作包装。 */
@Composable
expect fun AppTooltip(text: String, content: @Composable () -> Unit)

/** 桌面端细滚动条；Android 端为空实现（系统自带滚动反馈）。 */
@Composable
expect fun PlatformVerticalScrollbar(scrollState: ScrollState, modifier: Modifier = Modifier)

@Composable
expect fun PlatformHorizontalScrollbar(scrollState: ScrollState, modifier: Modifier = Modifier)

@Composable
expect fun PlatformLazyVerticalScrollbar(state: LazyListState, modifier: Modifier = Modifier)

/** 把字节写入指定目录下的文件名（目录不存在时自动创建），返回完整路径；失败时抛出异常。 */
expect fun writeBytesToDirectory(directory: String, fileName: String, bytes: ByteArray): String

/** 把按页提取的文本组装为可编辑的 DOCX 文档（基础版：标题 + 分页文本）。 */
expect fun buildTextDocx(title: String, pageTexts: List<String>): ByteArray

/** 把按页提取的文本组装为 XLSX 工作簿（每页一个工作表，按行/列拆分文本）。 */
expect fun buildTextXlsx(title: String, pageTexts: List<String>): ByteArray

/** 把按页提取的文本组装为 PPTX 演示文稿（每页一张幻灯片，标题 + 正文要点）。 */
expect fun buildTextPptx(title: String, pageTexts: List<String>): ByteArray
