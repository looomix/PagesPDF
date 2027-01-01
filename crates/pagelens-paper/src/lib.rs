//! 页见 PageLens 页面尺寸能力（M2）：把页面缩放到统一的纸张尺寸。
//!
//! 通过 laminapdf 的 `ResizePages` 操作完成：内容按比例缩放并居中到新纸张，
//! 批注几何、链接目标与结构元素的包围盒随之同步，页面原有的裁剪框被移除。

use laminapdf::{
    ContentId, Document, MarkContent, MarkMargins, Op, OpenOptions, PageId, PageMark, PageSize,
    PdfDate, ResizePages, SaveMode, SaveOptions,
};
use pagelens_core::{PageLensError, Result, entropy_seed};

fn open_document(bytes: &[u8]) -> Result<Document> {
    Document::open_bytes(bytes.to_vec(), OpenOptions::new())
        .map_err(|error| PageLensError::operation(format!("无法打开 PDF：{error}")))
}

fn save_document(doc: &mut Document) -> Result<Vec<u8>> {
    Ok(doc
        .save(
            &SaveOptions::new()
                .with_mode(SaveMode::FullRewrite)
                .with_entropy_seed(entropy_seed()?),
        )
        .map_err(|error| PageLensError::operation(format!("保存 PDF 失败：{error}")))?
        .bytes)
}

fn now_pdf_date() -> Result<PdfDate> {
    let seconds = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0);
    let (y, mo, d, h, mi, s) = civil_from_unix(seconds);
    format!("D:{y:04}{mo:02}{d:02}{h:02}{mi:02}{s:02}Z")
        .parse::<PdfDate>()
        .map_err(|error| PageLensError::operation(format!("构造时间失败：{error}")))
}

/// 把 Unix 秒数换算为 UTC 年月日时分秒（Howard Hinnant 的 civil_from_days 算法）。
fn civil_from_unix(seconds: u64) -> (i64, u32, u32, u32, u32, u32) {
    let days = (seconds / 86_400) as i64;
    let rem = seconds % 86_400;
    let z = days + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let doe = (z - era * 146_097) as u64;
    let yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365;
    let y = yoe as i64 + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = (doy - (153 * mp + 2) / 5 + 1) as u32;
    let m = if mp < 10 { mp + 3 } else { mp - 9 } as u32;
    let year = if m <= 2 { y + 1 } else { y };
    (
        year,
        m,
        d,
        (rem / 3600) as u32,
        ((rem % 3600) / 60) as u32,
        (rem % 60) as u32,
    )
}

/// 页面尺寸统一时，按比例缩放页面标记（水印、背景、页眉页脚、Bates 编号）。
///
/// laminapdf 的 `ResizePages` 只变换页面原有内容流；页面标记是其后追加的独立表单，
/// 若不重建会保持旧字号与旧页面坐标，缩小纸张后被右边界裁切。这里根据页面缩放比例
/// 与居中偏移，重算标记字号与边距后原地更新。
fn scale_mark(mark: PageMark, scale: f64, offset_x: f64, offset_y: f64) -> PageMark {
    fn scale_content(content: &mut MarkContent, scale: f64) {
        if let MarkContent::Text { size, .. } = content {
            *size = (*size * scale).clamp(1.0, 500.0);
        }
    }
    fn scale_margins(margins: &mut MarkMargins, scale: f64, offset_x: f64, offset_y: f64) {
        margins.top = offset_y + margins.top * scale;
        margins.bottom = offset_y + margins.bottom * scale;
        margins.left = offset_x + margins.left * scale;
        margins.right = offset_x + margins.right * scale;
    }
    match mark {
        PageMark::Watermark(mut spec) => {
            scale_content(&mut spec.mark, scale);
            PageMark::Watermark(spec)
        }
        PageMark::Background(mut spec) => {
            scale_content(&mut spec.mark, scale);
            PageMark::Background(spec)
        }
        PageMark::HeaderFooter(mut spec) => {
            spec.size = (spec.size * scale).clamp(1.0, 500.0);
            scale_margins(&mut spec.margins, scale, offset_x, offset_y);
            PageMark::HeaderFooter(spec)
        }
        PageMark::Bates(mut spec) => {
            spec.size = (spec.size * scale).clamp(1.0, 500.0);
            scale_margins(&mut spec.margins, scale, offset_x, offset_y);
            PageMark::Bates(spec)
        }
        other => other,
    }
}

