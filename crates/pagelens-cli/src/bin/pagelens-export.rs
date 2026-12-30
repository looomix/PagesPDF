//! 页见 PageLens 导出命令行（M3）：页面 PNG / JPEG 导出、批量导出、文本与 HTML 导出、图片转 PDF。

use pagelens_convert::{
    ImageExportOptions, ImageFormat, ImagePageMode, ImageToPdfOptions, export_html,
    export_page_image, export_page_total, export_pages, export_text, images_to_pdf_bytes,
};
use pagelens_core::{PageLensError, Result, read_file, write_atomic};

const HELP: &str = "\
页见 PageLens 导出命令 — 页面图片、文本、HTML 与图片转 PDF

用法:
  pagelens-export <命令> [参数]

命令:
  png <PDF> [--page N | --pages 1,3 | --all] [--dpi 150] -o 输出
                                      导出页面为 PNG（默认第 1 页；--all 输出 前缀-1.png、前缀-2.png …）
  jpeg <PDF> [--page N | --pages 1,3 | --all] [--dpi 150] [--quality 88] -o 输出
                                      导出页面为 JPEG（默认第 1 页；多页时 -o 视为文件名前缀）
  text <PDF> [-o 输出.txt]             导出整篇文本（不指定 -o 则打印到标准输出）
  html <PDF> [-o 输出.html]            导出基础 HTML（不指定 -o 则打印到标准输出）
  img2pdf -o 输出.pdf [--paper a4|image] [--margin 10] [--dpi 96] 图片...
                                      把 JPG / PNG / WebP / BMP / TIFF 合成为 PDF（每图一页）
  pages <PDF>                          显示页数
  version | --version | -V             显示版本
  help | --help | -h                   显示本帮助

示例:
  pagelens-export png 论文.pdf --page 1 --dpi 300 -o cover.png
  pagelens-export png 论文.pdf --all -o out/page.png
  pagelens-export jpeg 论文.pdf --pages 1,3 --quality 90 -o out/p.jpg
  pagelens-export img2pdf --paper a4 --margin 10 -o 扫描件.pdf 1.jpg 2.png
  pagelens-export html 论文.pdf -o paper.html
";

fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    if let Err(error) = run(&args) {
        eprintln!("错误：{error}");
        std::process::exit(1);
    }
}

fn run(args: &[String]) -> Result<()> {
    let Some(command) = args.first().map(String::as_str) else {
        println!("{HELP}");
        return Ok(());
    };
    let rest = &args[1..];
    match command {
        "help" | "--help" | "-h" => {
            println!("{HELP}");
            Ok(())
        }
        "version" | "--version" | "-V" => {
            println!("pagelens-export {}", pagelens_core::VERSION);
            Ok(())
        }
        "png" => cmd_image(rest, ImageFormat::Png),
        "jpeg" | "jpg" => cmd_image(rest, ImageFormat::Jpeg),
        "text" => cmd_text(rest),
        "html" => cmd_html(rest),
        "img2pdf" => cmd_img2pdf(rest),
        "pages" => match rest {
            [input] if !input.starts_with('-') => {
                let bytes = read_file(input)?;
                println!("页数：{}", export_page_total(&bytes)?);
                Ok(())
            }
            _ => Err(PageLensError::invalid("用法：pagelens-export pages <PDF>")),
        },
        other => Err(PageLensError::invalid(format!(
            "未知命令：{other}（运行 pagelens-export --help 查看用法）"
        ))),
    }
}

fn next_value(args: &[String], index: &mut usize, flag: &str) -> Result<String> {
    *index += 1;
    args.get(*index)
        .cloned()
        .ok_or_else(|| PageLensError::invalid(format!("选项 {flag} 缺少参数值")))
}

fn parse_pages_list(value: &str) -> Result<Vec<usize>> {
    let mut pages = Vec::new();
    for part in value.split(',') {
        let part = part.trim();
        if part.is_empty() {
            continue;
        }
        let page: usize = part
            .parse()
            .map_err(|_| PageLensError::invalid(format!("无效页码：{part}")))?;
        if page == 0 {
            return Err(PageLensError::invalid("页码从 1 开始"));
        }
        pages.push(page - 1);
    }
    if pages.is_empty() {
        return Err(PageLensError::invalid(
            "页列表不能为空（示例：--pages 1,3）",
        ));
    }
    Ok(pages)
}

