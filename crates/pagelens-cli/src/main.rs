//! 页见 PageLens 命令行工具。
//!
//! M0 最小闭环：渲染页面、提取文本（NFKC 归一化）、全文搜索、合并保存。
//! 后续里程碑在同一 CLI 上扩展批注/表单、密文、压缩、OCR 与批处理子命令。

use std::path::Path;

use laminapdf::{Document, MergeInput, MergeOptions, SaveOptions};
use pagelens_core::{PageLensError, Result, VERSION, read_file, write_atomic};
use pagelens_render::{page_count, render_page_png};
use pagelens_text::{extract_text, search};

const HELP: &str = "\
页见 PageLens CLI — 每一页，都看得见、改得动

用法:
  pagelens <命令> [参数]

命令:
  info <PDF>                                        显示页数与文件大小
  render <PDF> <页码> [-o 输出.png] [--scale 倍数]   渲染单页为 PNG（页码从 1 开始；默认 1.5×）
  extract-text <PDF> [-o 输出.txt] [--raw]           提取整篇文本（默认 NFKC 归一化；--raw 输出原文）
  search <PDF> <关键词>                              全文搜索（命中页与上下文摘要）
  merge -o <输出.pdf> <PDF>...                       合并多个 PDF 并保存
  version | --version | -V                           显示版本
  help | --help | -h                                 显示本帮助

示例:
  pagelens info 论文.pdf
  pagelens render 论文.pdf 1 -o cover.png --scale 2
  pagelens extract-text 论文.pdf -o paper.txt
  pagelens search 论文.pdf 深度学习
  pagelens merge -o 合集.pdf a.pdf b.pdf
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
            println!("pagelens {VERSION}");
            Ok(())
        }
        "info" => cmd_info(rest),
        "render" => cmd_render(rest),
        "extract-text" => cmd_extract_text(rest),
        "search" => cmd_search(rest),
        "merge" => cmd_merge(rest),
        other => Err(PageLensError::invalid(format!(
            "未知命令：{other}（运行 pagelens --help 查看用法）"
        ))),
    }
}

fn next_value(args: &[String], index: &mut usize, flag: &str) -> Result<String> {
    *index += 1;
    args.get(*index)
        .cloned()
        .ok_or_else(|| PageLensError::invalid(format!("选项 {flag} 缺少参数值")))
}

fn single_input(args: &[String], command: &str) -> Result<String> {
    match args {
        [input] if !input.starts_with('-') => Ok(input.clone()),
        [] => Err(PageLensError::invalid(format!("{command} 缺少输入 PDF"))),
        _ => Err(PageLensError::invalid(format!(
            "{command} 仅接受一个输入 PDF（运行 pagelens --help 查看用法）"
        ))),
    }
}

fn cmd_info(args: &[String]) -> Result<()> {
    let input = single_input(args, "info")?;
    let bytes = read_file(&input)?;
    let pages = page_count(&bytes)?;
    println!("文件：{input}");
    println!("页数：{pages}");
    println!("大小：{} 字节", bytes.len());
    Ok(())
}

fn cmd_render(args: &[String]) -> Result<()> {
    let mut input: Option<String> = None;
    let mut page: Option<usize> = None;
    let mut output: Option<String> = None;
    let mut scale: f32 = 1.5;

    let mut index = 0;
    while index < args.len() {
        let arg = args[index].as_str();
        match arg {
            "-o" | "--output" => output = Some(next_value(args, &mut index, arg)?),
            "--scale" => {
                let value = next_value(args, &mut index, arg)?;
                scale = parse_scale(&value)?;
            }
            _ if arg.starts_with("--scale=") => scale = parse_scale(&arg["--scale=".len()..])?,
            _ if arg.starts_with('-') => {
                return Err(PageLensError::invalid(format!("未知选项：{arg}")));
            }
            _ if input.is_none() => input = Some(arg.to_owned()),
            _ if page.is_none() => page = Some(parse_page(arg)?),
            _ => return Err(PageLensError::invalid("render 仅接受一个 PDF 与一个页码")),
        }
        index += 1;
    }

    let input = input.ok_or_else(|| PageLensError::invalid("render 缺少输入 PDF"))?;
    let page = page.ok_or_else(|| PageLensError::invalid("render 缺少页码（从 1 开始）"))?;
    let output = output.unwrap_or_else(|| format!("page-{page}.png"));
    let bytes = read_file(&input)?;
    let rendered = render_page_png(&bytes, page - 1, scale)?;
    write_atomic(&output, &rendered.png)?;
    println!(
        "已渲染第 {page} 页（共 {} 页）→ {output}（{} 字节，缩放 {scale}×）",
        rendered.page_count,
        rendered.png.len()
    );
    Ok(())
}

