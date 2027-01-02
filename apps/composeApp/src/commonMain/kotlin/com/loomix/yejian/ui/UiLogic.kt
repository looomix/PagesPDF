package com.loomix.yejian.ui

import com.loomix.yejian.core.OcrTextLine
import com.loomix.yejian.core.SearchHit

/** 最近打开的文档；[available] 用于标记本机文件是否仍然存在。 */
internal data class RecentDocument(
    val name: String,
    val path: String,
    val available: Boolean = true,
)

internal const val MAX_UNDO_STEPS = 10
internal const val MAX_UNDO_BYTES = 256 * 1024 * 1024
internal const val MAX_RENDER_EDGE = 6000f
internal const val MAX_RENDER_PIXELS = 24_000_000f

/** 根据建议文件名补全扩展名：用户只输入主文件名时自动补上扩展名（默认 .pdf）。 */
internal fun normalizeOutputFileName(chosenName: String, suggestedName: String): String {
    val trimmed = chosenName.trim()
    if (trimmed.isEmpty()) return trimmed
    val baseName = trimmed.substringAfterLast('/').substringAfterLast('\\')
    val dot = baseName.lastIndexOf('.')
    if (dot in 1 until baseName.lastIndex) return trimmed
    val ext = suggestedName.substringAfterLast('.', "")
        .takeIf { it.isNotBlank() && it.length <= 6 && it.all { ch -> ch.isLetterOrDigit() } }
        ?: "pdf"
    return "$trimmed.$ext"
}

/** 滚轮滚动速度：统一限制在 1–60 行，3 行为 1 倍基准。 */
internal fun clampScrollLines(value: String): Int =
    (value.trim().toIntOrNull() ?: 3).coerceIn(1, 60)

internal fun scrollBoostFor(lines: String): Float = clampScrollLines(lines) / 3f

/** 限制单页渲染像素，避免高倍缩放或大幅面页面生成超大位图导致内存不足。 */
internal fun clampRenderScale(
    widthPt: Float,
    heightPt: Float,
    scale: Float,
    maxEdge: Float = MAX_RENDER_EDGE,
    maxPixels: Float = MAX_RENDER_PIXELS,
): Float {
    val safeScale = scale.coerceIn(0.05f, 8f)
    if (widthPt <= 0f || heightPt <= 0f) return safeScale
    val pxWidth = widthPt * safeScale
    val pxHeight = heightPt * safeScale
    val longest = maxOf(pxWidth, pxHeight)
    var factor = 1f
    if (longest > maxEdge) factor = minOf(factor, maxEdge / longest)
    val area = pxWidth * pxHeight
    if (area > 0f && area * factor * factor > maxPixels) {
        factor = minOf(factor, kotlin.math.sqrt((maxPixels / area).toDouble()).toFloat())
    }
    return (safeScale * factor).coerceAtLeast(0.1f)
}

/** 按文件身份生成短哈希偏好键，避免 Preferences 键过长，也避免同名文件互相覆盖。 */
internal fun stablePreferenceKey(prefix: String, identity: String): String {
    val clean = identity.trim().ifBlank { "unknown" }
    var hash = 17
    for (ch in clean) hash = 31 * hash + ch.code
    return "$prefix:" + (hash.toLong() and 0xffffffffL).toString(16)
}

internal fun readingPositionKey(identity: String): String = stablePreferenceKey("lastPage", identity)

/** 维护已记录阅读位置的键列表，最多 [maxKeys] 个；返回新列表文本与需要清理的旧键。 */
internal fun trimReadingPositionKeys(raw: String?, newKey: String, maxKeys: Int = 200): Pair<String, List<String>> {
    val existing = raw.orEmpty().split('\n').map { it.trim() }.filter { it.isNotBlank() }.distinct()
    val merged = (existing + newKey).distinct()
    val kept = merged.takeLast(maxKeys.coerceAtLeast(1))
    val removed = merged.filterNot { it in kept }
    return kept.joinToString("\n") to removed
}

/** 最近文档序列化：记录之间用 0x1E，字段之间用 0x1F，路径中的换行统一替换为空格。 */
internal fun encodeRecentDocuments(items: List<RecentDocument>): String = items.joinToString("\u001e") { item ->
    val name = cleanRecentField(item.name)
    val path = cleanRecentField(item.path)
    "$name\u001f$path"
}

private fun cleanRecentField(value: String): String = value
    .replace('\u001e', ' ')
    .replace('\u001f', ' ')
    .replace('\n', ' ')
    .replace('\r', ' ')

internal fun decodeRecentDocuments(raw: String?): List<RecentDocument> {
    if (raw.isNullOrBlank()) return emptyList()
    return raw.split('\u001e').mapNotNull { record ->
        val parts = record.split('\u001f', limit = 2)
        if (parts.size < 2 || parts[0].isBlank()) return@mapNotNull null
        RecentDocument(parts[0], parts[1])
    }.distinctBy { it.path + "\u0000" + it.name }.take(12)
}

/** 把超长全文切成可控大小的片段，供侧栏按需渲染，避免一次布局整本书。 */
internal fun splitTextForDisplay(text: String, maxChars: Int = 3000): List<String> {
    if (text.isEmpty()) return emptyList()
    val size = maxChars.coerceAtLeast(200)
    val chunks = ArrayList<String>()
    var start = 0
    while (start < text.length) {
        var end = minOf(start + size, text.length)
        if (end < text.length) {
            val newline = text.lastIndexOf('\n', end - 1)
            if (newline > start + size / 2) end = newline + 1
        }
        chunks += text.substring(start, end)
        start = end
    }
    return chunks
}

/** 扫描件 OCR 搜索：按页合并多行命中，并转换为从 1 开始的页码。 */
internal fun aggregateOcrSearchHits(lines: List<OcrTextLine>, term: String): List<SearchHit> {
    val needle = term.trim()
    if (needle.isEmpty()) return emptyList()
    return lines.asSequence()
        .filter { it.text.contains(needle, ignoreCase = true) }
        .groupBy { it.pageIndex }
        .toSortedMap()
        .map { (page, rows) ->
            val snippet = rows.joinToString(" ") { it.text.trim() }.take(180)
            SearchHit(page + 1, snippet)
        }
}

/** 撤销快照入栈：同时限制步数与总字节数，过大的单次快照不占用内存。 */
internal fun pushUndoSnapshot(
    stack: List<ByteArray>,
    snapshot: ByteArray,
    maxSteps: Int = MAX_UNDO_STEPS,
    maxBytes: Int = MAX_UNDO_BYTES,
): List<ByteArray> {
    if (snapshot.size > maxBytes || maxSteps <= 0) return emptyList()
    val kept = ArrayDeque<ByteArray>()
    var total = 0
    val candidates = stack + snapshot
    for (index in candidates.lastIndex downTo 0) {
        if (kept.size >= maxSteps) break
        val bytes = candidates[index]
        if (total + bytes.size > maxBytes) break
        kept.addFirst(bytes)
        total += bytes.size
    }
    return kept.toList()
}

/** 兼容旧设置的“夜间”文案：实际只改变文档画布颜色。 */
internal fun normalizeBackgroundSetting(value: String): String =
    if (value == "夜间") "深灰画布" else value
