//! 页见 PageLens 离线 OCR 层。
//!
//! 使用 `ort`（ONNX Runtime）加载 RapidOCR / PP-OCRv4 的检测（DBNet）、方向分类、
//! 识别（CRNN + CTC）三个模型，全程离线运行。支持识别图片与 PDF 页面，
//! 以及生成「原页栅格图 + 不可见文字层」的双层可搜索 PDF。

use std::path::{Path, PathBuf};
use std::sync::OnceLock;

use image::RgbImage;
use image::imageops::{FilterType, crop_imm, resize, rotate180};
use laminapdf::{
    BuildOptions, Builder, Font, Image, PageSize, PointPt, Pt, RectPt, SaveOptions, TextRenderMode,
};
use ort::environment::Environment;
use ort::inputs;
use ort::session::Session;
use ort::session::builder::GraphOptimizationLevel;
use ort::value::Tensor;
use pagelens_core::{PageLensError, Result, entropy_seed};
use pagelens_render::{page_count, render_page_rgba};

/// 检测模型文件名。
pub const DET_MODEL_FILE: &str = "ch_PP-OCRv4_det_infer.onnx";
/// 方向分类模型文件名。
pub const CLS_MODEL_FILE: &str = "ch_ppocr_mobile_v2.0_cls_infer.onnx";
/// 识别模型文件名。
pub const REC_MODEL_FILE: &str = "ch_PP-OCRv4_rec_infer.onnx";
/// 识别字符表文件名（每行一个字符）。
pub const KEYS_FILE: &str = "keys.txt";

const DET_LIMIT_SIDE_LEN: f32 = 736.0;
const DET_MAX_SIDE_LEN: u32 = 2000;
const DET_THRESH: f32 = 0.3;
const DET_BOX_THRESH: f32 = 0.5;
const DET_UNCLIP_RATIO: f32 = 1.6;
const DET_MAX_CANDIDATES: usize = 1000;
const CLS_HEIGHT: u32 = 48;
const CLS_WIDTH: u32 = 192;
const CLS_THRESHOLD: f32 = 0.9;
const REC_HEIGHT: u32 = 48;
const REC_MIN_WIDTH: u32 = 320;
/// 识别模型输出类别数：blank(0) + 6623 个字典字符 + 空格(6624)。
const REC_CLASS_COUNT: usize = 6625;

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
    /// 识别语言（当前模型为简繁通用中英模型，保留该字段用于界面展示与后续扩展）。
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

/// 识别出的一行文字及其在图像中的像素包围盒（左上角原点）。
#[derive(Debug, Clone, PartialEq)]
pub struct OcrLine {
    /// 识别文本。
    pub text: String,
    /// 平均置信度（0–1）。
    pub confidence: f32,
    /// 左边界（像素）。
    pub x0: f32,
    /// 上边界（像素）。
    pub y0: f32,
    /// 右边界（像素）。
    pub x1: f32,
    /// 下边界（像素）。
    pub y1: f32,
}

impl OcrLine {
    /// 是否为低置信度行（需要人工校对）。
    pub fn is_low_confidence(&self, options: &OcrOptions) -> bool {
        self.confidence < options.low_confidence_threshold
    }
}

/// OCR 校对后的文字修改：把指定页中第 `line_index` 行（0 起始，按识别结果顺序）的文字替换为 `text`。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OcrLineEdit {
    /// 页索引（0 起始）。
    pub page_index: usize,
    /// 行索引（0 起始，对应 `OcrPageResult.lines` 的顺序）。
    pub line_index: usize,
    /// 校对后的文字；空字符串表示该行不写入文字层。
    pub text: String,
}

/// 单页识别结果。
#[derive(Debug, Clone, PartialEq)]
pub struct OcrPageResult {
    /// 页索引（0 起始）。
    pub page_index: usize,
    /// 识别所用图像宽度（像素）。
    pub width: u32,
    /// 识别所用图像高度（像素）。
    pub height: u32,
    /// 识别出的文本行，按阅读顺序排列。
    pub lines: Vec<OcrLine>,
}

impl OcrPageResult {
    /// 按阅读顺序拼接的纯文本（每行一条）。
    pub fn text(&self) -> String {
        self.lines
            .iter()
            .map(|line| line.text.as_str())
            .collect::<Vec<_>>()
            .join("\n")
    }
}

/// 离线 OCR 引擎（持有三个 ONNX 会话与字符表）。
pub struct OcrEngine {
    det: Session,
    cls: Session,
    rec: Session,
    keys: Vec<String>,
}

static ENVIRONMENT: OnceLock<Environment> = OnceLock::new();

