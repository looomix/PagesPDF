package com.loomix.yejian

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

@Composable
actual fun rememberDocumentPicker(onPicked: (PickedDocument) -> Unit): () -> Unit {
    val currentOnPicked by rememberUpdatedState(onPicked)
    return remember {
        {
            val dialog = FileDialog(null as Frame?, "选择 PDF", FileDialog.LOAD)
            dialog.file = "*.pdf"
            dialog.isVisible = true
            val directory = dialog.directory
            val file = dialog.file
            if (directory != null && file != null) {
                val chosen = File(directory, file)
                runCatching { chosen.readBytes() }.getOrNull()?.let { bytes ->
                    currentOnPicked(PickedDocument(chosen.name, bytes))
                }
            }
        }
    }
}

actual fun decodeImageBitmap(bytes: ByteArray): ImageBitmap? =
    runCatching { Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()

@Composable
actual fun rememberSaveDocumentPicker(onResult: (String?) -> Unit): (String, ByteArray) -> Unit {
    val currentOnResult by rememberUpdatedState(onResult)
    return remember {
        { suggestedName, bytes ->
            val dialog = FileDialog(null as Frame?, "保存 PDF", FileDialog.SAVE)
            dialog.file = suggestedName
            dialog.isVisible = true
            val directory = dialog.directory
            val file = dialog.file
            if (directory == null || file == null) {
                currentOnResult(null)
            } else {
                val target = File(directory, file)
                val saved = runCatching {
                    target.writeBytes(bytes)
                    target.absolutePath
                }.getOrNull()
                currentOnResult(saved)
            }
        }
    }
}
@Composable
actual fun rememberImagePicker(onPicked: (PickedDocument) -> Unit): () -> Unit {
    val currentOnPicked by rememberUpdatedState(onPicked)
    return remember {
        {
            val dialog = FileDialog(null as Frame?, "选择图片", FileDialog.LOAD)
            dialog.file = "*.png;*.jpg;*.jpeg;*.webp;*.bmp;*.tif;*.tiff"
            dialog.isMultipleMode = true
            dialog.isVisible = true
            val directory = dialog.directory
            val files = dialog.files
            if (directory != null && files != null) {
                for (chosen in files) {
                    runCatching { chosen.readBytes() }.getOrNull()?.let { bytes ->
                        currentOnPicked(PickedDocument(chosen.name, bytes))
                    }
                }
            }
        }
    }
}

@Composable
actual fun rememberDefaultExportDirectory(): String =
    remember { File(System.getProperty("user.home") ?: ".", "PageLens").absolutePath }
