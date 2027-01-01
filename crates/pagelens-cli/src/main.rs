//! 页见 PageLens 命令行工具。
//!
//! M0 最小闭环：渲染页面、提取文本（NFKC 归一化）、全文搜索、合并保存。
//! 后续里程碑在同一 CLI 上扩展批注/表单、密文、压缩、OCR 与批处理子命令。

mod batch;

use std::path::Path;

use laminapdf::{Document, MergeInput, MergeOptions, SaveOptions};
use pagelens_annot::{AnnotationKind, AnnotationRequest, Rect, add_annotations, list_annotations};
use pagelens_core::{PageLensError, Result, VERSION, entropy_seed, read_file, write_atomic};
use pagelens_render::{page_count, render_page_png};
use pagelens_text::{extract_text, outline, search};
use pagelens_tools::{
    delete_pages, extract_pages, flatten_form, insert_blank_pages, reorder_pages, rotate_pages,
    sanitise, split_every,
};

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
  outline <PDF>                                      查看文档大纲（书签）
  annot list <PDF>                                   列出文档中的批注
  annot add <PDF> --page N --kind 类型 --rect x0,y0,x1,y1 [-c 文字] -o 输出.pdf
                                                     添加批注（highlight/underline/strikeout/squiggly/note）
  pages rotate <PDF> --pages 1,3 --angle 90 -o 输出.pdf   旋转指定页（角度为 90 的倍数）
  pages delete <PDF> --pages 1,3 -o 输出.pdf              删除指定页
  pages extract <PDF> --pages 1,3 -o 输出.pdf             按顺序提取指定页为新 PDF
  pages reorder <PDF> --order 3,1,2 -o 输出.pdf           按新顺序重排全部页面
  pages insert <PDF> --at 2 [--count 1] [--size a4] -o 输出.pdf
                                                     在第 N 页前插入空白页（位置可为总页数+1 追加）
  pages split <PDF> --every 2 -o 前缀.pdf                 按固定页数拆分，输出 前缀-1.pdf、前缀-2.pdf …
  flatten <PDF> -o 输出.pdf                           展平表单（填写值绘制进页面）
  sanitise <PDF> -o 输出.pdf                          生成安全分享副本（清理元数据/脚本/隐藏内容）
  ocr <PDF> [--pages 1,3] [--dpi 300] [-o 文本.txt]   离线 OCR 识别文字（不指定 -o 输出到标准输出）
  ocr <PDF> --searchable -o 输出.pdf [--font 字体]     生成双层可搜索 PDF（栅格页 + 不可见文字层）
  to-image <PDF> -o 前缀 [--format png|jpeg] [--dpi 150] [--quality 88] [--pages 1,3 | --all]
                                                     导出页面为图片（单页直接写出 -o；多页生成 前缀-N.png/jpg）
  img2pdf -o 输出.pdf [--paper a4|image] [--margin 0] [--dpi 96] 图片...
                                                     把 JPG/PNG/WebP/BMP/TIFF 合成为 PDF（每图一页）
  watermark <PDF> --text 文字 -o 输出.pdf [--size 48] [--opacity 30] [--angle 45] [--pages 1,3] [--font 字体]
                                                     添加文字水印
  compress <PDF> -o 输出.pdf [--mode lossless|raster] [--dpi 150] [--quality 75]
                                                     压缩文档（无损结构压缩 / 栅格 JPEG 压缩）
  redact <PDF> --page N --rect x,y,w,h [--rect ...] [--dpi 150] -o 输出.pdf
                                                     密文涂黑指定页的矩形区域（永久不可恢复）
  batch <动作> --input 文件/目录/通配符... --output-dir 目录 [--template 模板] [--json]
                                                     批处理：to-image / ocr / compress / watermark；模板支持 {name} {ext} {action} {index} {page}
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
        "outline" => cmd_outline(rest),
        "annot" => cmd_annot(rest),
        "pages" => cmd_pages(rest),
        "flatten" => cmd_flatten(rest),
        "sanitise" => cmd_sanitise(rest),
        "ocr" => cmd_ocr(rest),
        "to-image" => cmd_to_image(rest),
        "img2pdf" => cmd_img2pdf(rest),
        "watermark" => cmd_watermark(rest),
        "compress" => cmd_compress(rest),
        "redact" => cmd_redact(rest),
        "batch" => batch::run(rest),
        other => Err(PageLensError::invalid(format!(
            "未知命令：{other}（运行 pagelens --help 查看用法）"
        ))),
    }
}