fn shared_environment() -> Result<Environment> {
    if let Some(environment) = ENVIRONMENT.get() {
        return Ok(environment.clone());
    }
    let built = ort::init()
        .with_name("pagelens-ocr")
        .with_telemetry(false)
        .build()
        .map_err(|error| PageLensError::operation(format!("ONNX Runtime 初始化失败：{error}")))?;
    let _ = ENVIRONMENT.set(built.clone());
    ENVIRONMENT
        .get()
        .cloned()
        .ok_or_else(|| PageLensError::operation("ONNX Runtime 初始化失败：无法保存全局环境"))
}

fn load_session(environment: &Environment, path: &Path) -> Result<Session> {
    if !path.is_file() {
        return Err(PageLensError::invalid(format!(
            "OCR 模型文件不存在：{}（请先运行 scripts/fetch-ocr-models.py 获取模型）",
            path.display()
        )));
    }
    let mut builder = Session::builder(environment)
        .map_err(|error| PageLensError::operation(format!("创建 OCR 会话失败：{error}")))?
        .with_optimization_level(GraphOptimizationLevel::Level3)
        .unwrap_or_else(|error| error.recover())
        .with_intra_threads(2)
        .unwrap_or_else(|error| error.recover());
    builder.commit_from_file(path).map_err(|error| {
        PageLensError::operation(format!("加载 OCR 模型失败（{}）：{error}", path.display()))
    })
}

/// 默认模型目录：环境变量 `PAGELENS_OCR_MODELS`，否则源码内的 `models/` 目录。
static MODEL_DIR_OVERRIDE: std::sync::OnceLock<std::sync::RwLock<Option<PathBuf>>> =
    std::sync::OnceLock::new();

/// 设置运行时 OCR 模型目录（供 FFI / 移动端把随包模型解压到应用目录后指定）；传 `None` 清除。
pub fn set_model_dir(dir: Option<PathBuf>) {
    let lock = MODEL_DIR_OVERRIDE.get_or_init(|| std::sync::RwLock::new(None));
    if let Ok(mut slot) = lock.write() {
        *slot = dir;
    }
}

pub fn default_model_dir() -> PathBuf {
    if let Some(dir) = std::env::var_os("PAGELENS_OCR_MODELS") {
        return PathBuf::from(dir);
    }
    if let Some(dir) = MODEL_DIR_OVERRIDE
        .get()
        .and_then(|lock| lock.read().ok().and_then(|slot| slot.clone()))
    {
        return dir;
    }
    let mut candidates = Vec::new();
    if let Ok(exe) = std::env::current_exe()
        && let Some(dir) = exe.parent()
    {
        candidates.push(dir.join("models"));
        candidates.push(dir.join("ocr-models"));
        candidates.push(dir.join("resources").join("models"));
        candidates.push(dir.join("lib").join("models"));
    }
    candidates.push(PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("models"));
    if let Ok(cwd) = std::env::current_dir() {
        candidates.push(cwd.join("models"));
        candidates.push(cwd.join("crates").join("pagelens-ocr").join("models"));
    }
    candidates
        .iter()
        .find(|dir| dir.join(REC_MODEL_FILE).is_file())
        .cloned()
        .unwrap_or_else(|| candidates.into_iter().next().unwrap_or_default())
}

impl OcrEngine {
    /// 从指定目录加载模型（需要 `ch_PP-OCRv4_det_infer.onnx`、`ch_ppocr_mobile_v2.0_cls_infer.onnx`、
    /// `ch_PP-OCRv4_rec_infer.onnx` 与 `keys.txt`）。
    pub fn from_dir(dir: &Path) -> Result<Self> {
        let environment = shared_environment()?;
        let det = load_session(&environment, &dir.join(DET_MODEL_FILE))?;
        let cls = load_session(&environment, &dir.join(CLS_MODEL_FILE))?;
        let rec = load_session(&environment, &dir.join(REC_MODEL_FILE))?;
        let keys_path = dir.join(KEYS_FILE);
        let keys_text = std::fs::read_to_string(&keys_path)
            .map_err(|error| PageLensError::io(&keys_path, error))?;
        let keys: Vec<String> = keys_text
            .lines()
            .map(|line| line.trim_end_matches('\r').to_owned())
            .filter(|line| !line.is_empty())
            .collect();
        if keys.len() + 2 != REC_CLASS_COUNT {
            return Err(PageLensError::operation(format!(
                "OCR 字符表数量异常：期望 {} 个字符，实际 {} 个",
                REC_CLASS_COUNT - 2,
                keys.len()
            )));
        }
        Ok(Self {
            det,
            cls,
            rec,
            keys,
        })
    }

    /// 从默认模型目录加载引擎。
    pub fn from_default_dir() -> Result<Self> {
        Self::from_dir(&default_model_dir())
    }

