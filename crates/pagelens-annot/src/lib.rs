//! 页见 PageLens 批注、表单与安全层。
//!
//! M1 落地文本标记（高亮 / 下划线 / 删除线 / 波浪线）与便签的读写；
//! M2 落地密文、清理与签名；`Rect` / `RedactionMark` 为共享几何类型。

use laminapdf::{
    AddReply, AnnotCommon, AnnotId, Document, MarkupKind, NoteIcon, Op,
    OpenOptions, PointPt, Pt, RectPt, ReviewState, SaveMode, SaveOptions, SetReviewState,
    UpdateAnnot,
};
use pagelens_core::{PageLensError, Result, entropy_seed};

/// 用户可创建的批注类型（M1）。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AnnotationKind {
    /// 文本高亮。
    Highlight,
    /// 下划线。
    Underline,
    /// 删除线。
    StrikeOut,
    /// 波浪线。
    Squiggly,
    /// 便签（位置取矩形左上角）。
    Note,
}

impl AnnotationKind {
    /// 从 FFI/CLI 使用的英文标识解析。
    pub fn parse(value: &str) -> Result<Self> {
        match value.trim().to_ascii_lowercase().as_str() {
            "highlight" => Ok(Self::Highlight),
            "underline" => Ok(Self::Underline),
            "strikeout" | "strike_out" => Ok(Self::StrikeOut),
            "squiggly" | "wavy" => Ok(Self::Squiggly),
            "note" => Ok(Self::Note),
            other => Err(PageLensError::invalid(format!(
                "不支持的批注类型：{other}（可选 highlight / underline / strikeout / squiggly / note）"
            ))),
        }
    }

    /// 英文标识。
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Highlight => "highlight",
            Self::Underline => "underline",
            Self::StrikeOut => "strikeout",
            Self::Squiggly => "squiggly",
            Self::Note => "note",
        }
    }

    fn markup(self) -> Option<MarkupKind> {
        match self {
            Self::Highlight => Some(MarkupKind::Highlight),
            Self::Underline => Some(MarkupKind::Underline),
            Self::StrikeOut => Some(MarkupKind::StrikeOut),
            Self::Squiggly => Some(MarkupKind::Squiggly),
            Self::Note => None,
        }
    }
}

/// 要写入 PDF 的一条批注。`rect` 为页面坐标系（pt，左上角原点，y 向下）。
#[derive(Debug, Clone, PartialEq)]
pub struct AnnotationRequest {
    /// 0 起始页索引。
    pub page_index: usize,
    /// 批注类型。
    pub kind: AnnotationKind,
    /// 批注位置/文本行区域。
    pub rect: Rect,
    /// 批注文字（便签正文或文本标记附言，可为空）。
    pub comment: String,
}

impl AnnotationRequest {
    /// 校验页码与矩形。
    pub fn validate(&self, page_count: usize) -> Result<()> {
        if self.page_index >= page_count {
            return Err(PageLensError::invalid(format!(
                "批注页码超出范围：第 {} 页，文档共 {page_count} 页",
                self.page_index + 1
            )));
        }
        self.rect.validate()
    }
}

/// 从 PDF 读取到的既有批注摘要。
#[derive(Debug, Clone, PartialEq)]
pub struct AnnotationInfo {
    /// 0 起始页索引。
    pub page_index: usize,
    /// PDF 子类型（Highlight / Underline / StrikeOut / Squiggly / Text …）。
    pub subtype: String,
    /// 矩形（pt，左上角原点）；缺失时为 None。
    pub rect: Option<Rect>,
    /// 批注文字。
    pub contents: String,
    /// 作者。
    pub author: String,
    /// 批注在文档内的标识（用于回复、改状态、隐藏或删除）。
    pub id: String,
    /// 标志位（PDF `/F`）。
    pub flags: u32,
    /// 审阅状态（Accepted/Rejected/Completed/Marked 等）；没有时为空。
    pub state: String,
    /// 回复的父批注标识；不是回复时为空。
    pub reply_to: String,
}

