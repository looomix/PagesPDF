package com.loomix.yejian

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext

@Composable
actual fun rememberDocumentPicker(onPicked: (PickedDocument) -> Unit): () -> Unit {
    val context = LocalContext.current
    val currentOnPicked by rememberUpdatedState(onPicked)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
            if (bytes != null) {
                val name = queryDisplayName(context, uri) ?: uri.lastPathSegment ?: "文档.pdf"
                currentOnPicked(PickedDocument(name, bytes))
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
actual fun rememberSaveDocumentPicker(onResult: (String?) -> Unit): (String, ByteArray) -> Unit {
    val context = LocalContext.current
    val currentOnResult by rememberUpdatedState(onResult)
    var pendingBytes by remember { mutableStateOf<ByteArray?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val bytes = pendingBytes
        pendingBytes = null
        if (uri == null || bytes == null) {
            currentOnResult(null)
        } else {
            val saved = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                uri.lastPathSegment
            }.getOrNull()
            currentOnResult(saved)
        }
    }
    return remember(launcher) {
        { suggestedName, bytes ->
            pendingBytes = bytes
            launcher.launch(suggestedName)
        }
    }
}
@Composable
actual fun rememberImagePicker(onPicked: (PickedDocument) -> Unit): () -> Unit {
    val context = LocalContext.current
    val currentOnPicked by rememberUpdatedState(onPicked)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        for (uri in uris) {
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull() ?: continue
            val name = queryDisplayName(context, uri) ?: uri.lastPathSegment ?: "图片.png"
            currentOnPicked(PickedDocument(name, bytes))
        }
    }
    return remember(launcher) {
        { launcher.launch("image/*") }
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
