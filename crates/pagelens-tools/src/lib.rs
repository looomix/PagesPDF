//! 页见 PageLens 页面整理、表单展平与文档清理（M2 内核能力）。
//!
//! 本 crate 只接受 0 起始的页索引（与 JNI / UI 一致），输出完整的新 PDF 字节，
//! 由调用方负责原子写出；破坏性操作（清理、展平）始终整篇重写，不保留旧修订。
//! 页序变更（提取 / 重排 / 删除）通过「按新页序提取」实现，只带走被选页面
//! 及其依赖对象，结果可重复、语义清晰。

use laminapdf::{
    AddOutlineItem, AnnotColor, AnnotFont, ChildItems, ContentId, CreateField, CropMargins, CropPages,
    DeleteOutlineItem, DestinationView, Document, EditText, ExplicitDestination, FieldOption, FieldSpec,
    FieldTextStyle, FieldValue, FillOptions, FlattenIntent, InsertBlankPages, InsertPagesFrom, Op,
    OpenOptions, OutlineItemId, OutlineTarget, PageId, PagePosition, PageSize, PathSpec, PdfDate, PointPt,
    Pt, RectPt, ReplacePages, RotatePages, Rotation, Sanitise, SaveMode, SaveOptions, SiblingPosition,
    Stroke, TextAlign, TextSpan, UpdateOutlineItem, UserSpaceRect, WidgetSpec,
};
use pagelens_core::{PageLensError, Result, entropy_seed};

fn open_document(bytes: &[u8]) -> Result<Document> {
    Document::open_bytes(bytes.to_vec(), OpenOptions::new())
        .map_err(|error| PageLensError::operation(format!("无法打开 PDF：{error}")))
}