/// 页面尺寸名称：`a3 / a4 / a5 / a6 / letter / legal`，可加 `-landscape` 后缀指定横向。
pub fn parse_page_size(name: &str) -> Result<PageSize> {
    let normalized = name.trim().to_ascii_lowercase();
    let (base, landscape) = match normalized.strip_suffix("-landscape") {
        Some(base) => (base.to_owned(), true),
        None => (normalized, false),
    };
    let size = match base.as_str() {
        "a3" => PageSize::A3,
        "a4" => PageSize::A4,
        "a5" => PageSize::A5,
        "a6" => PageSize::A6,
        "letter" => PageSize::LETTER,
        "legal" => PageSize::LEGAL,
        other => {
            return Err(PageLensError::invalid(format!(
                "不支持的页面尺寸：{other}（可选 a3 / a4 / a5 / a6 / letter / legal，可加 -landscape 表示横向）"
            )))
        }
    };
    Ok(if landscape { size.landscape() } else { size })
}

/// 把 `indices`（0 起始页号，空表示全部页）的纸张统一为 `size_name`，内容等比缩放并居中。
pub fn resize_pages(bytes: &[u8], indices: &[usize], size_name: &str) -> Result<Vec<u8>> {
    let size = parse_page_size(size_name)?;
    let mut doc = open_document(bytes)?;
    let infos = doc
        .page_infos()
        .map_err(|error| PageLensError::operation(format!("读取页面树失败：{error}")))?;
    let ids: Vec<PageId> = infos.iter().map(|page| page.id.clone()).collect();
    let target_indices: Vec<usize> = if indices.is_empty() {
        (0..ids.len()).collect()
    } else {
        let mut seen = vec![false; ids.len()];
        let mut picked = Vec::with_capacity(indices.len());
        for &index in indices {
            if index >= ids.len() {
                return Err(PageLensError::invalid(format!(
                    "调整页面尺寸：页码越界（第 {} 页，共 {} 页）",
                    index + 1,
                    ids.len()
                )));
            }
            if seen[index] {
                return Err(PageLensError::invalid(format!(
                    "调整页面尺寸：页码重复（第 {} 页）",
                    index + 1
                )));
            }
            seen[index] = true;
            picked.push(index);
        }
        picked
    };
    if target_indices.is_empty() {
        return Err(PageLensError::invalid("调整页面尺寸：文档没有页面"));
    }
    let (paper_w, paper_h) = (size.width.get(), size.height.get());
    let mut page_scales: Vec<(usize, f64, f64, f64)> = Vec::with_capacity(target_indices.len());
    let mut marks: Vec<(usize, ContentId, PageMark)> = Vec::new();
    for &index in &target_indices {
        let info = &infos[index];
        let quarter = info.rotation == 90 || info.rotation == 270;
        let new_w = if quarter { paper_h } else { paper_w };
        let new_h = if quarter { paper_w } else { paper_h };
        let scale = (new_w / info.width).min(new_h / info.height);
        let offset_x = (new_w - scale * info.width) / 2.0;
        let offset_y = (new_h - scale * info.height) / 2.0;
        page_scales.push((index, scale, offset_x, offset_y));
        for info in doc.page_marks(index as u32).map_err(|error| {
            PageLensError::operation(format!("读取页面标记失败：{error}"))
        })? {
            marks.push((index, info.id, info.mark));
        }
    }
    let targets: Vec<PageId> = target_indices.iter().map(|&index| ids[index].clone()).collect();
    doc.apply(vec![Op::from(ResizePages::scale(targets, size))])
        .map_err(|error| PageLensError::operation(format!("调整页面尺寸失败：{error}")))?;
    if !marks.is_empty() {
        let modified = now_pdf_date()?;
        let mut updates = Vec::with_capacity(marks.len());
        for (index, id, mark) in marks {
            let (_, scale, offset_x, offset_y) = page_scales
                .iter()
                .find(|(target, ..)| *target == index)
                .copied()
                .unwrap_or((index, 1.0, 0.0, 0.0));
            let scaled = scale_mark(mark, scale, offset_x, offset_y);
            let update = doc
                .update_mark(&[index as u32], id, scaled, modified.clone())
                .map_err(|error| {
                    PageLensError::operation(format!("缩放页面标记失败：{error}"))
                })?;
            updates.push(Op::from(update));
        }
        doc.apply(updates)
            .map_err(|error| PageLensError::operation(format!("更新页面标记失败：{error}")))?;
    }
    save_document(&mut doc)
}