    /// 识别一整张图片（JPEG / PNG 等由 `image` 解码的格式）中的文字。
    pub fn recognize_image(
        &mut self,
        image_bytes: &[u8],
        options: &OcrOptions,
    ) -> Result<OcrPageResult> {
        options.validate()?;
        let decoded = image::load_from_memory(image_bytes)
            .map_err(|error| PageLensError::operation(format!("OCR 图片解码失败：{error}")))?
            .to_rgb8();
        let (width, height) = decoded.dimensions();
        let lines = self.recognize_rgb(&decoded, options)?;
        Ok(OcrPageResult {
            page_index: 0,
            width,
            height,
            lines,
        })
    }

    /// 渲染并识别 PDF 的指定页（0 起始）。
    pub fn recognize_pdf_page(
        &mut self,
        pdf: &[u8],
        page_index: usize,
        options: &OcrOptions,
    ) -> Result<OcrPageResult> {
        options.validate()?;
        let total = page_count(pdf)?;
        if page_index >= total {
            return Err(PageLensError::invalid(format!(
                "OCR 页码越界：请求第 {} 页，文档共 {total} 页",
                page_index + 1
            )));
        }
        let scale = options.dpi as f32 / 72.0;
        let rendered = render_page_rgba(pdf, page_index, scale)?;
        let rgb = rgba_to_rgb(&rendered.rgba, rendered.width, rendered.height)?;
        let lines = self.recognize_rgb(&rgb, options)?;
        Ok(OcrPageResult {
            page_index,
            width: rendered.width,
            height: rendered.height,
            lines,
        })
    }

    /// 批量识别 PDF 的多页；`pages` 为空表示识别全部页面。
    pub fn recognize_pdf(
        &mut self,
        pdf: &[u8],
        pages: &[usize],
        options: &OcrOptions,
    ) -> Result<Vec<OcrPageResult>> {
        options.validate()?;
        let total = page_count(pdf)?;
        let indices: Vec<usize> = if pages.is_empty() {
            (0..total).collect()
        } else {
            pages.to_vec()
        };
        let mut results = Vec::with_capacity(indices.len());
        for page_index in indices {
            results.push(self.recognize_pdf_page(pdf, page_index, options)?);
        }
        Ok(results)
    }

    /// 生成双层可搜索 PDF：每页以 JPEG 栅格图保留原样外观，并叠加识别出的不可见文字层。
    ///
    /// `font_bytes` 为用于文字层嵌入的字体文件（需支持中文，如思源黑体 / Noto Sans CJK）；
    /// 文字层仅用于搜索与复制，不改变页面外观。`pages` 为空表示处理全部页面。
    pub fn make_searchable_pdf(
        &mut self,
        pdf: &[u8],
        pages: &[usize],
        options: &OcrOptions,
        jpeg_quality: u8,
        font_bytes: &[u8],
    ) -> Result<Vec<u8>> {
        self.make_searchable_pdf_with_edits(pdf, pages, options, jpeg_quality, font_bytes, &[])
    }

