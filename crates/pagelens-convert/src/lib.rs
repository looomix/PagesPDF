//! 页见 PageLens 转换层。
//!
//! 提供页面图片导出（PNG / JPEG）、批量页面导出、整篇文本与基础 HTML 导出，
//! 以及图片（JPG / PNG / WebP / BMP / TIFF）转 PDF。Office 转换由可选的
//! LibreOffice sidecar 在应用层调用，不在此 crate 内依赖外部程序。

use std::io::Cursor;

use laminapdf::extract::ImageOptions;
use laminapdf::{Document, Image, ImagePages, ImagesOptions, OpenOptions, PageSize, Pt, SaveOptions, images_to_pdf};
use pagelens_core::{PageLensError, Result, entropy_seed};
use pagelens_render::{page_count, render_page_png, render_page_rgba};
use pagelens_text::{extract_text, page_lines};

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

/// 批量导出的单页结果。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ExportedImage {
    /// 页索引（0 起始）。
    pub page_index: usize,
    /// 图片字节（PNG 或 JPEG）。
    pub bytes: Vec<u8>,
}

fn ensure_page(bytes: &[u8], page_index: usize) -> Result<usize> {
    let total = page_count(bytes)?;
    if page_index >= total {
        return Err(PageLensError::invalid(format!(
            "导出页面：页码越界（第 {} 页，文档共 {total} 页）",
            page_index + 1
        )));
    }
    Ok(total)
}

/// 提取出的嵌入图片。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct EmbeddedImage {
    /// 所在页（0 起始）。
    pub page_index: usize,
    /// 建议文件名（如 `page_01_img_01.png`）。
    pub file_name: String,
    /// 图片文件字节（JPEG 原样、其他解码为 PNG）。
    pub bytes: Vec<u8>,
}

/// 提取指定页（0 起始，空表示全部页）中页面实际绘制的嵌入图片。
pub fn extract_embedded_images(bytes: &[u8], pages: &[usize]) -> Result<Vec<EmbeddedImage>> {
    let doc = Document::open_bytes(bytes.to_vec(), OpenOptions::new())
        .map_err(|error| PageLensError::operation(format!("无法打开 PDF：{error}")))?;
    let mut options = ImageOptions::default();
    if !pages.is_empty() {
        options.pages = Some(pages.to_vec());
    }
    let extracted = doc
        .extract_images(&options)
        .map_err(|error| PageLensError::operation(format!("提取嵌入图片失败：{error}")))?;
    let mut out = Vec::with_capacity(extracted.images.len());
    for (index, image) in extracted.images.into_iter().enumerate() {
        let file_name = format!(
            "page_{:02}_img_{:02}.{}",
            image.page + 1,
            index + 1,
            image.format.extension()
        );
        out.push(EmbeddedImage {
            page_index: image.page,
            file_name,
            bytes: image.data,
        });
    }
    Ok(out)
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
            "PNG 导出需要 format 为 ImageFormat::Png",
        ));
    }
    ensure_page(bytes, page_index)?;
    Ok(render_page_png(bytes, page_index, options.scale())?.png)
}

/// 按导出参数把指定页（0 起始）渲染为 JPEG 字节。
pub fn export_page_jpeg(
    bytes: &[u8],
    page_index: usize,
    options: &ImageExportOptions,
) -> Result<Vec<u8>> {
    options.validate()?;
    if options.format != ImageFormat::Jpeg {
        return Err(PageLensError::invalid(
            "JPEG 导出需要 format 为 ImageFormat::Jpeg",
        ));
    }
    ensure_page(bytes, page_index)?;
    let rendered = render_page_rgba(bytes, page_index, options.scale())?;
    encode_rgb_jpeg(
        rendered.width,
        rendered.height,
        &rendered.rgba,
        options.jpeg_quality,
    )
}

/// 按 `options.format` 导出单页图片（PNG 或 JPEG）。
pub fn export_page_image(
    bytes: &[u8],
    page_index: usize,
    options: &ImageExportOptions,
) -> Result<Vec<u8>> {
    options.validate()?;
    ensure_page(bytes, page_index)?;
    match options.format {
        ImageFormat::Png => Ok(render_page_png(bytes, page_index, options.scale())?.png),
        ImageFormat::Jpeg => export_page_jpeg(bytes, page_index, options),
    }
}

