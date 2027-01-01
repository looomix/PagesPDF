//! M3 内核扩展的 JNI 导出：扫描件检测、离线 OCR（文本 / 双层可搜索 PDF）、
//! 图片批量导出、文本 / HTML 导出与图片转 PDF。
//!
//! 约定与 M2 一致：读取会话字节 → 生成结果 → 成功时返回新会话句柄或文本，
//! 出错时向 JVM 抛出 `RuntimeException` 并返回 0 / null。

use std::path::{Path, PathBuf};
use std::sync::{Mutex, OnceLock};

use jni::JNIEnv;
use jni::objects::{JByteArray, JIntArray, JObject, JObjectArray, JString};
use jni::sys::{jdouble, jint, jlong, jstring};

use pagelens_convert::{
    ImageExportOptions, ImageFormat, ImagePageMode, ImageToPdfOptions, export_html,
    export_long_image, export_pages, export_text, images_to_pdf_bytes,
};
use pagelens_core::{PageLensError, Result, read_file, write_atomic};
use pagelens_ocr::{OcrEngine, OcrLanguage, OcrLineEdit, OcrOptions};
use pagelens_text::scan_report;

use crate::{
    collect_int_array, collect_string_array, insert_session, java_string, new_java_string,
    session_bytes, throw_runtime, unique_output_path,
};

fn optional_font(env: &mut JNIEnv<'_>, array: &JByteArray<'_>) -> Result<Vec<u8>> {
    if array.is_null() {
        return Ok(Vec::new());
    }
    env.convert_byte_array(array)
        .map_err(|error| PageLensError::operation(format!("读取字体字节失败：{error}")))
}

fn decode_language(value: &str) -> Result<OcrLanguage> {
    match value.trim().to_ascii_lowercase().as_str() {
        "" | "zh-cn" | "chs" | "simplified" | "chinese-simplified" => {
            Ok(OcrLanguage::ChineseSimplified)
        }
        "zh-tw" | "cht" | "traditional" | "chinese-traditional" => {
            Ok(OcrLanguage::ChineseTraditional)
        }
        other => Err(PageLensError::invalid(format!(
            "未知 OCR 语言：{other}（可用 zh-cn / zh-tw）"
        ))),
    }
}

fn decode_ocr_options(language: &str, dpi: f64, threshold: f64) -> Result<OcrOptions> {
    if !dpi.is_finite() {
        return Err(PageLensError::invalid("OCR DPI 无效"));
    }
    if !threshold.is_finite() {
        return Err(PageLensError::invalid("OCR 置信度阈值无效"));
    }
    let dpi = dpi.round() as u32;
    let options = OcrOptions {
        language: decode_language(language)?,
        dpi,
        low_confidence_threshold: threshold as f32,
    };
    options.validate()?;
    Ok(options)
}

static OCR_ENGINE: OnceLock<Mutex<Option<(PathBuf, OcrEngine)>>> = OnceLock::new();

fn with_ocr_engine<T>(run: impl FnOnce(&mut OcrEngine) -> Result<T>) -> Result<T> {
    let dir = pagelens_ocr::default_model_dir();
    let cell = OCR_ENGINE.get_or_init(|| Mutex::new(None));
    let mut guard = cell.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    let needs_load = guard
        .as_ref()
        .is_none_or(|(loaded, _)| loaded != &dir || !dir.is_dir());
    if needs_load {
        let engine = OcrEngine::from_dir(&dir).map_err(|error| {
            PageLensError::operation(format!(
                "无法加载离线 OCR 模型（{}）：{error}",
                dir.display()
            ))
        })?;
        *guard = Some((dir, engine));
    }
    let (_, engine) = guard
        .as_mut()
        .ok_or_else(|| PageLensError::operation("OCR 引擎未初始化"))?;
    run(engine)
}

fn sanitize_text(value: &str) -> String {
    value.replace(['\t', '\r', '\n'], " ")
}

