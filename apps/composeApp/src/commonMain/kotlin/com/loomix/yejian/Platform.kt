package com.loomix.yejian

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap

/** 用户通过系统选择器选中的文档。 */
class PickedDocument(
    val displayName: String,
    val bytes: ByteArray,
)

/**
 * 打开系统文件选择器；返回一个触发函数，选中文件后回调 [onPicked]。
 * 若选择被取消或读取失败，不触发回调。
 */
@Composable
expect fun rememberDocumentPicker(onPicked: (PickedDocument) -> Unit): () -> Unit

/** 将 Rust 内核输出的 PNG 字节解码为 Compose 图像。 */
expect fun decodeImageBitmap(bytes: ByteArray): ImageBitmap?

/**
 * 保存文档：触发函数接收建议文件名与字节内容，由各端调用系统保存对话框写出 PDF。
 * 若用户取消保存，[onResult] 收到 null；成功时收到保存后的名称或路径。
 */
@Composable
expect fun rememberSaveDocumentPicker(onResult: (String?) -> Unit): (String, ByteArray) -> Unit
/** 打开系统图片选择器（可多选）；每选中一张图片回调一次。 */
@Composable
expect fun rememberImagePicker(onPicked: (PickedDocument) -> Unit): () -> Unit

/** 默认导出目录（桌面为「文档/PageLens」，Android 为应用外部文件目录下 exports）。 */
@Composable
expect fun rememberDefaultExportDirectory(): String
