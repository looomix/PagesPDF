package com.loomix.yejian.ui

/** 把底层异常转换为用户可执行的中文说明，并保留简短的原始原因便于排查。 */
internal fun userFriendlyFailure(label: String, failure: Throwable): String {
    val raw = (failure.message ?: failure.toString()).trim().replace(Regex("\\s+"), " ")
    val hint = when {
        raw.contains("password", ignoreCase = true) || raw.contains("密码") -> "密码不正确，请重新输入。"
        raw.contains("permission", ignoreCase = true) || raw.contains("denied", ignoreCase = true) ||
            raw.contains("access is denied", ignoreCase = true) || raw.contains("只读", ignoreCase = true) ||
            raw.contains("read-only", ignoreCase = true) -> "没有访问权限，请检查文件是否只读或被占用。"
        raw.contains("being used", ignoreCase = true) || raw.contains("正由另一") || raw.contains("占用") ->
            "文件正被其他程序占用，请关闭占用程序后重试。"
        raw.contains("no space", ignoreCase = true) || raw.contains("disk full", ignoreCase = true) ||
            raw.contains("空间不足") -> "磁盘空间不足，请清理空间或更换保存位置。"
        raw.contains("no such file", ignoreCase = true) || raw.contains("not found", ignoreCase = true) ||
            raw.contains("找不到") || raw.contains("不存在") -> "文件不存在或已被移动，请确认路径后重试。"
        raw.contains("encrypt", ignoreCase = true) || raw.contains("加密") -> "文档受密码保护，请先解除保护或另存为副本。"
        raw.contains("signature", ignoreCase = true) || raw.contains("签名") -> "该操作会改动签名内容，请先生成副本再处理。"
        raw.contains("out of memory", ignoreCase = true) || raw.contains("memory", ignoreCase = true) -> "内存不足，请降低缩放比例或关闭其他大型文档。"
        raw.contains("I/O", ignoreCase = true) || raw.contains("io error", ignoreCase = true) -> "读写失败，请检查目标目录是否存在并具有写入权限。"
        raw.contains("timeout", ignoreCase = true) || raw.contains("timed out", ignoreCase = true) -> "处理超时，请稍后重试。"
        raw.contains("corrupt", ignoreCase = true) || raw.contains("malformed", ignoreCase = true) -> "文件内容可能已损坏，无法完成处理。"
        else -> null
    }
    val detail = raw.take(140).ifBlank { "未知错误" }
    return when {
        hint == null -> "$label 失败：$detail"
        detail.contains(hint) || hint.contains(detail) -> "$label 失败：$hint"
        else -> "$label 失败：$hint（$detail）"
    }
}