/// `NativeBridge.nativeSetOcrModelDir(path: String)` —— 指定运行时 OCR 模型目录（空串恢复默认）。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeSetOcrModelDir<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    path: JString<'local>,
) {
    let path = match java_string(&mut env, &path) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return;
        }
    };
    let trimmed = path.trim();
    if trimmed.is_empty() {
        pagelens_ocr::set_model_dir(None);
    } else {
        pagelens_ocr::set_model_dir(Some(PathBuf::from(trimmed)));
    }
    // 目录变化后丢弃已加载引擎缓存，下次调用按新目录加载。
    if let Some(cell) = OCR_ENGINE.get()
        && let Ok(mut guard) = cell.lock()
    {
        *guard = None;
    }
}

/// `NativeBridge.nativeScanReport(handle: Long): String`
///
/// 返回逐页扫描检测结果：每行 `页索引\t类别\t可见字符数\t不可见字符数\t图像覆盖率`，
/// 页索引从 0 开始；类别为 `blank` / `needs-ocr` / `ocr-layer` / `mixed` / `native`。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeScanReport<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
) -> jstring {
    let result = (|| -> Result<String> {
        let bytes = session_bytes(handle)?;
        let report = scan_report(&bytes)?;
        Ok(report
            .pages
            .iter()
            .map(|page| {
                format!(
                    "{}\t{}\t{}\t{}\t{:.4}",
                    page.page_index,
                    page.kind.as_str(),
                    page.visible_chars,
                    page.invisible_chars,
                    page.image_share
                )
            })
            .collect::<Vec<_>>()
            .join("\n"))
    })();
    match result {
        Ok(text) => new_java_string(&mut env, &text),
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            std::ptr::null_mut()
        }
    }
}

/// `NativeBridge.nativeOcrText(handle, pages, dpi, language, threshold): String`
///
/// 识别指定页（`pages` 为空表示全部页）并返回逐行记录：记录之间以 `\u{1e}` 分隔，
/// 字段之间以 `\u{1f}` 分隔，依次为：页索引、x0、y0、x1、y1（像素）、置信度、是否低置信度（1/0）、文本。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeOcrText<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    pages: JIntArray<'local>,
    dpi: jdouble,
    language: JString<'local>,
    threshold: jdouble,
) -> jstring {
    let language = match java_string(&mut env, &language) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return std::ptr::null_mut();
        }
    };
    let result = (|| -> Result<String> {
        let options = decode_ocr_options(&language, dpi, threshold)?;
        let pages = collect_int_array(&mut env, &pages)?;
        let threshold = options.low_confidence_threshold;
        let bytes = session_bytes(handle)?;
        let results = with_ocr_engine(|engine| engine.recognize_pdf(&bytes, &pages, &options))?;
        let records = results
            .into_iter()
            .flat_map(|page| {
                let page_index = page.page_index;
                page.lines.into_iter().map(move |line| {
                    [
                        page_index.to_string(),
                        format!("{:.1}", line.x0),
                        format!("{:.1}", line.y0),
                        format!("{:.1}", line.x1),
                        format!("{:.1}", line.y1),
                        format!("{:.4}", line.confidence),
                        if line.confidence < threshold {
                            "1".to_owned()
                        } else {
                            "0".to_owned()
                        },
                        sanitize_text(&line.text),
                    ]
                    .join("\u{1f}")
                })
            })
            .collect::<Vec<_>>();
        Ok(records.join("\u{1e}"))
    })();
    match result {
        Ok(text) => new_java_string(&mut env, &text),
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            std::ptr::null_mut()
        }
    }
}

