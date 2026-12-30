//! 页见 PageLens 导出命令行（M3）：页面 PNG 导出与整篇文本导出。

use pagelens_convert::{
    ImageExportOptions, ImageFormat, export_page_png, export_page_total, export_text,
};
use pagelens_core::{PageLensError, Result, read_file, write_atomic};

const HELP: &str = "\
页见 PageLens 导出命令 — 页面图片与文本导出

用法:
  pagelens-export <命令> [参数]

命令:
  png <PDF> [--page N | --all] [--dpi 150] -o 输出
                                      导出页面为 PNG（默认第 1 页；--all 输出 前缀-1.png、前缀-2.png …）
  text <PDF> [-o 输出.txt]             导出整篇文本（不指定 -o 则打印到标准输出）
  pages <PDF>                          显示页数
  version | --version | -V             显示版本
  help | --help | -h                   显示本帮助

示例:
  pagelens-export png 论文.pdf --page 1 --dpi 300 -o cover.png
  pagelens-export png 论文.pdf --all -o out/page.png
  pagelens-export text 论文.pdf -o paper.txt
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
        "png" => cmd_png(rest),
        "text" => cmd_text(rest),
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

fn cmd_png(args: &[String]) -> Result<()> {
    let mut input: Option<String> = None;
    let mut output: Option<String> = None;
    let mut page: Option<usize> = None;
    let mut all = false;
    let mut dpi: u32 = 150;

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
            "--all" => all = true,
            "--dpi" => {
                let value = next_value(args, &mut index, arg)?;
                dpi = value
                    .parse()
                    .map_err(|_| PageLensError::invalid(format!("无效 DPI：{value}")))?;
            }
            _ if arg.starts_with('-') => {
                return Err(PageLensError::invalid(format!("未知选项：{arg}")));
            }
            _ if input.is_none() => input = Some(arg.to_owned()),
            _ => return Err(PageLensError::invalid("png 仅接受一个输入 PDF")),
        }
        index += 1;
    }

    let input = input.ok_or_else(|| PageLensError::invalid("png 缺少输入 PDF"))?;
    if all && page.is_some() {
        return Err(PageLensError::invalid("--page 与 --all 不能同时使用"));
    }
    let bytes = read_file(&input)?;
    let options = ImageExportOptions {
        format: ImageFormat::Png,
        dpi,
        ..ImageExportOptions::default()
    };
    options.validate()?;

    if all {
        let output =
            output.ok_or_else(|| PageLensError::invalid("png --all 需要用 -o 指定文件名前缀"))?;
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
        let total = export_page_total(&bytes)?;
        for page_index in 0..total {
            let png = export_page_png(&bytes, page_index, &options)?;
            let target = directory.join(format!("{stem}-{}.png", page_index + 1));
            write_atomic(&target, &png)?;
        }
        println!("已导出 {total} 页 PNG（{dpi} DPI）→ {output} 所在目录");
        return Ok(());
    }

    let page = page.unwrap_or(1);
    let output = output.unwrap_or_else(|| format!("page-{page}.png"));
    let png = export_page_png(&bytes, page - 1, &options)?;
    write_atomic(&output, &png)?;
    println!(
        "已导出第 {page} 页 PNG（{dpi} DPI）→ {output}（{} 字节）",
        png.len()
    );
    Ok(())
}

fn cmd_text(args: &[String]) -> Result<()> {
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
            _ => return Err(PageLensError::invalid("text 仅接受一个输入 PDF")),
        }
        index += 1;
    }
    let input = input.ok_or_else(|| PageLensError::invalid("text 缺少输入 PDF"))?;
    let bytes = read_file(&input)?;
    let text = export_text(&bytes)?;
    match output {
        Some(output) => {
            write_atomic(&output, text.as_bytes())?;
            println!("已导出文本 → {output}（{} 字符）", text.chars().count());
        }
        None => println!("{text}"),
    }
    Ok(())
}