/// 批量导出多页为图片；`pages` 为空表示按顺序导出全部页面。
pub fn export_pages(
    bytes: &[u8],
    pages: &[usize],
    options: &ImageExportOptions,
) -> Result<Vec<ExportedImage>> {
    options.validate()?;
    let total = page_count(bytes)?;
    let indices: Vec<usize> = if pages.is_empty() {
        (0..total).collect()
    } else {
        pages.to_vec()
    };
    let mut out = Vec::with_capacity(indices.len());
    for page_index in indices {
        if page_index >= total {
            return Err(PageLensError::invalid(format!(
                "批量导出：页码越界（第 {} 页，文档共 {total} 页）",
                page_index + 1
            )));
        }
        let image = match options.format {
            ImageFormat::Png => render_page_png(bytes, page_index, options.scale())?.png,
            ImageFormat::Jpeg => export_page_jpeg(bytes, page_index, options)?,
        };
        out.push(ExportedImage {
            page_index,
            bytes: image,
        });
    }
    Ok(out)
}

/// 把整篇文档（或指定页）纵向拼接为一张长图；`pages` 为空表示全部页。
/// 各页按统一最大宽度居中、白色底填充；总高度超过 30000 像素时报错，请降低 DPI。
pub fn export_long_image(
    bytes: &[u8],
    pages: &[usize],
    options: &ImageExportOptions,
) -> Result<Vec<u8>> {
    options.validate()?;
    let total = page_count(bytes)?;
    let indices: Vec<usize> = if pages.is_empty() {
        (0..total).collect()
    } else {
        pages.to_vec()
    };
    if indices.is_empty() {
        return Err(PageLensError::invalid("导出长图：没有可导出的页面"));
    }
    for &index in &indices {
        if index >= total {
            return Err(PageLensError::invalid(format!(
                "导出长图：页码越界（第 {} 页，文档共 {total} 页）",
                index + 1
            )));
        }
    }
    let mut rendered = Vec::with_capacity(indices.len());
    for &index in &indices {
        rendered.push(render_page_rgba(bytes, index, options.scale())?);
    }
    let width = rendered.iter().map(|page| page.width).max().unwrap_or(0);
    let height: u64 = rendered.iter().map(|page| u64::from(page.height)).sum();
    if width == 0 || height == 0 {
        return Err(PageLensError::invalid("导出长图：页面尺寸为 0"));
    }
    if height > 30_000 {
        return Err(PageLensError::invalid(format!(
            "导出长图：拼接后高度为 {height} 像素，超过 30000 像素上限，请降低 DPI 或减少页面"
        )));
    }
    let height = height as u32;
    let mut canvas = vec![255u8; width as usize * height as usize * 4];
    let mut offset_y = 0usize;
    for page in &rendered {
        let left = ((width - page.width) / 2) as usize;
        let page_width = page.width as usize;
        let row_bytes = page_width * 4;
        for row in 0..page.height as usize {
            let src = row * row_bytes;
            let dst = ((offset_y + row) * width as usize + left) * 4;
            canvas[dst..dst + row_bytes].copy_from_slice(&page.rgba[src..src + row_bytes]);
        }
        offset_y += page.height as usize;
    }
    match options.format {
        ImageFormat::Png => encode_rgba_png(width, height, &canvas),
        ImageFormat::Jpeg => encode_rgb_jpeg(width, height, &canvas, options.jpeg_quality),
    }
}

fn encode_rgba_png(width: u32, height: u32, rgba: &[u8]) -> Result<Vec<u8>> {
    let mut output = Vec::new();
    {
        let mut encoder = png::Encoder::new(&mut output, width, height);
        encoder.set_color(png::ColorType::Rgba);
        encoder.set_depth(png::BitDepth::Eight);
        let mut writer = encoder
            .write_header()
            .map_err(|error| PageLensError::operation(format!("PNG 编码初始化失败：{error}")))?;
        writer
            .write_image_data(rgba)
            .map_err(|error| PageLensError::operation(format!("PNG 编码失败：{error}")))?;
    }
    Ok(output)
}
fn encode_rgb_jpeg(width: u32, height: u32, rgba: &[u8], quality: u8) -> Result<Vec<u8>> {
    let width16 = u16::try_from(width)
        .map_err(|_| PageLensError::invalid(format!("页面像素宽度过大：{width}")))?;
    let height16 = u16::try_from(height)
        .map_err(|_| PageLensError::invalid(format!("页面像素高度过大：{height}")))?;
    let (pixels, remainder) = rgba.as_chunks::<4>();
    if !remainder.is_empty() {
        return Err(PageLensError::operation("渲染结果像素数据长度异常"));
    }
    let mut rgb = Vec::with_capacity(pixels.len() * 3);
    for pixel in pixels {
        rgb.extend_from_slice(&pixel[..3]);
    }
    let mut jpeg = Vec::new();
    let mut encoder = jpeg_encoder::Encoder::new(&mut jpeg, quality);
    encoder.set_optimized_huffman_tables(true);
    encoder
        .encode(&rgb, width16, height16, jpeg_encoder::ColorType::Rgb)
        .map_err(|error| PageLensError::operation(format!("JPEG 编码失败：{error}")))?;
    Ok(jpeg)
}

