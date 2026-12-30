package com.loomix.yejian

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.loomix.yejian.core.NativeBridge
import com.loomix.yejian.ui.App
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        installOcrModels()
        val opened = openFromIntent(intent)
        setContent {
            App(
                initialBytes = opened?.second,
                initialName = opened?.first,
            )
        }
    }

    /** 把随 APK 打包的离线 OCR 模型解压到应用私有目录，并告知原生层模型目录（全程离线）。 */
    private fun installOcrModels() {
        val target = File(filesDir, "ocr-models")
        val names = listOf(
            "ch_PP-OCRv4_det_infer.onnx",
            "ch_ppocr_mobile_v2.0_cls_infer.onnx",
            "ch_PP-OCRv4_rec_infer.onnx",
            "keys.txt",
        )
        val ok = runCatching {
            if (!target.exists()) target.mkdirs()
            for (name in names) {
                val out = File(target, name)
                val assetSize = assets.openFd(name).use { it.length }
                if (out.isFile && out.length() == assetSize && assetSize > 0) continue
                assets.open(name).use { input ->
                    out.outputStream().use { output -> input.copyTo(output) }
                }
            }
            NativeBridge.setOcrModelDir(target.absolutePath)
        }
        if (ok.isFailure) {
            // 模型缺失不阻塞阅读；OCR 时原生层会给出明确错误。
            runCatching { NativeBridge.setOcrModelDir("") }
        }
    }

    /** 从「打开方式」/文件管理器传入的 content:// 或 file:// 读取 PDF。 */
    private fun openFromIntent(intent: Intent?): Pair<String, ByteArray>? {
        if (intent?.action != Intent.ACTION_VIEW) return null
        val uri: Uri = intent.data ?: return null
        val bytes = runCatching {
            contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull() ?: return null
        val name = runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index >= 0) cursor.getString(index) else null
                    } else {
                        null
                    }
                }
        }.getOrNull() ?: uri.lastPathSegment ?: "文档.pdf"
        return name to bytes
    }
}