/// `NativeBridge.nativeOcrSearchable(handle, pages, dpi, language, threshold, quality, fontBytes): Long`
///
/// 生成带不可见文字层的双层可搜索 PDF，返回新会话句柄；原会话保持不变。
#[allow(clippy::too_many_arguments)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeOcrSearchable<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    pages: JIntArray<'local>,
    dpi: jdouble,
    language: JString<'local>,
    threshold: jdouble,
    quality: jint,
    font: JByteArray<'local>,
) -> jlong {
    let language = match java_string(&mut env, &language) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        let options = decode_ocr_options(&language, dpi, threshold)?;
        if !(1..=100).contains(&quality) {
            return Err(PageLensError::invalid(format!(
                "JPEG 质量必须在 1–100 之间，收到：{quality}"
            )));
        }
        let pages = collect_int_array(&mut env, &pages)?;
        let font = optional_font(&mut env, &font)?;
        if font.is_empty() {
            return Err(PageLensError::invalid(
                "生成可搜索 PDF 需要内嵌中文字体，请先确认系统字体可用",
            ));
        }
        let bytes = session_bytes(handle)?;
        let updated = with_ocr_engine(|engine| {
            engine.make_searchable_pdf(&bytes, &pages, &options, quality as u8, &font)
        })?;
        Ok(insert_session(updated))
    })();
    match result {
        Ok(handle) => handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

/// `NativeBridge.nativeOcrSearchableEdits(handle, pages, dpi, language, threshold, quality, fontBytes, edits): Long`
///
/// 按校对结果生成双层可搜索 PDF：`edits` 为记录文本，记录间用 `\u{1e}` 分隔、字段用 `\u{1f}`
/// 分隔，依次为页索引、行索引（0 起始）、替换后的文字。
#[allow(clippy::too_many_arguments)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeOcrSearchableEdits<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    pages: JIntArray<'local>,
    dpi: jdouble,
    language: JString<'local>,
    threshold: jdouble,
    quality: jint,
    font: JByteArray<'local>,
    edits: JString<'local>,
) -> jlong {
    let language = match java_string(&mut env, &language) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let edits_text = match java_string(&mut env, &edits) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        let options = decode_ocr_options(&language, dpi, threshold)?;
        if !(1..=100).contains(&quality) {
            return Err(PageLensError::invalid(format!(
                "JPEG 质量必须在 1–100 之间，收到：{quality}"
            )));
        }
        let pages = collect_int_array(&mut env, &pages)?;
        let font = optional_font(&mut env, &font)?;
        if font.is_empty() {
            return Err(PageLensError::invalid(
                "生成可搜索 PDF 需要内嵌中文字体，请先确认系统字体可用",
            ));
        }
        let mut edits = Vec::new();
        for record in edits_text.split('\u{1e}') {
            if record.is_empty() {
                continue;
            }
            let parts: Vec<&str> = record.splitn(3, '\u{1f}').collect();
            if parts.len() != 3 {
                continue;
            }
            let page_index = parts[0]
                .parse::<usize>()
                .map_err(|_| PageLensError::invalid(format!("无效的校对页索引：{}", parts[0])))?;
            let line_index = parts[1]
                .parse::<usize>()
                .map_err(|_| PageLensError::invalid(format!("无效的校对行索引：{}", parts[1])))?;
            edits.push(OcrLineEdit {
                page_index,
                line_index,
                text: parts[2].to_owned(),
            });
        }
        let bytes = session_bytes(handle)?;
        let updated = with_ocr_engine(|engine| {
            engine.make_searchable_pdf_with_edits(
                &bytes,
                &pages,
                &options,
                quality as u8,
                &font,
                &edits,
            )
        })?;
        Ok(insert_session(updated))
    })();
    match result {
        Ok(handle) => handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

fn safe_prefix(prefix: &str) -> String {
    let cleaned: String = prefix
        .trim()
        .chars()
        .map(|ch| match ch {
            '/' | '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|' => '_',
            other => other,
        })
        .collect();
    if cleaned.is_empty() {
        "page".to_owned()
    } else {
        cleaned
    }
}

/// `NativeBridge.nativeExportImages(handle, pages, format, dpi, quality, outputDir, prefix): String`
///
/// 把指定页（`pages` 为空表示全部页）导出为 PNG 或 JPEG 并写入 `outputDir`。
/// 单页输出 `{prefix}.{ext}`，多页输出 `{prefix}-{页码}.{ext}`（页码从 1 开始）。
/// 返回每行 `路径\t字节数`。
#[allow(clippy::too_many_arguments)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeExportImages<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    pages: JIntArray<'local>,
    format: JString<'local>,
    dpi: jdouble,
    quality: jint,
    output_dir: JString<'local>,
    prefix: JString<'local>,
) -> jstring {
    let format_name = match java_string(&mut env, &format) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return std::ptr::null_mut();
        }
    };
    let output_dir = match java_string(&mut env, &output_dir) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return std::ptr::null_mut();
        }
    };
    let prefix = match java_string(&mut env, &prefix) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return std::ptr::null_mut();
        }
    };
    let result = (|| -> Result<String> {
        let format = match format_name.trim().to_ascii_lowercase().as_str() {
            "png" => ImageFormat::Png,
            "jpg" | "jpeg" => ImageFormat::Jpeg,
            other => {
                return Err(PageLensError::invalid(format!(
                    "未知导出格式：{other}（可用 png / jpeg）"
                )));
            }
        };
        if !dpi.is_finite() {
            return Err(PageLensError::invalid("导出 DPI 无效"));
        }
        let dpi = dpi.round() as u32;
        if !(1..=100).contains(&quality) {
            return Err(PageLensError::invalid(format!(
                "JPEG 质量必须在 1–100 之间，收到：{quality}"
            )));
        }
        let options = ImageExportOptions {
            format,
            dpi,
            jpeg_quality: quality as u8,
        };
        options.validate()?;
        let pages = collect_int_array(&mut env, &pages)?;
        let bytes = session_bytes(handle)?;
        let images = export_pages(&bytes, &pages, &options)?;
        let dir = Path::new(output_dir.trim());
        if dir.as_os_str().is_empty() {
            return Err(PageLensError::invalid("请选择导出目录"));
        }
        std::fs::create_dir_all(dir).map_err(|error| PageLensError::io(dir, error))?;
        let ext = match format {
            ImageFormat::Png => "png",
            ImageFormat::Jpeg => "jpg",
        };
        let prefix = safe_prefix(&prefix);
        let single = images.len() == 1;
        let mut lines = Vec::with_capacity(images.len());
        for image in images {
            let name = if single {
                format!("{prefix}.{ext}")
            } else {
                format!("{prefix}-{}.{ext}", image.page_index + 1)
            };
            let path = unique_output_path(dir, &name);
            write_atomic(&path, &image.bytes)?;
            lines.push(format!("{}\t{}", path.to_string_lossy(), image.bytes.len()));
        }
        Ok(lines.join("\n"))
    })();
    match result {
        Ok(text) => new_java_string(&mut env, &text),
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            std::ptr::null_mut()
        }
    }
}

