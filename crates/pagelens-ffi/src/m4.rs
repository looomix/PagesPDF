//! P1/P2 advanced capabilities: object inspector, attachments, form data/properties,
//! enhanced annotations, OCG layers, Bates numbering, archive optimization and barcodes.

use jni::JNIEnv;
use jni::objects::{JByteArray, JObject, JString};
use jni::sys::{jbyteArray, jlong, jstring};

use laminapdf::{
    AnnotSpec, Border, BorderStyle, Document, FillOptions, FlattenIntent, FlattenScope,
    FormDataFormat, LineEnding, OpenOptions, Op, PointPt, Pt, RectPt, RichText, ShapeKind,
    StampKind, StampName, SaveMode, SaveOptions, XrefKind, Renumber,
};
use laminapdf::{
    AfRelationship, AttachFile, DeleteAttachment, EditContent,
    ObjectRef, SetTabOrder, TabOrderSpec, UpdateAttachment, UpdateFieldDef,
};
use pagelens_core::{PageLensError, Result, entropy_seed};

use crate::{
    byte_array, insert_session, java_string, new_java_string, session_bytes, throw_runtime,
};

const US: char = '\u{1f}';

fn open(bytes: &[u8]) -> Result<Document> {
    Document::open_bytes(bytes.to_vec(), OpenOptions::new())
        .map_err(|error| PageLensError::operation(format!("无法打开 PDF：{error}")))
}

fn save(mut doc: Document) -> Result<Vec<u8>> {
    doc.save(&SaveOptions::new().with_entropy_seed(entropy_seed()?))
        .map(|saved| saved.bytes)
        .map_err(|error| PageLensError::operation(format!("保存 PDF 失败：{error}")))
}

fn save_full(mut doc: Document) -> Result<Vec<u8>> {
    doc.save(
        &SaveOptions::new()
            .with_mode(SaveMode::FullRewrite)
            .with_renumber(Renumber::Compact)
            .with_xref(XrefKind::Stream)
            .with_entropy_seed(entropy_seed()?),
    )
    .map(|saved| saved.bytes)
    .map_err(|error| PageLensError::operation(format!("保存 PDF 失败：{error}")))
}

fn fields(arg: &str) -> Vec<&str> {
    arg.split(US).collect()
}

fn field<'a>(parts: &'a [&'a str], index: usize) -> &'a str {
    parts.get(index).copied().unwrap_or("")
}

fn parse_f64(value: &str, name: &str) -> Result<f64> {
    value
        .trim()
        .parse::<f64>()
        .map_err(|_| PageLensError::invalid(format!("{name} 不是有效数字：{value}")))
}

fn parse_usize(value: &str, name: &str) -> Result<usize> {
    value
        .trim()
        .parse::<usize>()
        .map_err(|_| PageLensError::invalid(format!("{name} 不是有效整数：{value}")))
}

fn page_id(doc: &Document, index: usize) -> Result<laminapdf::PageId> {
    let infos = doc
        .page_infos()
        .map_err(|error| PageLensError::operation(format!("读取页面树失败：{error}")))?;
    infos
        .get(index)
        .map(|info| info.id.clone())
        .ok_or_else(|| PageLensError::invalid(format!("页码超出范围：第 {} 页", index + 1)))
}

fn obj_ref(text: &str) -> Result<ObjectRef> {
    let mut parts = text.trim().split(':');
    let ordinal = parts
        .next()
        .and_then(|v| v.parse::<u32>().ok())
        .ok_or_else(|| PageLensError::invalid(format!("无效的对象标识：{text}")))?;
    let hash = parts
        .next()
        .and_then(|v| v.parse::<u64>().ok())
        .ok_or_else(|| PageLensError::invalid(format!("无效的对象标识：{text}")))?;
    Ok(ObjectRef::new(ordinal, hash))
}

fn kind_name(kind: laminapdf::ContentObjectKind) -> &'static str {
    use laminapdf::ContentObjectKind::*;
    match kind {
        Text => "文本",
        Path => "路径/图形",
        Image => "图片",
        Form => "表单/矢量组",
        XObject => "未知对象",
        Shading => "渐变",
        _ => "对象",
    }
}

