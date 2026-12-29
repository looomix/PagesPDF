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
