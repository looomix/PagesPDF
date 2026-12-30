//! 批处理脚本子命令：通配符 / 目录递归输入、输出命名模板与 `--json` 机器可读结果。

use std::collections::BTreeSet;
use std::path::{Path, PathBuf};

use pagelens_convert::{ImageExportOptions, ImageFormat, export_pages};
use pagelens_core::{PageLensError, Result, read_file, write_atomic};
use pagelens_ocr::{OcrEngine, OcrLanguage, OcrOptions};
use pagelens_optimize::{compress_lossless, compress_raster};
use pagelens_stamp::text_watermark;

use crate::{default_cjk_font_candidates, load_font};

#[derive(Debug, Clone)]
enum Action {
    ToImage {
        format: String,
        dpi: f64,
        quality: u8,
    },
    Ocr {
        searchable: bool,
        dpi: u32,
        quality: u8,
        font: Option<String>,
    },
    Compress {
        mode: String,
        dpi: f64,
        quality: u8,
    },
    Watermark {
        text: String,
        size: f64,
        opacity: f64,
        angle: f64,
        hideable: bool,
        font: Option<String>,
    },
}

struct BatchOptions {
    action: Action,
    inputs: Vec<String>,
    output_dir: String,
    template: Option<String>,
    json: bool,
}

#[derive(Debug)]
struct Entry {
    input: String,
    page: Option<usize>,
    output: Option<String>,
    status: &'static str,
    error: Option<String>,
}

/// 执行 `pagelens batch ...`。
pub fn run(args: &[String]) -> Result<()> {
    let options = parse_args(args)?;
    let files = expand_inputs(&options.inputs)?;
    if files.is_empty() {
        return Err(PageLensError::invalid(
            "批处理没有匹配到任何 PDF（检查输入路径、目录或通配符）",
        ));
    }
    let out_dir = Path::new(&options.output_dir);
    std::fs::create_dir_all(out_dir).map_err(|error| PageLensError::io(out_dir, error))?;

    let mut entries = Vec::new();
    let mut failures = 0usize;
    for (index, path) in files.iter().enumerate() {
        let input_label = path.to_string_lossy().to_string();
        match process_one(&options, path, index, out_dir) {
            Ok(mut produced) => entries.append(&mut produced),
            Err(error) => {
                failures += 1;
                entries.push(Entry {
                    input: input_label,
                    page: None,
                    output: None,
                    status: "error",
                    error: Some(error.to_string()),
                });
            }
        }
    }

    if options.json {
        let rows: Vec<String> = entries
            .iter()
            .map(|entry| {
                format!(
                    "{{\"input\":{},\"page\":{},\"output\":{},\"status\":{},\"error\":{}}}",
                    json_string(&entry.input),
                    entry
                        .page
                        .map_or_else(|| "null".to_owned(), |page| (page + 1).to_string()),
                    entry
                        .output
                        .as_deref()
                        .map_or_else(|| "null".to_owned(), json_string),
                    json_string(entry.status),
                    entry
                        .error
                        .as_deref()
                        .map_or_else(|| "null".to_owned(), json_string),
                )
            })
            .collect();
        println!("[{}]", rows.join(","));
    } else {
        for entry in &entries {
            match (&entry.output, &entry.error) {
                (Some(output), _) => println!("完成：{} → {output}", entry.input),
                (None, Some(error)) => println!("失败：{}：{error}", entry.input),
                _ => {}
            }
        }
        println!(
            "批处理完成：{} 个输入，{} 个输出，{} 个失败",
            files.len(),
            entries.iter().filter(|entry| entry.status == "ok").count(),
            failures
        );
    }
    if failures > 0 {
        return Err(PageLensError::operation(format!(
            "批处理有 {failures} 个输入失败"
        )));
    }
    Ok(())
}