fn adv_tool_impl(bytes: &[u8], op: &str, arg: &str) -> Result<Vec<u8>> {
    let parts = fields(arg);
    match op {
        "obj_edit" => {
            let page = parse_usize(field(&parts, 0), "页码")?;
            let object = obj_ref(field(&parts, 1))?;
            let action = field(&parts, 2).trim();
            let mut doc = open(bytes)?;
            let page_id = page_id(&doc, page)?;
            let objects = doc
                .content_objects(page as u32)
                .map_err(|error| PageLensError::operation(format!("读取页面对象失败：{error}")))?;
            let item = objects
                .iter()
                .find(|entry| entry.object.ordinal == object.ordinal && entry.object.hash == object.hash)
                .ok_or_else(|| PageLensError::invalid("页面对象不存在，可能已发生变化，请刷新列表"))?;
            let edit = match action {
                "delete" => laminapdf::ContentEdit::Delete { object: object.clone() },
                "front" => laminapdf::ContentEdit::Reorder {
                    object: object.clone(),
                    to: laminapdf::StackPosition::Front,
                },
                "back" => laminapdf::ContentEdit::Reorder {
                    object: object.clone(),
                    to: laminapdf::StackPosition::Back,
                },
                "move" | "rect" => {
                    let bounds = item
                        .bounds
                        .ok_or_else(|| PageLensError::invalid("该对象没有可编辑的边界框"))?;
                    let old_x = bounds.x0.get();
                    let old_y = bounds.y0.get();
                    let old_w = (bounds.x1.get() - old_x).max(0.0001);
                    let old_h = (bounds.y1.get() - old_y).max(0.0001);
                    let new_x = parse_f64(field(&parts, 3), "X")?;
                    let new_y = parse_f64(field(&parts, 4), "Y")?;
                    let new_w = if action == "rect" {
                        parse_f64(field(&parts, 5), "宽度")?.max(0.01)
                    } else {
                        old_w
                    };
                    let new_h = if action == "rect" {
                        parse_f64(field(&parts, 6), "高度")?.max(0.01)
                    } else {
                        old_h
                    };
                    let sx = new_w / old_w;
                    let sy = new_h / old_h;
                    let tx = new_x - sx * old_x;
                    let ty = new_y - sy * old_y;
                    laminapdf::ContentEdit::Transform {
                        object,
                        matrix: laminapdf::Matrix::new([sx, 0.0, 0.0, sy, tx, ty]),
                    }
                }
                other => return Err(PageLensError::invalid(format!("不支持的对象操作：{other}"))),
            };
            let op = EditContent::new(page_id, vec![edit]);
            doc.apply(vec![Op::from(op)])
                .map_err(|error| PageLensError::operation(format!("编辑页面对象失败：{error}")))?;
            save(doc)
        }
        "annot_add" => {
            let page = parse_usize(field(&parts, 0), "页码")? as u32;
            let kind = field(&parts, 1).trim().to_ascii_lowercase();
            let text = field(&parts, 2);
            let author = field(&parts, 3);
            let x0 = parse_f64(field(&parts, 4), "X1")?;
            let y0 = parse_f64(field(&parts, 5), "Y1")?;
            let x1 = parse_f64(field(&parts, 6), "X2")?;
            let y1 = parse_f64(field(&parts, 7), "Y2")?;
            let mut doc = open(bytes)?;
            let area = RectPt::new(Pt::new(x0), Pt::new(y0), Pt::new(x1), Pt::new(y1));
            let mut annot = match kind.as_str() {
                "stamp" => {
                    let name = match text.trim().to_ascii_lowercase().as_str() {
                        "approved" | "已批准" => StampName::Approved,
                        "experimental" | "实验" => StampName::Experimental,
                        "notapproved" | "未批准" => StampName::NotApproved,
                        "as-is" | "asis" | "原样" => StampName::AsIs,
                        "expired" | "已过期" => StampName::Expired,
                        "notforpublicrelease" | "禁止公开" => StampName::NotForPublicRelease,
                        "confidential" | "机密" => StampName::Confidential,
                        "final" | "最终" => StampName::Final,
                        "sold" | "已售" => StampName::Sold,
                        "departmental" | "部门" => StampName::Departmental,
                        "forcomment" | "供批注" => StampName::ForComment,
                        "topsecret" | "绝密" => StampName::TopSecret,
                        "draft" | "草稿" => StampName::Draft,
                        "forpublicrelease" | "公开" => StampName::ForPublicRelease,
                        "reviewed" | "已审阅" => StampName::Reviewed,
                        "void" | "作废" => StampName::Void,
                        _ => StampName::Draft,
                    };
                    doc.stamp_at(page, area, StampKind::Standard(name))
                        .map_err(|error| PageLensError::operation(format!("创建印章失败：{error}")))?
                }
                "free_text" | "textbox" | "文本框" => {
                    let rich = RichText::plain(text);
                    doc.text_box_at(page, area, rich)
                        .map_err(|error| PageLensError::operation(format!("创建文本框失败：{error}")))?
                }
                "callout" | "气泡" => {
                    let line = [
                        PointPt::new(Pt::new(x0), Pt::new(y1)),
                        PointPt::new(Pt::new((x0 + x1) / 2.0), Pt::new(y1 + 18.0)),
                    ];
                    doc.callout_at(page, area, &line, RichText::plain(text))
                        .map_err(|error| PageLensError::operation(format!("创建气泡批注失败：{error}")))?
                }
                "arrow" | "箭头" => {
                    let mut annot = doc
                        .line_at(
                            page,
                            PointPt::new(Pt::new(x0), Pt::new(y0)),
                            PointPt::new(Pt::new(x1), Pt::new(y1)),
                            [LineEnding::None, LineEnding::ClosedArrow],
                        )
                        .map_err(|error| PageLensError::operation(format!("创建箭头批注失败：{error}")))?;
                    if !text.is_empty() {
                        annot.common.contents = Some(text.to_owned());
                    }
                    annot
                }
                "cloud" | "云线" | "polygon" | "多边形" | "measure_area" | "面积" => {
                    let vertices = vec![
                        PointPt::new(Pt::new(x0), Pt::new(y0)),
                        PointPt::new(Pt::new(x1), Pt::new(y0)),
                        PointPt::new(Pt::new(x1), Pt::new(y1)),
                        PointPt::new(Pt::new(x0), Pt::new(y1)),
                    ];
                    let mut annot = doc
                        .poly_at(page, laminapdf::PolyKind::Polygon, &vertices)
                        .map_err(|error| PageLensError::operation(format!("创建多边形批注失败：{error}")))?;
                    if matches!(kind.as_str(), "cloud" | "云线") {
                        if let AnnotSpec::Poly(ref mut poly) = annot.spec {
                            let mut border = Border::solid(1.0);
                            border.style = BorderStyle::Cloudy { intensity: 1.0 };
                            poly.border = border;
                        }
                    }
                    if matches!(kind.as_str(), "measure_area" | "面积") && !text.is_empty() {
                        annot.common.contents = Some(format!("面积：{text}"));
                    } else if !text.is_empty() {
                        annot.common.contents = Some(text.to_owned());
                    }
                    annot
                }
                "measure_distance" | "距离" => {
                    let mut annot = doc
                        .line_at(
                            page,
                            PointPt::new(Pt::new(x0), Pt::new(y0)),
                            PointPt::new(Pt::new(x1), Pt::new(y1)),
                            [laminapdf::LineEnding::None, laminapdf::LineEnding::None],
                        )
                        .map_err(|error| PageLensError::operation(format!("创建测量线失败：{error}")))?;
                    annot.common.contents = Some(format!("距离：{}", text));
                    annot
                }
                "line" | "直线" => {
                    let mut annot = doc
                        .line_at(
                            page,
                            PointPt::new(Pt::new(x0), Pt::new(y0)),
                            PointPt::new(Pt::new(x1), Pt::new(y1)),
                            [laminapdf::LineEnding::None, laminapdf::LineEnding::None],
                        )
                        .map_err(|error| PageLensError::operation(format!("创建直线批注失败：{error}")))?;
                    if !text.is_empty() {
                        annot.common.contents = Some(text.to_owned());
                    }
                    annot
                }
                "circle" | "椭圆" => {
                    let mut annot = doc
                        .shape_at(page, ShapeKind::Circle, area)
                        .map_err(|error| PageLensError::operation(format!("创建椭圆批注失败：{error}")))?;
                    if !text.is_empty() {
                        annot.common.contents = Some(text.to_owned());
                    }
                    annot
                }
                "rect" | "矩形" => {
                    let mut annot = doc
                        .shape_at(page, ShapeKind::Square, area)
                        .map_err(|error| PageLensError::operation(format!("创建矩形批注失败：{error}")))?;
                    if !text.is_empty() {
                        annot.common.contents = Some(text.to_owned());
                    }
                    annot
                }
                other => return Err(PageLensError::invalid(format!("不支持的批注类型：{other}"))),
            };
            if !author.is_empty() {
                if annot.common.author.is_none() {
                    annot.common.author = Some(author.to_owned());
                }
            }
            doc.apply(vec![Op::from(annot)])
                .map_err(|error| PageLensError::operation(format!("写入批注失败：{error}")))?;
            save(doc)
        }
        "annot_flatten" => {
            let mut doc = open(bytes)?;
            doc.flatten_annotations(&FlattenScope::All, FlattenIntent::Print)
                .map_err(|error| PageLensError::operation(format!("压平批注失败：{error}")))?;
            save_full(doc)
        }
        "annot_delete_all" => {
            let mut doc = open(bytes)?;
            let count = doc
                .page_count()
                .map_err(|error| PageLensError::operation(format!("读取页数失败：{error}")))?;
            let mut ids = Vec::new();
            for page in 0..count {
                let annotations = doc
                    .page_annotations(page)
                    .map_err(|error| PageLensError::operation(format!("读取批注失败：{error}")))?;
                for annot in annotations {
                    if annot.subtype != "Popup" && annot.subtype != "Widget" && annot.subtype != "Link" {
                        if let Ok(id) = annot.id.parse::<laminapdf::AnnotId>() {
                            ids.push(id);
                        }
                    }
                }
            }
            if !ids.is_empty() {
                doc.delete_annotations(&ids)
                    .map_err(|error| PageLensError::operation(format!("删除批注失败：{error}")))?;
            }
            save(doc)
        }
        "attach_delete" => {
            let id = field(&parts, 0).trim();
            let attachment = id
                .parse::<laminapdf::AttachmentId>()
                .map_err(|_| PageLensError::invalid(format!("无效的附件标识：{id}")))?;
            let mut doc = open(bytes)?;
            doc.apply(vec![Op::from(DeleteAttachment::new(attachment))])
                .map_err(|error| PageLensError::operation(format!("删除附件失败：{error}")))?;
            save(doc)
        }
        "attach_update" => {
            let id = field(&parts, 0).trim();
            let name = field(&parts, 1);
            let mime = field(&parts, 2);
            let desc = field(&parts, 3);
            let attachment = id
                .parse::<laminapdf::AttachmentId>()
                .map_err(|_| PageLensError::invalid(format!("无效的附件标识：{id}")))?;
            let mut update = UpdateAttachment::new(attachment);
            if !name.trim().is_empty() {
                update.name = Some(name.to_owned());
            }
            if !mime.trim().is_empty() {
                update.mime = Some(mime.to_owned());
            }
            if !desc.is_empty() || field(&parts, 4) == "1" {
                update.description = Some(if desc.is_empty() { None } else { Some(desc.to_owned()) });
            }
            let mut doc = open(bytes)?;
            doc.apply(vec![Op::from(update)])
                .map_err(|error| PageLensError::operation(format!("更新附件失败：{error}")))?;
            save(doc)
        }
        "form_reset" => {
            let mut doc = open(bytes)?;
            doc.reset_fields(None)
                .map_err(|error| PageLensError::operation(format!("重置表单失败：{error}")))?;
            save(doc)
        }
        "form_update" => {
            let id_text = field(&parts, 0).trim();
            let id = id_text
                .parse::<laminapdf::FieldId>()
                .map_err(|_| PageLensError::invalid(format!("无效的字段标识：{id_text}")))?;
            let tooltip = field(&parts, 1);
            let read_only = field(&parts, 2) == "1";
            let required = field(&parts, 3) == "1";
            let multiline = field(&parts, 4) == "1";
            let default_value = field(&parts, 5);
            let mut update = UpdateFieldDef::new(id.clone());
            update.tooltip = Some(if tooltip.is_empty() { None } else { Some(tooltip.to_owned()) });
            let form = open(bytes)?.form().map_err(|error| {
                PageLensError::operation(format!("读取表单失败：{error}"))
            })?;
            let current = form.fields.iter().find(|f| f.id == id.to_string()).ok_or_else(|| PageLensError::invalid("表单字段不存在或已变化"))?;
            let mut flags = current.flags;
            flags &= !(laminapdf::FieldFlags::READ_ONLY
                | laminapdf::FieldFlags::REQUIRED
                | laminapdf::FieldFlags::MULTILINE);
            if read_only {
                flags |= laminapdf::FieldFlags::READ_ONLY;
            }
            if required {
                flags |= laminapdf::FieldFlags::REQUIRED;
            }
            if multiline {
                flags |= laminapdf::FieldFlags::MULTILINE;
            }
            update.flags = Some(flags);
            update.default_value = Some(if default_value.is_empty() {
                None
            } else {
                Some(laminapdf::FieldValue::Text(default_value.to_owned()))
            });
            let mut doc = open(bytes)?;
            doc.apply(vec![Op::from(update)])
                .map_err(|error| PageLensError::operation(format!("更新字段属性失败：{error}")))?;
            save(doc)
        }
        "form_tab_order" => {
            let mode = field(&parts, 0).trim().to_ascii_lowercase();
            let mut doc = open(bytes)?;
            let count = doc.page_count().map_err(|e| PageLensError::operation(format!("读取页数失败：{e}")))?;
            let spec = match mode.as_str() {
                "rows" => TabOrderSpec::Rows,
                "columns" => TabOrderSpec::Columns,
                "structure" => TabOrderSpec::Structure,
                _ => TabOrderSpec::Rows,
            };
            let mut ops = Vec::new();
            for index in 0..count as usize {
                let id = page_id(&doc, index)?;
                ops.push(Op::from(SetTabOrder::new(id, spec.clone())));
            }
            doc.apply(ops)
                .map_err(|error| PageLensError::operation(format!("设置 Tab 顺序失败：{error}")))?;
            save(doc)
        }
        "bates" => {
            let prefix = field(&parts, 0);
            let start = field(&parts, 1)
                .trim()
                .parse::<u64>()
                .map_err(|_| PageLensError::invalid("Bates 起始编号必须是非负整数"))?;
            let digits = field(&parts, 2)
                .trim()
                .parse::<u8>()
                .map_err(|_| PageLensError::invalid("Bates 位数必须是 1–20 的整数"))?
                .clamp(1, 20);
            let suffix = field(&parts, 3);
            let slot = match field(&parts, 4).trim().to_ascii_lowercase().as_str() {
                "top-left" | "topleft" => laminapdf::Slot::TopLeft,
                "top-center" | "topcenter" => laminapdf::Slot::TopCenter,
                "top-right" | "topright" => laminapdf::Slot::TopRight,
                "bottom-left" | "bottomleft" => laminapdf::Slot::BottomLeft,
                "bottom-right" | "bottomright" => laminapdf::Slot::BottomRight,
                _ => laminapdf::Slot::BottomCenter,
            };
            let size = parse_f64(field(&parts, 5), "字号").unwrap_or(12.0);
            let mut doc = open(bytes)?;
            let infos = doc.page_infos().map_err(|e| PageLensError::operation(format!("读取页面失败：{e}")))?;
            let pages: Vec<laminapdf::PageId> = infos.into_iter().map(|p| p.id).collect();
            if pages.is_empty() {
                return Err(PageLensError::invalid("文档没有页面"));
            }
            let unique = std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map(|duration| duration.as_millis())
                .unwrap_or(0);
            let id = laminapdf::ContentId::new(format!("bates-{start}-{unique}"))
                .ok_or_else(|| PageLensError::invalid("Bates 标识无效"))?;
            let modified = laminapdf::PdfDate::from_iso8601("2026-01-01T00:00:00Z").unwrap();
            let op = laminapdf::ApplyBates::new(id, pages, start, slot, modified)
                .with_text(prefix.to_owned(), digits, suffix.to_owned())
                .with_fonts(Vec::new(), size);
            doc.apply(vec![Op::from(op)])
                .map_err(|error| PageLensError::operation(format!("写入 Bates 编号失败：{error}")))?;
            save(doc)
        }
        "archive_optimize" => {
            let flatten_forms = field(&parts, 0) == "1";
            let flatten_annots = field(&parts, 1) == "1";
            let remove_encryption = field(&parts, 2) == "1";
            let raster = field(&parts, 3).trim().to_ascii_lowercase();
            if !raster.is_empty() {
                let mode = if raster.starts_with("gray") {
                    "gray"
                } else if raster.starts_with("bw") {
                    "bw"
                } else {
                    return Err(PageLensError::invalid(format!("不支持的栅格模式：{raster}")));
                };
                let rest = if let Some((_, value)) = raster.split_once(':') { value } else { "150,70" };
                let mut it = rest.split(',');
                let dpi = it.next().and_then(|v| v.parse::<f32>().ok()).unwrap_or(150.0);
                let quality = it.next().and_then(|v| v.parse::<u8>().ok()).unwrap_or(70);
                // 栅格化会生成全新的图像 PDF，原表单、批注与加密均不再存在。
                return pagelens_optimize::rasterize_pdf(bytes, dpi, quality, mode);
            }
            let mut doc = open(bytes)?;
            if flatten_forms {
                doc.flatten_form(None, FlattenIntent::Print)
                    .map_err(|error| PageLensError::operation(format!("压平表单失败：{error}")))?;
            }
            if flatten_annots {
                doc.flatten_annotations(&FlattenScope::All, FlattenIntent::Print)
                    .map_err(|error| PageLensError::operation(format!("压平批注失败：{error}")))?;
            }
            let mut options = SaveOptions::new()
                .with_mode(SaveMode::FullRewrite)
                .with_renumber(Renumber::Compact)
                .with_xref(XrefKind::Stream)
                .with_entropy_seed(entropy_seed()?);
            if remove_encryption {
                options = options.with_remove_encryption(remove_encryption);
            }
            let saved = doc
                .save(&options)
                .map_err(|error| PageLensError::operation(format!("归档保存失败：{error}")))?;
            Ok(saved.bytes)
        }
        "barcode_code128" => adv_blob_impl(bytes, "barcode_code128", arg, &[]),
        "ocg_tool" => ocg_tool(bytes, &parts),
        other => Err(PageLensError::invalid(format!("未知高级操作：{other}"))),
    }
}

