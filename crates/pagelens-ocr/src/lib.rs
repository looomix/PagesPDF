//! 页见 PageLens 离线 OCR 层（M0 骨架）。
//!
//! 规划：`ort`（ONNX Runtime）加载 RapidOCR 的检测/方向分类/识别模型，
//! 中文简繁 + 英文随包；输出双层可搜索 PDF。M0 仅固定选项类型与能力边界。

use pagelens_core::{PageLensError, Result};

/// OCR 模型语言。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum OcrLanguage {
    /// 中文简体 + 英文。
    ChineseSimplified,
    /// 中文繁体 + 英文。
    ChineseTraditional,
}

/// OCR 运行时选项。
#[derive(Debug, Clone, PartialEq)]
pub struct OcrOptions {
    /// 识别语言。
    pub language: OcrLanguage,
    /// 送入识别前的渲染 DPI（PRD 建议 300）。
    pub dpi: u32,
    /// 置信度低于该阈值的文本块在 UI 中标记为需校对。
    pub low_confidence_threshold: f32,
}

impl Default for OcrOptions {
    fn default() -> Self {
        Self {
            language: OcrLanguage::ChineseSimplified,
            dpi: 300,
            low_confidence_threshold: 0.6,
        }
    }
}

impl OcrOptions {
    /// 校验选项取值是否在合理范围内。
    pub fn validate(&self) -> Result<()> {
        if !(72..=600).contains(&self.dpi) {
            return Err(PageLensError::invalid(format!(
                "OCR DPI 必须在 72–600 之间，收到：{}",
                self.dpi
            )));
        }
        if !(0.0..=1.0).contains(&self.low_confidence_threshold) {
            return Err(PageLensError::invalid(format!(
                "置信度阈值必须在 0.0–1.0 之间，收到：{}",
                self.low_confidence_threshold
            )));
        }
        Ok(())
    }
}

/// 识别单页图像；M0 尚未接入 ONNX Runtime。
pub fn recognize_page(_image_bytes: &[u8], _options: &OcrOptions) -> Result<String> {
    Err(PageLensError::NotImplemented(
        "离线 OCR（ort + RapidOCR，M3 落地）",
    ))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn default_options_are_valid() {
        assert!(OcrOptions::default().validate().is_ok());
    }

    #[test]
    fn rejects_out_of_range_dpi() {
        let options = OcrOptions {
            dpi: 10,
            ..OcrOptions::default()
        };
        assert!(matches!(
            options.validate(),
            Err(PageLensError::InvalidInput(_))
        ));
    }
}