/// 导出整篇文本（NFKC 归一化，页与页之间以换页符分隔）。
pub fn export_text(bytes: &[u8]) -> Result<String> {
    let extracted = extract_text(bytes)?;
    Ok(extracted.text)
}

/// 导出基础 HTML（按页分节，每行文本为一段；仅做最小转义，不保留复杂版式）。
pub fn export_html(bytes: &[u8]) -> Result<String> {
    let total = page_count(bytes)?;
    let mut html = String::from(
        "<!DOCTYPE html>\n<html lang=\"zh-CN\">\n<head>\n<meta charset=\"utf-8\">\n<title>页见导出</title>\n<style>body{font-family:sans-serif;line-height:1.6;margin:2em;max-width:52em}p{margin:0.25em 0}section{margin-bottom:2em}hr{border:none;border-top:1px solid #ddd;margin:2em 0}</style>\n</head>\n<body>\n",
    );
    for page_index in 0..total {
        if page_index > 0 {
            html.push_str("<hr>\n");
        }
        html.push_str(&format!("<section data-page=\"{}\">\n", page_index + 1));
        let lines = page_lines(bytes, page_index)?;
        let mut previous_bottom: Option<f64> = None;
        for line in lines {
            let text = escape_html(line.text.trim());
            if text.is_empty() {
                continue;
            }
            // 行间垂直间距明显大于常规行距时视为新段落。
            let new_paragraph = match previous_bottom {
                Some(bottom) => line.y0 - bottom > line.height().max(1.0) * 0.9,
                None => false,
            };
            if new_paragraph {
                html.push_str("<p style=\"margin-top:1em\">");
            } else {
                html.push_str("<p>");
            }
            html.push_str(&text);
            html.push_str("</p>\n");
            previous_bottom = Some(line.y1);
        }
        html.push_str("</section>\n");
    }
    html.push_str("</body>\n</html>\n");
    Ok(html)
}

fn escape_html(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for ch in text.chars() {
        match ch {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            '\'' => out.push_str("&#39;"),
            _ => out.push(ch),
        }
    }
    out
}

/// 统计文档页数（供批量导出预估用）。
pub fn export_page_total(bytes: &[u8]) -> Result<usize> {
    page_count(bytes)
}

/// 图片转 PDF 时的页面尺寸策略。
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ImagePageMode {
    /// 页面与图片自身尺寸一致（按图片分辨率或默认 DPI 换算）。
    ImageSize,
    /// 统一适配到指定纸张（a3/a4/a5/a6/letter/legal），按图片方向横竖摆放并居中留边。
    FitPaper(String),
}

/// 图片转 PDF 参数。
#[derive(Debug, Clone, PartialEq)]
pub struct ImageToPdfOptions {
    /// 页面尺寸策略。
    pub page_mode: ImagePageMode,
    /// 页边距（毫米），仅 `FitPaper` 生效。
    pub margin_mm: f32,
    /// 图片未自带分辨率时使用的默认 DPI。
    pub default_dpi: f64,
}

impl Default for ImageToPdfOptions {
    fn default() -> Self {
        Self {
            page_mode: ImagePageMode::FitPaper("a4".to_owned()),
            margin_mm: 0.0,
            default_dpi: 96.0,
        }
    }
}

impl ImageToPdfOptions {
    fn paper_size(&self) -> Result<PageSize> {
        match &self.page_mode {
            ImagePageMode::ImageSize => Ok(PageSize::A4),
            ImagePageMode::FitPaper(name) => match name.trim().to_ascii_lowercase().as_str() {
                "a3" => Ok(PageSize::A3),
                "a4" => Ok(PageSize::A4),
                "a5" => Ok(PageSize::A5),
                "a6" => Ok(PageSize::A6),
                "letter" => Ok(PageSize::LETTER),
                "legal" => Ok(PageSize::LEGAL),
                other => Err(PageLensError::invalid(format!(
                    "不支持的纸张尺寸：{other}（支持 a3 / a4 / a5 / a6 / letter / legal）"
                ))),
            },
        }
    }