fn field_value_text(value: &laminapdf::FieldValue) -> String {
    match value {
        laminapdf::FieldValue::Text(text) => text.clone(),
        laminapdf::FieldValue::Button(Some(text)) => text.clone(),
        laminapdf::FieldValue::Button(None) => String::new(),
        laminapdf::FieldValue::Choice(values) => values.join(", "),
        other => format!("{other:?}"),
    }
}

fn adv_query_impl(bytes: &[u8], op: &str, arg: &str) -> Result<String> {
    let parts = fields(arg);
    match op {
        "obj_list" => {
            let doc = open(bytes)?;
            let page_count = doc.page_count().map_err(|e| PageLensError::operation(format!("读取页数失败：{e}")))? as usize;
            let only = field(&parts, 0).trim();
            let pages: Vec<usize> = if only.is_empty() || only == "all" {
                (0..page_count).collect()
            } else {
                parse_usize(only, "页码")?.checked_sub(0).into_iter().collect()
            };
            let mut lines = Vec::new();
            for page in pages {
                let objects = doc
                    .content_objects(page as u32)
                    .map_err(|error| PageLensError::operation(format!("读取页面对象失败：{error}")))?;
                for (index, obj) in objects.iter().enumerate() {
                    let (x0, y0, x1, y1) = obj
                        .bounds
                        .map(|b| (b.x0.get(), b.y0.get(), b.x1.get(), b.y1.get()))
                        .unwrap_or((0.0, 0.0, 0.0, 0.0));
                    let label = obj
                        .alt
                        .clone()
                        .unwrap_or_else(|| format!("#{}", index + 1));
                    lines.push(format!(
                        "{}\t{}:{}\t{}\t{:.2}\t{:.2}\t{:.2}\t{:.2}\t{}\t{}",
                        page + 1,
                        obj.object.ordinal,
                        obj.object.hash,
                        kind_name(obj.kind),
                        x0, y0, x1, y1,
                        if obj.read_only.is_some() { "1" } else { "0" },
                        label.replace(['\t', '\n'], " "),
                    ));
                }
            }
            Ok(lines.join("\n"))
        }
        "attach_list" => {
            let doc = open(bytes)?;
            let list = doc.attachments().map_err(|e| PageLensError::operation(format!("读取附件失败：{e}")))?;
            let mut lines = Vec::new();
            for item in list {
                lines.push(format!(
                    "{}\t{}\t{}\t{}\t{}\t{}",
                    item.id,
                    item.name
                        .clone()
                        .unwrap_or_default()
                        .replace('\t', " ")
                        .replace('\n', " "),
                    item.size.unwrap_or(0),
                    item.mime.clone().unwrap_or_default(),
                    item.description
                        .clone()
                        .unwrap_or_default()
                        .replace('\t', " ")
                        .replace('\n', " "),
                    item.holders.len(),
                ));
            }
            Ok(lines.join("\n"))
        }
        "form_info" => {
            let doc = open(bytes)?;
            let form = doc.form().map_err(|e| PageLensError::operation(format!("读取表单失败：{e}")))?;
            let mut lines = Vec::new();
            for item in &form.fields {
                let kind = format!("{:?}", item.kind);
                let (page, x0, y0, x1, y1) = item
                    .widgets
                    .iter()
                    .find_map(|widget| {
                        let page = widget.page? as usize;
                        let rect = widget.rect?;
                        Some((page, rect.x0.get(), rect.y0.get(), rect.x1.get(), rect.y1.get()))
                    })
                    .unwrap_or((0, 0.0, 0.0, 0.0, 0.0));
                let value = item.value.as_ref().map(field_value_text).unwrap_or_default();
                let default_value = item.default_value.as_ref().map(field_value_text).unwrap_or_default();
                let multiline = item.flags & laminapdf::FieldFlags::MULTILINE != 0;
                lines.push(format!(
                    "{}\t{}\t{}\t{}\t{}\t{:.2}\t{:.2}\t{:.2}\t{:.2}\t{}\t{}\t{}\t{}\t{}\t{}",
                    item.id,
                    item.name.replace(['\t', '\n'], " "),
                    kind,
                    value.replace(['\t', '\n'], " "),
                    item.tooltip.clone().unwrap_or_default().replace(['\t', '\n'], " "),
                    x0, y0, x1, y1,
                    page + 1,
                    item.flags,
                    if item.read_only { "1" } else { "0" },
                    if item.required { "1" } else { "0" },
                    if multiline { "1" } else { "0" },
                    default_value.replace(['\t', '\n'], " "),
                ));
            }
            Ok(lines.join("\n"))
        }
        "optimize_estimate" => {
            let doc = open(bytes)?;
            let infos = doc.page_infos().map_err(|e| PageLensError::operation(format!("读取页面失败：{e}")))?;
            Ok(format!("{}\t{}", bytes.len(), infos.len()))
        }
        "ocg_list" => ocg_list(bytes),
        other => Err(PageLensError::invalid(format!("未知高级查询：{other}"))),
    }
}

