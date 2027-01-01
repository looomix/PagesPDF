//! 页见 PageLens 文档压缩（M2 内核能力）。
//!
//! 提供两种互补模式：
//!
//! - **无损压缩**（[`compress_lossless`]）：整篇重写、紧凑对象编号、交叉引用流，
//!   丢弃增量更新留下的旧对象与孤立对象；文字、矢量、书签、表单原样保留，结果只会更小或持平。
//! - **栅格化压缩**（[`compress_raster`]）：把每一页渲染为指定 DPI 的 JPEG 再重新封装成 PDF。
//!   压缩率最高，但文字层会消失（不可搜索、不可复制），适合扫描件或只需阅读的成稿。

use jpeg_encoder::{ColorType, Encoder};
use laminapdf::{
    Document, Image, ImagePages, ImagesOptions, OpenOptions, Renumber, SaveMode, SaveOptions,
    XrefKind, images_to_pdf,
};
use pagelens_core::{PageLensError, Result, entropy_seed};
use pagelens_render::{MAX_SCALE, MIN_SCALE, render_page_rgba};

/// 栅格化压缩允许的最小 DPI。
pub const MIN_DPI: f32 = 72.0;
/// 栅格化压缩允许的最大 DPI。
pub const MAX_DPI: f32 = 300.0;
/// JPEG 质量允许的最小值。
pub const MIN_QUALITY: u8 = 30;
/// JPEG 质量允许的最大值。
pub const MAX_QUALITY: u8 = 95;

fn open_document(bytes: &[u8]) -> Result<Document> {
    Document::open_bytes(bytes.to_vec(), OpenOptions::new())
        .map_err(|error| PageLensError::operation(format!("无法打开 PDF：{error}")))
}

/// 无损压缩：整篇重写 + 紧凑编号 + 流式交叉引用，不改动任何页面内容。
///
/// 若重写后反而没有变小（例如本已是最紧凑结构），返回原始字节，保证调用方不会得到更大的文件。
pub fn compress_lossless(bytes: &[u8]) -> Result<Vec<u8>> {
    let mut doc = open_document(bytes)?;
    let saved = doc
        .save(
            &SaveOptions::new()
                .with_mode(SaveMode::FullRewrite)
                .with_renumber(Renumber::Compact)
                .with_xref(XrefKind::Stream)
                .with_entropy_seed(entropy_seed()?),
        )
        .map_err(|error| PageLensError::operation(format!("无损压缩失败：{error}")))?;
    Ok(if saved.bytes.len() < bytes.len() {
        saved.bytes
    } else {
        bytes.to_vec()
    })
}

/// 栅格化压缩：把每一页渲染为 `dpi` 分辨率的 JPEG（质量 `quality`）并重新封装为 PDF。
///
/// 输出页尺寸与原始可见页面尺寸一致；文字层会被移除，无法搜索与复制原文。
pub fn compress_raster(bytes: &[u8], dpi: f32, quality: u8) -> Result<Vec<u8>> {
    rasterize_pdf(bytes, dpi, quality, "color")
}