/// `NativeBridge.nativeExportText(handle, format): String`
///
/// 导出整篇文本：`format` 为 `txt`（归一化纯文本）或 `html`（保留页与基础段落）。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeExportText<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    format: JString<'local>,
) -> jstring {
    let format = match java_string(&mut env, &format) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return std::ptr::null_mut();
        }
    };
    let result = (|| -> Result<String> {
        let bytes = session_bytes(handle)?;
        match format.trim().to_ascii_lowercase().as_str() {
            "txt" | "text" => export_text(&bytes),
            "html" | "htm" => export_html(&bytes),
            other => Err(PageLensError::invalid(format!(
                "未知文本导出格式：{other}（可用 txt / html）"
            ))),
        }
    })();
    match result {
        Ok(text) => new_java_string(&mut env, &text),
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            std::ptr::null_mut()
        }
    }
}

/// `NativeBridge.nativeImagesToPdfBytes(images, paper, marginMm, dpi): Long`
///
/// 与 `nativeImagesToPdf` 相同，但直接接收图片字节数组（供 Android / 文件选择器使用）。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeImagesToPdfBytes<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    images: JObjectArray<'local>,
    paper: JString<'local>,
    margin_mm: jdouble,
    dpi: jdouble,
) -> jlong {
    let paper = match java_string(&mut env, &paper) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        if !margin_mm.is_finite() || !dpi.is_finite() {
            return Err(PageLensError::invalid("页边距或默认 DPI 无效"));
        }
        if images.is_null() {
            return Err(PageLensError::invalid("图片转 PDF 至少需要一张图片"));
        }
        let length = env
            .get_array_length(&images)
            .map_err(|error| PageLensError::operation(format!("读取图片数组失败：{error}")))?;
        if length <= 0 {
            return Err(PageLensError::invalid("图片转 PDF 至少需要一张图片"));
        }
        let mut payloads = Vec::with_capacity(length as usize);
        for index in 0..length {
            let element = env
                .get_object_array_element(&images, index)
                .map_err(|error| PageLensError::operation(format!("读取图片数组失败：{error}")))?;
            if element.is_null() {
                return Err(PageLensError::invalid("图片转 PDF 的图片不能为空"));
            }
            let array = JByteArray::from(element);
            let bytes = env
                .convert_byte_array(&array)
                .map_err(|error| PageLensError::operation(format!("读取图片字节失败：{error}")))?;
            payloads.push(bytes);
        }
        let options = image_to_pdf_options(&paper, margin_mm, dpi);
        let updated = images_to_pdf_bytes(&payloads, &options)?;
        Ok(insert_session(updated))
    })();
    match result {
        Ok(handle) => handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

fn image_to_pdf_options(paper: &str, margin_mm: f64, dpi: f64) -> ImageToPdfOptions {
    let paper = paper.trim().to_ascii_lowercase();
    let page_mode = if paper.is_empty() || paper == "image" {
        ImagePageMode::ImageSize
    } else {
        ImagePageMode::FitPaper(paper)
    };
    ImageToPdfOptions {
        page_mode,
        margin_mm: margin_mm as f32,
        default_dpi: dpi,
    }
}

/// `NativeBridge.nativeImagesToPdf(paths, paper, marginMm, dpi): Long`
///
/// 把多张图片（JPG / PNG / WebP / BMP / TIFF）按顺序合成为新 PDF 并返回会话句柄。
/// `paper` 为 `image` 时每页按图片自身尺寸，否则适配到 a3/a4/a5/a6/letter/legal。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeImagesToPdf<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    paths: JObjectArray<'local>,
    paper: JString<'local>,
    margin_mm: jdouble,
    dpi: jdouble,
) -> jlong {
    let paper = match java_string(&mut env, &paper) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        if !margin_mm.is_finite() || !dpi.is_finite() {
            return Err(PageLensError::invalid("页边距或默认 DPI 无效"));
        }
        let paths = collect_string_array(&mut env, &paths).map_err(PageLensError::invalid)?;
        if paths.is_empty() {
            return Err(PageLensError::invalid("图片转 PDF 至少需要一张图片"));
        }
        let mut images = Vec::with_capacity(paths.len());
        for path in &paths {
            images.push(read_file(path)?);
        }
        let options = image_to_pdf_options(&paper, margin_mm, dpi);
        let updated = images_to_pdf_bytes(&images, &options)?;
        Ok(insert_session(updated))
    })();
    match result {
        Ok(handle) => handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

fn safe_file_stem(prefix: &str, fallback: &str) -> String {
    let cleaned: String = prefix
        .trim()
        .chars()
        .map(|ch| match ch {
            '/' | '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|' | '\0' => '_',
            other => other,
        })
        .collect();
    let cleaned = cleaned.trim().trim_matches('.').to_owned();
    if cleaned.is_empty() { fallback.to_owned() } else { cleaned }
}

/// `NativeBridge.nativeExportLongImage(handle, format, dpi, quality, outputDir, prefix): String`
///
/// 把整篇文档纵向拼接为一张长图并写入目录，返回 `路径\t字节数`。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeExportLongImage<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    format: JString<'local>,
    dpi: jint,
    quality: jint,
    output_dir: JString<'local>,
    prefix: JString<'local>,
) -> jstring {
    let format = match java_string(&mut env, &format) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return std::ptr::null_mut();
        }
    };
    let output_dir = match java_string(&mut env, &output_dir) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return std::ptr::null_mut();
        }
    };
    let prefix = match java_string(&mut env, &prefix) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return std::ptr::null_mut();
        }
    };
    let result = (|| -> Result<String> {
        let image_format = match format.trim().to_ascii_lowercase().as_str() {
            "png" => ImageFormat::Png,
            "jpg" | "jpeg" => ImageFormat::Jpeg,
            other => return Err(PageLensError::invalid(format!("未知长图格式：{other}"))),
        };
        let options = ImageExportOptions {
            format: image_format,
            dpi: u32::try_from(dpi).map_err(|_| PageLensError::invalid("导出 DPI 无效"))?,
            jpeg_quality: u8::try_from(quality).map_err(|_| PageLensError::invalid("JPEG 质量无效"))?,
        };
        options.validate()?;
        let bytes = session_bytes(handle)?;
        let image = export_long_image(&bytes, &[], &options)?;
        let directory = Path::new(output_dir.trim());
        if directory.as_os_str().is_empty() {
            return Err(PageLensError::invalid("请选择保存目录"));
        }
        std::fs::create_dir_all(directory)
            .map_err(|error| PageLensError::io(directory, error))?;
        let extension = match image_format {
            ImageFormat::Png => "png",
            ImageFormat::Jpeg => "jpg",
        };
        let stem = safe_file_stem(&prefix, "pagelens-long");
        let path = unique_output_path(directory, &format!("{stem}-长图.{extension}"));
        write_atomic(&path, &image)?;
        Ok(format!("{}\t{}", path.display(), image.len()))
    })();
    match result {
        Ok(text) => new_java_string(&mut env, &text),
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            std::ptr::null_mut()
        }
    }
}