fn save_document(doc: &mut Document, mode: SaveMode) -> Result<Vec<u8>> {
    Ok(doc
        .save(
            &SaveOptions::new()
                .with_mode(mode)
                .with_entropy_seed(entropy_seed()?),
        )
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

/// 把 `source` PDF 的指定页（0 起始；空表示全部页）插入到本文档第 `at` 页之前（`at == 页数` 表示末尾）。
pub fn insert_pdf_pages(
    bytes: &[u8],
    at: usize,
    source: &[u8],
    source_pages: &[usize],
) -> Result<Vec<u8>> {
    if source.is_empty() {
        return Err(PageLensError::invalid("插入页面：源 PDF 内容为空"));
    }
    let mut doc = open_document(bytes)?;
    let ids = page_ids(&doc)?;
    if at > ids.len() {
        return Err(PageLensError::invalid(format!(
            "插入页面：位置越界（{at}，文档共 {} 页）",
            ids.len()
        )));
    }
    let source_id = doc
        .add_source(source.to_vec(), None)
        .map_err(|error| PageLensError::operation(format!("读取源 PDF 失败：{error}")))?;
    let source_ids = doc
        .source_pages(&source_id)
        .map_err(|error| PageLensError::operation(format!("读取源 PDF 页面失败：{error}")))?;
    let picked: Vec<PageId> = if source_pages.is_empty() {
        source_ids
    } else {
        let checked = checked_indices(source_pages, source_ids.len(), "插入页面")?;
        checked.into_iter().map(|index| source_ids[index].clone()).collect()
    };
    if picked.is_empty() {
        return Err(PageLensError::invalid("插入页面：源 PDF 没有可插入的页面"));
    }
    let position = if at == ids.len() {
        PagePosition::End
    } else {
        PagePosition::Before(ids[at].clone())
    };
    doc.apply(vec![Op::from(InsertPagesFrom::new(source_id, picked, position))])
        .map_err(|error| PageLensError::operation(format!("插入 PDF 页面失败：{error}")))?;
    save_document(&mut doc, SaveMode::FullRewrite)
}

/// 用 `source` PDF 的页面替换本文档的 `targets` 页（0 起始）。`source_pages` 为空时依次取源文档前 `targets.len()` 页；
/// 非空时必须与 `targets` 数量一致，按顺序一一替换。
pub fn replace_pdf_pages(
    bytes: &[u8],
    targets: &[usize],
    source: &[u8],
    source_pages: &[usize],
) -> Result<Vec<u8>> {
    if source.is_empty() {
        return Err(PageLensError::invalid("替换页面：源 PDF 内容为空"));
    }
    let mut doc = open_document(bytes)?;
    let ids = page_ids(&doc)?;
    let target_indices = checked_indices(targets, ids.len(), "替换页面")?;
    let source_id = doc
        .add_source(source.to_vec(), None)
        .map_err(|error| PageLensError::operation(format!("读取源 PDF 失败：{error}")))?;
    let source_ids = doc
        .source_pages(&source_id)
        .map_err(|error| PageLensError::operation(format!("读取源 PDF 页面失败：{error}")))?;
    let picked: Vec<PageId> = if source_pages.is_empty() {
        if source_ids.len() < target_indices.len() {
            return Err(PageLensError::invalid(format!(
                "替换页面：源 PDF 只有 {} 页，不足以替换 {} 页",
                source_ids.len(),
                target_indices.len()
            )));
        }
        source_ids.into_iter().take(target_indices.len()).collect()
    } else {
        if source_pages.len() != target_indices.len() {
            return Err(PageLensError::invalid(format!(
                "替换页面：目标 {} 页与源 {} 页数量不一致",
                target_indices.len(),
                source_pages.len()
            )));
        }
        let checked = checked_indices(source_pages, source_ids.len(), "替换页面")?;
        checked.into_iter().map(|index| source_ids[index].clone()).collect()
    };
    let target_ids: Vec<PageId> = target_indices.into_iter().map(|index| ids[index].clone()).collect();
    doc.apply(vec![Op::from(ReplacePages::new(target_ids, source_id, picked))])
        .map_err(|error| PageLensError::operation(format!("替换 PDF 页面失败：{error}")))?;
    save_document(&mut doc, SaveMode::FullRewrite)
}
fn now_stamp_date() -> Result<PdfDate> {
    "D:20261231000000Z"
        .parse::<PdfDate>()
        .map_err(|error| PageLensError::operation(format!("生成修改时间失败：{error}")))
}

fn unique_content_id(prefix: &str) -> Result<ContentId> {
    let nanos = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|duration| duration.as_nanos())
        .unwrap_or(0);
    ContentId::new(format!("{prefix}-{nanos}"))
        .ok_or_else(|| PageLensError::invalid("生成内容标识失败：标识格式无效"))
}

fn mm_to_pt(mm: f64, label: &str) -> Result<f64> {
    if !mm.is_finite() || !(0.5..=2000.0).contains(&mm) {
        return Err(PageLensError::invalid(format!("{label}需在 0.5–2000 mm 之间：{mm}")));
    }
    Ok(mm * 72.0 / 25.4)
}

/// 按 0.5–500 mm 裁剪 `targets` 页（0 起始）的四边边距；返回新文档。
pub fn crop_pages(
    bytes: &[u8],
    targets: &[usize],
    top_mm: f64,
    right_mm: f64,
    bottom_mm: f64,
    left_mm: f64,
) -> Result<Vec<u8>> {
    let margins = [top_mm, right_mm, bottom_mm, left_mm];
    for value in margins {
        if !value.is_finite() || !(0.0..=500.0).contains(&value) {
            return Err(PageLensError::invalid(format!(
                "裁剪边距需在 0–500 mm 之间：{value}"
            )));
        }
    }
    if margins.iter().all(|value| *value <= 0.0) {
        return Err(PageLensError::invalid("裁剪边距不能全部为 0"));
    }
    let mut doc = open_document(bytes)?;
    let ids = page_ids(&doc)?;
    let indices = checked_indices(targets, ids.len(), "裁剪页面")?;
    let page_ids: Vec<PageId> = indices.into_iter().map(|index| ids[index].clone()).collect();
    let crop = CropPages::new(
        page_ids,
        CropMargins::new(
            top_mm * 72.0 / 25.4,
            right_mm * 72.0 / 25.4,
            bottom_mm * 72.0 / 25.4,
            left_mm * 72.0 / 25.4,
        ),
    );
    doc.apply(vec![Op::from(crop)])
        .map_err(|error| PageLensError::operation(format!("裁剪页面失败：{error}")))?;
    save_document(&mut doc, SaveMode::FullRewrite)
}

/// 页面空间（左上原点、y 向下）的锚点坐标，用于页面内容对象。
fn page_space_origin(
    doc: &Document,
    page: u32,
    width: f64,
    height: f64,
    anchor: &str,
    margin: f64,
) -> Result<(f64, f64)> {
    let infos = doc
        .page_infos()
        .map_err(|error| PageLensError::operation(format!("读取页面尺寸失败：{error}")))?;
    let info = infos
        .get(page as usize)
        .ok_or_else(|| PageLensError::invalid("页码超出范围"))?;
    let page_width = info.width;
    let page_height = info.height;
    if width > page_width || height > page_height {
        return Err(PageLensError::invalid(format!(
            "尺寸 {:.1}×{:.1} mm 超过页面尺寸 {:.1}×{:.1} mm",
            width * 25.4 / 72.0,
            height * 25.4 / 72.0,
            page_width * 25.4 / 72.0,
            page_height * 25.4 / 72.0
        )));
    }
    let anchor_trimmed = anchor.trim();
    if let Some(rest) = anchor_trimmed.strip_prefix("at:") {
        let mut parts = rest.split(',');
        let x_mm: f64 = parts
            .next()
            .and_then(|v| v.trim().parse().ok())
            .ok_or_else(|| PageLensError::invalid("自定义位置的横坐标无效"))?;
        let y_mm: f64 = parts
            .next()
            .and_then(|v| v.trim().parse().ok())
            .ok_or_else(|| PageLensError::invalid("自定义位置的纵坐标无效"))?;
        if !x_mm.is_finite() || !y_mm.is_finite() {
            return Err(PageLensError::invalid("自定义位置坐标必须是有限数字"));
        }
        let x = x_mm * 72.0 / 25.4;
        let y = y_mm * 72.0 / 25.4;
        if x < -0.01 || y < -0.01 || x + width > page_width + 0.01 || y + height > page_height + 0.01 {
            return Err(PageLensError::invalid("对象位置或尺寸超出页面范围"));
        }
        return Ok((x.max(0.0), y.max(0.0)));
    }
    let (x, y) = match anchor.trim().to_ascii_lowercase().as_str() {
        "top-left" | "" => (margin, margin),
        "top-right" => (page_width - margin - width, margin),
        "top-center" => ((page_width - width) / 2.0, margin),
        "bottom-left" => (margin, page_height - margin - height),
        "bottom-right" => (page_width - margin - width, page_height - margin - height),
        "bottom-center" => ((page_width - width) / 2.0, page_height - margin - height),
        "center" | "middle" => ((page_width - width) / 2.0, (page_height - height) / 2.0),
        other => {
            return Err(PageLensError::invalid(format!(
                "不支持的位置：{other}（可选 top/bottom 的 left/center/right、center）"
            )));
        }
    };
    if x < -0.01 || y < -0.01 {
        return Err(PageLensError::invalid("尺寸加边距超过页面可用范围"));
    }
    Ok((x.max(0.0), y.max(0.0)))
}
fn signature_origin(
    doc: &Document,
    page: u32,
    width: f64,
    height: f64,
    anchor: &str,
    margin: f64,
) -> Result<(f64, f64)> {
    let infos = doc
        .page_infos()
        .map_err(|error| PageLensError::operation(format!("读取页面尺寸失败：{error}")))?;
    let info = infos
        .get(page as usize)
        .ok_or_else(|| PageLensError::invalid("签名页码超出范围"))?;
    let page_width = info.width;
    let page_height = info.height;
    if width > page_width || height > page_height {
        return Err(PageLensError::invalid(format!(
            "签名尺寸 {:.1}×{:.1} mm 超过页面尺寸 {:.1}×{:.1} mm",
            width * 25.4 / 72.0,
            height * 25.4 / 72.0,
            page_width * 25.4 / 72.0,
            page_height * 25.4 / 72.0
        )));
    }
    let (x, y) = match anchor.trim().to_ascii_lowercase().as_str() {
        "bottom-left" | "" => (margin, margin),
        "bottom-right" => (page_width - margin - width, margin),
        "bottom-center" => ((page_width - width) / 2.0, margin),
        "top-left" => (margin, page_height - margin - height),
        "top-right" => (page_width - margin - width, page_height - margin - height),
        "top-center" => ((page_width - width) / 2.0, page_height - margin - height),
        "center" | "middle" => ((page_width - width) / 2.0, (page_height - height) / 2.0),
        other => {
            return Err(PageLensError::invalid(format!(
                "不支持的签名位置：{other}（可选 bottom/top 的 left/center/right、center）"
            )));
        }
    };
    if x < -0.01 || y < -0.01 {
        return Err(PageLensError::invalid("签名尺寸加边距超过页面可用范围"));
    }
    Ok((x.max(0.0), y.max(0.0)))
}

/// 在 `page`（0 起始）的指定锚点放置图片签名（JPG/PNG），尺寸单位 mm，边距 `margin_mm`。
pub fn add_image_signature(
    bytes: &[u8],
    page: usize,
    image: &[u8],
    width_mm: f64,
    height_mm: f64,
    anchor: &str,
    margin_mm: f64,
) -> Result<Vec<u8>> {
    if image.is_empty() {
        return Err(PageLensError::invalid("签名图片不能为空"));
    }
    let width = mm_to_pt(width_mm, "签名宽度")?;
    let height = mm_to_pt(height_mm, "签名高度")?;
    let margin = mm_to_pt(margin_mm, "签名边距")?;
    let mut doc = open_document(bytes)?;
    let total = doc
        .page_count()
        .map_err(|error| PageLensError::operation(format!("读取页数失败：{error}")))?
        as usize;
    if page >= total {
        return Err(PageLensError::invalid(format!("签名页码超出范围：第 {} 页，文档共 {total} 页", page + 1)));
    }
    let page_u32 = u32::try_from(page).map_err(|_| PageLensError::invalid("页码过大"))?;
    let (x, y) = page_space_origin(&doc, page_u32, width, height, anchor, margin)?;
    let area = RectPt::from_xywh(Pt::new(x), Pt::new(y), Pt::new(width), Pt::new(height));
    let id = unique_content_id("pagelens-signature")?;
    let modified = now_stamp_date()?;
    let op = doc
        .image_at(page_u32, id, area, image.to_vec(), modified)
        .map_err(|error| PageLensError::operation(format!("创建图片签名失败：{error}")))?;
    doc.apply(vec![Op::from(op)])
        .map_err(|error| PageLensError::operation(format!("写入图片签名失败：{error}")))?;
    save_document(&mut doc, SaveMode::FullRewrite)
}

/// 写入一笔或多笔手写签名；坐标 `strokes` 为画布归一化坐标（0–1，原点左上角），
/// 以矢量折线写入 `page` 指定锚点区域（宽高与边距单位 mm，颜色为 0–1 RGB）。
#[allow(clippy::too_many_arguments)]
pub fn add_ink_signature(
    bytes: &[u8],
    page: usize,
    strokes: &[Vec<(f32, f32)>],
    width_mm: f64,
    height_mm: f64,
    anchor: &str,
    margin_mm: f64,
    color: (f64, f64, f64),
    line_width_pt: f64,
) -> Result<Vec<u8>> {
    if strokes.is_empty() || strokes.iter().all(|stroke| stroke.len() < 2) {
        return Err(PageLensError::invalid("请先在画板上手写签名"));
    }
    if !line_width_pt.is_finite() || !(0.3..=20.0).contains(&line_width_pt) {
        return Err(PageLensError::invalid(format!("签名笔画粗细需在 0.3–20 pt：{line_width_pt}")));
    }
    let width = mm_to_pt(width_mm, "签名宽度")?;
    let height = mm_to_pt(height_mm, "签名高度")?;
    let margin = mm_to_pt(margin_mm, "签名边距")?;
    let mut doc = open_document(bytes)?;
    let total = doc
        .page_count()
        .map_err(|error| PageLensError::operation(format!("读取页数失败：{error}")))?
        as usize;
    if page >= total {
        return Err(PageLensError::invalid(format!("签名页码超出范围：第 {} 页，文档共 {total} 页", page + 1)));
    }
    let page_u32 = u32::try_from(page).map_err(|_| PageLensError::invalid("页码过大"))?;
    let (x0, y0) = page_space_origin(&doc, page_u32, width, height, anchor, margin)?;
    let modified = now_stamp_date()?;
    let mut ops = Vec::new();
    for (index, stroke) in strokes.iter().enumerate() {
        let points: Vec<PointPt> = stroke
            .iter()
            .filter(|(x, y)| x.is_finite() && y.is_finite())
            .map(|(x, y)| {
                let px = x0 + (*x as f64).clamp(0.0, 1.0) * width;
                let py = y0 + (*y as f64).clamp(0.0, 1.0) * height;
                PointPt::new(Pt::new(px), Pt::new(py))
            })
            .collect();
        if points.len() < 2 {
            continue;
        }
        let id = unique_content_id(&format!("pagelens-ink-{index}"))?;
        let path = PathSpec::Polygon { points, closed: false };
        let stroke = Stroke::new(AnnotColor::Rgb(color.0, color.1, color.2), line_width_pt);
        let op = doc
            .shape_on(page_u32, id, path, None, Some(stroke), modified.clone())
            .map_err(|error| PageLensError::operation(format!("创建手写签名失败：{error}")))?;
        ops.push(Op::from(op));
    }
    if ops.is_empty() {
        return Err(PageLensError::invalid("手写签名笔画不足，请重新绘制"));
    }
    doc.apply(ops)
        .map_err(|error| PageLensError::operation(format!("写入手写签名失败：{error}")))?;
    save_document(&mut doc, SaveMode::FullRewrite)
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


// ======================= 第二批：表单 / 插入内容 / 原生文本编辑 =======================

fn clean_cell(value: &str) -> String {
    value.replace(['\t', '\r', '\n'], " ").trim().to_string()
}

fn field_value_text(value: Option<&FieldValue>) -> String {
    match value {
        None | Some(FieldValue::Clear) => String::new(),
        Some(FieldValue::Text(text)) => text.clone(),
        Some(FieldValue::Button(Some(on))) => on.clone(),
        Some(FieldValue::Button(None)) => String::new(),
        Some(FieldValue::Choice(items)) => items.join(", "),
        _ => String::new(),
    }
}

fn field_kind_name(kind: &laminapdf::FieldKind) -> &'static str {
    use laminapdf::FieldKind::*;
    match kind {
        Text => "text",
        CheckBox => "checkbox",
        RadioGroup => "radio",
        PushButton => "button",
        ComboBox => "combo",
        ListBox => "list",
        Signature => "signature",
        _ => "other",
    }
}

/// 列出文档交互表单的字段：每行 `id\tname\tkind\tvalue\toptions\tpage\tx0\ty0\tx1\ty1`，
/// 坐标为页面空间（pt，左下原点）；options 用 ` | ` 连接显示/导出值。无表单时为空字符串。
pub fn form_fields_text(bytes: &[u8]) -> Result<String> {
    let doc = open_document(bytes)?;
    let form = doc
        .form()
        .map_err(|error| PageLensError::operation(format!("读取表单域失败：{error}")))?;
    let mut out = String::new();
    for field in &form.fields {
        let options = field
            .options
            .iter()
            .map(|option| {
                if option.display.is_empty() || option.display == option.export {
                    clean_cell(&option.export)
                } else {
                    format!("{}={}", clean_cell(&option.export), clean_cell(&option.display))
                }
            })
            .collect::<Vec<_>>()
            .join(" | ");
        let widget = field.widgets.iter().find(|widget| widget.page.is_some() && widget.rect.is_some());
        let (page, rect) = match widget {
            Some(widget) => (widget.page.map(|p| p + 1).unwrap_or(0), widget.rect),
            None => (0, None),
        };
        let (x0, y0, x1, y1) = rect.map_or((0.0, 0.0, 0.0, 0.0), |r| {
            (r.x0.get(), r.y0.get(), r.x1.get(), r.y1.get())
        });
        out.push_str(&format!(
            "{}\t{}\t{}\t{}\t{}\t{}\t{x0:.2}\t{y0:.2}\t{x1:.2}\t{y1:.2}\n",
            clean_cell(&field.id),
            clean_cell(&field.name),
            field_kind_name(&field.kind),
            clean_cell(&field_value_text(field.value.as_ref())),
            options,
            page
        ));
    }
    Ok(out)
}

/// 按表单数据 JSON（`{"fields": {"字段完整名": 值}}`）填写并整篇重写。
/// 被拒绝或未知的字段会作为错误返回，避免静默失败。
pub fn fill_form_json(bytes: &[u8], json: &str) -> Result<Vec<u8>> {
    let mut doc = open_document(bytes)?;
    let report = doc
        .fill_form(json, FillOptions::default())
        .map_err(|error| PageLensError::operation(format!("填写表单失败：{error}")))?;
    if !report.refused.is_empty() || !report.unknown.is_empty() {
        let mut reasons = Vec::new();
        for item in &report.refused {
            reasons.push(format!("{}（{}）", item.name, item.code));
        }
        for name in &report.unknown {
            reasons.push(format!("{name}（字段不存在）"));
        }
        if report.refused.len() == 0 && report.unknown.len() == 0 {
            // unreachable, keeps the compiler from warning about the branch above
        }
        if reasons.is_empty() {
            return Err(PageLensError::operation("填写表单失败：字段未被接受"));
        }
        return Err(PageLensError::operation(format!(
            "以下字段未填写：{}",
            reasons.join("、")
        )));
    }
    save_document(&mut doc, SaveMode::FullRewrite)
}

fn parse_align(align: &str) -> Result<TextAlign> {
    match align.trim().to_ascii_lowercase().as_str() {
        "left" | "" => Ok(TextAlign::Left),
        "center" | "centre" => Ok(TextAlign::Center),
        "right" => Ok(TextAlign::Right),
        other => Err(PageLensError::invalid(format!("不支持的对齐方式：{other}"))),
    }
}

/// 在 `page`（0 起始）按锚点放置一个新建表单域并整篇重写。
/// `kind`：text / checkbox / radio / combo / list / button / signature；`options` 用换行分隔；
/// 文本、下拉、列表的默认值由 `default_value` 给出，checkbox 的 "true/1/yes" 表示勾选。
#[allow(clippy::too_many_arguments)]
pub fn create_form_field(
    bytes: &[u8],
    name: &str,
    kind: &str,
    page: usize,
    width_mm: f64,
    height_mm: f64,
    anchor: &str,
    margin_mm: f64,
    options: &[String],
    default_value: &str,
    font_size: f64,
) -> Result<Vec<u8>> {
    let name = name.trim();
    if name.is_empty() {
        return Err(PageLensError::invalid("表单域名称不能为空"));
    }
    if !font_size.is_finite() || !(0.0..=200.0).contains(&font_size) {
        return Err(PageLensError::invalid("表单字号需在 0–200 pt 之间"));
    }
    let width = mm_to_pt(width_mm, "表单宽度")?;
    let height = mm_to_pt(height_mm, "表单高度")?;
    if !margin_mm.is_finite() || !(0.0..=2000.0).contains(&margin_mm) {
        return Err(PageLensError::invalid(format!("表单边距需在 0–2000 mm 之间：{margin_mm}")));
    }
    let margin = margin_mm * 72.0 / 25.4;
    let mut doc = open_document(bytes)?;
    let infos = doc
        .page_infos()
        .map_err(|error| PageLensError::operation(format!("读取页面尺寸失败：{error}")))?;
    let info = infos
        .get(page)
        .ok_or_else(|| PageLensError::invalid(format!("表单页码超出范围：第 {} 页", page + 1)))?;
    let page_id = info.id.clone();
    let (x, y) = signature_origin(&doc, page as u32, width, height, anchor, margin)?;
    let clean: Vec<String> = options
        .iter()
        .map(|item| item.trim().to_string())
        .filter(|item| !item.is_empty())
        .collect();
    let field_options: Vec<FieldOption> = clean.iter().map(|item| FieldOption::new(item.clone())).collect();
    let mut style = FieldTextStyle::default();
    style.size = font_size;
    let value = default_value.trim();
    let (spec, widgets, field_value) = match kind {
        "text" => {
            let spec = FieldSpec::Text { max_len: None, comb: false };
            let widget = WidgetSpec::new(page_id.clone(), UserSpaceRect { x0: x, y0: y, x1: x + width, y1: y + height });
            let val = if value.is_empty() { None } else { Some(FieldValue::Text(value.to_string())) };
            (spec, vec![widget], val)
        }
        "checkbox" => {
            let spec = FieldSpec::CheckBox;
            let widget = WidgetSpec::new(page_id.clone(), UserSpaceRect { x0: x, y0: y, x1: x + width, y1: y + height })
                .exporting("Yes");
            let on = matches!(value.to_ascii_lowercase().as_str(), "true" | "1" | "yes" | "on" | "是" | "√");
            let val = Some(FieldValue::Button(if on { Some("Yes".to_string()) } else { None }));
            (spec, vec![widget], val)
        }
        "radio" => {
            if clean.len() < 2 {
                return Err(PageLensError::invalid("单选按钮组至少需要两个选项（每行一个）"));
            }
            let count = clean.len() as f64;
            let step = width / count;
            let widgets = clean
                .iter()
                .enumerate()
                .map(|(index, option)| {
                    let left = x + step * index as f64;
                    WidgetSpec::new(
                        page_id.clone(),
                        UserSpaceRect { x0: left, y0: y, x1: left + step, y1: y + height },
                    )
                    .exporting(option.clone())
                })
                .collect();
            let val = if value.is_empty() {
                None
            } else {
                Some(FieldValue::Button(if value == "off" { None } else { Some(value.to_string()) }))
            };
            (FieldSpec::radio_group(), widgets, val)
        }
        "combo" | "list" => {
            if field_options.is_empty() {
                return Err(PageLensError::invalid("下拉框/列表框至少需要一个选项（每行一个）"));
            }
            let spec = if kind == "combo" {
                FieldSpec::ComboBox { options: field_options, editable: false }
            } else {
                FieldSpec::ListBox { options: field_options, multi_select: false }
            };
            let widget = WidgetSpec::new(page_id.clone(), UserSpaceRect { x0: x, y0: y, x1: x + width, y1: y + height });
            let val = if value.is_empty() {
                None
            } else {
                let picked: Vec<String> = value.split(',').map(|s| s.trim().to_string()).filter(|s| !s.is_empty()).collect();
                Some(FieldValue::Choice(picked))
            };
            (spec, vec![widget], val)
        }
        "button" => {
            let caption = if value.is_empty() { name.to_string() } else { value.to_string() };
            let spec = FieldSpec::PushButton { caption, action: None };
            let widget = WidgetSpec::new(page_id.clone(), UserSpaceRect { x0: x, y0: y, x1: x + width, y1: y + height });
            (spec, vec![widget], None)
        }
        "signature" => {
            let spec = FieldSpec::signature();
            let widget = WidgetSpec::new(page_id.clone(), UserSpaceRect { x0: x, y0: y, x1: x + width, y1: y + height });
            (spec, vec![widget], None)
        }
        other => return Err(PageLensError::invalid(format!("不支持的表单域类型：{other}"))),
    };
    let mut op = CreateField::new(name, spec, widgets).with_style(style);
    if let Some(val) = field_value {
        op = op.with_value(val);
    }
    doc.apply(vec![Op::from(op)])
        .map_err(|error| PageLensError::operation(format!("创建表单域失败：{error}")))?;
    save_document(&mut doc, SaveMode::FullRewrite)
}

fn content_origin(
    doc: &Document,
    page: usize,
    width_mm: f64,
    height_mm: f64,
    anchor: &str,
    margin_mm: f64,
) -> Result<(u32, f64, f64, f64, f64)> {
    let width = mm_to_pt(width_mm, "宽度")?;
    let height = mm_to_pt(height_mm, "高度")?;
    if !margin_mm.is_finite() || !(0.0..=2000.0).contains(&margin_mm) {
        return Err(PageLensError::invalid(format!("边距需在 0–2000 mm 之间：{margin_mm}")));
    }
    let margin = margin_mm * 72.0 / 25.4;
    let total = doc
        .page_count()
        .map_err(|error| PageLensError::operation(format!("读取页数失败：{error}")))? as usize;
    if page >= total {
        return Err(PageLensError::invalid(format!("页码超出范围：第 {} 页，文档共 {total} 页", page + 1)));
    }
    let page_u32 = u32::try_from(page).map_err(|_| PageLensError::invalid("页码过大"))?;
    let (x, y) = page_space_origin(doc, page_u32, width, height, anchor, margin)?;
    Ok((page_u32, x, y, width, height))
}

/// 在页面锚点处插入文本框（作为页面内容写入，可复制、可打印）。
#[allow(clippy::too_many_arguments)]
pub fn insert_text_box(
    bytes: &[u8],
    page: usize,
    text: &str,
    width_mm: f64,
    height_mm: f64,
    anchor: &str,
    margin_mm: f64,
    font_size: f64,
    color: (f64, f64, f64),
    align: &str,
    font_bytes: Option<&[u8]>,
) -> Result<Vec<u8>> {
    if text.is_empty() {
        return Err(PageLensError::invalid("插入的文字不能为空"));
    }
    if !font_size.is_finite() || !(1.0..=500.0).contains(&font_size) {
        return Err(PageLensError::invalid("文字字号需在 1–500 pt 之间"));
    }
    let mut doc = open_document(bytes)?;
    let (page_u32, x, y, width, height) = content_origin(&doc, page, width_mm, height_mm, anchor, margin_mm)?;
    let area = RectPt::from_xywh(Pt::new(x), Pt::new(y), Pt::new(width), Pt::new(height));
    let id = unique_content_id("pagelens-text")?;
    let modified = now_stamp_date()?;
    let mut op = doc
        .text_at(page_u32, id, area, vec![TextSpan::plain(text.to_string())], modified)
        .map_err(|error| PageLensError::operation(format!("创建文本对象失败：{error}")))?
        .with_align(parse_align(align)?)
        .with_color(AnnotColor::Rgb(color.0, color.1, color.2));
    let fonts = font_bytes.filter(|b| !b.is_empty()).map(|b| vec![AnnotFont::Font(doc.add_blob(b.to_vec()))]);
    if let Some(fonts) = fonts {
        op = op.with_fonts(fonts, font_size);
    } else {
        op = op.with_fonts(Vec::new(), font_size);
    }
    doc.apply(vec![Op::from(op)])
        .map_err(|error| PageLensError::operation(format!("插入文字失败：{error}")))?;
    save_document(&mut doc, SaveMode::FullRewrite)
}

/// 在页面锚点处插入图片（JPG/PNG），作为页面内容写入。
#[allow(clippy::too_many_arguments)]
pub fn insert_image_box(
    bytes: &[u8],
    page: usize,
    image: &[u8],
    width_mm: f64,
    height_mm: f64,
    anchor: &str,
    margin_mm: f64,
) -> Result<Vec<u8>> {
    if image.is_empty() {
        return Err(PageLensError::invalid("插入的图片不能为空"));
    }
    let mut doc = open_document(bytes)?;
    let (page_u32, x, y, width, height) = content_origin(&doc, page, width_mm, height_mm, anchor, margin_mm)?;
    let area = RectPt::from_xywh(Pt::new(x), Pt::new(y), Pt::new(width), Pt::new(height));
    let id = unique_content_id("pagelens-image")?;
    let modified = now_stamp_date()?;
    let op = doc
        .image_at(page_u32, id, area, image.to_vec(), modified)
        .map_err(|error| PageLensError::operation(format!("创建图片对象失败：{error}")))?;
    doc.apply(vec![Op::from(op)])
        .map_err(|error| PageLensError::operation(format!("插入图片失败：{error}")))?;
    save_document(&mut doc, SaveMode::FullRewrite)
}

/// 在页面锚点处插入矢量形状：rect / rounded / ellipse / line；可填充、描边或两者兼有。
#[allow(clippy::too_many_arguments)]
pub fn insert_shape_box(
    bytes: &[u8],
    page: usize,
    shape: &str,
    width_mm: f64,
    height_mm: f64,
    anchor: &str,
    margin_mm: f64,
    color: (f64, f64, f64),
    stroke_width: f64,
    filled: bool,
) -> Result<Vec<u8>> {
    if !(0.0..=50.0).contains(&stroke_width) {
        return Err(PageLensError::invalid("描边宽度需在 0–50 pt 之间"));
    }
    if stroke_width <= 0.0 && !filled {
        return Err(PageLensError::invalid("形状至少需要填充或描边之一"));
    }
    let mut doc = open_document(bytes)?;
    let (page_u32, x, y, width, height) = content_origin(&doc, page, width_mm, height_mm, anchor, margin_mm)?;
    let rect = RectPt::from_xywh(Pt::new(x), Pt::new(y), Pt::new(width), Pt::new(height));
    let path = match shape {
        "rect" | "" => PathSpec::Rect { rect, radius: 0.0 },
        "rounded" => PathSpec::Rect { rect, radius: (width.min(height) * 0.15).min(18.0) },
        "ellipse" | "circle" | "oval" => PathSpec::Ellipse { rect },
        "line" => PathSpec::Line {
            from: PointPt::new(Pt::new(x), Pt::new(y)),
            to: PointPt::new(Pt::new(x + width), Pt::new(y + height)),
        },
        other => return Err(PageLensError::invalid(format!("不支持的形状：{other}（rect/rounded/ellipse/line）"))),
    };
    let is_line = matches!(path, PathSpec::Line { .. });
    let fill = if filled && !is_line { Some(AnnotColor::Rgb(color.0, color.1, color.2)) } else { None };
    let stroke = if stroke_width > 0.0 {
        Some(Stroke::new(AnnotColor::Rgb(color.0, color.1, color.2), stroke_width))
    } else {
        None
    };
    if fill.is_none() && stroke.is_none() {
        return Err(PageLensError::invalid("线条形状需要设置描边宽度"));
    }
    let id = unique_content_id("pagelens-shape")?;
    let modified = now_stamp_date()?;
    let op = doc
        .shape_on(page_u32, id, path, fill, stroke, modified)
        .map_err(|error| PageLensError::operation(format!("创建形状对象失败：{error}")))?;
    doc.apply(vec![Op::from(op)])
        .map_err(|error| PageLensError::operation(format!("插入形状失败：{error}")))?;
    save_document(&mut doc, SaveMode::FullRewrite)
}

/// 在页面锚点处添加链接：`target` 为网址，或 `link_kind == "page"` 时为 1 起始的目标页码。
#[allow(clippy::too_many_arguments)]
pub fn insert_link_box(
    bytes: &[u8],
    page: usize,
    width_mm: f64,
    height_mm: f64,
    anchor: &str,
    margin_mm: f64,
    link_kind: &str,
    target: &str,
) -> Result<Vec<u8>> {
    let target = target.trim();
    if target.is_empty() {
        return Err(PageLensError::invalid("链接目标不能为空"));
    }
    let mut doc = open_document(bytes)?;
    let (page_u32, x, y, width, height) = content_origin(&doc, page, width_mm, height_mm, anchor, margin_mm)?;
    let area = RectPt::from_xywh(Pt::new(x), Pt::new(y), Pt::new(width), Pt::new(height));
    let outline_target = if link_kind == "page" {
        let dest: usize = target
            .parse()
            .map_err(|_| PageLensError::invalid("请填写有效的目标页码（如 2）"))?;
        if dest == 0 {
            return Err(PageLensError::invalid("目标页码从 1 开始"));
        }
        let ids = page_ids(&doc)?;
        if dest > ids.len() {
            return Err(PageLensError::invalid(format!("目标页码超出范围：文档共 {} 页", ids.len())));
        }
        OutlineTarget::Destination(ExplicitDestination::new(ids[dest - 1].clone(), DestinationView::Fit))
    } else {
        OutlineTarget::Uri(target.to_string())
    };
    let op = doc
        .link_on_area(page_u32, area, outline_target)
        .map_err(|error| PageLensError::operation(format!("创建链接失败：{error}")))?;
    doc.apply(vec![Op::from(op)])
        .map_err(|error| PageLensError::operation(format!("插入链接失败：{error}")))?;
    save_document(&mut doc, SaveMode::FullRewrite)
}

/// 列出页面上的「已添加内容对象」（文本框、图片、形状、签名等）：每行 `id\tx0\ty0\tx1\ty1`。
pub fn added_objects_text(bytes: &[u8], page: usize) -> Result<String> {
    let doc = open_document(bytes)?;
    let total = doc.page_count().map_err(|e| PageLensError::operation(format!("读取页数失败：{e}")))? as usize;
    if page >= total {
        return Err(PageLensError::invalid("页码超出范围"));
    }
    let page_u32 = u32::try_from(page).map_err(|_| PageLensError::invalid("页码过大"))?;
    let objects = doc
        .added_objects(page_u32)
        .map_err(|error| PageLensError::operation(format!("读取已添加内容失败：{error}")))?;
    let mut out = String::new();
    for object in &objects {
        let b = object.bounds;
        out.push_str(&format!(
            "{}\t{:.2}\t{:.2}\t{:.2}\t{:.2}\n",
            clean_cell(&object.id.to_string()),
            b.x0.get(),
            b.y0.get(),
            b.x1.get(),
            b.y1.get()
        ));
    }
    Ok(out)
}

/// 删除页面上指定 ID 的已添加内容对象（文本、图片、形状、签名等）。
pub fn delete_added_object(bytes: &[u8], page: usize, id: &str) -> Result<Vec<u8>> {
    let mut doc = open_document(bytes)?;
    let total = doc.page_count().map_err(|e| PageLensError::operation(format!("读取页数失败：{e}")))? as usize;
    if page >= total {
        return Err(PageLensError::invalid("页码超出范围"));
    }
    let page_u32 = u32::try_from(page).map_err(|_| PageLensError::invalid("页码过大"))?;
    let content_id = ContentId::new(id.trim())
        .ok_or_else(|| PageLensError::invalid("内容标识格式无效"))?;
    let op = doc
        .delete_added(page_u32, content_id)
        .map_err(|error| PageLensError::operation(format!("创建删除操作失败：{error}")))?;
    doc.apply(vec![Op::from(op)])
        .map_err(|error| PageLensError::operation(format!("删除内容失败：{error}")))?;
    save_document(&mut doc, SaveMode::FullRewrite)
}

/// 移动/缩放已添加内容对象到新的页面坐标（左上原点，单位 mm），返回新 PDF。
pub fn move_added_object(
    bytes: &[u8],
    page: usize,
    id: &str,
    x0_mm: f64,
    y0_mm: f64,
    x1_mm: f64,
    y1_mm: f64,
) -> Result<Vec<u8>> {
    let mut doc = open_document(bytes)?;
    let total = doc.page_count().map_err(|e| PageLensError::operation(format!("读取页数失败：{e}")))? as usize;
    if page >= total {
        return Err(PageLensError::invalid("页码超出范围"));
    }
    if !x0_mm.is_finite() || !y0_mm.is_finite() || !x1_mm.is_finite() || !y1_mm.is_finite() {
        return Err(PageLensError::invalid("对象坐标必须是数字"));
    }
    if x1_mm <= x0_mm || y1_mm <= y0_mm {
        return Err(PageLensError::invalid("对象宽度和高度必须大于 0"));
    }
    let page_u32 = u32::try_from(page).map_err(|_| PageLensError::invalid("页码过大"))?;
    let objects = doc
        .added_objects(page_u32)
        .map_err(|error| PageLensError::operation(format!("读取已添加内容失败：{error}")))?;
    let target = objects
        .iter()
        .find(|object| object.id.to_string() == id.trim())
        .ok_or_else(|| PageLensError::invalid("未找到要移动的对象，可能已被删除或文档已更新"))?;
    let old = target.bounds;
    let old_w = old.width().get();
    let old_h = old.height().get();
    if old_w <= 0.0 || old_h <= 0.0 {
        return Err(PageLensError::operation("对象原始尺寸无效，无法移动"));
    }
    let new_x = x0_mm * 72.0 / 25.4;
    let new_y = y0_mm * 72.0 / 25.4;
    let new_w = (x1_mm - x0_mm) * 72.0 / 25.4;
    let new_h = (y1_mm - y0_mm) * 72.0 / 25.4;
    let sx = new_w / old_w;
    let sy = new_h / old_h;
    let tx = new_x - old.x0.get() * sx;
    let ty = new_y - old.y0.get() * sy;
    let matrix = if id.starts_with("pagelens-shape") {
        laminapdf::Matrix::new([sx, 0.0, 0.0, sy, tx, ty])
    } else {
        laminapdf::Matrix::new([new_w, 0.0, 0.0, new_h, new_x, new_y])
    };
    let content_id = ContentId::new(id.trim()).ok_or_else(|| PageLensError::invalid("内容标识格式无效"))?;
    let op = doc
        .update_added(page_u32, content_id, now_stamp_date()?)
        .map_err(|error| PageLensError::operation(format!("创建移动操作失败：{error}")))?
        .with_matrix(matrix);
    doc.apply(vec![Op::from(op)])
        .map_err(|error| PageLensError::operation(format!("移动对象失败：{error}")))?;
    save_document(&mut doc, SaveMode::FullRewrite)
}

/// 列出文档书签：每行 `id\t深度\t目标页(1 起始或 0)\t标题`。
pub fn outline_items_text(bytes: &[u8]) -> Result<String> {
    let doc = open_document(bytes)?;
    let nodes = doc
        .outline()
        .map_err(|error| PageLensError::operation(format!("读取大纲失败：{error}")))?;
    fn walk(nodes: &[laminapdf::OutlineNode], depth: usize, out: &mut String) {
        for node in nodes {
            let page = node.target.map(|t| t.page as usize + 1).unwrap_or(0);
            out.push_str(&format!(
                "{}\t{}\t{}\t{}\n",
                clean_cell(&node.id.to_string()),
                depth,
                page,
                clean_cell(&node.title)
            ));
            walk(&node.children, depth + 1, out);
        }
    }
    let mut out = String::new();
    walk(&nodes, 0, &mut out);
    Ok(out)
}

/// 在指定页添加书签（0 起始页），返回新 PDF。
pub fn add_bookmark(bytes: &[u8], title: &str, page: usize) -> Result<Vec<u8>> {
    let title = title.trim();
    if title.is_empty() {
        return Err(PageLensError::invalid("书签标题不能为空"));
    }
    let mut doc = open_document(bytes)?;
    let ids = page_ids(&doc)?;
    let target_page = ids
        .get(page)
        .ok_or_else(|| PageLensError::invalid("书签目标页超出范围"))?
        .clone();
    let target = OutlineTarget::Destination(ExplicitDestination::new(target_page, DestinationView::Fit));
    let op = AddOutlineItem::new(None, SiblingPosition::Last, title.to_string(), target);
    doc.apply(vec![Op::from(op)])
        .map_err(|error| PageLensError::operation(format!("添加书签失败：{error}")))?;
    save_document(&mut doc, SaveMode::FullRewrite)
}

/// 修改书签标题，返回新 PDF。
pub fn rename_bookmark(bytes: &[u8], id: &str, title: &str) -> Result<Vec<u8>> {
    let title = title.trim();
    if title.is_empty() {
        return Err(PageLensError::invalid("书签标题不能为空"));
    }
    let mut doc = open_document(bytes)?;
    let item: OutlineItemId = id
        .trim()
        .parse()
        .map_err(|_| PageLensError::invalid("书签标识格式无效"))?;
    let mut op = UpdateOutlineItem::new(item);
    op.title = Some(title.to_string());
    doc.apply(vec![Op::from(op)])
        .map_err(|error| PageLensError::operation(format!("修改书签失败：{error}")))?;
    save_document(&mut doc, SaveMode::FullRewrite)
}

/// 删除书签（子书签提升到同级），返回新 PDF。
pub fn delete_bookmark(bytes: &[u8], id: &str) -> Result<Vec<u8>> {
    let mut doc = open_document(bytes)?;
    let item: OutlineItemId = id
        .trim()
        .parse()
        .map_err(|_| PageLensError::invalid("书签标识格式无效"))?;
    let op = DeleteOutlineItem::new(item, ChildItems::Promote);
    doc.apply(vec![Op::from(op)])
        .map_err(|error| PageLensError::operation(format!("删除书签失败：{error}")))?;
    save_document(&mut doc, SaveMode::FullRewrite)
}

/// 列出页面可编辑的原生文本片段（Text Run）：每行
/// `index\ttext\tfont\tsize\tx0\ty0\tx1\ty1\teditable`；用于原生文本编辑。
pub fn text_runs_text(bytes: &[u8], page: usize) -> Result<String> {
    let doc = open_document(bytes)?;
    let total = doc.page_count().map_err(|e| PageLensError::operation(format!("读取页数失败：{e}")))?;
    if page >= total as usize {
        return Err(PageLensError::invalid("页码超出范围"));
    }
    let page_u32 = u32::try_from(page).map_err(|_| PageLensError::invalid("页码过大"))?;
    let runs = doc
        .text_runs(page_u32)
        .map_err(|error| PageLensError::operation(format!("读取文本片段失败：{error}")))?;
    let mut out = String::new();
    for (index, run) in runs.iter().enumerate() {
        let b = run.bounds;
        out.push_str(&format!(
            "{}\t{}\t{}\t{:.1}\t{:.2}\t{:.2}\t{:.2}\t{:.2}\t{}\n",
            index,
            clean_cell(&run.text),
            clean_cell(&run.font_name),
            run.font_size,
            b.x0.get(),
            b.y0.get(),
            b.x1.get(),
            b.y1.get(),
            if run.read_only.is_none() { 1 } else { 0 }
        ));
    }
    Ok(out)
}

/// 原生文本编辑：改写 `page` 上第 `run_index` 个文本片段的文字（保持原字体与字号）。
/// 仅支持字体已包含的字符；空字符串会删除该片段。
pub fn edit_text_run(bytes: &[u8], page: usize, run_index: usize, new_text: &str) -> Result<Vec<u8>> {
    let mut doc = open_document(bytes)?;
    let infos = doc.page_infos().map_err(|e| PageLensError::operation(format!("读取页面信息失败：{e}")))?;
    let info = infos
        .get(page)
        .ok_or_else(|| PageLensError::invalid("页码超出范围"))?;
    let page_id = info.id.clone();
    let page_u32 = u32::try_from(page).map_err(|_| PageLensError::invalid("页码过大"))?;
    let runs = doc.text_runs(page_u32).map_err(|e| PageLensError::operation(format!("读取文本片段失败：{e}")))?;
    let run = runs
        .get(run_index)
        .ok_or_else(|| PageLensError::invalid("所选文本片段已变化，请刷新列表后重试"))?;
    if let Some(reason) = &run.read_only {
        return Err(PageLensError::invalid(format!("该文本片段不可编辑：{reason:?}")));
    }
    let op = EditText::new(page_id, run.run, new_text.to_string());
    doc.apply(vec![Op::from(op)])
        .map_err(|error| PageLensError::operation(format!("编辑文字失败：{error}")))?;
    save_document(&mut doc, SaveMode::FullRewrite)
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

#[cfg(test)]
mod batch2_tests {
    use super::*;
    use laminapdf::{BuildOptions, Builder, PointPt, Pt, Standard14};

    fn sample_pdf() -> Vec<u8> {
        let mut builder = Builder::new(BuildOptions::new());
        let font = builder.standard_font(Standard14::Helvetica).unwrap();
        let mut page = builder.page(PageSize::A4);
        page.surface()
            .text("PageLens page 1", &font, Pt::new(24.0), PointPt::from_points(72.0, 120.0))
            .unwrap();
        page.finish().unwrap();
        builder.finish().unwrap().save(&SaveOptions::new()).unwrap().bytes
    }

    #[test]
    fn creates_and_fills_form_fields() {
        let base = sample_pdf();
        let with_field = create_form_field(
            &base, "applicant.name", "text", 0, 80.0, 10.0, "top-left", 20.0, &[], "Ada", 12.0,
        )
        .unwrap();
        let fields = form_fields_text(&with_field).unwrap();
        assert!(fields.contains("applicant.name"), "{fields}");
        assert!(fields.contains("\ttext\tAda\t"), "{fields}");
        let filled = fill_form_json(&with_field, r#"{"fields":{"applicant.name":"Grace Hopper"}}"#).unwrap();
        assert!(form_fields_text(&filled).unwrap().contains("Grace Hopper"));
        let check = create_form_field(
            &filled, "agree", "checkbox", 0, 5.0, 5.0, "top-left", 40.0, &[], "true", 12.0,
        )
        .unwrap();
        assert!(form_fields_text(&check).unwrap().contains("agree\tcheckbox\tYes"));
        let list = create_form_field(
            &check, "city", "combo", 0, 50.0, 10.0, "top-left", 60.0,
            &["Shenzhen".to_string(), "Beijing".to_string()], "Shenzhen", 12.0,
        )
        .unwrap();
        assert!(form_fields_text(&list).unwrap().contains("city\tcombo\tShenzhen"));
    }

    #[test]
    fn inserts_text_shape_image_and_link_and_deletes_object() {
        let base = sample_pdf();
        let text = insert_text_box(&base, 0, "Hello PageLens", 80.0, 15.0, "top-left", 20.0, 14.0, (0.8, 0.1, 0.1), "left", None).unwrap();
        assert!(!added_objects_text(&text, 0).unwrap().trim().is_empty());
        let shape = insert_shape_box(&text, 0, "rounded", 40.0, 20.0, "center", 0.0, (0.8, 0.1, 0.1), 2.0, true).unwrap();
        let list = added_objects_text(&shape, 0).unwrap();
        assert_eq!(list.lines().count(), 2, "{list}");
        let top_y: f64 = list.lines().next().unwrap().split('\t').nth(2).unwrap().parse().unwrap();
        assert!(top_y < 100.0, "top-left text should be near top, y={top_y}");
        let bottom = insert_text_box(&shape, 0, "Bottom", 80.0, 15.0, "bottom-left", 20.0, 14.0, (0.1, 0.1, 0.1), "left", None).unwrap();
        let bottom_list = added_objects_text(&bottom, 0).unwrap();
        let bottom_y: f64 = bottom_list.lines().last().unwrap().split('\t').nth(2).unwrap().parse().unwrap();
        assert!(bottom_y > 600.0, "bottom-left text should be near bottom, y={bottom_y}");
        let link = insert_link_box(&shape, 0, 30.0, 8.0, "bottom-left", 10.0, "uri", "https://github.com/looomix/PagesPDF").unwrap();
        let page_link = insert_link_box(&link, 0, 20.0, 8.0, "bottom-right", 10.0, "page", "1").unwrap();
        assert!(page_link.starts_with(b"%PDF-"));
        let first_id = list.lines().next().unwrap().split('\t').next().unwrap().to_string();
        let deleted = delete_added_object(&shape, 0, &first_id).unwrap();
        assert_eq!(added_objects_text(&deleted, 0).unwrap().lines().count(), 1);
    }

    #[test]
    fn edits_native_text_run() {
        let base = sample_pdf();
        let runs = text_runs_text(&base, 0).unwrap();
        let first = runs.lines().next().expect("run");
        let editable = first.split('\t').last().unwrap();
        assert_eq!(editable, "1", "{first}");
        let edited = edit_text_run(&base, 0, 0, "PageLens page 1").unwrap();
        assert!(edited.starts_with(b"%PDF-"));
        assert!(text_runs_text(&edited, 0).unwrap().contains("PageLens page 1"));
    }
}
