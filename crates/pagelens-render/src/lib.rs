//! 页见 PageLens 渲染层（M0 最小闭环）。
//!
//! 当前直接基于 `hayro 0.10` 把单页渲染为 PNG；后续里程碑在 `RenderBackend`
//! 抽象下加入瓦片调度、LRU 缓存、多线程预取，并预留 PDFium 兜底后端。

use hayro::hayro_interpret::InterpreterSettings;
use hayro::hayro_syntax::Pdf;
use hayro::vello_cpu::color::palette::css::WHITE;
use hayro::{PixmapSettings, RenderCache, RenderSettings, render};
use pagelens_core::{PageLensError, Result};

/// 渲染缩放倍率的允许范围（1.0 = 72 DPI）。
pub const MIN_SCALE: f32 = 0.1;
/// 渲染缩放倍率的允许上限（过高会迅速耗尽内存）。
pub const MAX_SCALE: f32 = 8.0;

/// 单页渲染结果。
#[derive(Debug, Clone)]
pub struct RenderedPage {
    /// 编码后的 PNG 字节。
    pub png: Vec<u8>,
    /// 文档总页数。
    pub page_count: usize,
}

fn parse_pdf(bytes: &[u8]) -> Result<Pdf> {
    Pdf::new(bytes.to_vec())
        .map_err(|error| PageLensError::operation(format!("无法解析 PDF：{error}")))
}

/// 读取文档页数（不渲染）。
pub fn page_count(bytes: &[u8]) -> Result<usize> {
    let pdf = parse_pdf(bytes)?;
    Ok(pdf.pages().len())
}

/// 读取文档各页的显示尺寸（pt，宽、高；已包含页面旋转）。
pub fn page_sizes(bytes: &[u8]) -> Result<Vec<(f32, f32)>> {
    let pdf = parse_pdf(bytes)?;
    Ok(pdf.pages().iter().map(|page| page.render_dimensions()).collect())
}

/// 单页原始像素渲染结果（RGBA 每像素 4 字节，按行排列，背景已铺白）。
#[derive(Debug, Clone)]
pub struct RenderedRgba {
    /// 像素宽度。
    pub width: u32,
    /// 像素高度。
    pub height: u32,
    /// RGBA 像素数据，长度恒为 `width * height * 4`。
    pub rgba: Vec<u8>,
    /// 文档总页数。
    pub page_count: usize,
}

fn validate_scale(scale: f32) -> Result<()> {
    if !scale.is_finite() || !(MIN_SCALE..=MAX_SCALE).contains(&scale) {
        return Err(PageLensError::invalid(format!(
            "缩放倍率必须在 {MIN_SCALE}–{MAX_SCALE} 之间，收到：{scale}"
        )));
    }
    Ok(())
}

/// 渲染从 0 开始的 `page_index` 页为 PNG。
///
/// `scale` 为缩放倍率，1.0 对应 72 DPI；必须在 [`MIN_SCALE`]–[`MAX_SCALE`] 之间。
pub fn render_page_png(bytes: &[u8], page_index: usize, scale: f32) -> Result<RenderedPage> {
    validate_scale(scale)?;

    let pdf = parse_pdf(bytes)?;
    let pages = pdf.pages();
    let page_count = pages.len();
    if page_index >= page_count {
        return Err(PageLensError::invalid(format!(
            "页码超出范围：请求第 {} 页，文档共 {page_count} 页",
            page_index + 1
        )));
    }

    let page = &pages[page_index];
    let cache = RenderCache::new();
    let interpreter_settings = InterpreterSettings::default();
    let render_settings = RenderSettings::default();
    let pixmap_settings = PixmapSettings {
        x_scale: scale,
        y_scale: scale,
        bg_color: WHITE,
    };

    let pixmap = render(
        page,
        &cache,
        &interpreter_settings,
        &render_settings,
        &pixmap_settings,
    );
    let png = pixmap
        .into_png()
        .map_err(|error| PageLensError::operation(format!("PNG 编码失败：{error}")))?;

    Ok(RenderedPage { png, page_count })
}

/// 渲染从 0 开始的 `page_index` 页为原始 RGBA 像素（供密文涂黑、强压缩等内核复用）。
///
/// `scale` 为缩放倍率，1.0 对应 72 DPI；必须在 [`MIN_SCALE`]–[`MAX_SCALE`] 之间。
pub fn render_page_rgba(bytes: &[u8], page_index: usize, scale: f32) -> Result<RenderedRgba> {
    validate_scale(scale)?;

    let pdf = parse_pdf(bytes)?;
    let pages = pdf.pages();
    let page_count = pages.len();
    if page_index >= page_count {
        return Err(PageLensError::invalid(format!(
            "页码超出范围：请求第 {} 页，文档共 {page_count} 页",
            page_index + 1
        )));
    }

    let page = &pages[page_index];
    let cache = RenderCache::new();
    let interpreter_settings = InterpreterSettings::default();
    let render_settings = RenderSettings::default();
    let pixmap_settings = PixmapSettings {
        x_scale: scale,
        y_scale: scale,
        bg_color: WHITE,
    };

    let pixmap = render(
        page,
        &cache,
        &interpreter_settings,
        &render_settings,
        &pixmap_settings,
    );
    let width = u32::from(pixmap.width());
    let height = u32::from(pixmap.height());
    let rgba = pixmap.data_as_u8_slice().to_vec();

    Ok(RenderedRgba {
        width,
        height,
        rgba,
        page_count,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rejects_invalid_scale() {
        let error = render_page_png(b"not a pdf", 0, 0.0).unwrap_err();
        assert!(matches!(error, PageLensError::InvalidInput(_)));
        let error = render_page_png(b"not a pdf", 0, f32::NAN).unwrap_err();
        assert!(matches!(error, PageLensError::InvalidInput(_)));
    }

    #[test]
    fn reports_invalid_pdf() {
        let error = page_count(b"%PDF-broken").unwrap_err();
        assert!(matches!(error, PageLensError::Operation(_)));
    }
}
