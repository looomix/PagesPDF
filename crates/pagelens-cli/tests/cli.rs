use std::path::{Path, PathBuf};
use std::process::{Command, Output};

const MINI_PDF_BASE64: &str = "JVBERi0xLjQKJeLjz9MKMSAwIG9iago8PCAvVHlwZSAvQ2F0YWxvZyAvUGFnZXMgMiAwIFIgPj4KZW5kb2JqCjIgMCBvYmoKPDwgL1R5cGUgL1BhZ2VzIC9LaWRzIFs0IDAgUiA2IDAgUl0gL0NvdW50IDIgPj4KZW5kb2JqCjMgMCBvYmoKPDwgL1R5cGUgL0ZvbnQgL1N1YnR5cGUgL1R5cGUxIC9CYXNlRm9udCAvSGVsdmV0aWNhID4+CmVuZG9iago0IDAgb2JqCjw8IC9UeXBlIC9QYWdlIC9QYXJlbnQgMiAwIFIgL01lZGlhQm94IFswIDAgNjEyIDc5Ml0gL1Jlc291cmNlcyA8PCAvRm9udCA8PCAvRjEgMyAwIFIgPj4gPj4gL0NvbnRlbnRzIDUgMCBSID4+CmVuZG9iago1IDAgb2JqCjw8IC9MZW5ndGggNTQgPj4Kc3RyZWFtCkJUIC9GMSAyNCBUZiA3MiA3MjAgVGQgKEhlbGxvIFBhZ2VMZW5zIC0gUGFnZSAxKSBUaiBFVAplbmRzdHJlYW0KZW5kb2JqCjYgMCBvYmoKPDwgL1R5cGUgL1BhZ2UgL1BhcmVudCAyIDAgUiAvTWVkaWFCb3ggWzAgMCA2MTIgNzkyXSAvUmVzb3VyY2VzIDw8IC9Gb250IDw8IC9GMSAzIDAgUiA+PiA+PiAvQ29udGVudHMgNyAwIFIgPj4KZW5kb2JqCjcgMCBvYmoKPDwgL0xlbmd0aCA1NCA+PgpzdHJlYW0KQlQgL0YxIDI0IFRmIDcyIDcyMCBUZCAoSGVsbG8gUGFnZUxlbnMgLSBQYWdlIDIpIFRqIEVUCmVuZHN0cmVhbQplbmRvYmoKeHJlZgowIDgKMDAwMDAwMDAwMCA2NTUzNSBmIAowMDAwMDAwMDE1IDAwMDAwIG4gCjAwMDAwMDAwNjQgMDAwMDAgbiAKMDAwMDAwMDEyNyAwMDAwMCBuIAowMDAwMDAwMTk3IDAwMDAwIG4gCjAwMDAwMDAzMjMgMDAwMDAgbiAKMDAwMDAwMDQyNyAwMDAwMCBuIAowMDAwMDAwNTUzIDAwMDAwIG4gCnRyYWlsZXIKPDwgL1NpemUgOCAvUm9vdCAxIDAgUiA+PgpzdGFydHhyZWYKNjU3CiUlRU9GCg==";

fn decode_base64(input: &str) -> Vec<u8> {
    let mut out = Vec::new();
    let mut buffer = 0u32;
    let mut bits = 0u32;
    for byte in input.bytes() {
        let value = match byte {
            b'A'..=b'Z' => byte - b'A',
            b'a'..=b'z' => byte - b'a' + 26,
            b'0'..=b'9' => byte - b'0' + 52,
            b'+' => 62,
            b'/' => 63,
            b'=' | b'\n' | b'\r' => continue,
            other => panic!("invalid base64 byte: {other}"),
        };
        buffer = (buffer << 6) | u32::from(value);
        bits += 6;
        if bits >= 8 {
            bits -= 8;
            out.push((buffer >> bits) as u8);
            buffer &= (1 << bits) - 1;
        }
    }
    out
}

fn bin() -> &'static str {
    env!("CARGO_BIN_EXE_pagelens")
}