    /// 与 [`Self::make_searchable_pdf`] 相同，但可按校对结果替换指定行的文字后再写入不可见文字层。
    pub fn make_searchable_pdf_with_edits(
        &mut self,
        pdf: &[u8],
        pages: &[usize],
        options: &OcrOptions,
        jpeg_quality: u8,
        font_bytes: &[u8],
        edits: &[OcrLineEdit],
    ) -> Result<Vec<u8>> {
        options.validate()?;
        let quality = jpeg_quality.clamp(1, 100);
        let document = laminapdf::Document::open_bytes(pdf.to_vec(), laminapdf::OpenOptions::new())
            .map_err(|error| PageLensError::operation(format!("无法打开 PDF：{error}")))?;
        let page_infos = document
            .page_infos()
            .map_err(|error| PageLensError::operation(format!("读取页面信息失败：{error}")))?;
        let total = page_infos.len();
        if total == 0 {
            return Err(PageLensError::invalid("文档没有页面"));
        }
        let selected: Vec<bool> = if pages.is_empty() {
            vec![true; total]
        } else {
            let mut flags = vec![false; total];
            for &page_index in pages {
                if page_index >= total {
                    return Err(PageLensError::invalid(format!(
                        "OCR 页码越界：请求第 {} 页，文档共 {total} 页",
                        page_index + 1
                    )));
                }
                flags[page_index] = true;
            }
            flags
        };
        let font = Font::from_bytes(font_bytes.to_vec()).map_err(|error| {
            PageLensError::operation(format!("加载 OCR 文字层字体失败：{error}"))
        })?;
        let mut builder = Builder::new(BuildOptions::new());
        let font_handle = builder.font(font).map_err(|error| {
            PageLensError::operation(format!("嵌入 OCR 文字层字体失败：{error}"))
        })?;
        let scale = options.dpi as f32 / 72.0;
        for (page_index, info) in page_infos.iter().enumerate() {
            let width_pt = info.width;
            let height_pt = info.height;
            if !selected[page_index] {
                // 未选中的页面仍保留原页（以栅格图保持外观不变）。
                let rendered = render_page_rgba(pdf, page_index, scale)?;
                let rgb = rgba_to_rgb(&rendered.rgba, rendered.width, rendered.height)?;
                let jpeg = encode_jpeg(&rgb, quality)?;
                let image = Image::jpeg(jpeg).map_err(|error| {
                    PageLensError::operation(format!("封装页面图像失败：{error}"))
                })?;
                let mut page = builder.page(PageSize::new(Pt::new(width_pt), Pt::new(height_pt)));
                page.surface()
                    .image(&image, RectPt::from_points(0.0, 0.0, width_pt, height_pt));
                page.finish()
                    .map_err(|error| PageLensError::operation(format!("写入页面失败：{error}")))?;
                continue;
            }
            let rendered = render_page_rgba(pdf, page_index, scale)?;
            let img_w = rendered.width;
            let img_h = rendered.height;
            let rgb = rgba_to_rgb(&rendered.rgba, img_w, img_h)?;
            let mut lines = self.recognize_rgb(&rgb, options)?;
            for edit in edits.iter().filter(|edit| edit.page_index == page_index) {
                if let Some(line) = lines.get_mut(edit.line_index) {
                    line.text = edit.text.clone();
                }
            }
            let jpeg = encode_jpeg(&rgb, quality)?;
            let image = Image::jpeg(jpeg)
                .map_err(|error| PageLensError::operation(format!("封装页面图像失败：{error}")))?;
            let mut page = builder.page(PageSize::new(Pt::new(width_pt), Pt::new(height_pt)));
            let surface = page.surface();
            surface.image(&image, RectPt::from_points(0.0, 0.0, width_pt, height_pt));
            let sx = width_pt / f64::from(img_w);
            let sy = height_pt / f64::from(img_h);
            for line in &lines {
                let text = line.text.trim();
                if text.is_empty() {
                    continue;
                }
                let x = f64::from(line.x0) * sx;
                let baseline = f64::from(line.y1) * sy;
                let size = (f64::from(line.y1 - line.y0) * sy).max(1.0);
                let Ok(run) = surface.text(
                    text,
                    &font_handle,
                    Pt::new(size),
                    PointPt::from_points(x, baseline),
                ) else {
                    // 字体缺字时跳过该行，不影响其余文字层与页面外观。
                    continue;
                };
                run.render_mode(TextRenderMode::Invisible);
            }
            page.finish()
                .map_err(|error| PageLensError::operation(format!("写入页面失败：{error}")))?;
        }
        let mut finished = builder
            .finish()
            .map_err(|error| PageLensError::operation(format!("生成可搜索 PDF 失败：{error}")))?;
        let saved = finished
            .save(&SaveOptions::new().with_entropy_seed(entropy_seed()?))
            .map_err(|error| PageLensError::operation(format!("保存可搜索 PDF 失败：{error}")))?;
        Ok(saved.bytes)
    }

    fn recognize_rgb(&mut self, rgb: &RgbImage, _options: &OcrOptions) -> Result<Vec<OcrLine>> {
        let (orig_w, orig_h) = rgb.dimensions();
        if orig_w == 0 || orig_h == 0 {
            return Ok(Vec::new());
        }
        let (work, work_scale) = downscale_for_det(rgb);
        let (work_w, work_h) = work.dimensions();
        let boxes = self.detect_boxes(&work)?;
        let mut lines = Vec::new();
        for (x0, y0, x1, y1) in boxes {
            let cx0 = x0.clamp(0.0, work_w as f32) as u32;
            let cy0 = y0.clamp(0.0, work_h as f32) as u32;
            let cx1 = (x1.clamp(0.0, work_w as f32).ceil() as u32).max(cx0 + 1);
            let cy1 = (y1.clamp(0.0, work_h as f32).ceil() as u32).max(cy0 + 1);
            let cx1 = cx1.min(work_w);
            let cy1 = cy1.min(work_h);
            if cx1 <= cx0 + 1 || cy1 <= cy0 + 1 {
                continue;
            }
            let crop = crop_imm(&work, cx0, cy0, cx1 - cx0, cy1 - cy0).to_image();
            let crop = if self.should_rotate_180(&crop)? {
                rotate180(&crop)
            } else {
                crop
            };
            let (text, confidence) = self.recognize_crop(&crop)?;
            if text.trim().is_empty() {
                continue;
            }
            let inv = 1.0 / work_scale;
            lines.push(OcrLine {
                text,
                confidence,
                x0: x0 * inv,
                y0: y0 * inv,
                x1: x1 * inv,
                y1: y1 * inv,
            });
        }
        // 按阅读顺序排序：先按纵向行簇，再按横向位置。
        lines.sort_by(|a, b| {
            let ha = (a.y1 - a.y0).max(8.0);
            let hb = (b.y1 - b.y0).max(8.0);
            let row_height = ha.max(hb);
            let key_a = (((a.y0 + a.y1) * 0.5 / row_height) * 2.0).round() as i64;
            let key_b = (((b.y0 + b.y1) * 0.5 / row_height) * 2.0).round() as i64;
            key_a
                .cmp(&key_b)
                .then_with(|| a.x0.partial_cmp(&b.x0).unwrap_or(std::cmp::Ordering::Equal))
        });
        Ok(lines)
    }

