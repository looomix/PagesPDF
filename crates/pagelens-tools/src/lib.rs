//! 页见 PageLens 页面整理、表单展平与文档清理（M2 内核能力）。
//!
//! 本 crate 只接受 0 起始的页索引（与 JNI / UI 一致），输出完整的新 PDF 字节，
//! 由调用方负责原子写出；破坏性操作（清理、展平）始终整篇重写，不保留旧修订。
//! 页序变更（提取 / 重排 / 删除）通过「按新页序提取」实现，只带走被选页面
//! 及其依赖对象，结果可重复、语义清晰。

use laminapdf::{
    Document, FlattenIntent, InsertBlankPages, Op, OpenOptions, PageId, PagePosition, PageSize,
    RotatePages, Rotation, Sanitise, SaveMode, SaveOptions,
};
use pagelens_core::{PageLensError, Result};

fn open_document(bytes: &[u8]) -> Result<Document> {
    Document::open_bytes(bytes.to_vec(), OpenOptions::new())
        .map_err(|error| PageLensError::operation(format!("无法打开 PDF：{error}")))
}

fn save_document(doc: &mut Document, mode: SaveMode) -> Result<Vec<u8>> {
    Ok(doc
        .save(&SaveOptions::new().with_mode(mode))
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

/// 校验页索引：必须落在 `0..page_count`，不允许重复；保留调用方给定的顺序。
fn checked_indices(indices: &[usize], page_count: usize, action: &str) -> Result<Vec<usize>> {
    if indices.is_empty() {
        return Err(PageLensError::invalid(format!(
            "{action}：至少需要指定一页"
        )));
    }
    let mut seen = vec![false; page_count];
    let mut result = Vec::with_capacity(indices.len());
    for &index in indices {
        if index >= page_count {
            return Err(PageLensError::invalid(format!(
                "{action}：页码越界（第 {} 页，文档共 {page_count} 页）",
                index + 1
            )));
        }
        if seen[index] {
            return Err(PageLensError::invalid(format!(
                "{action}：第 {} 页重复出现",
                index + 1
            )));
        }
        seen[index] = true;
        result.push(index);
    }
    Ok(result)
}

/// 按给定页索引顺序提取为新 PDF（页索引 0 起始，不可重复）。
pub fn extract_pages(bytes: &[u8], indices: &[usize]) -> Result<Vec<u8>> {
    let doc = open_document(bytes)?;
    let ids = page_ids(&doc)?;
    let picked = checked_indices(indices, ids.len(), "提取页面")?;
    let selected: Vec<PageId> = picked.into_iter().map(|index| ids[index].clone()).collect();
    let mut part = doc
        .extract_pages(&selected)
        .map_err(|error| PageLensError::operation(format!("提取页面失败：{error}")))?;
    save_document(&mut part, SaveMode::FullRewrite)
}

/// 删除指定页；不允许删除全部页面。
pub fn delete_pages(bytes: &[u8], indices: &[usize]) -> Result<Vec<u8>> {
    let doc = open_document(bytes)?;
    let ids = page_ids(&doc)?;
    let removed = checked_indices(indices, ids.len(), "删除页面")?;
    if removed.len() == ids.len() {
        return Err(PageLensError::invalid("删除页面：不能删除文档的全部页面"));
    }
    let mut drop_flag = vec![false; ids.len()];
    for index in removed {
        drop_flag[index] = true;
    }
    let kept: Vec<PageId> = ids
        .into_iter()
        .zip(drop_flag)
        .filter_map(|(id, dropped)| (!dropped).then_some(id))
        .collect();
    let mut part = doc
        .extract_pages(&kept)
        .map_err(|error| PageLensError::operation(format!("删除页面失败：{error}")))?;
    save_document(&mut part, SaveMode::FullRewrite)
}

/// 按新顺序重排全部页面；`order` 必须是 `0..page_count` 的一个排列。
pub fn reorder_pages(bytes: &[u8], order: &[usize]) -> Result<Vec<u8>> {
    let doc = open_document(bytes)?;
    let ids = page_ids(&doc)?;
    if order.len() != ids.len() {
        return Err(PageLensError::invalid(format!(
            "重排页面：需要给出全部 {} 页的新顺序，实际收到 {} 个",
            ids.len(),
            order.len()
        )));
    }
    checked_indices(order, ids.len(), "重排页面")?;
    let selected: Vec<PageId> = order.iter().map(|&index| ids[index].clone()).collect();
    let mut part = doc
        .extract_pages(&selected)
        .map_err(|error| PageLensError::operation(format!("重排页面失败：{error}")))?;
    save_document(&mut part, SaveMode::FullRewrite)
}

/// 将指定页面顺时针旋转 `degrees` 度（必须是 90 的倍数，可传负数表示逆时针）。
pub fn rotate_pages(bytes: &[u8], indices: &[usize], degrees: i32) -> Result<Vec<u8>> {
    let rotation = Rotation::from_degrees(i64::from(degrees))
        .ok_or_else(|| PageLensError::invalid(format!("旋转角度必须是 90 的倍数：{degrees}")))?;
    let mut doc = open_document(bytes)?;
    let ids = page_ids(&doc)?;
    let picked = checked_indices(indices, ids.len(), "旋转页面")?;
    let selected: Vec<PageId> = picked.into_iter().map(|index| ids[index].clone()).collect();
    doc.apply(vec![Op::from(RotatePages::turn(selected, rotation))])
        .map_err(|error| PageLensError::operation(format!("旋转页面失败：{error}")))?;
    save_document(&mut doc, SaveMode::FullRewrite)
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

/// 在第 `at` 页之前插入 `count` 张空白页（`at == page_count` 表示追加到末尾）。
pub fn insert_blank_pages(bytes: &[u8], at: usize, count: u32, size_name: &str) -> Result<Vec<u8>> {
    if count == 0 {
        return Err(PageLensError::invalid("插入空白页：页数至少为 1"));
    }
    let size = parse_page_size(size_name)?;
    let mut doc = open_document(bytes)?;
    let ids = page_ids(&doc)?;
    if at > ids.len() {
        return Err(PageLensError::invalid(format!(
            "插入空白页：位置越界（{at}，文档共 {} 页）",
            ids.len()
        )));
    }
    let position = if at == ids.len() {
        PagePosition::End
    } else {
        PagePosition::Before(ids[at].clone())
    };
    doc.apply(vec![Op::from(InsertBlankPages::new(position, count, size))])
        .map_err(|error| PageLensError::operation(format!("插入空白页失败：{error}")))?;
    save_document(&mut doc, SaveMode::FullRewrite)
}

/// 按固定页数把文档拆成多份（最后一份可不足 `chunk` 页）。
pub fn split_every(bytes: &[u8], chunk: usize) -> Result<Vec<Vec<u8>>> {
    if chunk == 0 {
        return Err(PageLensError::invalid("拆分页面：每份页数至少为 1"));
    }
    let doc = open_document(bytes)?;
    let total = page_ids(&doc)?.len();
    let ranges: Vec<Vec<usize>> = (0..total)
        .collect::<Vec<_>>()
        .chunks(chunk)
        .map(<[usize]>::to_vec)
        .collect();
    split_ranges(bytes, &ranges)
}

/// 按给定分组拆分文档：每组是一组 0 起始页索引（不可重复，组间可重复取页）。
pub fn split_ranges(bytes: &[u8], ranges: &[Vec<usize>]) -> Result<Vec<Vec<u8>>> {
    if ranges.is_empty() {
        return Err(PageLensError::invalid("拆分页面：至少需要一组页范围"));
    }
    let mut parts = Vec::with_capacity(ranges.len());
    for group in ranges {
        parts.push(extract_pages(bytes, group)?);
    }
    Ok(parts)
}

/// 读取并删除页面上的表单域：把填写值绘制进页面内容（展平），并整篇重写。
pub fn flatten_form(bytes: &[u8]) -> Result<Vec<u8>> {
    let mut doc = open_document(bytes)?;
    doc.flatten_form(None, FlattenIntent::Print)
        .map_err(|error| PageLensError::operation(format!("展平表单失败：{error}")))?;
    save_document(&mut doc, SaveMode::FullRewrite)
}

/// 文档清理（安全分享副本）的结果统计。
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct SanitiseSummary {
    /// 移除的元数据 / XMP / 缩略图条目数。
    pub metadata: usize,
    /// 移除的批注 / 评论条目数。
    pub annotations: usize,
    /// 移除的附件条目数。
    pub attachments: usize,
    /// 移除的脚本 / 动作 / XFA 条目数。
    pub active_content: usize,
    /// 移除的隐藏内容条目数。
    pub hidden_content: usize,
    /// 整篇重写丢弃的旧修订 / 无引用对象数。
    pub history: usize,
    /// 保留的隐藏内容条目数（未能安全判定的部分）。
    pub hidden_kept: usize,
    /// 清理警告数。
    pub warnings: usize,
}

impl SanitiseSummary {
    /// 面向 CLI 的逐行中文摘要。
    pub fn to_text(&self) -> String {
        format!(
            "元数据：移除 {} 项\n批注：移除 {} 项\n附件：移除 {} 项\n脚本/动作：移除 {} 项\n隐藏内容：移除 {} 项\n历史修订：移除 {} 项\n保留的隐藏内容：{} 项\n警告：{} 条",
            self.metadata,
            self.annotations,
            self.attachments,
            self.active_content,
            self.hidden_content,
            self.history,
            self.hidden_kept,
            self.warnings
        )
    }
}

/// 生成安全分享副本：移除元数据、XMP、批注、附件、脚本/动作、隐藏内容与旧修订。
pub fn sanitise(bytes: &[u8]) -> Result<(SanitiseSummary, Vec<u8>)> {
    let mut doc = open_document(bytes)?;
    let edited = doc
        .apply(vec![Op::from(Sanitise::all())])
        .map_err(|error| PageLensError::operation(format!("文档清理失败：{error}")))?;
    let report = edited
        .sanitised
        .ok_or_else(|| PageLensError::operation("文档清理未返回报告"))?;
    let summary = SanitiseSummary {
        metadata: report.metadata.len(),
        annotations: report.annotations.len(),
        attachments: report.attachments.len(),
        active_content: report.active_content.len(),
        hidden_content: report.hidden_content.len(),
        history: report.history.len(),
        hidden_kept: report.hidden_kept.len(),
        warnings: report.warnings.len(),
    };
    let bytes = save_document(&mut doc, SaveMode::FullRewrite)?;
    Ok((summary, bytes))
}

#[cfg(test)]
mod tests {
    use super::*;
    use laminapdf::{BuildOptions, Builder, PointPt, Pt, Standard14};

    fn sample_pdf(pages: usize) -> Vec<u8> {
        let mut builder = Builder::new(BuildOptions::new());
        let font = builder.standard_font(Standard14::Helvetica).unwrap();
        for index in 0..pages {
            let mut page = builder.page(PageSize::A4);
            page.surface()
                .text(
                    &format!("PageLens page {}", index + 1),
                    &font,
                    Pt::new(24.0),
                    PointPt::from_points(72.0, 120.0),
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

    fn count(bytes: &[u8]) -> usize {
        let doc = Document::open_bytes(bytes.to_vec(), OpenOptions::new()).unwrap();
        doc.page_count().unwrap() as usize
    }

    #[test]
    fn extracts_reorders_and_deletes_pages() {
        let bytes = sample_pdf(4);
        assert_eq!(count(&extract_pages(&bytes, &[3, 0]).unwrap()), 2);
        let reordered = reorder_pages(&bytes, &[3, 2, 1, 0]).unwrap();
        assert_eq!(count(&reordered), 4);
        let deleted = delete_pages(&bytes, &[1, 3]).unwrap();
        assert_eq!(count(&deleted), 2);
        assert!(matches!(
            delete_pages(&bytes, &[0, 1, 2, 3]),
            Err(PageLensError::InvalidInput(_))
        ));
        assert!(matches!(
            reorder_pages(&bytes, &[0, 1, 2]),
            Err(PageLensError::InvalidInput(_))
        ));
        assert!(matches!(
            extract_pages(&bytes, &[0, 0]),
            Err(PageLensError::InvalidInput(_))
        ));
    }

    #[test]
    fn rotates_inserts_and_splits() {
        let bytes = sample_pdf(3);
        assert_eq!(count(&rotate_pages(&bytes, &[0], 90).unwrap()), 3);
        assert!(matches!(
            rotate_pages(&bytes, &[0], 45),
            Err(PageLensError::InvalidInput(_))
        ));
        let inserted = insert_blank_pages(&bytes, 1, 2, "a4").unwrap();
        assert_eq!(count(&inserted), 5);
        assert!(matches!(
            insert_blank_pages(&bytes, 9, 1, "a4"),
            Err(PageLensError::InvalidInput(_))
        ));
        let parts = split_every(&bytes, 2).unwrap();
        assert_eq!(parts.len(), 2);
        assert_eq!(count(&parts[0]), 2);
        assert_eq!(count(&parts[1]), 1);
    }

    #[test]
    fn flattens_and_sanitises() {
        let bytes = sample_pdf(1);
        let flat = flatten_form(&bytes).unwrap();
        assert!(flat.starts_with(b"%PDF-"));
        let (summary, clean) = sanitise(&bytes).unwrap();
        assert!(clean.starts_with(b"%PDF-"));
        assert!(summary.to_text().contains("元数据"));
        assert!(summary.to_text().contains("警告"));
    }
}