/// 把一批批注写入 PDF 并返回新字节（增量保存）。
///
/// 文本标记类批注会按页面坐标生成外观流；便签以 `rect` 左上角为图标位置。
/// 请求为空时原样返回输入字节。
pub fn add_annotations(
    bytes: &[u8],
    requests: &[AnnotationRequest],
    author: &str,
) -> Result<Vec<u8>> {
    if requests.is_empty() {
        return Ok(bytes.to_vec());
    }
    let mut doc = Document::open_bytes(bytes.to_vec(), OpenOptions::new())
        .map_err(|error| PageLensError::operation(format!("无法打开 PDF：{error}")))?;
    let page_count = doc
        .page_count()
        .map_err(|error| PageLensError::operation(format!("读取页数失败：{error}")))?
        as usize;

    let mut ops = Vec::with_capacity(requests.len());
    for request in requests {
        request.validate(page_count)?;
        let page = u32::try_from(request.page_index)
            .map_err(|_| PageLensError::invalid("页码超出可处理范围"))?;
        let rect = &request.rect;
        let mut op = if let Some(markup) = request.kind.markup() {
            let area = RectPt::new(
                Pt::new(rect.x as f64),
                Pt::new(rect.y as f64),
                Pt::new((rect.x + rect.width) as f64),
                Pt::new((rect.y + rect.height) as f64),
            );
            let mut op = doc
                .mark_text(page, markup, &[area])
                .map_err(|error| PageLensError::operation(format!("创建文本标记失败：{error}")))?;
            if !request.comment.is_empty() {
                op.common.contents = Some(request.comment.clone());
            }
            op
        } else {
            let at = PointPt::new(Pt::new(rect.x as f64), Pt::new(rect.y as f64));
            doc.note_at(page, at, &request.comment, NoteIcon::Comment)
                .map_err(|error| PageLensError::operation(format!("创建便签失败：{error}")))?
        };
        apply_author(&mut op.common, author);
        ops.push(laminapdf::Op::from(op));
    }

    doc.apply(ops)
        .map_err(|error| PageLensError::operation(format!("写入批注失败：{error}")))?;
    let saved = doc
        .save(
            &SaveOptions::new()
                .with_mode(SaveMode::Incremental)
                .with_entropy_seed(entropy_seed()?),
        )
        .map_err(|error| PageLensError::operation(format!("保存批注失败：{error}")))?;
    Ok(saved.bytes)
}

fn apply_author(common: &mut AnnotCommon, author: &str) {
    if !author.is_empty() && common.author.is_none() {
        common.author = Some(author.to_owned());
    }
}

/// 列出整篇文档中的既有批注（按页、按出现顺序）。
pub fn list_annotations(bytes: &[u8]) -> Result<Vec<AnnotationInfo>> {
    let doc = Document::open_bytes(bytes.to_vec(), OpenOptions::new())
        .map_err(|error| PageLensError::operation(format!("无法打开 PDF：{error}")))?;
    let page_count = doc
        .page_count()
        .map_err(|error| PageLensError::operation(format!("读取页数失败：{error}")))?;
    let mut result = Vec::new();
    for page in 0..page_count {
        let annotations = doc
            .page_annotations(page)
            .map_err(|error| PageLensError::operation(format!("读取批注失败：{error}")))?;
        for annot in annotations {
            // 跳过只为呈现弹窗而存在的 Popup 记录。
            if annot.subtype == "Popup" {
                continue;
            }
            let rect = annot.rect.and_then(|r| {
                let width = (r.x1.get() - r.x0.get()) as f32;
                let height = (r.y1.get() - r.y0.get()) as f32;
                (width > 0.0 && height > 0.0).then_some(Rect {
                    x: r.x0.get() as f32,
                    y: r.y0.get() as f32,
                    width,
                    height,
                })
            });
            result.push(AnnotationInfo {
                page_index: page as usize,
                subtype: annot.subtype,
                rect,
                contents: annot.contents.unwrap_or_default(),
                author: annot.author.unwrap_or_default(),
                id: annot.id,
                flags: annot.flags,
                state: annot.state.map(|state| state.state).unwrap_or_default(),
                reply_to: annot.in_reply_to.unwrap_or_default(),
            });
        }
    }
    Ok(result)
}

fn open_for_edit(bytes: &[u8]) -> Result<Document> {
    Document::open_bytes(bytes.to_vec(), OpenOptions::new())
        .map_err(|error| PageLensError::operation(format!("无法打开 PDF：{error}")))
}

fn save_incremental(doc: &mut Document) -> Result<Vec<u8>> {
    Ok(doc
        .save(
            &SaveOptions::new()
                .with_mode(SaveMode::Incremental)
                .with_entropy_seed(entropy_seed()?),
        )
        .map_err(|error| PageLensError::operation(format!("保存批注失败：{error}")))?
        .bytes)
}

