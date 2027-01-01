//! 页见 PageLens 文档元数据（M2 内核能力）。
//!
//! 读取与改写 PDF 信息字典中的标题、作者、主题、关键词、创建工具与生成工具；
//! 改写通过整篇重写完成，不保留旧元数据修订。

use laminapdf::{Document, MetadataPatch, Op, OpenOptions, SaveMode, SaveOptions, SetMetadata};
use pagelens_core::{PageLensError, Result, entropy_seed};

/// 文档元数据（字段为空表示文档未填写该项）。
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct DocumentMeta {
    /// 标题。
    pub title: Option<String>,
    /// 作者列表（按原始顺序）。
    pub authors: Vec<String>,
    /// 主题。
    pub subject: Option<String>,
    /// 关键词。
    pub keywords: Option<String>,
    /// 创建该内容的应用。
    pub creator: Option<String>,
    /// 写出该 PDF 的应用。
    pub producer: Option<String>,
}

fn open_document(bytes: &[u8]) -> Result<Document> {
    Document::open_bytes(bytes.to_vec(), OpenOptions::new())
        .map_err(|error| PageLensError::operation(format!("无法打开 PDF：{error}")))
}

/// 读取文档元数据。
pub fn read_metadata(bytes: &[u8]) -> Result<DocumentMeta> {
    let doc = open_document(bytes)?;
    let meta = doc
        .metadata()
        .map_err(|error| PageLensError::operation(format!("读取文档元数据失败：{error}")))?;
    Ok(DocumentMeta {
        title: meta.title,
        authors: meta.authors,
        subject: meta.subject,
        keywords: meta.keywords,
        creator: meta.creator,
        producer: meta.producer,
    })
}

/// 要改写的元数据项：`Some` 表示写入（空字符串等同清空为未填写），`None` 表示保持原值。
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct MetaPatch {
    /// 标题。
    pub title: Option<String>,
    /// 作者列表（空列表清空作者）。
    pub authors: Option<Vec<String>>,
    /// 主题。
    pub subject: Option<String>,
    /// 关键词。
    pub keywords: Option<String>,
    /// 创建该内容的应用。
    pub creator: Option<String>,
}

fn non_empty(value: &str) -> Option<&str> {
    let trimmed = value.trim();
    (!trimmed.is_empty()).then_some(trimmed)
}

/// 按 [MetaPatch] 改写文档元数据并整篇重写；未指定的项保持原值。
pub fn write_metadata(bytes: &[u8], patch: &MetaPatch) -> Result<Vec<u8>> {
    let mut laminapdf_patch = MetadataPatch::new();
    if let Some(title) = &patch.title {
        laminapdf_patch = laminapdf_patch.title(non_empty(title));
    }
    if let Some(authors) = &patch.authors {
        let cleaned: Vec<&str> = authors
            .iter()
            .map(|author| author.trim())
            .filter(|author| !author.is_empty())
            .collect();
        laminapdf_patch = laminapdf_patch.authors(&cleaned);
    }
    if let Some(subject) = &patch.subject {
        laminapdf_patch = laminapdf_patch.subject(non_empty(subject));
    }
    if let Some(keywords) = &patch.keywords {
        laminapdf_patch = laminapdf_patch.keywords(non_empty(keywords));
    }
    if let Some(creator) = &patch.creator {
        laminapdf_patch = laminapdf_patch.creator(non_empty(creator));
    }
    let mut doc = open_document(bytes)?;
    doc.apply(vec![Op::from(SetMetadata::new(laminapdf_patch, None))])
        .map_err(|error| PageLensError::operation(format!("写入文档元数据失败：{error}")))?;
    Ok(doc
        .save(
            &SaveOptions::new()
                .with_mode(SaveMode::FullRewrite)
                .with_entropy_seed(entropy_seed()?),
        )
        .map_err(|error| PageLensError::operation(format!("保存 PDF 失败：{error}")))?
        .bytes)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_pdf() -> Vec<u8> {
        use laminapdf::{BuildOptions, Builder, PageSize, PointPt, Pt, Standard14};
        let mut builder = Builder::new(BuildOptions::new());
        let font = builder.standard_font(Standard14::Helvetica).unwrap();
        let mut page = builder.page(PageSize::A4);
        page.surface()
            .text(
                "meta",
                &font,
                Pt::new(12.0),
                PointPt::from_points(72.0, 72.0),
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
    fn writes_and_reads_back_metadata() {
        let bytes = sample_pdf();
        let updated = write_metadata(
            &bytes,
            &MetaPatch {
                title: Some("季度报告".to_owned()),
                authors: Some(vec!["张三".to_owned(), "  ".to_owned(), "李四".to_owned()]),
                subject: Some("财务".to_owned()),
                keywords: Some("报告, 财务".to_owned()),
                creator: Some("页见 PageLens".to_owned()),
            },
        )
        .unwrap();
        assert!(updated.starts_with(b"%PDF-"));
        let meta = read_metadata(&updated).unwrap();
        assert_eq!(meta.title.as_deref(), Some("季度报告"));
        assert_eq!(meta.authors, vec!["张三".to_owned(), "李四".to_owned()]);
        assert_eq!(meta.subject.as_deref(), Some("财务"));
        assert_eq!(meta.keywords.as_deref(), Some("报告, 财务"));
        assert_eq!(meta.creator.as_deref(), Some("页见 PageLens"));

        let cleared = write_metadata(
            &updated,
            &MetaPatch {
                title: Some(String::new()),
                ..MetaPatch::default()
            },
        )
        .unwrap();
        let meta = read_metadata(&cleared).unwrap();
        assert_eq!(meta.title, None);
        assert_eq!(meta.authors, vec!["张三".to_owned(), "李四".to_owned()]);
    }
}
