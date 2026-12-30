//! 页见 PageLens 页面标记能力（M2）：文字水印与页眉页脚。
//!
//! 两者都作为“页面标记”写入原文档：不改变页面内容流本身，阅读器可在图层面板里
//! 关闭可隐藏的水印；页眉页脚支持 `{page}` `{pages}` `{label}` `{date}` `{file}` 占位符。

use laminapdf::{
    AnnotFont, ContentId, Document, MarkContent, Op, Opacity, OpenOptions, PdfDate, SaveMode,
    SaveOptions,
};
use pagelens_core::{PageLensError, Result};

fn open_document(bytes: &[u8]) -> Result<Document> {
    Document::open_bytes(bytes.to_vec(), OpenOptions::new())
        .map_err(|error| PageLensError::operation(format!("无法打开 PDF：{error}")))
}

fn save_document(doc: &mut Document) -> Result<Vec<u8>> {
    Ok(doc
        .save(&SaveOptions::new().with_mode(SaveMode::FullRewrite))
        .map_err(|error| PageLensError::operation(format!("保存 PDF 失败：{error}")))?
        .bytes)
}

fn now_pdf_date() -> Result<PdfDate> {
    // 固定写法：D:YYYYMMDDHHmmSSZ；laminapdf 只要求可解析的日期串。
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

fn content_id(id: &str) -> Result<ContentId> {
    ContentId::new(id).ok_or_else(|| PageLensError::invalid(format!("无效的标记标识：{id}")))
}

fn validate_text(text: &str) -> Result<()> {
    if text.trim().is_empty() {
        return Err(PageLensError::invalid("标记文字不能为空"));
    }
    Ok(())
}

/// 在 `pages`（0 起始页号，空表示全部页）上叠加文字水印。
///
/// - `size`：字号（pt，1–500）；
/// - `opacity`：不透明度（0–1）；
/// - `angle`：逆时针旋转角度（-360–360，常用 45）；
/// - `hideable`：是否允许读者在图层面板中关闭该水印；
/// - `font`：可选 TrueType/OpenType 字体字节（含中文等非 ASCII 文字时必须提供，否则内建 Helvetica 缺字会报错）。
#[allow(clippy::too_many_arguments)]
pub fn text_watermark(
    bytes: &[u8],
    pages: &[usize],
    text: &str,
    size: f64,
    opacity: f64,
    angle: f64,
    hideable: bool,
    font: Option<&[u8]>,
) -> Result<Vec<u8>> {
    validate_text(text)?;
    if !(1.0..=500.0).contains(&size) {
        return Err(PageLensError::invalid(format!(
            "水印字号需在 1–500 之间：{size}"
        )));
    }
    if !(0.0..=1.0).contains(&opacity) {
        return Err(PageLensError::invalid(format!(
            "水印不透明度需在 0–1 之间：{opacity}"
        )));
    }
    if !(-360.0..=360.0).contains(&angle) {
        return Err(PageLensError::invalid(format!(
            "水印角度需在 -360–360 之间：{angle}"
        )));
    }
    let mut doc = open_document(bytes)?;
    let total = doc
        .page_count()
        .map_err(|error| PageLensError::operation(format!("读取页数失败：{error}")))?
        as usize;
    let targets: Vec<u32> = if pages.is_empty() {
        (0..total as u32).collect()
    } else {
        for &page in pages {
            if page >= total {
                return Err(PageLensError::invalid(format!(
                    "页码超出范围：{}（共 {total} 页）",
                    page + 1
                )));
            }
        }
        pages.iter().map(|&page| page as u32).collect()
    };
    let fonts = match font {
        Some(font_bytes) => vec![AnnotFont::Font(doc.add_blob(font_bytes.to_vec()))],
        None => Vec::new(),
    };
    let mark = MarkContent::Text {
        text: text.to_owned(),
        fonts,
        size,
        color: None,
    };
    let modified = now_pdf_date()?;
    let id = content_id("pagelens-watermark")?;
    let alpha = Opacity::new(opacity)
        .ok_or_else(|| PageLensError::invalid(format!("无效的不透明度：{opacity}")))?;
    let mut op = doc
        .watermark(&targets, id, mark, modified)
        .map_err(|error| PageLensError::operation(format!("创建水印失败：{error}")))?
        .with_opacity(alpha)
        .with_angle(angle);
    if hideable {
        op = op.hideable();
    }
    doc.apply(vec![Op::from(op)])
        .map_err(|error| PageLensError::operation(format!("写入水印失败：{error}")))?;
    save_document(&mut doc)
}

/// 写入页眉页脚。`slots` 顺序与阅读器一致：顶部左/中/右、底部左/中/右（0–5）。
/// `pages` 为空表示整篇文档；`size` 为字号（1–500）；`date`、`file` 分别对应 `{date}`、`{file}`；
/// `font` 为可选字体字节（含中文时必须提供）。
#[allow(clippy::too_many_arguments)]
pub fn header_footer(
    bytes: &[u8],
    pages: &[usize],
    slots: [Option<String>; 6],
    size: f64,
    date: &str,
    file: &str,
    font: Option<&[u8]>,
) -> Result<Vec<u8>> {
    if !(1.0..=500.0).contains(&size) {
        return Err(PageLensError::invalid(format!(
            "页眉页脚字号需在 1–500 之间：{size}"
        )));
    }
    let normalized: [Option<String>; 6] = slots.map(|slot| {
        slot.map(|value| value.trim().to_owned())
            .filter(|value| !value.is_empty())
    });
    if normalized.iter().all(Option::is_none) {
        return Err(PageLensError::invalid("页眉页脚至少需要填写一个位置"));
    }
    let mut doc = open_document(bytes)?;
    let total = doc
        .page_count()
        .map_err(|error| PageLensError::operation(format!("读取页数失败：{error}")))?
        as usize;
    let targets: Vec<u32> = if pages.is_empty() {
        (0..total as u32).collect()
    } else {
        for &page in pages {
            if page >= total {
                return Err(PageLensError::invalid(format!(
                    "页码超出范围：{}（共 {total} 页）",
                    page + 1
                )));
            }
        }
        pages.iter().map(|&page| page as u32).collect()
    };
    let modified = now_pdf_date()?;
    let fonts = match font {
        Some(font_bytes) => vec![AnnotFont::Font(doc.add_blob(font_bytes.to_vec()))],
        None => Vec::new(),
    };
    let id = content_id("pagelens-header-footer")?;
    let op = doc
        .header_footer(&targets, id, normalized, modified)
        .map_err(|error| PageLensError::operation(format!("创建页眉页脚失败：{error}")))?
        .with_fonts(fonts, size)
        .with_fields(date, file);
    doc.apply(vec![Op::from(op)])
        .map_err(|error| PageLensError::operation(format!("写入页眉页脚失败：{error}")))?;
    save_document(&mut doc)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_pdf(pages: usize) -> Vec<u8> {
        use laminapdf::{BuildOptions, Builder, PageSize, PointPt, Pt, Standard14};
        let mut builder = Builder::new(BuildOptions::new());
        let font = builder.standard_font(Standard14::Helvetica).unwrap();
        for index in 0..pages {
            let mut page = builder.page(PageSize::A4);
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
    fn civil_conversion_matches_known_dates() {
        let (y, mo, d, h, mi, s) = civil_from_unix(1_700_000_000);
        assert_eq!((y, mo, d, h, mi, s), (2023, 11, 14, 22, 13, 20));
    }

    #[test]
    fn watermark_rejects_empty_text() {
        let pdf = sample_pdf(1);
        assert!(text_watermark(&pdf, &[], "  ", 48.0, 0.3, 45.0, false, None).is_err());
    }

    #[test]
    fn watermark_reports_page_out_of_range() {
        let pdf = sample_pdf(1);
        assert!(text_watermark(&pdf, &[5], "草稿", 48.0, 0.3, 45.0, false, None).is_err());
    }

    #[test]
    fn watermark_and_header_footer_round_trip() {
        let pdf = sample_pdf(2);
        let stamped =
            text_watermark(&pdf, &[], "DRAFT", 48.0, 0.3, 45.0, true, None).expect("水印应成功");
        assert!(stamped.len() > pdf.len());
        let marked = header_footer(
            &stamped,
            &[],
            [
                None,
                None,
                None,
                Some("Page {page} of {pages}".to_owned()),
                Some("Internal".to_owned()),
                None,
            ],
            10.0,
            "2026-12-30",
            "sample.pdf",
            None,
        )
        .expect("页眉页脚应成功");
        assert!(marked.len() > stamped.len());
        // 结果仍可正常解析并保留两页。
        let doc = open_document(&marked).expect("结果应可解析");
        assert_eq!(doc.page_count().unwrap(), 2);
    }

    #[test]
    fn header_footer_requires_at_least_one_slot() {
        let pdf = sample_pdf(1);
        assert!(
            header_footer(
                &pdf,
                &[],
                [None, None, None, None, None, None],
                12.0,
                "",
                "",
                None
            )
            .is_err()
        );
    }
}