    fn detect_boxes(&mut self, work: &RgbImage) -> Result<Vec<(f32, f32, f32, f32)>> {
        let (work_w, work_h) = work.dimensions();
        let (det_w, det_h) = det_input_dimensions(work_w, work_h);
        let resized = resize(work, det_w, det_h, FilterType::Triangle);
        let input = normalized_chw(&resized, 0.5, 0.5);
        let tensor = Tensor::from_array((vec![1i64, 3, i64::from(det_h), i64::from(det_w)], input))
            .map_err(|error| PageLensError::operation(format!("构造检测输入失败：{error}")))?;
        let outputs = self
            .det
            .run(inputs!["x" => tensor])
            .map_err(|error| PageLensError::operation(format!("OCR 文本检测推理失败：{error}")))?;
        let (shape, data) = outputs[0]
            .try_extract_tensor::<f32>()
            .map_err(|error| PageLensError::operation(format!("读取检测结果失败：{error}")))?;
        let map_h = shape[2] as usize;
        let map_w = shape[3] as usize;
        if map_h == 0 || map_w == 0 || data.len() < map_h * map_w {
            return Ok(Vec::new());
        }
        let map = &data[data.len() - map_h * map_w..];
        let boxes = boxes_from_probability_map(map, map_w, map_h, det_w, det_h);
        let sx = work_w as f32 / map_w as f32;
        let sy = work_h as f32 / map_h as f32;
        Ok(boxes
            .into_iter()
            .map(|b| (b.x0 * sx, b.y0 * sy, b.x1 * sx, b.y1 * sy))
            .collect())
    }

    fn should_rotate_180(&mut self, crop: &RgbImage) -> Result<bool> {
        let (w, h) = crop.dimensions();
        if w == 0 || h == 0 {
            return Ok(false);
        }
        let ratio = w as f32 / h as f32;
        let resized_w = ((CLS_HEIGHT as f32 * ratio).ceil() as u32).clamp(1, CLS_WIDTH);
        let resized = resize(crop, resized_w, CLS_HEIGHT, FilterType::Triangle);
        let mut input = vec![0f32; 3 * CLS_HEIGHT as usize * CLS_WIDTH as usize];
        let hw = CLS_WIDTH as usize;
        let stride_h = CLS_HEIGHT as usize;
        for y in 0..stride_h {
            for x in 0..resized_w as usize {
                let pixel = resized.get_pixel(x as u32, y as u32);
                let offset = y * hw + x;
                input[offset] = (f32::from(pixel[2]) / 127.5) - 1.0;
                input[stride_h * hw + offset] = (f32::from(pixel[1]) / 127.5) - 1.0;
                input[2 * stride_h * hw + offset] = (f32::from(pixel[0]) / 127.5) - 1.0;
            }
        }
        let tensor = Tensor::from_array((
            vec![1i64, 3, i64::from(CLS_HEIGHT), i64::from(CLS_WIDTH)],
            input,
        ))
        .map_err(|error| PageLensError::operation(format!("构造方向分类输入失败：{error}")))?;
        let outputs = self
            .cls
            .run(inputs!["x" => tensor])
            .map_err(|error| PageLensError::operation(format!("OCR 方向分类推理失败：{error}")))?;
        let (_, probs) = outputs[0]
            .try_extract_tensor::<f32>()
            .map_err(|error| PageLensError::operation(format!("读取方向分类结果失败：{error}")))?;
        if probs.len() < 2 {
            return Ok(false);
        }
        Ok(probs[1] > CLS_THRESHOLD && probs[1] > probs[0])
    }