fn adv_blob_impl(bytes: &[u8], op: &str, arg: &str, data: &[u8]) -> Result<Vec<u8>> {
    let parts = fields(arg);
    match op {
        "attach_add" => {
            let name = field(&parts, 0).trim();
            let mime = field(&parts, 1).trim();
            let description = field(&parts, 2);
            if name.is_empty() {
                return Err(PageLensError::invalid("附件名称不能为空"));
            }
            let mut doc = open(bytes)?;
            let blob = doc.add_blob(data.to_vec());
            let mut attach = AttachFile::new(name.to_owned(), blob, mime.to_owned());
            if !description.is_empty() {
                attach.description = Some(description.to_owned());
            }
            attach.relationship = AfRelationship::Source;
            doc.apply(vec![Op::from(attach)])
                .map_err(|error| PageLensError::operation(format!("添加附件失败：{error}")))?;
            save(doc)
        }
        "form_import_fdf" => {
            let mut doc = open(bytes)?;
            doc.import_form_data(data, FillOptions::default())
                .map_err(|error| PageLensError::operation(format!("导入 FDF 失败：{error}")))?;
            save(doc)
        }
        "insert_images" => {
            let at = parse_usize(field(&parts, 0), "插入位置")?;
            let pdf = pagelens_convert::images_to_pdf_bytes(&[data.to_vec()], &pagelens_convert::ImageToPdfOptions::default())?;
            pagelens_tools::insert_pdf_pages(bytes, at, &pdf, &[])
        }
        "barcode_code128" => {
            let page = parse_usize(field(&parts, 0), "页码")? as u32;
            let text = field(&parts, 1);
            if text.is_empty() {
                return Err(PageLensError::invalid("条码内容不能为空"));
            }
            let x = parse_f64(field(&parts, 2), "X")?;
            let y = parse_f64(field(&parts, 3), "Y")?;
            let width = parse_f64(field(&parts, 4), "宽度")?;
            let height = parse_f64(field(&parts, 5), "高度")?;
            if !width.is_finite() || width <= 0.0 || !height.is_finite() || height <= 0.0 {
                return Err(PageLensError::invalid("条码宽度与高度必须大于 0"));
            }
            let png = code128_png(text, 420u32, 120u32)?;
            let mut doc = open(bytes)?;
            let blob = doc.add_blob(png);
            let area = RectPt::new(Pt::new(x), Pt::new(y), Pt::new(x + width), Pt::new(y + height));
            let annot = doc
                .stamp_at(page, area, StampKind::Image(blob))
                .map_err(|error| PageLensError::operation(format!("插入条码失败：{error}")))?;
            doc.apply(vec![Op::from(annot)])
                .map_err(|error| PageLensError::operation(format!("插入条码失败：{error}")))?;
            save(doc)
        }
        other => Err(PageLensError::invalid(format!("未知二进制操作：{other}"))),
    }
}