fn parse_page(value: &str) -> Result<usize> {
    let page: usize = value
        .parse()
        .map_err(|_| PageLensError::invalid(format!("无效页码：{value}（页码从 1 开始）")))?;
    if page == 0 {
        return Err(PageLensError::invalid("页码从 1 开始"));
    }
    Ok(page)
}

fn parse_scale(value: &str) -> Result<f32> {
    value
        .parse::<f32>()
        .map_err(|_| PageLensError::invalid(format!("无效缩放倍率：{value}")))
}

fn cmd_extract_text(args: &[String]) -> Result<()> {
    let mut input: Option<String> = None;
    let mut output: Option<String> = None;
    let mut raw = false;

    let mut index = 0;
    while index < args.len() {
        let arg = args[index].as_str();
        match arg {
            "-o" | "--output" => output = Some(next_value(args, &mut index, arg)?),
            "--raw" => raw = true,
            _ if arg.starts_with('-') => {
                return Err(PageLensError::invalid(format!("未知选项：{arg}")));
            }
            _ if input.is_none() => input = Some(arg.to_owned()),
            _ => return Err(PageLensError::invalid("extract-text 仅接受一个输入 PDF")),
        }
        index += 1;
    }

    let input = input.ok_or_else(|| PageLensError::invalid("extract-text 缺少输入 PDF"))?;
    let bytes = read_file(&input)?;
    let extracted = extract_text(&bytes)?;
    let text = if raw {
        &extracted.raw_text
    } else {
        &extracted.text
    };

    if let Some(output) = output {
        write_atomic(&output, text.as_bytes())?;
        println!(
            "已提取 {} 页文本 → {output}（{} 字符）",
            extracted.page_count,
            text.chars().count()
        );
    } else {
        println!("{text}");
    }
    Ok(())
}

fn cmd_search(args: &[String]) -> Result<()> {
    let [input, query] = args else {
        return Err(PageLensError::invalid(
            "用法：pagelens search <PDF> <关键词>",
        ));
    };
    let bytes = read_file(input)?;
    let hits = search(&bytes, query)?;
    if hits.is_empty() {
        println!("未找到“{query}”");
    } else {
        println!("共 {} 页命中“{query}”：", hits.len());
        for hit in hits {
            println!("第 {} 页：{}", hit.page, hit.snippet);
        }
    }
    Ok(())
}

fn cmd_merge(args: &[String]) -> Result<()> {
    let mut output: Option<String> = None;
    let mut inputs: Vec<String> = Vec::new();

    let mut index = 0;
    while index < args.len() {
        let arg = args[index].as_str();
        match arg {
            "-o" | "--output" => output = Some(next_value(args, &mut index, arg)?),
            _ if arg.starts_with('-') => {
                return Err(PageLensError::invalid(format!("未知选项：{arg}")));
            }
            _ => inputs.push(arg.to_owned()),
        }
        index += 1;
    }

    let output = output.ok_or_else(|| PageLensError::invalid("merge 需要用 -o 指定输出文件"))?;
    if inputs.is_empty() {
        return Err(PageLensError::invalid("merge 至少需要一个输入 PDF"));
    }

    let mut merge_inputs = Vec::with_capacity(inputs.len());
    for path in &inputs {
        let bytes = read_file(path)?;
        let title = Path::new(path)
            .file_stem()
            .and_then(|stem| stem.to_str())
            .unwrap_or("document")
            .to_owned();
        merge_inputs.push(MergeInput::new(bytes).with_title(title));
    }

    let mut merged = Document::merge(merge_inputs, MergeOptions::default())
        .map_err(|error| PageLensError::operation(format!("合并失败：{error}")))?;
    let pages = merged
        .page_count()
        .map_err(|error| PageLensError::operation(format!("读取合并结果页数失败：{error}")))?;
    let saved = merged
        .save(&SaveOptions::new())
        .map_err(|error| PageLensError::operation(format!("保存合并结果失败：{error}")))?;

    write_atomic(&output, &saved.bytes)?;
    println!(
        "已合并 {} 个文件，共 {pages} 页 → {output}（{} 字节）",
        inputs.len(),
        saved.bytes.len()
    );
    Ok(())
}
