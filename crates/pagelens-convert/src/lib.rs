//! 页见 PageLens 转换层（M3 首批）。
//!
//! 当前已实现页面 PNG 导出、整篇文本导出与页数统计（M3 导出能力的内核部分）；
//! JPEG 编码、图片转 PDF、HTML 导出与 Windows 可选 LibreOffice sidecar 待后续接入。

use pagelens_core::{PageLensError, Result};
use pagelens_render::{page_count, render_page_png};
use pagelens_text::extract_text;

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

/// 按导出参数把指定页（0 起始）渲染为 PNG 字节；DPI 通过 `scale()` 换算为渲染倍率。
pub fn export_page_png(
    bytes: &[u8],
    page_index: usize,
    options: &ImageExportOptions,
) -> Result<Vec<u8>> {
    options.validate()?;
    if options.format != ImageFormat::Png {
        return Err(PageLensError::invalid(
            "当前仅支持 PNG 导出（JPEG 编码待 M3 后续接入）",
        ));
    }
    let total = page_count(bytes)?;
    if page_index >= total {
        return Err(PageLensError::invalid(format!(
            "导出页面：页码越界（第 {} 页，文档共 {total} 页）",
            page_index + 1
        )));
    }
    Ok(render_page_png(bytes, page_index, options.scale())?.png)
}

/// 导出整篇文本（NFKC 归一化，页与页之间以换页符分隔）。
pub fn export_text(bytes: &[u8]) -> Result<String> {
    let extracted = extract_text(bytes)?;
    Ok(extracted.text)
}

/// 统计文档页数（供批量导出预估用）。
pub fn export_page_total(bytes: &[u8]) -> Result<usize> {
    page_count(bytes)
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
    fn exports_png_and_text_for_minimal_pdf() {
        let pdf = minimal_pdf();
        let options = ImageExportOptions {
            dpi: 144,
            ..ImageExportOptions::default()
        };
        let png = export_page_png(&pdf, 0, &options).unwrap();
        assert!(png.starts_with(&[0x89, b'P', b'N', b'G']));
        assert_eq!(export_page_total(&pdf).unwrap(), 1);
        assert!(matches!(
            export_page_png(&pdf, 1, &options),
            Err(PageLensError::InvalidInput(_))
        ));
        let text = export_text(&pdf).unwrap();
        assert!(text.contains("convert"), "{text}");
    }

    fn minimal_pdf() -> Vec<u8> {
        use laminapdf::{BuildOptions, Builder, PageSize, PointPt, Pt, Standard14};
        let mut builder = Builder::new(BuildOptions::new());
        let font = builder.standard_font(Standard14::Helvetica).unwrap();
        let mut page = builder.page(PageSize::A4);
        page.surface()
            .text(
                "convert",
                &font,
                Pt::new(18.0),
                PointPt::from_points(72.0, 72.0),
            )
            .unwrap();
        page.finish().unwrap();
        builder
            .finish()
            .unwrap()
            .save(&laminapdf::SaveOptions::new())
            .unwrap()
            .bytes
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