fn adv_output_impl(bytes: &[u8], op: &str, arg: &str) -> Result<Vec<u8>> {
    let parts = fields(arg);
    match op {
        "attach_bytes" => {
            let id = field(&parts, 0).trim();
            let attachment = id
                .parse::<laminapdf::AttachmentId>()
                .map_err(|_| PageLensError::invalid(format!("无效的附件标识：{id}")))?;
            let doc = open(bytes)?;
            doc.attachment_bytes(&attachment)
                .map_err(|error| PageLensError::operation(format!("读取附件内容失败：{error}")))
                .map(|data| data.bytes)
        }
        "form_export_fdf" => {
            let doc = open(bytes)?;
            doc.export_form_data(FormDataFormat::Fdf, None)
                .map_err(|error| PageLensError::operation(format!("导出 FDF 失败：{error}")))
        }
        "xmp" => {
            let doc = open(bytes)?;
            Ok(doc.xmp_packet().map_err(|e| PageLensError::operation(format!("读取 XMP 失败：{e}")))?.xml.unwrap_or_default().into_bytes())
        }
        other => Err(PageLensError::invalid(format!("未知输出操作：{other}"))),
    }
}

// ---------------------------------------------------------------------------
// OCG layers (low-level COS patch, full rewrite through laminapdf Save)
// ---------------------------------------------------------------------------

fn ocg_list(bytes: &[u8]) -> Result<String> {
    let doc = laminapdf_cos::Document::open(bytes.to_vec(), laminapdf_cos::OpenOptions::default())
        .map_err(|e| PageLensError::operation(format!("无法打开 PDF：{e}")))?;
    let catalog = doc
        .catalog()
        .map_err(|e| PageLensError::operation(format!("读取目录失败：{e}")))?;
    let Some(props_obj) = catalog.get("OCProperties") else {
        return Ok(String::new());
    };
    let props = doc
        .deref(props_obj)
        .map_err(|e| PageLensError::operation(format!("读取图层失败：{e}")))?
        .into_owned();
    let Some(props_dict) = props.as_dict() else {
        return Ok(String::new());
    };
    let Some(ocgs_obj) = props_dict.get("OCGs") else {
        return Ok(String::new());
    };
    let ocgs = doc
        .deref(ocgs_obj)
        .map_err(|e| PageLensError::operation(format!("读取图层失败：{e}")))?
        .into_owned();
    let Some(items) = ocgs.as_array() else {
        return Ok(String::new());
    };
    let mut default_off: Vec<String> = Vec::new();
    if let Some(d_obj) = props_dict.get("D") {
        if let Ok(d_res) = doc.deref(d_obj) {
            let d = d_res.into_owned();
            if let Some(off_obj) = d.as_dict().and_then(|dict| dict.get("OFF")) {
                if let Ok(off_res) = doc.deref(off_obj) {
                    let off = off_res.into_owned();
                    if let Some(list) = off.as_array() {
                        for entry in list {
                            if let laminapdf_cos::Object::Ref(r) = entry {
                                default_off.push(format!("{}:{}", r.num, r.gen_nr));
                            }
                        }
                    }
                }
            }
        }
    }
    let mut lines = Vec::new();
    for item in items {
        let key = match item {
            laminapdf_cos::Object::Ref(r) => format!("{}:{}", r.num, r.gen_nr),
            other => format!("{other:?}"),
        };
        let dict = doc
            .deref(item)
            .map_err(|e| PageLensError::operation(format!("读取图层失败：{e}")))?
            .into_owned();
        let name = dict
            .as_dict()
            .and_then(|d| d.get("Name"))
            .and_then(|v| doc.deref(v).ok())
            .and_then(|v| match &*v {
                laminapdf_cos::Object::String(s) => {
                    Some(laminapdf_syntax::text::decode_text_string(&s.bytes))
                }
                _ => None,
            })
            .unwrap_or_else(|| "未命名图层".to_owned());
        let visible = !default_off.iter().any(|v| v == &key);
        lines.push(format!(
            "{}\t{}\t{}",
            key,
            name.replace('\t', " ").replace('\n', " "),
            if visible { "1" } else { "0" }
        ));
    }
    Ok(lines.join("\n"))
}

fn cos_array(doc: &laminapdf_cos::Document, obj: Option<&laminapdf_cos::Object>) -> Vec<laminapdf_cos::Object> {
    let Some(obj) = obj else { return Vec::new() };
    doc.deref(obj)
        .ok()
        .and_then(|resolved| resolved.as_array().map(|items| items.to_vec()))
        .unwrap_or_default()
}

fn cos_dict_entry(doc: &laminapdf_cos::Document, dict: &laminapdf_cos::Dict, key: &str) -> Option<laminapdf_cos::Dict> {
    let obj = dict.get(key)?;
    doc.deref(obj)
        .ok()
        .and_then(|resolved| resolved.as_dict().cloned())
}