fn process_one(
    options: &BatchOptions,
    input: &Path,
    index: usize,
    out_dir: &Path,
) -> Result<Vec<Entry>> {
    let bytes = read_file(input)?;
    let name = input
        .file_stem()
        .and_then(|stem| stem.to_str())
        .unwrap_or("document")
        .to_owned();
    let input_label = input.to_string_lossy().to_string();
    match &options.action {
        Action::ToImage {
            format,
            dpi,
            quality,
        } => {
            let image_format = match format.as_str() {
                "png" => ImageFormat::Png,
                _ => ImageFormat::Jpeg,
            };
            let export_options = ImageExportOptions {
                format: image_format,
                dpi: dpi.round() as u32,
                jpeg_quality: *quality,
            };
            export_options.validate()?;
            let pages = export_pages(&bytes, &[], &export_options)?;
            let mut entries = Vec::new();
            for image in pages {
                let ext = match image_format {
                    ImageFormat::Png => "png",
                    ImageFormat::Jpeg => "jpg",
                };
                let template = options
                    .template
                    .clone()
                    .unwrap_or_else(|| "{name}-{page}.{ext}".to_owned());
                let file_name =
                    render_template(&template, &name, ext, "to-image", index, image.page_index);
                let output = out_dir.join(&file_name);
                write_atomic(&output, &image.bytes)?;
                entries.push(Entry {
                    input: input_label.clone(),
                    page: Some(image.page_index),
                    output: Some(output.to_string_lossy().to_string()),
                    status: "ok",
                    error: None,
                });
            }
            Ok(entries)
        }
        Action::Ocr {
            searchable,
            dpi,
            quality,
            font,
        } => {
            let directory = pagelens_ocr::default_model_dir();
            let mut engine = OcrEngine::from_dir(&directory).map_err(|error| {
                PageLensError::operation(format!(
                    "无法加载 OCR 模型（{}）：{error}",
                    directory.display()
                ))
            })?;
            let ocr_options = OcrOptions {
                language: OcrLanguage::ChineseSimplified,
                dpi: *dpi,
                low_confidence_threshold: 0.6,
            };
            ocr_options.validate()?;
            let (ext, bytes_out, action_name) = if *searchable {
                let font_bytes = load_font(font.as_deref())?;
                let pdf =
                    engine.make_searchable_pdf(&bytes, &[], &ocr_options, *quality, &font_bytes)?;
                ("pdf", pdf, "ocr")
            } else {
                let pages = engine.recognize_pdf(&bytes, &[], &ocr_options)?;
                let text = pages
                    .iter()
                    .map(|page| page.text())
                    .collect::<Vec<_>>()
                    .join("\n\n");
                ("txt", text.into_bytes(), "ocr")
            };
            let template = options
                .template
                .clone()
                .unwrap_or_else(|| format!("{{name}}-{action_name}.{{ext}}"));
            let file_name = render_template(&template, &name, ext, action_name, index, 0);
            let output = out_dir.join(&file_name);
            write_atomic(&output, &bytes_out)?;
            Ok(vec![Entry {
                input: input_label,
                page: None,
                output: Some(output.to_string_lossy().to_string()),
                status: "ok",
                error: None,
            }])
        }
        Action::Compress { mode, dpi, quality } => {
            let output_bytes = match mode.as_str() {
                "lossless" => compress_lossless(&bytes)?,
                "raster" => compress_raster(&bytes, *dpi as f32, *quality)?,
                other => {
                    return Err(PageLensError::invalid(format!(
                        "未知压缩模式：{other}（可用 lossless / raster）"
                    )));
                }
            };
            let template = options
                .template
                .clone()
                .unwrap_or_else(|| "{name}-compress.{ext}".to_owned());
            let file_name = render_template(&template, &name, "pdf", "compress", index, 0);
            let output = out_dir.join(&file_name);
            write_atomic(&output, &output_bytes)?;
            Ok(vec![Entry {
                input: input_label,
                page: None,
                output: Some(output.to_string_lossy().to_string()),
                status: "ok",
                error: None,
            }])
        }
        Action::Watermark {
            text,
            size,
            opacity,
            angle,
            hideable,
            font,
        } => {
            let font_bytes = if font.is_some() {
                Some(load_font(font.as_deref())?)
            } else {
                default_cjk_font_candidates()
                    .iter()
                    .find_map(|path| std::fs::read(path).ok())
            };
            let output_bytes = text_watermark(
                &bytes,
                &[],
                text,
                *size,
                *opacity,
                *angle,
                *hideable,
                font_bytes.as_deref(),
            )?;
            let template = options
                .template
                .clone()
                .unwrap_or_else(|| "{name}-watermark.{ext}".to_owned());
            let file_name = render_template(&template, &name, "pdf", "watermark", index, 0);
            let output = out_dir.join(&file_name);
            write_atomic(&output, &output_bytes)?;
            Ok(vec![Entry {
                input: input_label,
                page: None,
                output: Some(output.to_string_lossy().to_string()),
                status: "ok",
                error: None,
            }])
        }
    }
}

fn render_template(
    template: &str,
    name: &str,
    ext: &str,
    action: &str,
    index: usize,
    page: usize,
) -> String {
    let rendered = template
        .replace("{name}", name)
        .replace("{ext}", ext)
        .replace("{action}", action)
        .replace("{index}", &(index + 1).to_string())
        .replace("{page}", &(page + 1).to_string());
    if rendered.contains('/') || rendered.contains('\\') {
        rendered
            .chars()
            .map(|ch| if ch == '/' || ch == '\\' { '_' } else { ch })
            .collect()
    } else {
        rendered
    }
}