fn cmd_image(args: &[String], format: ImageFormat) -> Result<()> {
    let mut input: Option<String> = None;
    let mut output: Option<String> = None;
    let mut page: Option<usize> = None;
    let mut pages_list: Option<Vec<usize>> = None;
    let mut all = false;
    let mut dpi: u32 = 150;
    let mut quality: u8 = 88;

    let mut index = 0;
    while index < args.len() {
        let arg = args[index].as_str();
        match arg {
            "-o" | "--output" => output = Some(next_value(args, &mut index, arg)?),
            "--page" => {
                let value = next_value(args, &mut index, arg)?;
                let parsed: usize = value
                    .parse()
                    .map_err(|_| PageLensError::invalid(format!("无效页码：{value}")))?;
                if parsed == 0 {
                    return Err(PageLensError::invalid("页码从 1 开始"));
                }
                page = Some(parsed);
            }
            "--pages" => {
                let value = next_value(args, &mut index, arg)?;
                pages_list = Some(parse_pages_list(&value)?);
            }
            "--all" => all = true,
            "--dpi" => {
                let value = next_value(args, &mut index, arg)?;
                dpi = value
                    .parse()
                    .map_err(|_| PageLensError::invalid(format!("无效 DPI：{value}")))?;
            }
            "--quality" => {
                let value = next_value(args, &mut index, arg)?;
                quality = value
                    .parse()
                    .map_err(|_| PageLensError::invalid(format!("无效 JPEG 质量：{value}")))?;
            }
            _ if arg.starts_with('-') => {
                return Err(PageLensError::invalid(format!("未知选项：{arg}")));
            }
            _ if input.is_none() => input = Some(arg.to_owned()),
            _ => return Err(PageLensError::invalid("仅接受一个输入 PDF")),
        }
        index += 1;
    }

    let input = input.ok_or_else(|| PageLensError::invalid("缺少输入 PDF"))?;
    let selector_count =
        usize::from(all) + usize::from(page.is_some()) + usize::from(pages_list.is_some());
    if selector_count > 1 {
        return Err(PageLensError::invalid(
            "--page、--pages 与 --all 不能同时使用",
        ));
    }
    let bytes = read_file(&input)?;
    let options = ImageExportOptions {
        format,
        dpi,
        jpeg_quality: quality,
    };
    options.validate()?;
    let extension = match format {
        ImageFormat::Png => "png",
        ImageFormat::Jpeg => "jpg",
    };
    let format_label = match format {
        ImageFormat::Png => "PNG",
        ImageFormat::Jpeg => "JPEG",
    };

    let explicit_pages = if all {
        None
    } else if let Some(list) = pages_list {
        Some(list)
    } else {
        Some(vec![page.unwrap_or(1) - 1])
    };

    if let Some(indices) = &explicit_pages
        && indices.len() == 1
        && !all
    {
        let page_index = indices[0];
        let output = output.unwrap_or_else(|| format!("page-{}.{extension}", page_index + 1));
        let image = export_page_image(&bytes, page_index, &options)?;
        write_atomic(&output, &image)?;
        println!(
            "已导出第 {} 页 {format_label}（{dpi} DPI）→ {output}（{} 字节）",
            page_index + 1,
            image.len()
        );
        return Ok(());
    }

    let output = output.ok_or_else(|| {
        PageLensError::invalid("多页导出需要用 -o 指定文件名前缀（如 out/page.png）")
    })?;
    let path = std::path::Path::new(&output);
    let stem = path
        .file_stem()
        .and_then(|stem| stem.to_str())
        .filter(|stem| !stem.is_empty())
        .ok_or_else(|| PageLensError::invalid(format!("无效输出文件名：{output}")))?;
    let directory = path
        .parent()
        .filter(|parent| !parent.as_os_str().is_empty())
        .map(std::path::Path::to_path_buf)
        .unwrap_or_else(|| std::path::PathBuf::from("."));
    let results = export_pages(&bytes, explicit_pages.as_deref().unwrap_or(&[]), &options)?;
    for result in &results {
        let target = directory.join(format!("{stem}-{}.{extension}", result.page_index + 1));
        write_atomic(&target, &result.bytes)?;
    }
    println!(
        "已导出 {} 页 {format_label}（{dpi} DPI）→ {output} 所在目录",
        results.len()
    );
    Ok(())
}