    fn recognize_crop(&mut self, crop: &RgbImage) -> Result<(String, f32)> {
        let (w, h) = crop.dimensions();
        if w == 0 || h == 0 {
            return Ok((String::new(), 0.0));
        }
        let ratio = w as f32 / h as f32;
        let max_wh_ratio = ratio.max(REC_MIN_WIDTH as f32 / REC_HEIGHT as f32);
        let target_w = (REC_HEIGHT as f32 * max_wh_ratio).ceil() as u32;
        let resized_w = ((REC_HEIGHT as f32 * ratio).ceil() as u32).clamp(1, target_w);
        let resized = resize(crop, resized_w, REC_HEIGHT, FilterType::Triangle);
        let hw = target_w as usize;
        let stride_h = REC_HEIGHT as usize;
        let mut input = vec![0f32; 3 * stride_h * hw];
        for y in 0..stride_h {
            for x in 0..resized_w as usize {
                let pixel = resized.get_pixel(x as u32, y as u32);
                let offset = y * hw + x;
                input[offset] = (f32::from(pixel[2]) / 127.5) - 1.0;
                input[stride_h * hw + offset] = (f32::from(pixel[1]) / 127.5) - 1.0;
                input[2 * stride_h * hw + offset] = (f32::from(pixel[0]) / 127.5) - 1.0;
            }
        }
        let tensor = Tensor::from_array((
            vec![1i64, 3, i64::from(REC_HEIGHT), i64::from(target_w)],
            input,
        ))
        .map_err(|error| PageLensError::operation(format!("构造识别输入失败：{error}")))?;
        let outputs = self
            .rec
            .run(inputs!["x" => tensor])
            .map_err(|error| PageLensError::operation(format!("OCR 文字识别推理失败：{error}")))?;
        let (shape, probs) = outputs[0]
            .try_extract_tensor::<f32>()
            .map_err(|error| PageLensError::operation(format!("读取识别结果失败：{error}")))?;
        let steps = shape[1] as usize;
        let classes = shape[2] as usize;
        if classes != REC_CLASS_COUNT || probs.len() < steps * classes {
            return Err(PageLensError::operation(format!(
                "OCR 识别输出维度异常：{steps} × {classes}"
            )));
        }
        Ok(ctc_decode(probs, steps, classes, &self.keys))
    }
}

struct DetBox {
    x0: f32,
    y0: f32,
    x1: f32,
    y1: f32,
}

fn rgba_to_rgb(rgba: &[u8], width: u32, height: u32) -> Result<RgbImage> {
    let expected = width as usize * height as usize * 4;
    if rgba.len() != expected {
        return Err(PageLensError::operation("渲染结果像素长度异常"));
    }
    let mut out = Vec::with_capacity(width as usize * height as usize * 3);
    for pixel in rgba.as_chunks::<4>().0 {
        out.extend_from_slice(&pixel[..3]);
    }
    RgbImage::from_raw(width, height, out)
        .ok_or_else(|| PageLensError::operation("构造 RGB 图像失败"))
}

fn encode_jpeg(image: &RgbImage, quality: u8) -> Result<Vec<u8>> {
    let (width, height) = image.dimensions();
    let width16 = u16::try_from(width)
        .map_err(|_| PageLensError::invalid(format!("图像像素宽度过大：{width}")))?;
    let height16 = u16::try_from(height)
        .map_err(|_| PageLensError::invalid(format!("图像像素高度过大：{height}")))?;
    let mut jpeg = Vec::new();
    let mut encoder = jpeg_encoder::Encoder::new(&mut jpeg, quality);
    encoder.set_optimized_huffman_tables(true);
    encoder
        .encode(
            image.as_raw(),
            width16,
            height16,
            jpeg_encoder::ColorType::Rgb,
        )
        .map_err(|error| PageLensError::operation(format!("JPEG 编码失败：{error}")))?;
    Ok(jpeg)
}

fn downscale_for_det(image: &RgbImage) -> (RgbImage, f32) {
    let (w, h) = image.dimensions();
    let max_side = w.max(h);
    if max_side <= DET_MAX_SIDE_LEN {
        return (image.clone(), 1.0);
    }
    let scale = DET_MAX_SIDE_LEN as f32 / max_side as f32;
    let new_w = ((w as f32 * scale).round() as u32).max(1);
    let new_h = ((h as f32 * scale).round() as u32).max(1);
    (resize(image, new_w, new_h, FilterType::Triangle), scale)
}

fn det_input_dimensions(width: u32, height: u32) -> (u32, u32) {
    let min_side = width.min(height) as f32;
    let ratio = if min_side < DET_LIMIT_SIDE_LEN && min_side > 0.0 {
        DET_LIMIT_SIDE_LEN / min_side
    } else {
        1.0
    };
    let snap = |value: f32| -> u32 {
        let rounded = ((value / 32.0).round() as u32) * 32;
        rounded.max(32)
    };
    (snap(width as f32 * ratio), snap(height as f32 * ratio))
}