pub(crate) fn next_value(args: &[String], index: &mut usize, flag: &str) -> Result<String> {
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
        .save(&SaveOptions::new().with_entropy_seed(entropy_seed()?))
        .map_err(|error| PageLensError::operation(format!("保存合并结果失败：{error}")))?;

    write_atomic(&output, &saved.bytes)?;
    println!(
        "已合并 {} 个文件，共 {pages} 页 → {output}（{} 字节）",
        inputs.len(),
        saved.bytes.len()
    );
    Ok(())
}

fn cmd_outline(args: &[String]) -> Result<()> {
    let input = single_input(args, "outline")?;
    let bytes = read_file(&input)?;
    let entries = outline(&bytes)?;
    if entries.is_empty() {
        println!("该文档没有大纲");
        return Ok(());
    }
    for entry in entries {
        let indent = "  ".repeat(entry.depth);
        match entry.page_index {
            Some(page) => println!("{indent}{}  → 第 {} 页", entry.title, page + 1),
            None => println!("{indent}{}", entry.title),
        }
    }
    Ok(())
}

fn cmd_annot(args: &[String]) -> Result<()> {
    let Some(sub) = args.first().map(String::as_str) else {
        return Err(PageLensError::invalid(
            "用法：pagelens annot list <PDF> | pagelens annot add <PDF> --page N --kind 类型 --rect x0,y0,x1,y1 -o 输出.pdf",
        ));
    };
    match sub {
        "list" => {
            let input = single_input(&args[1..], "annot list")?;
            let bytes = read_file(&input)?;
            let annotations = list_annotations(&bytes)?;
            if annotations.is_empty() {
                println!("该文档没有批注");
            } else {
                for annotation in annotations {
                    println!(
                        "第 {} 页 · {} · {}{}",
                        annotation.page_index + 1,
                        annotation.subtype,
                        annotation.contents,
                        if annotation.author.is_empty() {
                            String::new()
                        } else {
                            format!("（{}）", annotation.author)
                        }
                    );
                }
            }
            Ok(())
        }
        "add" => {
            let rest = &args[1..];
            let mut input: Option<String> = None;
            let mut page: Option<usize> = None;
            let mut kind: Option<String> = None;
            let mut rect: Option<Rect> = None;
            let mut comment = String::new();
            let mut output: Option<String> = None;
            let mut index = 0;
            while index < rest.len() {
                let arg = rest[index].as_str();
                match arg {
                    "--page" => page = Some(parse_page(&next_value(rest, &mut index, arg)?)?),
                    "--kind" => kind = Some(next_value(rest, &mut index, arg)?),
                    "--rect" => rect = Some(parse_rect(&next_value(rest, &mut index, arg)?)?),
                    "-c" | "--comment" => comment = next_value(rest, &mut index, arg)?,
                    "-o" | "--output" => output = Some(next_value(rest, &mut index, arg)?),
                    _ if arg.starts_with('-') => {
                        return Err(PageLensError::invalid(format!("未知选项：{arg}")));
                    }
                    _ if input.is_none() => input = Some(arg.to_owned()),
                    _ => return Err(PageLensError::invalid("annot add 仅接受一个输入 PDF")),
                }
                index += 1;
            }
            let input = input.ok_or_else(|| PageLensError::invalid("annot add 缺少输入 PDF"))?;
            let page = page.ok_or_else(|| PageLensError::invalid("annot add 缺少 --page"))?;
            let kind = AnnotationKind::parse(
                &kind.ok_or_else(|| PageLensError::invalid("annot add 缺少 --kind"))?,
            )?;
            let rect = rect.ok_or_else(|| PageLensError::invalid("annot add 缺少 --rect"))?;
            let output =
                output.ok_or_else(|| PageLensError::invalid("annot add 需要用 -o 指定输出文件"))?;
            let bytes = read_file(&input)?;
            let updated = add_annotations(
                &bytes,
                &[AnnotationRequest {
                    page_index: page - 1,
                    kind,
                    rect,
                    comment,
                }],
                "PageLens CLI",
            )?;
            write_atomic(&output, &updated)?;
            println!(
                "已添加 {} 批注到第 {page} 页 → {output}（{} 字节）",
                kind.as_str(),
                updated.len()
            );
            Ok(())
        }
        other => Err(PageLensError::invalid(format!(
            "未知子命令：annot {other}（可用 list / add）"
        ))),
    }
}