    /// 校验参数范围。
    pub fn validate(&self) -> Result<()> {
        if !self.margin_mm.is_finite() || !(0.0..=100.0).contains(&self.margin_mm) {
            return Err(PageLensError::invalid(format!(
                "页边距必须在 0–100 毫米之间，收到：{}",
                self.margin_mm
            )));
        }
        if !self.default_dpi.is_finite() || !(36.0..=1200.0).contains(&self.default_dpi) {
            return Err(PageLensError::invalid(format!(
                "默认 DPI 必须在 36–1200 之间，收到：{}",
                self.default_dpi
            )));
        }
        self.paper_size()?;
        Ok(())
    }
}

/// 识别图片字节的格式名称（jpeg / png / webp / bmp / tiff）；无法识别时返回 `None`。
pub fn image_format_name(bytes: &[u8]) -> Option<&'static str> {
    match image::guess_format(bytes).ok()? {
        image::ImageFormat::Jpeg => Some("jpeg"),
        image::ImageFormat::Png => Some("png"),
        image::ImageFormat::WebP => Some("webp"),
        image::ImageFormat::Bmp => Some("bmp"),
        image::ImageFormat::Tiff => Some("tiff"),
        _ => None,
    }
}

/// 把单个图片字节转换成 laminapdf 可嵌入的图片对象。
fn build_image(bytes: &[u8], index: usize) -> Result<Image> {
    let format = image::guess_format(bytes).map_err(|_| {
        PageLensError::invalid(format!(
            "第 {} 张图片无法识别（支持 JPG / PNG / WebP / BMP / TIFF）",
            index + 1
        ))
    })?;
    let wrap = |error: laminapdf::BuildError| {
        PageLensError::operation(format!("第 {} 张图片处理失败：{error}", index + 1))
    };
    match format {
        image::ImageFormat::Jpeg => Image::jpeg(bytes.to_vec()).map_err(wrap),
        image::ImageFormat::Png => Image::png(bytes).map_err(wrap),
        _ => {
            let decoded = image::load_from_memory_with_format(bytes, format).map_err(|error| {
                PageLensError::operation(format!("第 {} 张图片解码失败：{error}", index + 1))
            })?;
            let rgba = decoded.to_rgba8();
            let (width, height) = rgba.dimensions();
            Image::rgba(width, height, rgba.as_raw()).map_err(wrap)
        }
    }
}

/// 把按顺序排列的图片字节合成为一份 PDF，每张图片占一页。
pub fn images_to_pdf_bytes(images: &[Vec<u8>], options: &ImageToPdfOptions) -> Result<Vec<u8>> {
    options.validate()?;
    if images.is_empty() {
        return Err(PageLensError::invalid("图片转 PDF 至少需要一张图片"));
    }
    let mut prepared = Vec::with_capacity(images.len());
    for (index, bytes) in images.iter().enumerate() {
        prepared.push(build_image(bytes, index)?);
    }
    let pages = match &options.page_mode {
        ImagePageMode::ImageSize => ImagePages::ImageSize,
        ImagePageMode::FitPaper(_) => ImagePages::Fit(options.paper_size()?),
    };
    let images_options = ImagesOptions::new()
        .with_pages(pages)
        .with_margin(Pt::from_mm(f64::from(options.margin_mm)))
        .with_default_dpi(options.default_dpi);
    let mut document = images_to_pdf(&prepared, &images_options)
        .map_err(|error| PageLensError::operation(format!("图片转 PDF 失败：{error}")))?;
    let saved = document
        .save(&SaveOptions::new().with_entropy_seed(entropy_seed()?))
        .map_err(|error| PageLensError::operation(format!("保存新 PDF 失败：{error}")))?;
    Ok(saved.bytes)
}

/// 兼容旧调用：把单个图片文件（含多页 TIFF 时只取第一帧）转为单页 PDF。
pub fn image_file_to_pdf(bytes: &[u8], options: &ImageToPdfOptions) -> Result<Vec<u8>> {
    images_to_pdf_bytes(&[bytes.to_vec()], options)
}