fn ocg_ref_from_key(key: &str) -> Result<laminapdf_cos::ObjRef> {
    let mut parts = key.trim().split(':');
    let num = parts
        .next()
        .and_then(|v| v.parse::<u32>().ok())
        .ok_or_else(|| PageLensError::invalid(format!("无效的图层标识：{key}")))?;
    let gen_nr = parts.next().and_then(|v| v.parse::<u16>().ok()).unwrap_or(0);
    Ok(laminapdf_cos::ObjRef::new(num, gen_nr))
}

fn save_cos_doc(doc: &laminapdf_cos::Document) -> Result<Vec<u8>> {
    let options = SaveOptions::new()
        .with_mode(SaveMode::FullRewrite)
        .with_renumber(Renumber::Compact)
        .with_xref(XrefKind::Stream)
        .with_entropy_seed(entropy_seed()?);
    let writer = laminapdf_save::FullWriter::new(doc, options);
    let mut out = Vec::new();
    writer
        .write(&mut out)
        .map_err(|e| PageLensError::operation(format!("保存图层修改失败：{e}")))?;
    Ok(out)
}

fn ocg_tool(bytes: &[u8], parts: &[&str]) -> Result<Vec<u8>> {
    let sub = field(parts, 0).trim();
    let mut doc = laminapdf_cos::Document::open(bytes.to_vec(), laminapdf_cos::OpenOptions::default())
        .map_err(|e| PageLensError::operation(format!("无法打开 PDF：{e}")))?;
    let catalog = doc
        .catalog()
        .map_err(|e| PageLensError::operation(format!("读取目录失败：{e}")))?;
    let root_ref = doc
        .trailer()
        .get("Root")
        .and_then(laminapdf_cos::Object::as_ref)
        .ok_or_else(|| PageLensError::operation("PDF 目录缺少 Root 引用"))?;
    let mut props = catalog
        .get("OCProperties")
        .and_then(|obj| doc.deref(obj).ok())
        .and_then(|resolved| resolved.as_dict().cloned())
        .unwrap_or_default();
    let mut props_dirty = false;

    match sub {
        "add" => {
            let name = field(parts, 1).trim();
            if name.is_empty() {
                return Err(PageLensError::invalid("图层名称不能为空"));
            }
            let mut group = laminapdf_cos::Dict::new();
            group.insert("Type", laminapdf_cos::Object::name("OCG"));
            group.insert(
                "Name",
                laminapdf_cos::Object::String(laminapdf_cos::PdfString::literal(
                    laminapdf_syntax::text::encode_text_string(name),
                )),
            );
            let group_ref = doc
                .edit()
                .create(laminapdf_cos::Object::Dict(group))
                .map_err(|e| PageLensError::operation(format!("创建图层失败：{e}")))?;
            let mut ocgs = cos_array(&doc, props.get("OCGs"));
            ocgs.push(laminapdf_cos::Object::Ref(group_ref));
            props.insert("OCGs", laminapdf_cos::Object::Array(ocgs));
            let mut default_cfg = cos_dict_entry(&doc, &props, "D").unwrap_or_default();
            let mut order = cos_array(&doc, default_cfg.get("Order"));
            order.push(laminapdf_cos::Object::Ref(group_ref));
            default_cfg.insert("Order", laminapdf_cos::Object::Array(order.clone()));
            if default_cfg.get("BaseState").is_none() {
                default_cfg.insert("BaseState", laminapdf_cos::Object::name("ON"));
            }
            let mut on = cos_array(&doc, default_cfg.get("ON"));
            if !on.iter().any(|item| item.as_ref() == Some(group_ref)) {
                on.push(laminapdf_cos::Object::Ref(group_ref));
            }
            default_cfg.insert("ON", laminapdf_cos::Object::Array(on));
            if default_cfg.get("OFF").is_none() {
                default_cfg.insert("OFF", laminapdf_cos::Object::Array(Vec::new()));
            }
            props.insert("D", laminapdf_cos::Object::Dict(default_cfg));
            props_dirty = true;
        }
        "rename" => {
            let group_ref = ocg_ref_from_key(field(parts, 1))?;
            let name = field(parts, 2).trim();
            if name.is_empty() {
                return Err(PageLensError::invalid("图层名称不能为空"));
            }
            let current = doc
                .deref(&laminapdf_cos::Object::Ref(group_ref))
                .map_err(|e| PageLensError::operation(format!("读取图层失败：{e}")))?
                .into_owned();
            let laminapdf_cos::Object::Dict(mut group) = current else {
                return Err(PageLensError::invalid("图层对象无效"));
            };
            group.insert(
                "Name",
                laminapdf_cos::Object::String(laminapdf_cos::PdfString::literal(
                    laminapdf_syntax::text::encode_text_string(name),
                )),
            );
            doc.edit()
                .set(group_ref, laminapdf_cos::Object::Dict(group))
                .map_err(|e| PageLensError::operation(format!("重命名图层失败：{e}")))?;
        }
        "visible" => {
            let group_ref = ocg_ref_from_key(field(parts, 1))?;
            let visible = field(parts, 2) == "1";
            let mut default_cfg = cos_dict_entry(&doc, &props, "D").unwrap_or_default();
            let mut on = cos_array(&doc, default_cfg.get("ON"))
                .into_iter()
                .filter(|item| item.as_ref() != Some(group_ref))
                .collect::<Vec<_>>();
            let mut off = cos_array(&doc, default_cfg.get("OFF"))
                .into_iter()
                .filter(|item| item.as_ref() != Some(group_ref))
                .collect::<Vec<_>>();
            if default_cfg.get("BaseState").is_none() {
                default_cfg.insert("BaseState", laminapdf_cos::Object::name("ON"));
            }
            if visible {
                on.push(laminapdf_cos::Object::Ref(group_ref));
            } else {
                off.push(laminapdf_cos::Object::Ref(group_ref));
            }
            default_cfg.insert("ON", laminapdf_cos::Object::Array(on));
            default_cfg.insert("OFF", laminapdf_cos::Object::Array(off));
            props.insert("D", laminapdf_cos::Object::Dict(default_cfg));
            props_dirty = true;
        }
        "delete" => {
            let group_ref = ocg_ref_from_key(field(parts, 1))?;
            let ocgs = cos_array(&doc, props.get("OCGs"))
                .into_iter()
                .filter(|item| item.as_ref() != Some(group_ref))
                .collect::<Vec<_>>();
            props.insert("OCGs", laminapdf_cos::Object::Array(ocgs.clone()));
            let mut default_cfg = cos_dict_entry(&doc, &props, "D").unwrap_or_default();
            for key in ["Order", "ON", "OFF", "Locked", "RBGroups"] {
                let list = cos_array(&doc, default_cfg.get(key))
                    .into_iter()
                    .filter(|item| item.as_ref() != Some(group_ref))
                    .collect::<Vec<_>>();
                default_cfg.insert(key, laminapdf_cos::Object::Array(list));
            }
            props.insert("D", laminapdf_cos::Object::Dict(default_cfg));
            props_dirty = true;
        }
        "move" => {
            let group_ref = ocg_ref_from_key(field(parts, 1))?;
            let direction = field(parts, 2).trim();
            if direction != "up" && direction != "down" {
                return Err(PageLensError::invalid(format!("不支持的图层移动方向：{direction}")));
            }
            let mut default_cfg = cos_dict_entry(&doc, &props, "D").unwrap_or_default();
            for key in ["Order", "OCGs"] {
                let mut list = if key == "OCGs" {
                    cos_array(&doc, props.get("OCGs"))
                } else {
                    cos_array(&doc, default_cfg.get(key))
                };
                if let Some(index) = list.iter().position(|item| item.as_ref() == Some(group_ref)) {
                    let target = if direction == "up" {
                        index.checked_sub(1)
                    } else {
                        (index + 1 < list.len()).then_some(index + 1)
                    };
                    if let Some(target) = target {
                        list.swap(index, target);
                    }
                }
                if key == "OCGs" {
                    props.insert("OCGs", laminapdf_cos::Object::Array(list));
                } else {
                    default_cfg.insert(key, laminapdf_cos::Object::Array(list));
                }
            }
            props.insert("D", laminapdf_cos::Object::Dict(default_cfg));
            props_dirty = true;
        }
        other => return Err(PageLensError::invalid(format!("不支持的图层操作：{other}"))),
    }

    if props_dirty {
        let mut new_catalog = catalog;
        new_catalog.insert("OCProperties", laminapdf_cos::Object::Dict(props));
        doc.edit()
            .set(root_ref, laminapdf_cos::Object::Dict(new_catalog))
            .map_err(|e| PageLensError::operation(format!("写入图层目录失败：{e}")))?;
    }
    save_cos_doc(&doc)
}

