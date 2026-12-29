//! 页见 PageLens 文本层。
//!
//! 负责文本提取、搜索与复制视图的归一化。实测发现部分中文 PDF 的
//! `ToUnicode` 映射会给出康熙部首/兼容区字符（如「⾼」而非「高」）；
//! 本层对搜索/复制视图做 NFKC 归一化，并保留原始文本供后续回映射内容流。

use std::ops::Range;

use laminapdf::extract::{ExtractOptions, TextOptions};
use laminapdf::{Document, OpenOptions};
use pagelens_core::{PageLensError, Result};
use unicode_normalization::UnicodeNormalization;

/// 将文本做 NFKC 归一化，用于搜索与复制显示。
///
/// 例如康熙部首「⾼」「⽂」「⽀」会归一化为常用汉字「高」「文」「支」。
pub fn normalize(text: &str) -> String {
    text.nfkc().collect()
}

/// 整篇文本提取结果。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ExtractedDocument {
    /// 文档总页数。
    pub page_count: usize,
    /// 原文（保留 PDF 中 ToUnicode 的原始码位）。
    pub raw_text: String,
    /// 归一化后的文本（用于搜索与复制）。
    pub text: String,
}

/// 提取整篇文档文本，并同时给出原文与归一化文本。
pub fn extract_text(bytes: &[u8]) -> Result<ExtractedDocument> {
    let document = open_document(bytes)?;
    let page_count = document
        .page_count()
        .map_err(|error| PageLensError::operation(format!("读取页数失败：{error}")))?
        as usize;
    let extraction = document
        .extract(&ExtractOptions::new())
        .map_err(|error| PageLensError::operation(format!("文本提取失败：{error}")))?;
    let raw_text = extraction.to_text().text;
    let text = normalize(&raw_text);
    Ok(ExtractedDocument {
        page_count,
        raw_text,
        text,
    })
}

fn open_document(bytes: &[u8]) -> Result<Document> {
    Document::open_bytes(bytes.to_vec(), OpenOptions::new())
        .map_err(|error| PageLensError::operation(format!("无法打开 PDF：{error}")))
}

/// 单页文本提取（归一化视图）。
pub fn page_text(bytes: &[u8], page_index: usize) -> Result<String> {
    let document = open_document(bytes)?;
    let page_count = document
        .page_count()
        .map_err(|error| PageLensError::operation(format!("读取页数失败：{error}")))?
        as usize;
    if page_index >= page_count {
        return Err(PageLensError::invalid(format!(
            "页码超出范围：请求第 {} 页，文档共 {page_count} 页",
            page_index + 1
        )));
    }
    let index =
        u32::try_from(page_index).map_err(|_| PageLensError::invalid("页码超出可处理范围"))?;
    let text = document
        .page_text(index, &TextOptions::new())
        .map_err(|error| PageLensError::operation(format!("文本提取失败：{error}")))?;
    Ok(normalize(&text.lines().join("\n")))
}

/// 单页文本行及其在页面坐标系中的包围盒（pt，左上角原点，y 向下）。
#[derive(Debug, Clone, PartialEq)]
pub struct PageLine {
    /// 归一化后的行文本（空行已剔除）。
    pub text: String,
    /// 行左边界。
    pub x0: f64,
    /// 行上边界。
    pub y0: f64,
    /// 行右边界。
    pub x1: f64,
    /// 行下边界。
    pub y1: f64,
}

impl PageLine {
    /// 行宽。
    pub fn width(&self) -> f64 {
        (self.x1 - self.x0).max(0.0)
    }

    /// 行高。
    pub fn height(&self) -> f64 {
        (self.y1 - self.y0).max(0.0)
    }
}

/// 提取单页文本行与坐标，供选区高亮、批注定位与搜索跳转使用。
pub fn page_lines(bytes: &[u8], page_index: usize) -> Result<Vec<PageLine>> {
    let document = open_document(bytes)?;
    let page_count = document
        .page_count()
        .map_err(|error| PageLensError::operation(format!("读取页数失败：{error}")))?
        as usize;
    if page_index >= page_count {
        return Err(PageLensError::invalid(format!(
            "页码超出范围：请求第 {} 页，文档共 {page_count} 页",
            page_index + 1
        )));
    }
    let index =
        u32::try_from(page_index).map_err(|_| PageLensError::invalid("页码超出可处理范围"))?;
    let page = document
        .page_text(index, &laminapdf::extract::TextOptions::new())
        .map_err(|error| PageLensError::operation(format!("文本行提取失败：{error}")))?;
    Ok(page
        .text_lines()
        .into_iter()
        .filter_map(|line| {
            let text = normalize(&line.text);
            let text = text.trim();
            if text.is_empty() {
                return None;
            }
            let b = line.bounds;
            Some(PageLine {
                text: text.to_owned(),
                x0: b.x0.get(),
                y0: b.y0.get(),
                x1: b.x1.get(),
                y1: b.y1.get(),
            })
        })
        .collect())
}