fn parse_args(args: &[String]) -> Result<BatchOptions> {
    let mut action_name: Option<String> = None;
    let mut inputs = Vec::new();
    let mut output_dir: Option<String> = None;
    let mut template: Option<String> = None;
    let mut json = false;
    let mut format = "jpeg".to_owned();
    let mut dpi = 150.0;
    let mut quality: u8 = 80;
    let mut mode = "lossless".to_owned();
    let mut searchable = false;
    let mut text: Option<String> = None;
    let mut size: f64 = 48.0;
    let mut opacity: f64 = 0.3;
    let mut angle: f64 = 45.0;
    let mut hideable = true;
    let mut font: Option<String> = None;

    let mut index = 0;
    while index < args.len() {
        let arg = args[index].as_str();
        match arg {
            "--input" | "-i" => inputs.push(crate::next_value(args, &mut index, arg)?),
            "--output-dir" | "-o" | "--output" => {
                output_dir = Some(crate::next_value(args, &mut index, arg)?);
            }
            "--template" => template = Some(crate::next_value(args, &mut index, arg)?),
            "--json" => json = true,
            "--format" => format = crate::next_value(args, &mut index, arg)?,
            "--dpi" => {
                dpi = crate::next_value(args, &mut index, arg)?
                    .parse()
                    .map_err(|_| PageLensError::invalid("--dpi 需要数字"))?
            }
            "--quality" => {
                quality = crate::next_value(args, &mut index, arg)?
                    .parse()
                    .map_err(|_| PageLensError::invalid("--quality 需要 1–100 的整数"))?;
            }
            "--mode" => mode = crate::next_value(args, &mut index, arg)?,
            "--searchable" => searchable = true,
            "--text" => text = Some(crate::next_value(args, &mut index, arg)?),
            "--size" => {
                size = crate::next_value(args, &mut index, arg)?
                    .parse()
                    .map_err(|_| PageLensError::invalid("--size 需要数字"))?
            }
            "--opacity" => {
                opacity = crate::next_value(args, &mut index, arg)?
                    .parse()
                    .map_err(|_| PageLensError::invalid("--opacity 需要数字"))?
            }
            "--angle" => {
                angle = crate::next_value(args, &mut index, arg)?
                    .parse()
                    .map_err(|_| PageLensError::invalid("--angle 需要数字"))?
            }
            "--no-hide" => hideable = false,
            "--font" => font = Some(crate::next_value(args, &mut index, arg)?),
            _ if arg.starts_with('-') => {
                return Err(PageLensError::invalid(format!("未知选项：{arg}")));
            }
            _ if action_name.is_none() => action_name = Some(arg.to_owned()),
            _ => inputs.push(arg.to_owned()),
        }
        index += 1;
    }

    let action_name = action_name.ok_or_else(|| {
        PageLensError::invalid("batch 需要动作：to-image | ocr | compress | watermark")
    })?;
    let action = match action_name.as_str() {
        "to-image" => {
            if !(72.0..=600.0).contains(&dpi) {
                return Err(PageLensError::invalid("--dpi 必须在 72–600 之间"));
            }
            Action::ToImage {
                format,
                dpi,
                quality: quality.clamp(1, 100),
            }
        }
        "ocr" => Action::Ocr {
            searchable,
            dpi: dpi.round().clamp(72.0, 600.0) as u32,
            quality: quality.clamp(1, 100),
            font,
        },
        "compress" => Action::Compress {
            mode,
            dpi: dpi.clamp(72.0, 600.0),
            quality: quality.clamp(1, 100),
        },
        "watermark" => Action::Watermark {
            text: text.ok_or_else(|| PageLensError::invalid("watermark 需要 --text 水印文字"))?,
            size,
            opacity: opacity.clamp(0.0, 1.0),
            angle,
            hideable,
            font,
        },
        other => {
            return Err(PageLensError::invalid(format!(
                "未知批处理动作：{other}（可用 to-image / ocr / compress / watermark）"
            )));
        }
    };
    let output_dir =
        output_dir.ok_or_else(|| PageLensError::invalid("batch 需要 --output-dir 目录"))?;
    if inputs.is_empty() {
        return Err(PageLensError::invalid(
            "batch 需要至少一个 --input 文件/目录/通配符",
        ));
    }
    Ok(BatchOptions {
        action,
        inputs,
        output_dir,
        template,
        json,
    })
}

fn expand_inputs(inputs: &[String]) -> Result<Vec<PathBuf>> {
    let mut found = BTreeSet::new();
    for raw in inputs {
        let trimmed = raw.trim();
        if trimmed.is_empty() {
            continue;
        }
        let path = Path::new(trimmed);
        if path.is_file() {
            found.insert(path.to_path_buf());
            continue;
        }
        if path.is_dir() {
            collect_dir(path, &mut found)?;
            continue;
        }
        if trimmed.contains('*') || trimmed.contains('?') {
            expand_glob(trimmed, &mut found)?;
            continue;
        }
        return Err(PageLensError::io(
            path,
            std::io::Error::new(std::io::ErrorKind::NotFound, "文件不存在"),
        ));
    }
    Ok(found.into_iter().collect())
}

