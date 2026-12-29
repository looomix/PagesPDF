//! 页见 PageLens 转换层（M0 骨架）。
//!
//! M3 落地页面图片/文本/HTML 导出、图片转 PDF，以及 Windows 可选的
//! LibreOffice headless sidecar；M0 先冻结导出格式枚举与参数校验。

use pagelens_core::{PageLensError, Result};

/// 页面导出图片格式。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ImageFormat {
    /// 无损 PNG。
    Png,
    /// 有损 JPEG。
    Jpeg,
}

/// 导出图片参数。
#[derive(Debug, Clone, PartialEq)]
pub struct ImageExportOptions {
    /// 输出格式。
    pub format: ImageFormat,
    /// 输出 DPI（72–600）。
    pub dpi: u32,
    /// JPEG 质量（1–100），PNG 忽略该字段。
    pub jpeg_quality: u8,
}

impl Default for ImageExportOptions {
    fn default() -> Self {
        Self {
            format: ImageFormat::Png,
            dpi: 150,
            jpeg_quality: 88,
        }
    }
}

impl ImageExportOptions {
    /// 校验参数范围。
    pub fn validate(&self) -> Result<()> {
        if !(72..=600).contains(&self.dpi) {
            return Err(PageLensError::invalid(format!(
                "导出 DPI 必须在 72–600 之间，收到：{}",
                self.dpi
            )));
        }
        if self.format == ImageFormat::Jpeg && !(1..=100).contains(&self.jpeg_quality) {
            return Err(PageLensError::invalid(format!(
                "JPEG 质量必须在 1–100 之间，收到：{}",
                self.jpeg_quality
            )));
        }
        Ok(())
    }

    /// 导出 DPI 换算为渲染缩放倍率（基准 72 DPI）。
    pub fn scale(&self) -> f32 {
        self.dpi as f32 / 72.0
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn default_options_are_valid() {
        let options = ImageExportOptions::default();
        assert!(options.validate().is_ok());
        assert!((options.scale() - 150.0 / 72.0).abs() < f32::EPSILON);
    }

    #[test]
    fn rejects_bad_jpeg_quality() {
        let options = ImageExportOptions {
            format: ImageFormat::Jpeg,
            jpeg_quality: 0,
            ..ImageExportOptions::default()
        };
        assert!(matches!(
            options.validate(),
            Err(PageLensError::InvalidInput(_))
        ));
    }
}