/// 按 `(pixel / 255 - mean) / std` 归一化并排成 NCHW（BGR 通道顺序，与 PP-OCR 训练一致）。
fn normalized_chw(image: &RgbImage, mean: f32, std: f32) -> Vec<f32> {
    let (w, h) = image.dimensions();
    let count = (w * h) as usize;
    let mut out = vec![0f32; 3 * count];
    for (index, pixel) in image.pixels().enumerate() {
        out[index] = (f32::from(pixel[2]) / 255.0 - mean) / std;
        out[count + index] = (f32::from(pixel[1]) / 255.0 - mean) / std;
        out[2 * count + index] = (f32::from(pixel[0]) / 255.0 - mean) / std;
    }
    out
}

fn boxes_from_probability_map(
    map: &[f32],
    map_w: usize,
    map_h: usize,
    det_w: u32,
    det_h: u32,
) -> Vec<DetBox> {
    let mut mask: Vec<bool> = map.iter().map(|&value| value > DET_THRESH).collect();
    let mut boxes = Vec::new();
    let mut stack: Vec<usize> = Vec::new();
    for start_y in 0..map_h {
        for start_x in 0..map_w {
            let start = start_y * map_w + start_x;
            if !mask[start] {
                continue;
            }
            mask[start] = false;
            stack.clear();
            stack.push(start);
            let mut min_x = start_x;
            let mut max_x = start_x;
            let mut min_y = start_y;
            let mut max_y = start_y;
            let mut count = 0usize;
            while let Some(current) = stack.pop() {
                let cy = current / map_w;
                let cx = current % map_w;
                count += 1;
                min_x = min_x.min(cx);
                max_x = max_x.max(cx);
                min_y = min_y.min(cy);
                max_y = max_y.max(cy);
                let neighbors = [
                    (cx.wrapping_sub(1), cy.wrapping_sub(1)),
                    (cx, cy.wrapping_sub(1)),
                    (cx + 1, cy.wrapping_sub(1)),
                    (cx.wrapping_sub(1), cy),
                    (cx + 1, cy),
                    (cx.wrapping_sub(1), cy + 1),
                    (cx, cy + 1),
                    (cx + 1, cy + 1),
                ];
                for (nx, ny) in neighbors {
                    if nx >= map_w || ny >= map_h {
                        continue;
                    }
                    let index = ny * map_w + nx;
                    if mask[index] {
                        mask[index] = false;
                        stack.push(index);
                    }
                }
            }
            if count < 4 {
                continue;
            }
            let bw = (max_x - min_x + 1) as f32;
            let bh = (max_y - min_y + 1) as f32;
            if bw.min(bh) < 3.0 {
                continue;
            }
            // 框内平均概率作为置信度（对应 RapidOCR 的 fast score）。
            let mut sum = 0f32;
            let mut total = 0usize;
            for y in min_y..=max_y {
                let row = y * map_w;
                for x in min_x..=max_x {
                    sum += map[row + x];
                    total += 1;
                }
            }
            let score = if total > 0 { sum / total as f32 } else { 0.0 };
            if score < DET_BOX_THRESH {
                continue;
            }
            // unclip：按面积与周长比外扩。
            let perimeter = 2.0 * (bw + bh);
            let distance = bw * bh * DET_UNCLIP_RATIO / perimeter.max(1.0);
            let x0 = (min_x as f32 - distance).clamp(0.0, map_w as f32);
            let y0 = (min_y as f32 - distance).clamp(0.0, map_h as f32);
            let x1 = (max_x as f32 + 1.0 + distance).clamp(0.0, map_w as f32);
            let y1 = (max_y as f32 + 1.0 + distance).clamp(0.0, map_h as f32);
            if (x1 - x0).min(y1 - y0) < 5.0 {
                continue;
            }
            let sx = det_w as f32 / map_w as f32;
            let sy = det_h as f32 / map_h as f32;
            boxes.push(DetBox {
                x0: x0 * sx,
                y0: y0 * sy,
                x1: x1 * sx,
                y1: y1 * sy,
            });
            if boxes.len() >= DET_MAX_CANDIDATES {
                return boxes;
            }
        }
    }
    boxes
}

fn ctc_decode(probs: &[f32], steps: usize, classes: usize, keys: &[String]) -> (String, f32) {
    let mut text = String::new();
    let mut confidences = Vec::new();
    let mut previous = 0usize;
    for step in 0..steps {
        let row = &probs[step * classes..(step + 1) * classes];
        let mut best_index = 0usize;
        let mut best_value = f32::NEG_INFINITY;
        for (index, &value) in row.iter().enumerate() {
            if value > best_value {
                best_value = value;
                best_index = index;
            }
        }
        if best_index != 0 && best_index != previous {
            if best_index == REC_CLASS_COUNT - 1 {
                text.push(' ');
            } else if let Some(character) = keys.get(best_index - 1) {
                text.push_str(character);
            }
            confidences.push(best_value);
        }
        previous = best_index;
    }
    let confidence = if confidences.is_empty() {
        0.0
    } else {
        confidences.iter().sum::<f32>() / confidences.len() as f32
    };
    (text, confidence)
}