/// 文档大纲（书签）条目，按阅读顺序展平。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OutlineEntry {
    /// 层级深度（顶层为 0）。
    pub depth: usize,
    /// 标题。
    pub title: String,
    /// 跳转目标页（0 起始）；无页内目标时为 None。
    pub page_index: Option<usize>,
}

/// 读取文档大纲并展平为带层级的列表；无大纲时返回空列表。
pub fn outline(bytes: &[u8]) -> Result<Vec<OutlineEntry>> {
    let document = open_document(bytes)?;
    let nodes = document
        .outline()
        .map_err(|error| PageLensError::operation(format!("读取大纲失败：{error}")))?;
    let mut entries = Vec::new();
    fn walk(nodes: &[laminapdf::OutlineNode], depth: usize, out: &mut Vec<OutlineEntry>) {
        for node in nodes {
            out.push(OutlineEntry {
                depth,
                title: normalize(&node.title),
                page_index: node.target.map(|target| target.page as usize),
            });
            walk(&node.children, depth + 1, out);
        }
    }
    walk(&nodes, 0, &mut entries);
    Ok(entries)
}

/// 搜索命中（页码从 1 开始，符合用户习惯）。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SearchHit {
    /// 1 起始页码。
    pub page: usize,
    /// 归一化文本中的命中上下文摘要。
    pub snippet: String,
    /// 命中在归一化页文本中的字节区间。
    pub range: Range<usize>,
}

/// 在整篇文档中搜索 `query`（对查询词与页面文本都做 NFKC 归一化）。
///
/// 返回每一页的首次命中；空查询返回参数错误。
pub fn search(bytes: &[u8], query: &str) -> Result<Vec<SearchHit>> {
    let needle = normalize(query.trim());
    if needle.is_empty() {
        return Err(PageLensError::invalid("搜索词不能为空"));
    }

    let document = open_document(bytes)?;
    let page_count = document
        .page_count()
        .map_err(|error| PageLensError::operation(format!("读取页数失败：{error}")))?;

    let mut hits = Vec::new();
    for index in 0..page_count {
        let page = document
            .page_text(index, &TextOptions::new())
            .map_err(|error| PageLensError::operation(format!("文本提取失败：{error}")))?;
        let normalized = normalize(&page.lines().join("\n"));
        if let Some(start) = normalized.find(&needle) {
            let end = start + needle.len();
            hits.push(SearchHit {
                page: index as usize + 1,
                snippet: snippet(&normalized, start..end),
                range: start..end,
            });
        }
    }
    Ok(hits)
}

/// 取命中区间前后各若干字符组成摘要，按字符边界安全截断。
fn snippet(text: &str, range: Range<usize>) -> String {
    const BEFORE_CHARS: usize = 16;
    const AFTER_CHARS: usize = 28;

    let start = text[..range.start]
        .char_indices()
        .rev()
        .take(BEFORE_CHARS)
        .last()
        .map_or(range.start, |(index, _)| index);
    let end = text[range.end..]
        .char_indices()
        .take(AFTER_CHARS)
        .last()
        .map_or(range.end, |(index, ch)| range.end + index + ch.len_utf8());

    let mut out = String::new();
    if start < range.start {
        out.push('…');
    }
    out.push_str(&text[start..end]);
    if end < text.len() {
        out.push('…');
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn nfkc_maps_kangxi_radicals_to_common_hanzi() {
        assert_eq!(normalize("⾼⽂⽀"), "高文支");
        assert_eq!(normalize("Hello，ＰＤＦ １２３"), "Hello,PDF 123");
    }

    #[test]
    fn empty_query_is_rejected() {
        let error = search(b"%PDF-broken", "   ").unwrap_err();
        assert!(matches!(error, PageLensError::InvalidInput(_)));
    }

    #[test]
    fn snippet_stays_on_char_boundaries() {
        let text = "前缀文字高亮匹配内容后缀更多文字用于测试摘要截断是否安全";
        let range = text.find("高亮匹配").unwrap();
        let range = range..range + "高亮匹配".len();
        let result = snippet(text, range);
        assert!(result.contains("高亮匹配"));
    }
}
