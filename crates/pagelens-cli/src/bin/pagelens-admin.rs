//! 页见 PageLens 管理命令行：文档加密与元数据读写（M2）。
//!
//! 与主命令 `pagelens` 同包发布，专注安全与文档属性类操作：
//! `encrypt` 设置打开密码/权限密码与权限位，`meta show|set` 读取或改写文档属性。

use pagelens_core::{PageLensError, Result, read_file, write_atomic};
use pagelens_meta::{MetaPatch, read_metadata, write_metadata};
use pagelens_security::{EncryptPermissions, encrypt};

const HELP: &str = "\
页见 PageLens 管理命令 — 加密与文档属性

用法:
  pagelens-admin <命令> [参数]

命令:
  encrypt <PDF> -o 输出.pdf [--user-password 口令] [--owner-password 口令]
          [--no-print | --low-print] [--no-copy] [--no-fill] [--no-comment] [--no-assemble]
                                      设置打开密码/权限密码与权限位（两者不能同时为空）
  meta show <PDF>                     显示标题、作者、主题、关键词、创建工具、生成工具
  meta set <PDF> -o 输出.pdf [--title 标题] [--authors 作者1,作者2]
          [--subject 主题] [--keywords 关键词] [--creator 应用名]
                                      改写文档属性（未指定的项保持原值；传空串表示清空）
  version | --version | -V            显示版本
  help | --help | -h                  显示本帮助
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
            println!("pagelens-admin {}", pagelens_core::VERSION);
            Ok(())
        }
        "encrypt" => cmd_encrypt(rest),
        "meta" => cmd_meta(rest),
        other => Err(PageLensError::invalid(format!(
            "未知命令：{other}（运行 pagelens-admin --help 查看用法）"
        ))),
    }
}

fn next_value(args: &[String], index: &mut usize, flag: &str) -> Result<String> {
    *index += 1;
    args.get(*index)
        .cloned()
        .ok_or_else(|| PageLensError::invalid(format!("选项 {flag} 缺少参数值")))
}

fn cmd_encrypt(args: &[String]) -> Result<()> {
    let mut input: Option<String> = None;
    let mut output: Option<String> = None;
    let mut user_password = String::new();
    let mut owner_password = String::new();
    let mut permissions = EncryptPermissions::default();

    let mut index = 0;
    while index < args.len() {
        let arg = args[index].as_str();
        match arg {
            "-o" | "--output" => output = Some(next_value(args, &mut index, arg)?),
            "--user-password" => user_password = next_value(args, &mut index, arg)?,
            "--owner-password" => owner_password = next_value(args, &mut index, arg)?,
            "--no-print" => permissions.allow_print = false,
            "--low-print" => permissions.allow_high_resolution_print = false,
            "--no-copy" => permissions.allow_copy = false,
            "--no-fill" => permissions.allow_fill_forms = false,
            "--no-comment" => permissions.allow_comment = false,
            "--no-assemble" => permissions.allow_assemble = false,
            _ if arg.starts_with('-') => {
                return Err(PageLensError::invalid(format!("未知选项：{arg}")));
            }
            _ if input.is_none() => input = Some(arg.to_owned()),
            _ => return Err(PageLensError::invalid("encrypt 仅接受一个输入 PDF")),
        }
        index += 1;
    }

    let input = input.ok_or_else(|| PageLensError::invalid("encrypt 缺少输入 PDF"))?;
    let output = output.ok_or_else(|| PageLensError::invalid("encrypt 需要用 -o 指定输出文件"))?;
    let bytes = read_file(&input)?;
    let locked = encrypt(&bytes, &user_password, &owner_password, &permissions)?;
    write_atomic(&output, &locked)?;
    println!(
        "已加密 → {output}（{} → {} 字节）",
        bytes.len(),
        locked.len()
    );
    Ok(())
}

fn cmd_meta(args: &[String]) -> Result<()> {
    let Some(sub) = args.first().map(String::as_str) else {
        return Err(PageLensError::invalid(
            "用法：pagelens-admin meta show <PDF> | meta set <PDF> -o 输出.pdf [选项]",
        ));
    };
    match sub {
        "show" => {
            let input = match &args[1..] {
                [input] if !input.starts_with('-') => input.clone(),
                [] => return Err(PageLensError::invalid("meta show 缺少输入 PDF")),
                _ => return Err(PageLensError::invalid("meta show 仅接受一个输入 PDF")),
            };
            let bytes = read_file(&input)?;
            let meta = read_metadata(&bytes)?;
            println!("文件：{input}");
            println!("标题：{}", meta.title.as_deref().unwrap_or("（未填写）"));
            println!(
                "作者：{}",
                if meta.authors.is_empty() {
                    "（未填写）".to_owned()
                } else {
                    meta.authors.join("、")
                }
            );
            println!("主题：{}", meta.subject.as_deref().unwrap_or("（未填写）"));
            println!(
                "关键词：{}",
                meta.keywords.as_deref().unwrap_or("（未填写）")
            );
            println!(
                "创建工具：{}",
                meta.creator.as_deref().unwrap_or("（未填写）")
            );
            println!(
                "生成工具：{}",
                meta.producer.as_deref().unwrap_or("（未填写）")
            );
            Ok(())
        }
        "set" => {
            let rest = &args[1..];
            let mut input: Option<String> = None;
            let mut output: Option<String> = None;
            let mut patch = MetaPatch::default();
            let mut index = 0;
            while index < rest.len() {
                let arg = rest[index].as_str();
                match arg {
                    "-o" | "--output" => output = Some(next_value(rest, &mut index, arg)?),
                    "--title" => patch.title = Some(next_value(rest, &mut index, arg)?),
                    "--authors" => {
                        let value = next_value(rest, &mut index, arg)?;
                        patch.authors = Some(
                            value
                                .split([',', '，'])
                                .map(|item| item.trim().to_owned())
                                .filter(|item| !item.is_empty())
                                .collect(),
                        );
                    }
                    "--subject" => patch.subject = Some(next_value(rest, &mut index, arg)?),
                    "--keywords" => patch.keywords = Some(next_value(rest, &mut index, arg)?),
                    "--creator" => patch.creator = Some(next_value(rest, &mut index, arg)?),
                    _ if arg.starts_with('-') => {
                        return Err(PageLensError::invalid(format!("未知选项：{arg}")));
                    }
                    _ if input.is_none() => input = Some(arg.to_owned()),
                    _ => return Err(PageLensError::invalid("meta set 仅接受一个输入 PDF")),
                }
                index += 1;
            }
            let input = input.ok_or_else(|| PageLensError::invalid("meta set 缺少输入 PDF"))?;
            let output =
                output.ok_or_else(|| PageLensError::invalid("meta set 需要用 -o 指定输出文件"))?;
            let bytes = read_file(&input)?;
            let updated = write_metadata(&bytes, &patch)?;
            write_atomic(&output, &updated)?;
            println!("已更新文档属性 → {output}（{} 字节）", updated.len());
            Ok(())
        }
        other => Err(PageLensError::invalid(format!(
            "未知子命令：meta {other}（可用 show / set）"
        ))),
    }
}