// ---------------------------------------------------------------------------
// Code128 barcode PNG (pure Rust, small self-contained encoder)
// ---------------------------------------------------------------------------

/// ISO/IEC 15417 Code128 pattern widths (bar, space, ..., stop).
const CODE128_PATTERNS: [&[u8]; 107] = [
    &[2, 1, 2, 2, 2, 2], // 0
    &[2, 2, 2, 1, 2, 2],
    &[2, 2, 2, 2, 2, 1],
    &[1, 2, 1, 2, 2, 3],
    &[1, 2, 1, 3, 2, 2],
    &[1, 3, 1, 2, 2, 2], // 5
    &[1, 2, 2, 2, 1, 3],
    &[1, 2, 2, 3, 1, 2],
    &[1, 3, 2, 2, 1, 2],
    &[2, 2, 1, 2, 1, 3],
    &[2, 2, 1, 3, 1, 2], // 10
    &[2, 3, 1, 2, 1, 2],
    &[1, 1, 2, 2, 3, 2],
    &[1, 2, 2, 1, 3, 2],
    &[1, 2, 2, 2, 3, 1],
    &[1, 1, 3, 2, 2, 2], // 15
    &[1, 2, 3, 1, 2, 2],
    &[1, 2, 3, 2, 2, 1],
    &[2, 2, 3, 2, 1, 1],
    &[2, 2, 1, 1, 3, 2],
    &[2, 2, 1, 2, 3, 1], // 20
    &[2, 1, 3, 2, 1, 2],
    &[2, 2, 3, 1, 1, 2],
    &[3, 1, 2, 1, 3, 1],
    &[3, 1, 1, 2, 2, 2],
    &[3, 2, 1, 1, 2, 2], // 25
    &[3, 2, 1, 2, 2, 1],
    &[3, 1, 2, 2, 1, 2],
    &[3, 2, 2, 1, 1, 2],
    &[3, 2, 2, 2, 1, 1],
    &[2, 1, 2, 1, 2, 3], // 30
    &[2, 1, 2, 3, 2, 1],
    &[2, 3, 2, 1, 2, 1],
    &[1, 1, 1, 3, 2, 3],
    &[1, 3, 1, 1, 2, 3],
    &[1, 3, 1, 3, 2, 1], // 35
    &[1, 1, 2, 3, 1, 3],
    &[1, 3, 2, 1, 1, 3],
    &[1, 3, 2, 3, 1, 1],
    &[2, 1, 1, 3, 1, 3],
    &[2, 3, 1, 1, 1, 3], // 40
    &[2, 3, 1, 3, 1, 1],
    &[1, 1, 2, 1, 3, 3],
    &[1, 1, 2, 3, 3, 1],
    &[1, 3, 2, 1, 3, 1],
    &[1, 1, 3, 1, 2, 3], // 45
    &[1, 1, 3, 3, 2, 1],
    &[1, 3, 3, 1, 2, 1],
    &[3, 1, 3, 1, 2, 1],
    &[2, 1, 1, 3, 3, 1],
    &[2, 3, 1, 1, 3, 1], // 50
    &[2, 1, 3, 1, 1, 3],
    &[2, 1, 3, 3, 1, 1],
    &[2, 1, 3, 1, 3, 1],
    &[3, 1, 1, 1, 2, 3],
    &[3, 1, 1, 3, 2, 1], // 55
    &[3, 3, 1, 1, 2, 1],
    &[3, 1, 2, 1, 1, 3],
    &[3, 1, 2, 3, 1, 1],
    &[3, 3, 2, 1, 1, 1],
    &[3, 1, 4, 1, 1, 1], // 60
    &[2, 2, 1, 4, 1, 1],
    &[4, 3, 1, 1, 1, 1],
    &[1, 1, 1, 2, 2, 4],
    &[1, 1, 1, 4, 2, 2],
    &[1, 2, 1, 1, 2, 4], // 65
    &[1, 2, 1, 4, 2, 1],
    &[1, 4, 1, 1, 2, 2],
    &[1, 4, 1, 2, 2, 1],
    &[1, 1, 2, 2, 1, 4],
    &[1, 1, 2, 4, 1, 2], // 70
    &[1, 2, 2, 1, 1, 4],
    &[1, 2, 2, 4, 1, 1],
    &[1, 4, 2, 1, 1, 2],
    &[1, 4, 2, 2, 1, 1],
    &[2, 4, 1, 2, 1, 1], // 75
    &[2, 2, 1, 1, 1, 4],
    &[4, 1, 3, 1, 1, 1],
    &[2, 4, 1, 1, 1, 2],
    &[1, 3, 4, 1, 1, 1],
    &[1, 1, 1, 2, 4, 2], // 80
    &[1, 2, 1, 1, 4, 2],
    &[1, 2, 1, 2, 4, 1],
    &[1, 1, 4, 2, 1, 2],
    &[1, 2, 4, 1, 1, 2],
    &[1, 2, 4, 2, 1, 1], // 85
    &[4, 1, 1, 2, 1, 2],
    &[4, 2, 1, 1, 1, 2],
    &[4, 2, 1, 2, 1, 1],
    &[2, 1, 2, 1, 4, 1],
    &[2, 1, 4, 1, 2, 1], // 90
    &[4, 1, 2, 1, 2, 1],
    &[1, 1, 1, 1, 4, 3],
    &[1, 1, 1, 3, 4, 1],
    &[1, 3, 1, 1, 4, 1],
    &[1, 1, 4, 1, 1, 3], // 95
    &[1, 1, 4, 3, 1, 1],
    &[4, 1, 1, 1, 1, 3],
    &[4, 1, 1, 3, 1, 1],
    &[1, 1, 3, 1, 4, 1],
    &[1, 1, 4, 1, 3, 1], // 100
    &[3, 1, 1, 1, 4, 1],
    &[4, 1, 1, 1, 3, 1],
    &[2, 1, 1, 4, 1, 2],
    &[2, 1, 1, 2, 1, 4],
    &[2, 1, 1, 2, 3, 2], // 105
    &[2, 3, 3, 1, 1, 1, 2], // 106 stop
];