fn parse_rect(value: &str) -> Result<Rect> {
    let parts: Vec<&str> = value.split(',').collect();
    if parts.len() != 4 {
        return Err(PageLensError::invalid(format!(
            "无效矩形：{value}（格式 x0,y0,x1,y1）"
        )));
    }
    let mut numbers = [0.0f32; 4];
    for (slot, part) in numbers.iter_mut().zip(parts) {
        *slot = part
            .trim()
            .parse::<f32>()
            .map_err(|_| PageLensError::invalid(format!("无效矩形坐标：{part}")))?;
    }
    let [x0, y0, x1, y1] = numbers;
    Ok(Rect {
        x: x0.min(x1),
        y: y0.min(y1),
        width: (x1 - x0).abs(),
        height: (y1 - y0).abs(),
    })
}

fn parse_page_list(value: &str) -> Result<Vec<usize>> {
    let mut pages = Vec::new();
    for part in value.split(',') {
        let part = part.trim();
        if part.is_empty() {
            continue;
        }
        pages.push(parse_page(part)? - 1);
    }
    if pages.is_empty() {
        return Err(PageLensError::invalid(
            "页列表不能为空（示例：--pages 1,3）",
        ));
    }
    Ok(pages)
}

fn parse_usize(value: &str, flag: &str) -> Result<usize> {
    value
        .parse::<usize>()
        .map_err(|_| PageLensError::invalid(format!("选项 {flag} 的值无效：{value}")))
}

fn cmd_pages(args: &[String]) -> Result<()> {
    let Some(sub) = args.first().map(String::as_str) else {
        return Err(PageLensError::invalid(
            "用法：pagelens pages rotate|delete|extract|reorder|insert|split <PDF> …（运行 pagelens --help 查看）",
        ));
    };
    let rest = &args[1..];
    let mut input: Option<String> = None;
    let mut pages: Option<Vec<usize>> = None;
    let mut angle: Option<i32> = None;
    let mut at: Option<usize> = None;
    let mut count: u32 = 1;
    let mut size = String::from("a4");
    let mut every: Option<usize> = None;
    let mut output: Option<String> = None;

    let mut index = 0;
    while index < rest.len() {
        let arg = rest[index].as_str();
        match arg {
            "--pages" => pages = Some(parse_page_list(&next_value(rest, &mut index, arg)?)?),
            "--order" => pages = Some(parse_page_list(&next_value(rest, &mut index, arg)?)?),
            "--angle" => {
                let value = next_value(rest, &mut index, arg)?;
                angle = Some(
                    value
                        .parse::<i32>()
                        .map_err(|_| PageLensError::invalid(format!("无效角度：{value}")))?,
                );
            }
            "--at" => at = Some(parse_usize(&next_value(rest, &mut index, arg)?, arg)?),
            "--count" => {
                let value = parse_usize(&next_value(rest, &mut index, arg)?, arg)?;
                count = u32::try_from(value)
                    .map_err(|_| PageLensError::invalid(format!("页数过大：{value}")))?;
            }
            "--size" => size = next_value(rest, &mut index, arg)?,
            "--every" => every = Some(parse_usize(&next_value(rest, &mut index, arg)?, arg)?),
            "-o" | "--output" => output = Some(next_value(rest, &mut index, arg)?),
            _ if arg.starts_with('-') => {
                return Err(PageLensError::invalid(format!("未知选项：{arg}")));
            }
            _ if input.is_none() => input = Some(arg.to_owned()),
            _ => return Err(PageLensError::invalid("pages 仅接受一个输入 PDF")),
        }
        index += 1;
    }

    let input = input.ok_or_else(|| PageLensError::invalid("pages 缺少输入 PDF"))?;
    let bytes = read_file(&input)?;
    let output = output.ok_or_else(|| PageLensError::invalid("pages 需要用 -o 指定输出文件"))?;

    match sub {
        "rotate" => {
            let pages = pages.ok_or_else(|| PageLensError::invalid("pages rotate 缺少 --pages"))?;
            let angle = angle.ok_or_else(|| PageLensError::invalid("pages rotate 缺少 --angle"))?;
            let updated = rotate_pages(&bytes, &pages, angle)?;
            write_atomic(&output, &updated)?;
            println!(
                "已旋转 {} 页（{angle}°）→ {output}（{} 字节）",
                pages.len(),
                updated.len()
            );
        }
        "delete" => {
            let pages = pages.ok_or_else(|| PageLensError::invalid("pages delete 缺少 --pages"))?;
            let updated = delete_pages(&bytes, &pages)?;
            write_atomic(&output, &updated)?;
            println!(
                "已删除 {} 页 → {output}（{} 字节）",
                pages.len(),
                updated.len()
            );
        }
        "extract" => {
            let pages =
                pages.ok_or_else(|| PageLensError::invalid("pages extract 缺少 --pages"))?;
            let updated = extract_pages(&bytes, &pages)?;
            write_atomic(&output, &updated)?;
            println!(
                "已提取 {} 页 → {output}（{} 字节）",
                pages.len(),
                updated.len()
            );
        }
        "reorder" => {
            let order =
                pages.ok_or_else(|| PageLensError::invalid("pages reorder 缺少 --order"))?;
            let updated = reorder_pages(&bytes, &order)?;
            write_atomic(&output, &updated)?;
            println!(
                "已按新顺序重排 {} 页 → {output}（{} 字节）",
                order.len(),
                updated.len()
            );
        }
        "insert" => {
            let at = at.ok_or_else(|| PageLensError::invalid("pages insert 缺少 --at"))?;
            let updated = insert_blank_pages(&bytes, at.saturating_sub(1), count, &size)?;
            write_atomic(&output, &updated)?;
            println!(
                "已在第 {at} 页前插入 {count} 张空白页 → {output}（{} 字节）",
                updated.len()
            );
        }
        "split" => {
            let every = every.ok_or_else(|| PageLensError::invalid("pages split 缺少 --every"))?;
            let parts = split_every(&bytes, every)?;
            let (stem, directory) = split_output_prefix(&output)?;
            for (part_index, part) in parts.iter().enumerate() {
                let path = directory.join(format!("{stem}-{}.pdf", part_index + 1));
                write_atomic(&path, part)?;
                println!("已写出第 {} 份 → {}", part_index + 1, path.display());
            }
            println!("共拆分为 {} 份（每份 {every} 页）", parts.len());
        }
        other => {
            return Err(PageLensError::invalid(format!(
                "未知子命令：pages {other}（可用 rotate / delete / extract / reorder / insert / split）"
            )));
        }
    }
    Ok(())
}

