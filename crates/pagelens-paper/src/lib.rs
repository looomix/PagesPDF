//! 页见 PageLens 页面尺寸能力（M2）：把页面缩放到统一的纸张尺寸。
//!
//! 通过 laminapdf 的 `ResizePages` 操作完成：内容按比例缩放并居中到新纸张，
//! 批注几何、链接目标与结构元素的包围盒随之同步，页面原有的裁剪框被移除。

use laminapdf::{Document, Op, OpenOptions, PageId, PageSize, ResizePages, SaveMode, SaveOptions};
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

fn page_ids(doc: &Document) -> Result<Vec<PageId>> {
    Ok(doc
        .page_infos()
        .map_err(|error| PageLensError::operation(format!("读取页面树失败：{error}")))?
        .into_iter()
        .map(|page| page.id)
        .collect())
}

/// 页面尺寸名称：`a3 / a4 / a5 / a6 / letter / legal`。
pub fn parse_page_size(name: &str) -> Result<PageSize> {
    match name.trim().to_ascii_lowercase().as_str() {
        "a3" => Ok(PageSize::A3),
        "a4" => Ok(PageSize::A4),
        "a5" => Ok(PageSize::A5),
        "a6" => Ok(PageSize::A6),
        "letter" => Ok(PageSize::LETTER),
        "legal" => Ok(PageSize::LEGAL),
        other => Err(PageLensError::invalid(format!(
            "不支持的页面尺寸：{other}（可选 a3 / a4 / a5 / a6 / letter / legal）"
        ))),
    }
}

/// 把 `indices`（0 起始页号，空表示全部页）的纸张统一为 `size_name`，内容等比缩放并居中。
pub fn resize_pages(bytes: &[u8], indices: &[usize], size_name: &str) -> Result<Vec<u8>> {
    let size = parse_page_size(size_name)?;
    let mut doc = open_document(bytes)?;
    let ids = page_ids(&doc)?;
    let targets: Vec<PageId> = if indices.is_empty() {
        ids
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
            picked.push(ids[index].clone());
        }
        picked
    };
    if targets.is_empty() {
        return Err(PageLensError::invalid("调整页面尺寸：文档没有页面"));
    }
    doc.apply(vec![Op::from(ResizePages::scale(targets, size))])
        .map_err(|error| PageLensError::operation(format!("调整页面尺寸失败：{error}")))?;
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
}