fn parse_annotation_id(id: &str) -> Result<AnnotId> {
    id.trim()
        .parse::<AnnotId>()
        .map_err(|error| PageLensError::invalid(format!("批注标识无效：{id}（{error}）")))
}

/// 回复一条批注（`parent_id` 来自批注列表的 `id`）。返回新文档。
pub fn reply_annotation(bytes: &[u8], parent_id: &str, contents: &str, author: &str) -> Result<Vec<u8>> {
    if contents.trim().is_empty() {
        return Err(PageLensError::invalid("回复内容不能为空"));
    }
    let parent = parse_annotation_id(parent_id)?;
    let mut doc = open_for_edit(bytes)?;
    let mut reply = AddReply::new(parent, contents.trim());
    if !author.is_empty() {
        reply.author = Some(author.to_owned());
    }
    doc.apply(vec![Op::from(reply)])
        .map_err(|error| PageLensError::operation(format!("回复批注失败：{error}")))?;
    save_incremental(&mut doc)
}

/// 设置批注审阅状态：none / accepted / rejected / cancelled / completed / marked / unmarked。
pub fn set_annotation_state(bytes: &[u8], id: &str, state: &str, author: &str) -> Result<Vec<u8>> {
    let target = parse_annotation_id(id)?;
    let state = match state.trim().to_ascii_lowercase().as_str() {
        "none" => ReviewState::None,
        "accepted" => ReviewState::Accepted,
        "rejected" => ReviewState::Rejected,
        "cancelled" | "canceled" => ReviewState::Cancelled,
        "completed" | "done" => ReviewState::Completed,
        "marked" => ReviewState::Marked,
        "unmarked" => ReviewState::Unmarked,
        other => {
            return Err(PageLensError::invalid(format!(
                "不支持的批注状态：{other}（可选 none/accepted/rejected/cancelled/completed/marked/unmarked）"
            )));
        }
    };
    let mut doc = open_for_edit(bytes)?;
    let mut op = SetReviewState::new(target, state);
    if !author.is_empty() {
        op.author = Some(author.to_owned());
    }
    doc.apply(vec![Op::from(op)])
        .map_err(|error| PageLensError::operation(format!("设置批注状态失败：{error}")))?;
    save_incremental(&mut doc)
}

/// 隐藏或显示一条批注（切换 Hidden / NoView 标志位）。
pub fn set_annotation_visible(bytes: &[u8], id: &str, visible: bool) -> Result<Vec<u8>> {
    let target = parse_annotation_id(id)?;
    let mut doc = open_for_edit(bytes)?;
    let mut current: Option<u32> = None;
    let page_count = doc
        .page_count()
        .map_err(|error| PageLensError::operation(format!("读取页数失败：{error}")))?;
    for page in 0..page_count {
        let annotations = doc
            .page_annotations(page)
            .map_err(|error| PageLensError::operation(format!("读取批注失败：{error}")))?;
        if let Some(found) = annotations.into_iter().find(|annot| annot.id == id.trim()) {
            current = Some(found.flags);
            break;
        }
    }
    let flags = current.ok_or_else(|| PageLensError::invalid(format!("找不到批注：{id}")))?;
    let hidden_bits = 0x02u32 | 0x20u32;
    let updated = if visible { flags & !hidden_bits } else { flags | hidden_bits };
    let mut op = UpdateAnnot::new(target);
    op.flags = Some(updated);
    doc.apply(vec![Op::from(op)])
        .map_err(|error| PageLensError::operation(format!("更新批注可见性失败：{error}")))?;
    save_incremental(&mut doc)
}

/// 删除一条批注（会同时删除其回复/弹窗关联）。返回新文档。
pub fn delete_annotation(bytes: &[u8], id: &str) -> Result<Vec<u8>> {
    let target = parse_annotation_id(id)?;
    let mut doc = open_for_edit(bytes)?;
    doc.delete_annotations(&[target])
        .map_err(|error| PageLensError::operation(format!("删除批注失败：{error}")))?;
    save_incremental(&mut doc)
}
/// 浮点矩形（坐标单位 pt，原点位于页面左上角）。
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Rect {
    /// 左上角 x。
    pub x: f32,
    /// 左上角 y。
    pub y: f32,
    /// 宽度（必须大于 0）。
    pub width: f32,
    /// 高度（必须大于 0）。
    pub height: f32,
}