fn split_output_prefix(output: &str) -> Result<(String, std::path::PathBuf)> {
    let path = Path::new(output);
    let stem = path
        .file_stem()
        .and_then(|stem| stem.to_str())
        .filter(|stem| !stem.is_empty())
        .ok_or_else(|| PageLensError::invalid(format!("无效输出文件名：{output}")))?
        .to_owned();
    let directory = path
        .parent()
        .filter(|parent| !parent.as_os_str().is_empty())
        .map(Path::to_path_buf)
        .unwrap_or_else(|| std::path::PathBuf::from("."));
    Ok((stem, directory))
}

fn single_input_with_output(args: &[String], command: &str) -> Result<(String, String)> {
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
    let output = output
        .ok_or_else(|| PageLensError::invalid(format!("{command} 需要用 -o 指定输出文件")))?;
    Ok((input, output))
}

fn cmd_flatten(args: &[String]) -> Result<()> {
    let (input, output) = single_input_with_output(args, "flatten")?;
    let bytes = read_file(&input)?;
    let updated = flatten_form(&bytes)?;
    write_atomic(&output, &updated)?;
    println!("已展平表单 → {output}（{} 字节）", updated.len());
    Ok(())
}

fn cmd_sanitise(args: &[String]) -> Result<()> {
    let (input, output) = single_input_with_output(args, "sanitise")?;
    let bytes = read_file(&input)?;
    let (summary, clean) = sanitise(&bytes)?;
    write_atomic(&output, &clean)?;
    println!("{}", summary.to_text());
    println!(
        "已生成安全分享副本 → {output}（{} → {} 字节）",
        bytes.len(),
        clean.len()
    );
    Ok(())
}

fn parse_int_pages(value: &str) -> Result<Vec<usize>> {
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
        return Err(PageLensError::invalid("页列表不能为空"));
    }
    Ok(pages)
}