/// 识别单张图片字节并返回拼接后的纯文本（便捷入口，逐行以换行分隔）。
pub fn recognize_page(image_bytes: &[u8], options: &OcrOptions) -> Result<String> {
    options.validate()?;
    let mut engine = OcrEngine::from_default_dir()?;
    Ok(engine.recognize_image(image_bytes, options)?.text())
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

    #[test]
    fn det_dimensions_follow_rapidocr_rules() {
        // 短边不足 736 时放大到短边 736 并对齐 32 的倍数。
        let (w, h) = det_input_dimensions(450, 180);
        assert_eq!(h % 32, 0);
        assert_eq!(w % 32, 0);
        assert!(h >= 736);
        // 大图保持原比例对齐。
        let (w, h) = det_input_dimensions(2480, 3508);
        assert!(w.abs_diff(2464) <= 32 && h.abs_diff(3508) <= 32);
        assert_eq!(w % 32, 0);
    }

    #[test]
    fn ctc_decode_removes_blank_and_repeats() {
        let keys: Vec<String> = ["a", "b", "c"].iter().map(|s| s.to_string()).collect();
        // classes = 1 + 3 + 1 = 5
        let classes = 5usize;
        let steps = 5usize;
        let mut probs = vec![0f32; steps * classes];
        // 序列: blank, a, a, b, blank → "ab"
        let sequence = [0usize, 1, 1, 2, 0];
        for (step, &index) in sequence.iter().enumerate() {
            probs[step * classes + index] = 0.9;
        }
        let (text, confidence) = ctc_decode(&probs, steps, classes, &keys);
        assert_eq!(text, "ab");
        assert!((confidence - 0.9).abs() < 1e-4);
    }

    #[test]
    fn ocr_recognizes_pdf_page_and_builds_searchable_pdf() {
        let model_dir = default_model_dir();
        if !model_dir.join(DET_MODEL_FILE).is_file() {
            eprintln!(
                "跳过 OCR 集成测试：未找到模型目录 {}（运行 scripts/fetch-ocr-models.py）",
                model_dir.display()
            );
            return;
        }
        let mut engine = OcrEngine::from_dir(&model_dir).expect("加载 OCR 模型");
        let pdf = pdf_with_heading("HELLO PAGELENS");
        let options = OcrOptions {
            dpi: 150,
            ..OcrOptions::default()
        };
        let result = engine
            .recognize_pdf_page(&pdf, 0, &options)
            .expect("识别首页");
        let text = result.text();
        eprintln!("OCR 识别结果：{text}");
        assert!(
            text.to_uppercase().contains("HELLO") || text.contains("PAGELENS"),
            "应识别出标题文字，实际：{text}"
        );
        assert_eq!(result.page_index, 0);

        let font = test_font_bytes();
        let searchable = engine
            .make_searchable_pdf(&pdf, &[], &options, 70, &font)
            .expect("生成双层 PDF");
        assert!(searchable.starts_with(b"%PDF-"));
        let extracted = pagelens_render::page_count(&searchable).unwrap();
        assert_eq!(extracted, 1);
        let document =
            laminapdf::Document::open_bytes(searchable.clone(), laminapdf::OpenOptions::new())
                .unwrap();
        let page = document
            .page_text(0, &laminapdf::extract::TextOptions::new())
            .unwrap();
        let text = page.lines().join(" ");
        assert!(
            text.to_uppercase().contains("HELLO"),
            "双层 PDF 应可提取文字层，实际：{text}"
        );
    }

    fn test_font_bytes() -> Vec<u8> {
        let candidates = [
            "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc",
            "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
            "C:/Windows/Fonts/arial.ttf",
        ];
        for path in candidates {
            if let Ok(bytes) = std::fs::read(path) {
                return bytes;
            }
        }
        panic!("测试需要系统字体（Noto Sans CJK / DejaVu Sans / Arial）");
    }

    fn pdf_with_heading(text: &str) -> Vec<u8> {
        use laminapdf::{BuildOptions, Builder, PageSize, PointPt, Pt, Standard14};
        let mut builder = Builder::new(BuildOptions::new());
        let font = builder.standard_font(Standard14::Helvetica).unwrap();
        let mut page = builder.page(PageSize::A4);
        page.surface()
            .text(
                text,
                &font,
                Pt::new(36.0),
                PointPt::from_points(72.0, 160.0),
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
}
