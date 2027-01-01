//! 页见 PageLens 核心基础库。
//!
//! 目前提供跨 crate 共享的错误类型、版本常量与原子写文件工具；
//! PDF COS / 对象模型 / 加密 / 页面树将在后续里程碑于本 crate 落地。

use std::fmt;
use std::io::Write;
use std::path::{Path, PathBuf};

/// 产品版本号（与 workspace 版本保持一致）。
pub const VERSION: &str = env!("CARGO_PKG_VERSION");

/// Rust 内核与 UI 之间的 FFI ABI 版本号；不兼容变更时递增。
pub const ABI_VERSION: u32 = 1;

/// 内核统一错误类型。
#[derive(Debug)]
pub enum PageLensError {
    /// 文件读写失败。
    Io {
        /// 出错的文件路径。
        path: PathBuf,
        /// 底层 I/O 错误。
        source: std::io::Error,
    },
    /// 调用方传入的参数不合法。
    InvalidInput(String),
    /// PDF 解析、渲染或其他处理步骤失败。
    Operation(String),
    /// 当前里程碑尚未实现的能力。
    NotImplemented(&'static str),
}

/// 内核统一 `Result` 别名。
pub type Result<T> = std::result::Result<T, PageLensError>;

impl PageLensError {
    /// 构造带路径的 I/O 错误。
    pub fn io(path: impl Into<PathBuf>, source: std::io::Error) -> Self {
        Self::Io {
            path: path.into(),
            source,
        }
    }

    /// 构造参数错误。
    pub fn invalid(message: impl Into<String>) -> Self {
        Self::InvalidInput(message.into())
    }

    /// 构造处理失败错误。
    pub fn operation(message: impl Into<String>) -> Self {
        Self::Operation(message.into())
    }
}

impl fmt::Display for PageLensError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Io { path, source } => write!(f, "无法访问 {}：{source}", path.display()),
            Self::InvalidInput(message) => f.write_str(message),
            Self::Operation(message) => f.write_str(message),
            Self::NotImplemented(feature) => write!(f, "该功能尚未实现：{feature}"),
        }
    }
}

impl std::error::Error for PageLensError {
    fn source(&self) -> Option<&(dyn std::error::Error + 'static)> {
        match self {
            Self::Io { source, .. } => Some(source),
            _ => None,
        }
    }
}

impl From<std::io::Error> for PageLensError {
    fn from(source: std::io::Error) -> Self {
        Self::Io {
            path: PathBuf::from("<unknown>"),
            source,
        }
    }
}

/// 读取整个 PDF 文件为字节；失败时保留路径信息。
pub fn read_file(path: impl AsRef<Path>) -> Result<Vec<u8>> {
    let path = path.as_ref();
    std::fs::read(path).map_err(|source| PageLensError::io(path, source))
}

/// 原子写入：先写同目录临时文件并 `sync_all`，再重命名覆盖目标。
///
/// 避免写入中断留下半截输出文件；临时文件与被写文件位于同一目录，
/// 保证重命名在同一文件系统内完成。
pub fn write_atomic(path: impl AsRef<Path>, bytes: &[u8]) -> Result<()> {
    let path = path.as_ref();
    let file_name = path
        .file_name()
        .and_then(|name| name.to_str())
        .ok_or_else(|| PageLensError::invalid(format!("无效的输出路径：{}", path.display())))?;
    let temp_path = path.with_file_name(format!(".{file_name}.pagelens-tmp"));

    let write_result = (|| -> std::io::Result<()> {
        let mut file = std::fs::File::create(&temp_path)?;
        file.write_all(bytes)?;
        file.sync_all()?;
        drop(file);
        std::fs::rename(&temp_path, path)
    })();

    if let Err(source) = write_result {
        let _ = std::fs::remove_file(&temp_path);
        return Err(PageLensError::io(path, source));
    }
    Ok(())
}

/// 生成保存 PDF 时用于加密重写的新随机熵种子。
///
/// 当输入文档本身带密码保护时，整篇重写需要新的熵种子才能保留加密；
/// 对未加密文档提供该种子也没有副作用，因此所有重写路径统一使用。
pub fn entropy_seed() -> Result<[u8; 32]> {
    let mut seed = [0u8; 32];
    getrandom::fill(&mut seed)
        .map_err(|error| PageLensError::operation(format!("获取保存随机数失败：{error}")))?;
    Ok(seed)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn version_is_set() {
        assert!(!VERSION.is_empty());
    }

    #[test]
    fn atomic_write_roundtrip() {
        let dir = std::env::temp_dir().join(format!("pagelens-core-test-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("out.txt");
        write_atomic(&path, b"hello").unwrap();
        assert_eq!(std::fs::read(&path).unwrap(), b"hello");
        write_atomic(&path, b"world").unwrap();
        assert_eq!(std::fs::read(&path).unwrap(), b"world");
        let leftovers: Vec<_> = std::fs::read_dir(&dir)
            .unwrap()
            .filter_map(|entry| entry.ok())
            .filter(|entry| entry.file_name().to_string_lossy().contains("pagelens-tmp"))
            .collect();
        assert!(leftovers.is_empty(), "临时文件应已清理");
        let _ = std::fs::remove_dir_all(&dir);
    }
}