pub(crate) fn default_cjk_font_candidates() -> &'static [&'static str] {
    &[
        "C:/Windows/Fonts/msyh.ttc",
        "C:/Windows/Fonts/simsun.ttc",
        "C:/Windows/Fonts/simhei.ttf",
        "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc",
        "/usr/share/fonts/opentype/noto/NotoSerifCJK-Regular.ttc",
        "/usr/share/fonts/truetype/arphic/uming.ttc",
        "/System/Library/Fonts/PingFang.ttc",
    ]
}

pub(crate) fn load_font(explicit: Option<&str>) -> Result<Vec<u8>> {
    if let Some(path) = explicit {
        return read_file(path);
    }
    for candidate in default_cjk_font_candidates() {
        if let Ok(bytes) = std::fs::read(candidate) {
            return Ok(bytes);
        }
    }
    Err(PageLensError::invalid(
        "未找到可用的中文字体，请用 --font 指定字体文件（TTF/OTF/TTC）",
    ))
}

fn cmd_ocr(args: &[String]) -> Result<()> {
    use pagelens_ocr::{OcrEngine, OcrLanguage, OcrOptions};

    let mut input: Option<String> = None;
    let mut output: Option<String> = None;
    let mut pages: Vec<usize> = Vec::new();
    let mut dpi: u32 = 300;
    let mut model_dir: Option<String> = None;
    let mut searchable = false;
    let mut font: Option<String> = None;
    let mut quality: u8 = 80;
    let mut index = 0;
    while index < args.len() {
        let arg = args[index].as_str();
        match arg {
            "-o" | "--output" => output = Some(next_value(args, &mut index, arg)?),
            "--pages" => {
                let value = next_value(args, &mut index, arg)?;
                pages = parse_int_pages(&value)?;
            }
            "--dpi" => {
                let value = next_value(args, &mut index, arg)?;
                dpi = value
                    .parse()
                    .map_err(|_| PageLensError::invalid(format!("无效 DPI：{value}")))?;
            }
            "--model-dir" => model_dir = Some(next_value(args, &mut index, arg)?),
            "--searchable" => searchable = true,
            "--font" => font = Some(next_value(args, &mut index, arg)?),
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
            _ => return Err(PageLensError::invalid("ocr 仅接受一个输入 PDF")),
        }
        index += 1;
    }
    let input = input.ok_or_else(|| PageLensError::invalid("ocr 缺少输入 PDF"))?;
    let bytes = read_file(&input)?;
    let options = OcrOptions {
        language: OcrLanguage::ChineseSimplified,
        dpi,
        ..OcrOptions::default()
    };
    let dir = model_dir.map_or_else(pagelens_ocr::default_model_dir, std::path::PathBuf::from);
    let mut engine = OcrEngine::from_dir(&dir)?;

    if searchable {
        let output = output
            .ok_or_else(|| PageLensError::invalid("ocr --searchable 需要用 -o 指定输出 PDF"))?;
        let font_bytes = load_font(font.as_deref())?;
        let searchable_pdf =
            engine.make_searchable_pdf(&bytes, &pages, &options, quality, &font_bytes)?;
        write_atomic(&output, &searchable_pdf)?;
        println!(
            "已生成双层可搜索 PDF → {output}（{} 字节）",
            searchable_pdf.len()
        );
        return Ok(());
    }

    let results = engine.recognize_pdf(&bytes, &pages, &options)?;
    let mut text = String::new();
    let mut line_count = 0usize;
    let mut low_confidence = 0usize;
    for (position, page) in results.iter().enumerate() {
        if position > 0 {
            text.push_str("\n\n");
        }
        for line in &page.lines {
            line_count += 1;
            if line.is_low_confidence(&options) {
                low_confidence += 1;
            }
            text.push_str(&line.text);
            text.push('\n');
        }
    }
    match output {
        Some(output) => {
            write_atomic(&output, text.as_bytes())?;
            println!(
                "已识别 {} 页、{} 行文字（其中 {} 行低置信度）→ {output}",
                results.len(),
                line_count,
                low_confidence
            );
        }
        None => print!("{text}"),
    }
    Ok(())
}