fn collect_dir(dir: &Path, found: &mut BTreeSet<PathBuf>) -> Result<()> {
    let entries = std::fs::read_dir(dir).map_err(|error| PageLensError::io(dir, error))?;
    for entry in entries {
        let entry = entry.map_err(|error| PageLensError::io(dir, error))?;
        let path = entry.path();
        if path.is_dir() {
            collect_dir(&path, found)?;
        } else if path
            .extension()
            .and_then(|ext| ext.to_str())
            .is_some_and(|ext| ext.eq_ignore_ascii_case("pdf"))
        {
            found.insert(path);
        }
    }
    Ok(())
}

fn expand_glob(pattern: &str, found: &mut BTreeSet<PathBuf>) -> Result<()> {
    let normalized = pattern.replace('\\', "/");
    let recursive = normalized.contains("**");
    let (base, name_pattern) = if recursive {
        let prefix = normalized.split("**").next().unwrap_or("");
        let base = prefix.trim_end_matches('/');
        let base = if base.is_empty() {
            PathBuf::from(".")
        } else {
            PathBuf::from(base)
        };
        (base, None)
    } else if let Some(position) = normalized.rfind('/') {
        (
            PathBuf::from(&normalized[..position]),
            Some(normalized[position + 1..].to_owned()),
        )
    } else {
        (PathBuf::from("."), Some(normalized.clone()))
    };
    if !base.exists() {
        return Ok(());
    }
    if recursive {
        let entries = std::fs::read_dir(&base).map_err(|error| PageLensError::io(&base, error))?;
        for entry in entries {
            let entry = entry.map_err(|error| PageLensError::io(&base, error))?;
            let path = entry.path();
            if path.is_dir() {
                collect_matching_glob(&path, name_pattern.as_deref(), found)?;
            } else if matches_pattern(&path, name_pattern.as_deref()) {
                found.insert(path);
            }
        }
    } else {
        let entries = std::fs::read_dir(&base).map_err(|error| PageLensError::io(&base, error))?;
        for entry in entries {
            let entry = entry.map_err(|error| PageLensError::io(&base, error))?;
            let path = entry.path();
            if path.is_file() && matches_pattern(&path, name_pattern.as_deref()) {
                found.insert(path);
            }
        }
    }
    Ok(())
}

fn collect_matching_glob(
    dir: &Path,
    name_pattern: Option<&str>,
    found: &mut BTreeSet<PathBuf>,
) -> Result<()> {
    let entries = std::fs::read_dir(dir).map_err(|error| PageLensError::io(dir, error))?;
    for entry in entries {
        let entry = entry.map_err(|error| PageLensError::io(dir, error))?;
        let path = entry.path();
        if path.is_dir() {
            collect_matching_glob(&path, name_pattern, found)?;
        } else if matches_pattern(&path, name_pattern) {
            found.insert(path);
        }
    }
    Ok(())
}

fn matches_pattern(path: &Path, pattern: Option<&str>) -> bool {
    let Some(pattern) = pattern else {
        return path
            .extension()
            .and_then(|ext| ext.to_str())
            .is_some_and(|ext| ext.eq_ignore_ascii_case("pdf"));
    };
    let Some(name) = path.file_name().and_then(|value| value.to_str()) else {
        return false;
    };
    wildcard_match(pattern, name)
}

fn wildcard_match(pattern: &str, text: &str) -> bool {
    let pattern: Vec<char> = pattern.chars().collect();
    let text: Vec<char> = text.chars().collect();
    let (mut p, mut t) = (0usize, 0usize);
    let (mut star, mut matched) = (None, 0usize);
    while t < text.len() {
        if p < pattern.len() && (pattern[p] == '?' || pattern[p] == text[t]) {
            p += 1;
            t += 1;
        } else if p < pattern.len() && pattern[p] == '*' {
            star = Some(p);
            matched = t;
            p += 1;
        } else if let Some(star_index) = star {
            p = star_index + 1;
            matched += 1;
            t = matched;
        } else {
            return false;
        }
    }
    while p < pattern.len() && pattern[p] == '*' {
        p += 1;
    }
    p == pattern.len()
}

fn json_string(value: &str) -> String {
    let mut out = String::with_capacity(value.len() + 2);
    out.push('"');
    for ch in value.chars() {
        match ch {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 => out.push_str(&format!("\\u{:04x}", c as u32)),
            c => out.push(c),
        }
    }
    out.push('"');
    out
}