/// `NativeBridge.nativeExportTextFile(handle, format, outputDir, prefix): String`
///
/// 导出整篇文本 / HTML 到目录，返回 `路径\t字节数`。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeExportTextFile<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    format: JString<'local>,
    output_dir: JString<'local>,
    prefix: JString<'local>,
) -> jstring {
    let format = match java_string(&mut env, &format) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return std::ptr::null_mut();
        }
    };
    let output_dir = match java_string(&mut env, &output_dir) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return std::ptr::null_mut();
        }
    };
    let prefix = match java_string(&mut env, &prefix) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return std::ptr::null_mut();
        }
    };
    let result = (|| -> Result<String> {
        let (text, extension) = match format.trim().to_ascii_lowercase().as_str() {
            "txt" | "text" => {
                let bytes = session_bytes(handle)?;
                (export_text(&bytes)?, "txt")
            }
            "html" | "htm" => {
                let bytes = session_bytes(handle)?;
                (export_html(&bytes)?, "html")
            }
            other => return Err(PageLensError::invalid(format!("未知文本格式：{other}"))),
        };
        let directory = Path::new(output_dir.trim());
        if directory.as_os_str().is_empty() {
            return Err(PageLensError::invalid("请选择保存目录"));
        }
        std::fs::create_dir_all(directory)
            .map_err(|error| PageLensError::io(directory, error))?;
        let stem = safe_file_stem(&prefix, "pagelens");
        let path = unique_output_path(directory, &format!("{stem}.{extension}"));
        write_atomic(&path, text.as_bytes())?;
        Ok(format!("{}\t{}", path.display(), text.len()))
    })();
    match result {
        Ok(text) => new_java_string(&mut env, &text),
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            std::ptr::null_mut()
        }
    }
}