fn cmd_to_image(args: &[String]) -> Result<()> {
    use pagelens_convert::{ImageExportOptions, ImageFormat, export_pages};

    let mut input: Option<String> = None;
    let mut output: Option<String> = None;
    let mut format = ImageFormat::Png;
    let mut dpi: u32 = 150;
    let mut quality: u8 = 88;
    let mut pages: Vec<usize> = Vec::new();
    let mut all = false;
    let mut index = 0;
    while index < args.len() {
        let arg = args[index].as_str();
        match arg {
            "-o" | "--output" => output = Some(next_value(args, &mut index, arg)?),
            "--format" | "--to" => {
                let value = next_value(args, &mut index, arg)?;
                format = match value.to_ascii_lowercase().as_str() {
                    "png" => ImageFormat::Png,
                    "jpeg" | "jpg" => ImageFormat::Jpeg,
                    other => {
                        return Err(PageLensError::invalid(format!(
                            "不支持的图片格式：{other}（支持 png / jpeg）"
                        )));
                    }
                };
            }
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
            "--pages" => {
                let value = next_value(args, &mut index, arg)?;
                pages = parse_int_pages(&value)?;
            }
            "--all" => all = true,
            _ if arg.starts_with('-') => {
                return Err(PageLensError::invalid(format!("未知选项：{arg}")));
            }
            _ if input.is_none() => input = Some(arg.to_owned()),
            _ => return Err(PageLensError::invalid("to-image 仅接受一个输入 PDF")),
        }
        index += 1;
    }
    if all && !pages.is_empty() {
        return Err(PageLensError::invalid("--all 与 --pages 不能同时使用"));
    }
    let input = input.ok_or_else(|| PageLensError::invalid("to-image 缺少输入 PDF"))?;
    let output =
        output.ok_or_else(|| PageLensError::invalid("to-image 需要用 -o 指定输出文件或前缀"))?;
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
    let selected: Vec<usize> = if all {
        Vec::new()
    } else if pages.is_empty() {
        vec![0]
    } else {
        pages
    };
    let results = export_pages(&bytes, &selected, &options)?;
    if results.len() == 1 && !all && !output.contains('-') {
        let result = &results[0];
        let target = if std::path::Path::new(&output).extension().is_some() {
            output.clone()
        } else {
            format!("{output}.{extension}")
        };
        write_atomic(&target, &result.bytes)?;
        println!(
            "已导出第 {} 页 → {target}（{} 字节）",
            result.page_index + 1,
            result.bytes.len()
        );
        return Ok(());
    }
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
    for result in &results {
        let target = directory.join(format!("{stem}-{}.{extension}", result.page_index + 1));
        write_atomic(&target, &result.bytes)?;
    }
    println!("已导出 {} 页 → {output} 所在目录", results.len());
    Ok(())
}