fn code128_png(text: &str, width: u32, height: u32) -> Result<Vec<u8>> {
    let mut values: Vec<u8> = vec![104];
    for ch in text.bytes() {
        if !(32..=126).contains(&ch) {
            return Err(PageLensError::invalid("Code128 仅支持可打印 ASCII 字符"));
        }
        values.push(ch - 32);
    }
    let mut checksum = 104u32;
    for (i, v) in values.iter().skip(1).enumerate() {
        checksum += (*v as u32) * (i as u32 + 1);
    }
    values.push((checksum % 103) as u8);
    values.push(106);
    let total_units: u32 = values
        .iter()
        .map(|v| CODE128_PATTERNS[*v as usize].iter().map(|w| u32::from(*w)).sum::<u32>())
        .sum();
    let module = (width / (total_units + 20)).max(1);
    let quiet = module * 10;
    let actual_width = total_units * module + quiet * 2;
    let actual_height = height.max(32);
    let mut pixels = vec![255u8; (actual_width * actual_height) as usize];
    let margin_y = (actual_height / 10).max(4);
    let bar_top = margin_y;
    let bar_bottom = actual_height.saturating_sub(margin_y).max(bar_top);
    let mut x = quiet;
    for v in values {
        let pattern = CODE128_PATTERNS[v as usize];
        for (idx, w) in pattern.iter().enumerate() {
            let run = u32::from(*w) * module;
            if idx % 2 == 0 {
                for px in x..(x + run).min(actual_width) {
                    for py in bar_top..bar_bottom {
                        pixels[(py * actual_width + px) as usize] = 0;
                    }
                }
            }
            x += run;
        }
    }
    let mut out = Vec::new();
    {
        let mut encoder = png::Encoder::new(&mut out, actual_width, actual_height);
        encoder.set_color(png::ColorType::Grayscale);
        encoder.set_depth(png::BitDepth::Eight);
        let mut writer = encoder
            .write_header()
            .map_err(|e| PageLensError::operation(format!("条码 PNG 头失败：{e}")))?;
        writer
            .write_image_data(&pixels)
            .map_err(|e| PageLensError::operation(format!("条码 PNG 写入失败：{e}")))?;
    }
    Ok(out)
}

#[cfg(test)]
mod code128_tests {
    use super::*;

    #[test]
    fn code128_table_matches_iso_15417() {
        assert_eq!(CODE128_PATTERNS.len(), 107);
        for (index, pattern) in CODE128_PATTERNS.iter().enumerate() {
            let expected_len = if index == 106 { 7 } else { 6 };
            assert_eq!(pattern.len(), expected_len, "pattern {index}");
            let expected_sum = if index == 106 { 13 } else { 11 };
            assert_eq!(pattern.iter().map(|w| u32::from(*w)).sum::<u32>(), expected_sum, "pattern {index}");
            assert!(pattern.iter().all(|w| *w > 0));
        }
    }

    #[test]
    fn code128_encodes_ascii_and_rejects_other_text() {
        let png = code128_png("ABC-2026-001", 420, 120).unwrap();
        assert_eq!(&png[..8], &[137, 80, 78, 71, 13, 10, 26, 10]);
        assert!(code128_png("中文", 420, 120).is_err());
    }
}

// ---------------------------------------------------------------------------
// JNI exports
// ---------------------------------------------------------------------------

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeAdvQuery<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    op: JString<'local>,
    arg: JString<'local>,
) -> jstring {
    let op = match java_string(&mut env, &op) {
        Ok(v) => v,
        Err(e) => { throw_runtime(&mut env, e); return std::ptr::null_mut(); }
    };
    let arg = match java_string(&mut env, &arg) {
        Ok(v) => v,
        Err(e) => { throw_runtime(&mut env, e); return std::ptr::null_mut(); }
    };
    let result = (|| -> Result<String> {
        let bytes = session_bytes(handle)?;
        adv_query_impl(&bytes, &op, &arg)
    })();
    match result {
        Ok(text) => new_java_string(&mut env, &text),
        Err(error) => { throw_runtime(&mut env, error.to_string()); std::ptr::null_mut() }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeAdvTool<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    op: JString<'local>,
    arg: JString<'local>,
) -> jlong {
    let op = match java_string(&mut env, &op) {
        Ok(v) => v,
        Err(e) => { throw_runtime(&mut env, e); return 0; }
    };
    let arg = match java_string(&mut env, &arg) {
        Ok(v) => v,
        Err(e) => { throw_runtime(&mut env, e); return 0; }
    };
    let result = (|| -> Result<Vec<u8>> {
        let bytes = session_bytes(handle)?;
        adv_tool_impl(&bytes, &op, &arg)
    })();
    match result {
        Ok(out) => insert_session(out),
        Err(error) => { throw_runtime(&mut env, error.to_string()); 0 }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeAdvBlob<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    op: JString<'local>,
    arg: JString<'local>,
    data: JByteArray<'local>,
) -> jlong {
    let op = match java_string(&mut env, &op) {
        Ok(v) => v,
        Err(e) => { throw_runtime(&mut env, e); return 0; }
    };
    let arg = match java_string(&mut env, &arg) {
        Ok(v) => v,
        Err(e) => { throw_runtime(&mut env, e); return 0; }
    };
    let data = match env.convert_byte_array(&data) {
        Ok(v) => v,
        Err(e) => { throw_runtime(&mut env, format!("读取字节数组失败：{e}")); return 0; }
    };
    let result = (|| -> Result<Vec<u8>> {
        let bytes = session_bytes(handle)?;
        adv_blob_impl(&bytes, &op, &arg, &data)
    })();
    match result {
        Ok(out) => insert_session(out),
        Err(error) => { throw_runtime(&mut env, error.to_string()); 0 }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeAdvBytes<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    op: JString<'local>,
    arg: JString<'local>,
) -> jbyteArray {
    let op = match java_string(&mut env, &op) {
        Ok(v) => v,
        Err(e) => { throw_runtime(&mut env, e); return std::ptr::null_mut(); }
    };
    let arg = match java_string(&mut env, &arg) {
        Ok(v) => v,
        Err(e) => { throw_runtime(&mut env, e); return std::ptr::null_mut(); }
    };
    let result = (|| -> Result<Vec<u8>> {
        let bytes = session_bytes(handle)?;
        adv_output_impl(&bytes, &op, &arg)
    })();
    match result {
        Ok(out) => byte_array(&mut env, &out),
        Err(error) => { throw_runtime(&mut env, error.to_string()); std::ptr::null_mut() }
    }
}