#[cfg(test)]
mod tests {
    use super::*;
    use laminapdf::{BuildOptions, Builder, PointPt, Pt, Standard14};

    fn sample_pdf(pages: usize) -> Vec<u8> {
        let mut builder = Builder::new(BuildOptions::new());
        let font = builder.standard_font(Standard14::Helvetica).unwrap();
        for index in 0..pages {
            let mut page = builder.page(if index == 0 {
                PageSize::A5
            } else {
                PageSize::A3
            });
            page.surface()
                .text(
                    &format!("page {index}"),
                    &font,
                    Pt::new(12.0),
                    PointPt::from_points(72.0, 72.0),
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
    fn rejects_unknown_size_name() {
        let pdf = sample_pdf(1);
        assert!(resize_pages(&pdf, &[], "b5").is_err());
    }

    #[test]
    fn parses_landscape_suffix() {
        let landscape = parse_page_size("A4-landscape").expect("横向页面应可解析");
        assert!(landscape.width.get() > landscape.height.get());
        let portrait = parse_page_size("a4").expect("纵向页面应可解析");
        assert!(portrait.width.get() < portrait.height.get());
    }

    #[test]
    fn rejects_out_of_range_and_duplicate_pages() {
        let pdf = sample_pdf(2);
        assert!(resize_pages(&pdf, &[2], "a4").is_err());
        assert!(resize_pages(&pdf, &[0, 0], "a4").is_err());
    }

    #[test]
    fn unifies_all_pages_to_a4() {
        let pdf = sample_pdf(2);
        let resized = resize_pages(&pdf, &[], "a4").expect("统一尺寸应成功");
        let doc = open_document(&resized).expect("结果应可解析");
        let infos = doc.page_infos().unwrap();
        assert_eq!(infos.len(), 2);
        for info in infos {
            let width = info.width;
            let height = info.height;
            let (short, long) = if width <= height {
                (width, height)
            } else {
                (height, width)
            };
            assert!((short - 595.0).abs() < 2.0, "宽 {short}");
            assert!((long - 842.0).abs() < 2.0, "高 {long}");
        }
    }

    #[test]
    fn scales_watermarks_with_resized_pages() {
        let pdf = sample_pdf(1);
        let mut doc = open_document(&pdf).expect("样例应可解析");
        let mark = MarkContent::Text {
            text: "DRAFT".to_owned(),
            fonts: Vec::new(),
            size: 20.0,
            color: None,
        };
        let op = doc
            .watermark(&[0], ContentId::new("test-watermark").unwrap(), mark, now_pdf_date().unwrap())
            .expect("水印应可创建");
        doc.apply(vec![Op::from(op)]).expect("水印应可写入");
        let with_mark = doc
            .save(&SaveOptions::new().with_mode(SaveMode::FullRewrite))
            .unwrap()
            .bytes;
        let resized = resize_pages(&with_mark, &[], "a4").expect("统一尺寸应成功");
        let out = open_document(&resized).expect("结果应可解析");
        let marks = out.page_marks(0).expect("应能读回页面标记");
        assert_eq!(marks.len(), 1, "缩放后水印应保留");
        let (a5, a4) = (PageSize::A5, PageSize::A4);
        let scale = (a4.width.get() / a5.width.get()).min(a4.height.get() / a5.height.get());
        let expected = 20.0 * scale;
        match &marks[0].mark {
            PageMark::Watermark(spec) => match &spec.mark {
                MarkContent::Text { size, .. } => {
                    assert!(
                        (size - expected).abs() < 0.01,
                        "缩放后的水印字号应为 {expected}，实际 {size}"
                    );
                }
                other => panic!("不应变成其他水印内容：{other:?}"),
            },
            other => panic!("标记应仍是水印：{other:?}"),
        }
    }
}