fn cmd_img2pdf(args: &[String]) -> Result<()> {
    use pagelens_convert::{ImagePageMode, ImageToPdfOptions, images_to_pdf_bytes};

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
        return Err(PageLensError::invalid("img2pdf 至少需要一张图片"));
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

fn cmd_watermark(args: &[String]) -> Result<()> {
    use pagelens_stamp::text_watermark;

    let mut input: Option<String> = None;
    let mut output: Option<String> = None;
    let mut text: Option<String> = None;
    let mut size: f64 = 48.0;
    let mut opacity: f64 = 0.3;
    let mut angle: f64 = 45.0;
    let mut hideable = true;
    let mut pages: Vec<usize> = Vec::new();
    let mut font: Option<String> = None;
    let mut index = 0;
    while index < args.len() {
        let arg = args[index].as_str();
        match arg {
            "-o" | "--output" => output = Some(next_value(args, &mut index, arg)?),
            "--text" => text = Some(next_value(args, &mut index, arg)?),
            "--size" => {
                let value = next_value(args, &mut index, arg)?;
                size = value
                    .parse()
                    .map_err(|_| PageLensError::invalid(format!("无效字号：{value}")))?;
            }
            "--opacity" => {
                let value = next_value(args, &mut index, arg)?;
                let percent: f64 = value
                    .parse()
                    .map_err(|_| PageLensError::invalid(format!("无效透明度：{value}")))?;
                opacity = (percent / 100.0).clamp(0.0, 1.0);
            }
            "--angle" => {
                let value = next_value(args, &mut index, arg)?;
                angle = value
                    .parse()
                    .map_err(|_| PageLensError::invalid(format!("无效角度：{value}")))?;
            }
            "--pages" => {
                let value = next_value(args, &mut index, arg)?;
                pages = parse_int_pages(&value)?;
            }
            "--font" => font = Some(next_value(args, &mut index, arg)?),
            "--no-hide" => hideable = false,
            _ if arg.starts_with('-') => {
                return Err(PageLensError::invalid(format!("未知选项：{arg}")));
            }
            _ if input.is_none() => input = Some(arg.to_owned()),
            _ => return Err(PageLensError::invalid("watermark 仅接受一个输入 PDF")),
        }
        index += 1;
    }
    let input = input.ok_or_else(|| PageLensError::invalid("watermark 缺少输入 PDF"))?;
    let output =
        output.ok_or_else(|| PageLensError::invalid("watermark 需要用 -o 指定输出 PDF"))?;
    let text =
        text.ok_or_else(|| PageLensError::invalid("watermark 需要用 --text 指定水印文字"))?;
    let bytes = read_file(&input)?;
    let font_bytes = load_font(font.as_deref())?;
    let updated = text_watermark(
        &bytes,
        &pages,
        &text,
        size,
        opacity,
        angle,
        hideable,
        Some(&font_bytes),
    )?;
    write_atomic(&output, &updated)?;
    println!("已添加水印 → {output}（{} 字节）", updated.len());
    Ok(())
}

fn cmd_compress(args: &[String]) -> Result<()> {
    use pagelens_optimize::{compress_lossless, compress_raster};

    let mut input: Option<String> = None;
    let mut output: Option<String> = None;
    let mut mode = String::from("lossless");
    let mut dpi: f32 = 150.0;
    let mut quality: u8 = 75;
    let mut index = 0;
    while index < args.len() {
        let arg = args[index].as_str();
        match arg {
            "-o" | "--output" => output = Some(next_value(args, &mut index, arg)?),
            "--mode" => mode = next_value(args, &mut index, arg)?,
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
            _ => return Err(PageLensError::invalid("compress 仅接受一个输入 PDF")),
        }
        index += 1;
    }
    let input = input.ok_or_else(|| PageLensError::invalid("compress 缺少输入 PDF"))?;
    let output = output.ok_or_else(|| PageLensError::invalid("compress 需要用 -o 指定输出 PDF"))?;
    let bytes = read_file(&input)?;
    let updated = match mode.to_ascii_lowercase().as_str() {
        "lossless" => compress_lossless(&bytes)?,
        "raster" => compress_raster(&bytes, dpi, quality)?,
        other => {
            return Err(PageLensError::invalid(format!(
                "未知压缩模式：{other}（支持 lossless / raster）"
            )));
        }
    };
    write_atomic(&output, &updated)?;
    println!(
        "已压缩 → {output}（{} → {} 字节）",
        bytes.len(),
        updated.len()
    );
    Ok(())
}

fn cmd_redact(args: &[String]) -> Result<()> {
    use pagelens_redact::{RedactRect, redact_page};

    let mut input: Option<String> = None;
    let mut output: Option<String> = None;
    let mut page: Option<usize> = None;
    let mut rects: Vec<RedactRect> = Vec::new();
    let mut dpi: f32 = 150.0;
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
                page = Some(parsed - 1);
            }
            "--rect" => {
                let value = next_value(args, &mut index, arg)?;
                let rect = parse_rect(&value)?;
                rects.push(RedactRect {
                    x: rect.x,
                    y: rect.y,
                    width: rect.width,
                    height: rect.height,
                });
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
            _ if input.is_none() => input = Some(arg.to_owned()),
            _ => return Err(PageLensError::invalid("redact 仅接受一个输入 PDF")),
        }
        index += 1;
    }
    let input = input.ok_or_else(|| PageLensError::invalid("redact 缺少输入 PDF"))?;
    let output = output.ok_or_else(|| PageLensError::invalid("redact 需要用 -o 指定输出 PDF"))?;
    let page = page.ok_or_else(|| PageLensError::invalid("redact 需要用 --page 指定页码"))?;
    if rects.is_empty() {
        return Err(PageLensError::invalid(
            "redact 至少需要一个 --rect x,y,宽,高（单位 pt）",
        ));
    }
    let bytes = read_file(&input)?;
    let updated = redact_page(&bytes, page, &rects, dpi)?;
    write_atomic(&output, &updated)?;
    println!("已完成密文涂黑 → {output}（{} 字节）", updated.len());
    Ok(())
}
