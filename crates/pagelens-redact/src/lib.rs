//! 页见 PageLens 密文涂黑真应用（M2 内核能力）。
//!
//! laminapdf 0.9 的 `ApplyRedactions` 仍被实验特性门控且不完整，因此这里采用
//! 「栅格化 + 像素涂黑 + 整页替换」的确定性路线：
//!
//! 1. 以给定 DPI 把目标页渲染为 RGBA 像素（背景已铺白）；
//! 2. 在像素缓冲中把每个涂黑矩形填成纯黑，文字与图像底层信息随像素化一并消失；
//! 3. 把涂黑后的像素封装成单页图片 PDF 作为源文档；
//! 4. 用 `ReplacePages` 替换原页并以整篇重写方式保存，旧页对象不再写入新文件。
//!
//! 结果是：被涂黑区域内的文字无法再被复制、搜索或提取，其他页面保持原有矢量内容。

use laminapdf::{
    Document, Image, ImagePages, ImagesOptions, Op, OpenOptions, PageId, ReplacePages, SaveMode,
    SaveOptions, images_to_pdf,
};
use pagelens_core::{PageLensError, Result, entropy_seed};
use pagelens_render::render_page_rgba;

/// 涂黑栅格化允许的最小 DPI。
pub const MIN_DPI: f32 = 72.0;
/// 涂黑栅格化允许的最大 DPI（过高会显著增大输出文件）。
pub const MAX_DPI: f32 = 300.0;

/// 密文涂黑区域：坐标单位为 pt，原点位于可见页面左上角（已考虑页面旋转与裁剪）。
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct RedactRect {
    /// 左上角 x。
    pub x: f32,
    /// 左上角 y。
    pub y: f32,
    /// 宽度（必须大于 0）。
    pub width: f32,
    /// 高度（必须大于 0）。
    pub height: f32,
}

impl RedactRect {
    fn validate(&self) -> Result<()> {
        let finite = self.x.is_finite()
            && self.y.is_finite()
            && self.width.is_finite()
            && self.height.is_finite();
        if !finite || self.width <= 0.0 || self.height <= 0.0 {
            return Err(PageLensError::invalid(format!(
                "涂黑区域无效：x={}, y={}, width={}, height={}",
                self.x, self.y, self.width, self.height
            )));
        }
        Ok(())
    }
}

fn open_document(bytes: &[u8]) -> Result<Document> {
    Document::open_bytes(bytes.to_vec(), OpenOptions::new())
        .map_err(|error| PageLensError::operation(format!("无法打开 PDF：{error}")))
}

fn page_ids(doc: &Document) -> Result<Vec<PageId>> {
    Ok(doc
        .page_infos()
        .map_err(|error| PageLensError::operation(format!("读取页面树失败：{error}")))?
        .into_iter()
        .map(|page| page.id)
        .collect())
}

/// 把场景坐标（pt）换算成像素范围并截断到画布内，返回 `(x0, y0, x1, y1)`。
fn pixel_bounds(rect: &RedactRect, scale: f32, width: u32, height: u32) -> (u32, u32, u32, u32) {
    let max_x = width as f32;
    let max_y = height as f32;
    let x0 = (rect.x * scale).floor().clamp(0.0, max_x) as u32;
    let y0 = (rect.y * scale).floor().clamp(0.0, max_y) as u32;
    let x1 = ((rect.x + rect.width) * scale).ceil().clamp(0.0, max_x) as u32;
    let y1 = ((rect.y + rect.height) * scale).ceil().clamp(0.0, max_y) as u32;
    (x0, y0, x1, y1)
}

fn fill_black(rgba: &mut [u8], width: u32, height: u32, bounds: (u32, u32, u32, u32)) {
    let (x0, y0, x1, y1) = bounds;
    for y in y0..y1 {
        for x in x0..x1 {
            let offset = ((y * width + x) * 4) as usize;
            if let Some(pixel) = rgba.get_mut(offset..offset + 4) {
                pixel.copy_from_slice(&[0, 0, 0, 255]);
            }
        }
    }
    let _ = height;
}