/// 统计图片像素尺寸，供界面预估与校验使用（不解码像素时返回 `Err`）。
pub fn image_dimensions(bytes: &[u8]) -> Result<(u32, u32)> {
    let reader = image::ImageReader::new(Cursor::new(bytes))
        .with_guessed_format()
        .map_err(|error| PageLensError::operation(format!("图片格式识别失败：{error}")))?;
    reader
        .into_dimensions()
        .map_err(|error| PageLensError::operation(format!("读取图片尺寸失败：{error}")))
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
    fn exports_png_jpeg_and_text_for_minimal_pdf() {
        let pdf = minimal_pdf();
        let png_options = ImageExportOptions {
            dpi: 144,
            ..ImageExportOptions::default()
        };
        let png = export_page_image(&pdf, 0, &png_options).unwrap();
        assert!(png.starts_with(&[0x89, b'P', b'N', b'G']));
        assert!(export_pages(&pdf, &[], &png_options).unwrap().len() == 1);

        let jpeg_options = ImageExportOptions {
            format: ImageFormat::Jpeg,
            dpi: 144,
            jpeg_quality: 80,
        };
        let jpeg = export_page_jpeg(&pdf, 0, &jpeg_options).unwrap();
        assert!(jpeg.starts_with(&[0xFF, 0xD8]));
        let batch = export_pages(&pdf, &[0], &jpeg_options).unwrap();
        assert_eq!(batch.len(), 1);
        assert_eq!(batch[0].page_index, 0);

        assert_eq!(export_page_total(&pdf).unwrap(), 1);
        assert!(matches!(
            export_page_png(&pdf, 1, &png_options),
            Err(PageLensError::InvalidInput(_))
        ));
        let text = export_text(&pdf).unwrap();
        assert!(text.contains("convert"), "{text}");
        let html = export_html(&pdf).unwrap();
        assert!(html.contains("<section data-page=\"1\">"));
        assert!(html.contains("convert"), "{html}");
    }

    #[test]
    fn converts_jpeg_and_png_to_pdf() {
        let pdf = minimal_pdf();
        let options = ImageExportOptions {
            format: ImageFormat::Jpeg,
            dpi: 144,
            jpeg_quality: 85,
        };
        let jpeg = export_page_jpeg(&pdf, 0, &options).unwrap();
        let png = export_page_image(&pdf, 0, &ImageExportOptions::default()).unwrap();
        assert_eq!(image_format_name(&jpeg), Some("jpeg"));
        assert_eq!(image_format_name(&png), Some("png"));

        let to_pdf = ImageToPdfOptions::default();
        let result = images_to_pdf_bytes(&[jpeg, png], &to_pdf).unwrap();
        assert!(result.starts_with(b"%PDF-"));
        assert_eq!(export_page_total(&result).unwrap(), 2);

        let image_size = ImageToPdfOptions {
            page_mode: ImagePageMode::ImageSize,
            ..ImageToPdfOptions::default()
        };
        assert!(images_to_pdf_bytes(&[minimal_png()], &image_size).is_ok());
    }

    #[test]
    fn rejects_bad_options_and_empty_images() {
        let options = ImageExportOptions {
            format: ImageFormat::Jpeg,
            jpeg_quality: 0,
            ..ImageExportOptions::default()
        };
        assert!(matches!(
            options.validate(),
            Err(PageLensError::InvalidInput(_))
        ));
        let bad_paper = ImageToPdfOptions {
            page_mode: ImagePageMode::FitPaper("b5".to_owned()),
            ..ImageToPdfOptions::default()
        };
        assert!(matches!(
            images_to_pdf_bytes(&[minimal_png()], &bad_paper),
            Err(PageLensError::InvalidInput(_))
        ));
        assert!(matches!(
            images_to_pdf_bytes(&[], &ImageToPdfOptions::default()),
            Err(PageLensError::InvalidInput(_))
        ));
        assert!(matches!(
            image_dimensions(b"not an image"),
            Err(PageLensError::Operation(_))
        ));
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

    fn minimal_png() -> Vec<u8> {
        let mut png = Vec::new();
        {
            let mut encoder = png::Encoder::new(&mut png, 4, 4);
            encoder.set_color(png::ColorType::Rgba);
            let mut writer = encoder.write_header().unwrap();
            writer.write_image_data(&[255u8; 4 * 4 * 4]).unwrap();
        }
        png
    }
}
