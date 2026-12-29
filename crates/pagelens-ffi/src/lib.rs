//! 页见 PageLens 的 FFI 边界。
//!
//! M0 先暴露无状态版本探针，用于验证 Windows DLL / Android `.so` 能被 UI 侧加载；
//! 文档会话句柄、渲染结果与错误码映射将在 UniFFI/JNI 方案确定后补齐。

// 仅本 crate 的 C ABI 导出需要 `#[unsafe(no_mangle)]`；其余代码仍禁止 unsafe。
#![allow(unsafe_code)]

use std::ffi::c_char;

use pagelens_core::{ABI_VERSION, VERSION};

static VERSION_C: &[u8] = concat!(env!("CARGO_PKG_VERSION"), "\0").as_bytes();

/// 返回 FFI ABI 版本号（不兼容变更时递增）。
#[unsafe(no_mangle)]
pub extern "C" fn pagelens_abi_version() -> u32 {
    ABI_VERSION
}

/// 返回以 NUL 结尾的 UTF-8 版本字符串指针（静态存储，调用方不得释放）。
#[unsafe(no_mangle)]
pub extern "C" fn pagelens_version() -> *const c_char {
    VERSION_C.as_ptr().cast::<c_char>()
}

/// 返回 crate 版本号（供 Rust 侧测试/诊断使用）。
pub fn version() -> &'static str {
    VERSION
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn exposes_consistent_version() {
        assert_eq!(pagelens_abi_version(), ABI_VERSION);
        assert!(!version().is_empty());
        assert!(VERSION_C.ends_with(&[0]));
    }
}