impl Rect {
    /// 校验矩形尺寸是否为有限正数。
    pub fn validate(&self) -> Result<()> {
        let finite = self.x.is_finite()
            && self.y.is_finite()
            && self.width.is_finite()
            && self.height.is_finite();
        if !finite || self.width <= 0.0 || self.height <= 0.0 {
            return Err(PageLensError::invalid(format!(
                "矩形区域无效：x={}, y={}, width={}, height={}",
                self.x, self.y, self.width, self.height
            )));
        }
        Ok(())
    }
}

/// 密文（Redaction）标记区域；应用时会真正移除底层文字与图像。
#[derive(Debug, Clone, PartialEq)]
pub struct RedactionMark {
    /// 0 起始页索引。
    pub page_index: usize,
    /// 页面上的密文区域。
    pub rect: Rect,
}

impl RedactionMark {
    /// 校验页码与矩形。
    pub fn validate(&self, page_count: usize) -> Result<()> {
        if self.page_index >= page_count {
            return Err(PageLensError::invalid(format!(
                "密文页码超出范围：第 {} 页，文档共 {page_count} 页",
                self.page_index + 1
            )));
        }
        self.rect.validate()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rejects_zero_sized_rect() {
        let rect = Rect {
            x: 0.0,
            y: 0.0,
            width: 0.0,
            height: 10.0,
        };
        assert!(matches!(
            rect.validate(),
            Err(PageLensError::InvalidInput(_))
        ));
    }

    #[test]
    fn validates_redaction_page_bounds() {
        let mark = RedactionMark {
            page_index: 3,
            rect: Rect {
                x: 1.0,
                y: 1.0,
                width: 5.0,
                height: 5.0,
            },
        };
        assert!(mark.validate(5).is_ok());
        assert!(matches!(
            mark.validate(2),
            Err(PageLensError::InvalidInput(_))
        ));
    }
}

#[cfg(test)]
mod annotation_tests {
    use super::*;
    use laminapdf::{BuildOptions, Builder, PageSize, Standard14};

    fn sample_pdf() -> Vec<u8> {
        let mut builder = Builder::new(BuildOptions::new());
        let font = builder.standard_font(Standard14::Helvetica).unwrap();
        let mut page = builder.page(PageSize::A4);
        page.surface()
            .text(
                "Hello PageLens",
                &font,
                Pt::new(24.0),
                PointPt::from_points(72.0, 120.0),
            )
            .unwrap();
        page.finish().unwrap();
        builder
            .finish()
            .unwrap()
            .save(&SaveOptions::new())
            .unwrap()
            .bytes
    }

    #[test]
    fn annotates_and_lists_markup_and_note() {
        let bytes = sample_pdf();
        let requests = vec![
            AnnotationRequest {
                page_index: 0,
                kind: AnnotationKind::Highlight,
                rect: Rect {
                    x: 70.0,
                    y: 100.0,
                    width: 160.0,
                    height: 26.0,
                },
                comment: "重点".into(),
            },
            AnnotationRequest {
                page_index: 0,
                kind: AnnotationKind::Note,
                rect: Rect {
                    x: 400.0,
                    y: 80.0,
                    width: 24.0,
                    height: 24.0,
                },
                comment: "记得复核".into(),
            },
        ];
        let annotated = add_annotations(&bytes, &requests, "PageLens").unwrap();
        let listed = list_annotations(&annotated).unwrap();
        let subtypes: Vec<&str> = listed.iter().map(|a| a.subtype.as_str()).collect();
        assert!(subtypes.contains(&"Highlight"), "{subtypes:?}");
        assert!(subtypes.contains(&"Text"), "{subtypes:?}");
        let note = listed
            .iter()
            .find(|a| a.subtype == "Text")
            .expect("note missing");
        assert_eq!(note.contents, "记得复核");
        assert_eq!(note.page_index, 0);
    }

    #[test]
    fn empty_requests_keep_bytes() {
        let bytes = sample_pdf();
        assert_eq!(add_annotations(&bytes, &[], "x").unwrap(), bytes);
    }

    #[test]
    fn rejects_out_of_range_page() {
        let bytes = sample_pdf();
        let request = AnnotationRequest {
            page_index: 2,
            kind: AnnotationKind::Underline,
            rect: Rect {
                x: 10.0,
                y: 10.0,
                width: 30.0,
                height: 8.0,
            },
            comment: String::new(),
        };
        assert!(matches!(
            add_annotations(&bytes, &[request], "x"),
            Err(PageLensError::InvalidInput(_))
        ));
    }
}