/// 对 `page_index` 页应用密文涂黑，返回整篇重写后的新 PDF 字节。
///
/// - `rects` 至少需要一个有效区域；坐标为 pt，原点是可见页面左上角。
/// - `dpi` 决定栅格化清晰度，72 即 1:1（1 pt = 1 px），范围见 [`MIN_DPI`]–[`MAX_DPI`]。
/// - 目标页会被替换为「涂黑后的栅格图」单页，因此该页文字不可再提取；其他页保持原样。
pub fn redact_page(
    bytes: &[u8],
    page_index: usize,
    rects: &[RedactRect],
    dpi: f32,
) -> Result<Vec<u8>> {
    if !dpi.is_finite() || !(MIN_DPI..=MAX_DPI).contains(&dpi) {
        return Err(PageLensError::invalid(format!(
            "涂黑 DPI 必须在 {MIN_DPI}–{MAX_DPI} 之间，收到：{dpi}"
        )));
    }
    if rects.is_empty() {
        return Err(PageLensError::invalid("密文涂黑：至少需要指定一个涂黑区域"));
    }
    for rect in rects {
        rect.validate()?;
    }

    let scale = dpi / 72.0;
    let rendered = render_page_rgba(bytes, page_index, scale)?;
    let width = rendered.width;
    let height = rendered.height;
    if width == 0 || height == 0 {
        return Err(PageLensError::operation("密文涂黑：目标页渲染结果为空"));
    }
    let mut rgba = rendered.rgba;
    if rgba.len() != (width as usize) * (height as usize) * 4 {
        return Err(PageLensError::operation("密文涂黑：渲染像素尺寸不一致"));
    }
    for rect in rects {
        let bounds = pixel_bounds(rect, scale, width, height);
        fill_black(&mut rgba, width, height, bounds);
    }

    let mut doc = open_document(bytes)?;
    let ids = page_ids(&doc)?;
    if page_index >= ids.len() {
        return Err(PageLensError::invalid(format!(
            "密文涂黑：页码越界（第 {} 页，文档共 {} 页）",
            page_index + 1,
            ids.len()
        )));
    }

    let image = Image::rgba(width, height, &rgba)
        .map_err(|error| PageLensError::operation(format!("构造涂黑图像失败：{error}")))?;
    let options = ImagesOptions::new()
        .with_pages(ImagePages::ImageSize)
        .with_default_dpi(f64::from(dpi));
    let mut raster_doc = images_to_pdf(&[image], &options)
        .map_err(|error| PageLensError::operation(format!("生成涂黑页图像 PDF 失败：{error}")))?;
    let raster_bytes = raster_doc
        .save(
            &SaveOptions::new()
                .with_mode(SaveMode::FullRewrite)
                .with_entropy_seed(entropy_seed()?),
        )
        .map_err(|error| PageLensError::operation(format!("保存涂黑页失败：{error}")))?
        .bytes;

    let source = doc
        .add_source(raster_bytes, None)
        .map_err(|error| PageLensError::operation(format!("载入涂黑页源文档失败：{error}")))?;
    let source_pages = doc
        .source_pages(&source)
        .map_err(|error| PageLensError::operation(format!("读取涂黑页列表失败：{error}")))?;
    let raster_page = source_pages
        .into_iter()
        .next()
        .ok_or_else(|| PageLensError::operation("涂黑页源文档没有页面"))?;

    let target = ids[page_index].clone();
    doc.apply(vec![Op::from(ReplacePages::new(
        vec![target],
        source,
        vec![raster_page],
    ))])
    .map_err(|error| PageLensError::operation(format!("替换涂黑页失败：{error}")))?;
    let saved = doc
        .save(
            &SaveOptions::new()
                .with_mode(SaveMode::FullRewrite)
                .with_entropy_seed(entropy_seed()?),
        )
        .map_err(|error| PageLensError::operation(format!("保存涂黑结果失败：{error}")))?;
    Ok(saved.bytes)
}

#[cfg(test)]
mod tests {
    use super::*;
    use laminapdf::{BuildOptions, Builder, PointPt, Pt, Standard14};

    fn sample_pdf(pages: usize) -> Vec<u8> {
        let mut builder = Builder::new(BuildOptions::new());
        let font = builder.standard_font(Standard14::Helvetica).unwrap();
        for index in 0..pages {
            let mut page = builder.page(laminapdf::PageSize::A5);
            page.surface()
                .text(
                    &format!("secret token {index}"),
                    &font,
                    Pt::new(14.0),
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

    fn text_of(bytes: &[u8], page_index: usize) -> String {
        let doc = open_document(bytes).unwrap();
        doc.page_text(
            page_index as u32,
            &laminapdf::extract::TextOptions::default(),
        )
        .map(|text| text.lines().join("\n"))
        .unwrap_or_default()
    }

    #[test]
    fn rejects_bad_input() {
        let pdf = sample_pdf(1);
        let rect = RedactRect {
            x: 30.0,
            y: 40.0,
            width: 200.0,
            height: 40.0,
        };
        assert!(redact_page(&pdf, 0, &[], 150.0).is_err());
        assert!(redact_page(&pdf, 0, &[rect], 10.0).is_err());
        assert!(redact_page(&pdf, 1, &[rect], 150.0).is_err());
        let zero = RedactRect {
            x: 0.0,
            y: 0.0,
            width: 0.0,
            height: 5.0,
        };
        assert!(redact_page(&pdf, 0, &[zero], 150.0).is_err());
    }

    #[test]
    fn removes_text_on_redacted_page_only() {
        let pdf = sample_pdf(2);
        assert!(text_of(&pdf, 0).contains("secret token 0"));
        let rect = RedactRect {
            x: 20.0,
            y: 30.0,
            width: 260.0,
            height: 60.0,
        };
        let updated = redact_page(&pdf, 0, &[rect], 150.0).unwrap();
        let doc = open_document(&updated).unwrap();
        assert_eq!(doc.page_infos().unwrap().len(), 2);
        assert!(!text_of(&updated, 0).contains("secret token 0"));
        assert!(text_of(&updated, 1).contains("secret token 1"));
    }
}