/// 栅格化并支持 `color` / `gray` / `bw` 输出模式。
pub fn rasterize_pdf(bytes: &[u8], dpi: f32, quality: u8, mode: &str) -> Result<Vec<u8>> {
    if !dpi.is_finite() || !(MIN_DPI..=MAX_DPI).contains(&dpi) {
        return Err(PageLensError::invalid(format!(
            "压缩 DPI 必须在 {MIN_DPI}–{MAX_DPI} 之间，收到：{dpi}"
        )));
    }
    if !(MIN_QUALITY..=MAX_QUALITY).contains(&quality) {
        return Err(PageLensError::invalid(format!(
            "JPEG 质量必须在 {MIN_QUALITY}–{MAX_QUALITY} 之间，收到：{quality}"
        )));
    }
    let scale = dpi / 72.0;
    if !(MIN_SCALE..=MAX_SCALE).contains(&scale) {
        return Err(PageLensError::invalid(format!("压缩缩放倍率越界：{scale}")));
    }
    let normalized = mode.trim().to_ascii_lowercase();
    let mode_kind = match normalized.as_str() {
        "" | "color" | "rgb" => 0,
        "gray" | "grayscale" => 1,
        "bw" | "mono" | "black" | "blackwhite" => 2,
        other => return Err(PageLensError::invalid(format!("不支持的栅格模式：{other}"))),
    };

    let page_count = pagelens_render::page_count(bytes)?;
    if page_count == 0 {
        return Err(PageLensError::invalid("压缩：文档没有任何页面"));
    }
    let mut images = Vec::with_capacity(page_count);
    for index in 0..page_count {
        let rendered = render_page_rgba(bytes, index, scale)?;
        let pixels = rendered.width * rendered.height;
        if pixels == 0 || rendered.rgba.len() != (pixels as usize) * 4 {
            return Err(PageLensError::operation(format!(
                "压缩：第 {} 页渲染结果无效",
                index + 1
            )));
        }
        let width = u16::try_from(rendered.width)
            .map_err(|_| PageLensError::operation("压缩：页面像素宽度超出 JPEG 上限"))?;
        let height = u16::try_from(rendered.height)
            .map_err(|_| PageLensError::operation("压缩：页面像素高度超出 JPEG 上限"))?;
        let mut jpeg = Vec::new();
        let (pixels_rgba, _) = rendered.rgba.as_chunks::<4>();
        if mode_kind == 0 {
            let mut rgb = Vec::with_capacity(pixels as usize * 3);
            for chunk in pixels_rgba {
                rgb.extend_from_slice(&chunk[..3]);
            }
            Encoder::new(&mut jpeg, quality)
                .encode(&rgb, width, height, ColorType::Rgb)
                .map_err(|error| PageLensError::operation(format!("JPEG 编码失败：{error}")))?;
        } else {
            let mut luma = Vec::with_capacity(pixels as usize);
            for chunk in pixels_rgba {
                let r = f32::from(chunk[0]);
                let g = f32::from(chunk[1]);
                let b = f32::from(chunk[2]);
                let value = if mode_kind == 2 {
                    let gray = 0.299 * r + 0.587 * g + 0.114 * b;
                    if gray >= 160.0 { 255u8 } else { 0u8 }
                } else {
                    (0.299 * r + 0.587 * g + 0.114 * b).round().clamp(0.0, 255.0) as u8
                };
                luma.push(value);
            }
            Encoder::new(&mut jpeg, quality)
                .encode(&luma, width, height, ColorType::Luma)
                .map_err(|error| PageLensError::operation(format!("JPEG 编码失败：{error}")))?;
        }
        let image = Image::jpeg(jpeg)
            .map_err(|error| PageLensError::operation(format!("封装 JPEG 失败：{error}")))?;
        images.push(image);
    }

    let options = ImagesOptions::new()
        .with_pages(ImagePages::ImageSize)
        .with_default_dpi(f64::from(dpi));
    let mut doc = images_to_pdf(&images, &options)
        .map_err(|error| PageLensError::operation(format!("生成压缩 PDF 失败：{error}")))?;
    let saved = doc
        .save(
            &SaveOptions::new()
                .with_mode(SaveMode::FullRewrite)
                .with_entropy_seed(entropy_seed()?),
        )
        .map_err(|error| PageLensError::operation(format!("保存压缩 PDF 失败：{error}")))?;
    Ok(saved.bytes)
}

#[cfg(test)]
mod tests {
    use super::*;
    use laminapdf::{BuildOptions, Builder, PageSize, PointPt, Pt, Standard14};

    fn sample_pdf(pages: usize) -> Vec<u8> {
        let mut builder = Builder::new(BuildOptions::new());
        let font = builder.standard_font(Standard14::Helvetica).unwrap();
        for index in 0..pages {
            let mut page = builder.page(PageSize::A5);
            page.surface()
                .text(
                    &format!("compress sample page {index}"),
                    &font,
                    Pt::new(12.0),
                    PointPt::from_points(40.0, 60.0),
                )
                .unwrap();
            page.finish().unwrap();
        }
        builder
            .finish()
            .unwrap()
            .save(&SaveOptions::new())
            .unwrap()
            .bytes
    }

    #[test]
    fn lossless_keeps_text_and_page_count() {
        let pdf = sample_pdf(2);
        let out = compress_lossless(&pdf).unwrap();
        let doc = open_document(&out).unwrap();
        assert_eq!(doc.page_infos().unwrap().len(), 2);
        let text = doc
            .page_text(0, &laminapdf::extract::TextOptions::default())
            .unwrap()
            .lines()
            .join("\n");
        assert!(text.contains("compress sample page 0"));
        assert!(out.len() <= pdf.len());
    }

    #[test]
    fn raster_rejects_bad_parameters() {
        let pdf = sample_pdf(1);
        assert!(compress_raster(&pdf, 20.0, 70).is_err());
        assert!(compress_raster(&pdf, 150.0, 5).is_err());
    }

    #[test]
    fn raster_keeps_pages_and_removes_text() {
        let pdf = sample_pdf(2);
        let out = compress_raster(&pdf, 96.0, 70).unwrap();
        let doc = open_document(&out).unwrap();
        assert_eq!(doc.page_infos().unwrap().len(), 2);
        let text = doc
            .page_text(0, &laminapdf::extract::TextOptions::default())
            .unwrap()
            .lines()
            .join("\n");
        assert!(!text.contains("compress sample page 0"));
    }
}