fn temp_dir(name: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!("pagelens-cli-{name}-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).unwrap();
    dir
}

/// 将内嵌的 2 页最小 PDF 夹具写入临时目录，避免仓库携带二进制测试文件。
fn write_fixture(dir: &Path) -> PathBuf {
    let path = dir.join("mini.pdf");
    std::fs::write(&path, decode_base64(MINI_PDF_BASE64)).unwrap();
    path
}

fn run(args: &[&str]) -> Output {
    Command::new(bin())
        .args(args)
        .output()
        .expect("run pagelens")
}

fn stdout(output: &Output) -> String {
    String::from_utf8_lossy(&output.stdout).into_owned()
}

fn stderr(output: &Output) -> String {
    String::from_utf8_lossy(&output.stderr).into_owned()
}

#[test]
fn version_and_help_succeed() {
    let output = run(&["--version"]);
    assert!(output.status.success(), "{}", stderr(&output));
    assert!(stdout(&output).contains("pagelens "));

    let output = run(&["--help"]);
    assert!(output.status.success(), "{}", stderr(&output));
    assert!(stdout(&output).contains("extract-text"));
}

#[test]
fn info_reports_pages_and_size() {
    let dir = temp_dir("info");
    let pdf = write_fixture(&dir);
    let output = run(&["info", pdf.to_str().unwrap()]);
    assert!(output.status.success(), "{}", stderr(&output));
    let text = stdout(&output);
    assert!(text.contains("页数：2"), "{text}");
    assert!(text.contains("大小：880 字节"), "{text}");
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn extract_text_reads_both_pages() {
    let dir = temp_dir("extract");
    let pdf = write_fixture(&dir);
    let output = run(&["extract-text", pdf.to_str().unwrap()]);
    assert!(output.status.success(), "{}", stderr(&output));
    let text = stdout(&output);
    assert!(text.contains("Hello PageLens - Page 1"), "{text}");
    assert!(text.contains("Hello PageLens - Page 2"), "{text}");
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn search_reports_hit_pages() {
    let dir = temp_dir("search");
    let pdf = write_fixture(&dir);
    let output = run(&["search", pdf.to_str().unwrap(), "Page"]);
    assert!(output.status.success(), "{}", stderr(&output));
    let text = stdout(&output);
    assert!(text.contains("共 2 页命中"), "{text}");
    assert!(text.contains("第 1 页"), "{text}");
    assert!(text.contains("第 2 页"), "{text}");
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn render_writes_png_file() {
    let dir = temp_dir("render");
    let pdf = write_fixture(&dir);
    let out = dir.join("page.png");
    let output = run(&[
        "render",
        pdf.to_str().unwrap(),
        "2",
        "-o",
        out.to_str().unwrap(),
        "--scale",
        "1",
    ]);
    assert!(output.status.success(), "{}", stderr(&output));
    let bytes = std::fs::read(&out).unwrap();
    assert!(bytes.starts_with(&[0x89, b'P', b'N', b'G']), "应输出 PNG");
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn merge_produces_four_pages() {
    let dir = temp_dir("merge");
    let pdf = write_fixture(&dir);
    let out = dir.join("merged.pdf");
    let input = pdf.to_str().unwrap();
    let output = run(&["merge", "-o", out.to_str().unwrap(), input, input]);
    assert!(output.status.success(), "{}", stderr(&output));
    assert!(stdout(&output).contains("共 4 页"), "{}", stdout(&output));

    let info = run(&["info", out.to_str().unwrap()]);
    assert!(info.status.success(), "{}", stderr(&info));
    assert!(stdout(&info).contains("页数：4"), "{}", stdout(&info));
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn rejects_page_zero() {
    let dir = temp_dir("pagezero");
    let pdf = write_fixture(&dir);
    let output = run(&["render", pdf.to_str().unwrap(), "0"]);
    assert!(!output.status.success());
    assert!(
        stderr(&output).contains("页码从 1 开始"),
        "{}",
        stderr(&output)
    );
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn annotate_roundtrip_adds_and_lists_markup() {
    let dir = temp_dir("annot");
    let pdf = write_fixture(&dir);
    let output_pdf = dir.join("annotated.pdf");
    let output = run(&[
        "annot",
        "add",
        pdf.to_str().unwrap(),
        "--page",
        "1",
        "--kind",
        "highlight",
        "--rect",
        "72,500,300,530",
        "-c",
        "重点段落",
        "-o",
        output_pdf.to_str().unwrap(),
    ]);
    assert!(output.status.success(), "{}", stderr(&output));
    assert!(output_pdf.exists());

    let listed = run(&["annot", "list", output_pdf.to_str().unwrap()]);
    assert!(listed.status.success(), "{}", stderr(&listed));
    let text = stdout(&listed);
    assert!(text.contains("Highlight"), "{text}");
    assert!(text.contains("重点段落"), "{text}");
}

#[test]
fn outline_of_plain_fixture_is_empty() {
    let dir = temp_dir("outline");
    let pdf = write_fixture(&dir);
    let output = run(&["outline", pdf.to_str().unwrap()]);
    assert!(output.status.success(), "{}", stderr(&output));
    assert!(stdout(&output).contains("没有大纲"), "{}", stdout(&output));
}

#[test]
fn pages_commands_organise_fixture() {
    let dir = temp_dir("pages");
    let pdf = write_fixture(&dir);
    let input = pdf.to_str().unwrap();

    let extracted = dir.join("one.pdf");
    let output = run(&[
        "pages",
        "extract",
        input,
        "--pages",
        "2",
        "-o",
        extracted.to_str().unwrap(),
    ]);
    assert!(output.status.success(), "{}", stderr(&output));
    let info = run(&["info", extracted.to_str().unwrap()]);
    assert!(stdout(&info).contains("页数：1"), "{}", stdout(&info));

    let rotated = dir.join("rotated.pdf");
    let output = run(&[
        "pages",
        "rotate",
        input,
        "--pages",
        "1",
        "--angle",
        "90",
        "-o",
        rotated.to_str().unwrap(),
    ]);
    assert!(output.status.success(), "{}", stderr(&output));

    let reordered = dir.join("reordered.pdf");
    let output = run(&[
        "pages",
        "reorder",
        input,
        "--order",
        "2,1",
        "-o",
        reordered.to_str().unwrap(),
    ]);
    assert!(output.status.success(), "{}", stderr(&output));

    let inserted = dir.join("inserted.pdf");
    let output = run(&[
        "pages",
        "insert",
        input,
        "--at",
        "3",
        "--count",
        "1",
        "--size",
        "a4",
        "-o",
        inserted.to_str().unwrap(),
    ]);
    assert!(output.status.success(), "{}", stderr(&output));
    let info = run(&["info", inserted.to_str().unwrap()]);
    assert!(stdout(&info).contains("页数：3"), "{}", stdout(&info));

    let deleted = dir.join("deleted.pdf");
    let output = run(&[
        "pages",
        "delete",
        input,
        "--pages",
        "1",
        "-o",
        deleted.to_str().unwrap(),
    ]);
    assert!(output.status.success(), "{}", stderr(&output));

    let split_prefix = dir.join("split.pdf");
    let output = run(&[
        "pages",
        "split",
        input,
        "--every",
        "1",
        "-o",
        split_prefix.to_str().unwrap(),
    ]);
    assert!(output.status.success(), "{}", stderr(&output));
    assert!(dir.join("split-1.pdf").exists());
    assert!(dir.join("split-2.pdf").exists());

    let bad = run(&[
        "pages",
        "rotate",
        input,
        "--pages",
        "1",
        "--angle",
        "45",
        "-o",
        rotated.to_str().unwrap(),
    ]);
    assert!(!bad.status.success());
}

#[test]
fn flatten_and_sanitise_succeed() {
    let dir = temp_dir("clean");
    let pdf = write_fixture(&dir);
    let input = pdf.to_str().unwrap();

    let flat = dir.join("flat.pdf");
    let output = run(&["flatten", input, "-o", flat.to_str().unwrap()]);
    assert!(output.status.success(), "{}", stderr(&output));
    assert!(flat.exists());

    let clean = dir.join("clean.pdf");
    let output = run(&["sanitise", input, "-o", clean.to_str().unwrap()]);
    assert!(output.status.success(), "{}", stderr(&output));
    assert!(stdout(&output).contains("元数据"), "{}", stdout(&output));
    let info = run(&["info", clean.to_str().unwrap()]);
    assert!(stdout(&info).contains("页数：2"), "{}", stdout(&info));
}