fn cmd_text(args: &[String]) -> Result<()> {
    cmd_document_export(args, "text", export_text)
}

fn cmd_html(args: &[String]) -> Result<()> {
    cmd_document_export(args, "html", export_html)
}

fn cmd_document_export(
    args: &[String],
    command: &str,
    exporter: fn(&[u8]) -> Result<String>,
) -> Result<()> {
    let mut input: Option<String> = None;
    let mut output: Option<String> = None;
    let mut index = 0;
    while index < args.len() {
        let arg = args[index].as_str();
        match arg {
            "-o" | "--output" => output = Some(next_value(args, &mut index, arg)?),
            _ if arg.starts_with('-') => {
                return Err(PageLensError::invalid(format!("未知选项：{arg}")));
            }
            _ if input.is_none() => input = Some(arg.to_owned()),
            _ => {
                return Err(PageLensError::invalid(format!(
                    "{command} 仅接受一个输入 PDF"
                )));
            }
        }
        index += 1;
    }
    let input = input.ok_or_else(|| PageLensError::invalid(format!("{command} 缺少输入 PDF")))?;
    let bytes = read_file(&input)?;
    let content = exporter(&bytes)?;
    match output {
        Some(output) => {
            write_atomic(&output, content.as_bytes())?;
            println!(
                "已导出 {command} → {output}（{} 字符）",
                content.chars().count()
            );
        }
        None => println!("{content}"),
    }
    Ok(())
}

fn cmd_img2pdf(args: &[String]) -> Result<()> {
    let mut inputs: Vec<String> = Vec::new();
    let mut output: Option<String> = None;
    let mut paper = String::from("a4");
    let mut margin: f32 = 0.0;
    let mut dpi: f64 = 96.0;
    let mut index = 0;
    while index < args.len() {
        let arg = args[index].as_str();
        match arg {
            "-o" | "--output" => output = Some(next_value(args, &mut index, arg)?),
            "--paper" => paper = next_value(args, &mut index, arg)?,
            "--margin" => {
                let value = next_value(args, &mut index, arg)?;
                margin = value
                    .parse()
                    .map_err(|_| PageLensError::invalid(format!("无效页边距：{value}")))?;
            }
            "--dpi" => {
                let value = next_value(args, &mut index, arg)?;
                dpi = value
                    .parse()
                    .map_err(|_| PageLensError::invalid(format!("无效 DPI：{value}")))?;
            }
            _ if arg.starts_with('-') => {
                return Err(PageLensError::invalid(format!("未知选项：{arg}")));
            }
            _ => inputs.push(arg.to_owned()),
        }
        index += 1;
    }
    let output = output.ok_or_else(|| PageLensError::invalid("img2pdf 需要用 -o 指定输出 PDF"))?;
    if inputs.is_empty() {
        return Err(PageLensError::invalid(
            "img2pdf 至少需要一张图片（JPG / PNG / WebP / BMP / TIFF）",
        ));
    }
    let page_mode = if paper.eq_ignore_ascii_case("image") || paper.eq_ignore_ascii_case("auto") {
        ImagePageMode::ImageSize
    } else {
        ImagePageMode::FitPaper(paper.clone())
    };
    let options = ImageToPdfOptions {
        page_mode,
        margin_mm: margin,
        default_dpi: dpi,
    };
    options.validate()?;
    let mut images = Vec::with_capacity(inputs.len());
    for path in &inputs {
        images.push(read_file(path)?);
    }
    let pdf = images_to_pdf_bytes(&images, &options)?;
    write_atomic(&output, &pdf)?;
    println!(
        "已把 {} 张图片合成为 PDF → {output}（{} 字节）",
        images.len(),
        pdf.len()
    );
    Ok(())
}
