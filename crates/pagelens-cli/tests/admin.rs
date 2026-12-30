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
    env!("CARGO_BIN_EXE_pagelens-admin")
}

fn temp_dir(name: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!("pagelens-admin-{name}-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).unwrap();
    dir
}

fn write_fixture(dir: &Path) -> PathBuf {
    let path = dir.join("mini.pdf");
    std::fs::write(&path, decode_base64(MINI_PDF_BASE64)).unwrap();
    path
}

fn run(args: &[&str]) -> Output {
    Command::new(bin())
        .args(args)
        .output()
        .expect("run pagelens-admin")
}

fn stdout(output: &Output) -> String {
    String::from_utf8_lossy(&output.stdout).into_owned()
}

fn stderr(output: &Output) -> String {
    String::from_utf8_lossy(&output.stderr).into_owned()
}

#[test]
fn encrypt_requires_a_password() {
    let dir = temp_dir("nopass");
    let pdf = write_fixture(&dir);
    let out = dir.join("locked.pdf");
    let output = run(&[
        "encrypt",
        pdf.to_str().unwrap(),
        "-o",
        out.to_str().unwrap(),
    ]);
    assert!(!output.status.success());
    assert!(
        stderr(&output).contains("不能同时为空"),
        "{}",
        stderr(&output)
    );
    assert!(!out.exists());
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn encrypt_writes_protected_pdf() {
    let dir = temp_dir("encrypt");
    let pdf = write_fixture(&dir);
    let out = dir.join("locked.pdf");
    let output = run(&[
        "encrypt",
        pdf.to_str().unwrap(),
        "--user-password",
        "open-sesame",
        "--owner-password",
        "owner-key",
        "--no-copy",
        "--low-print",
        "-o",
        out.to_str().unwrap(),
    ]);
    assert!(output.status.success(), "{}", stderr(&output));
    let bytes = std::fs::read(&out).unwrap();
    assert!(bytes.starts_with(b"%PDF-"));
    assert!(bytes.windows(8).any(|window| window == b"/Encrypt"));
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn meta_show_and_set_roundtrip() {
    let dir = temp_dir("meta");
    let pdf = write_fixture(&dir);
    let input = pdf.to_str().unwrap();

    let initial = run(&["meta", "show", input]);
    assert!(initial.status.success(), "{}", stderr(&initial));
    assert!(
        stdout(&initial).contains("标题：（未填写）"),
        "{}",
        stdout(&initial)
    );

    let out = dir.join("meta.pdf");
    let output = run(&[
        "meta",
        "set",
        input,
        "--title",
        "季度报告",
        "--authors",
        "张三, 李四",
        "--subject",
        "财务",
        "--keywords",
        "报告,财务",
        "--creator",
        "页见 PageLens",
        "-o",
        out.to_str().unwrap(),
    ]);
    assert!(output.status.success(), "{}", stderr(&output));

    let shown = run(&["meta", "show", out.to_str().unwrap()]);
    assert!(shown.status.success(), "{}", stderr(&shown));
    let text = stdout(&shown);
    assert!(text.contains("标题：季度报告"), "{text}");
    assert!(text.contains("作者：张三、李四"), "{text}");
    assert!(text.contains("主题：财务"), "{text}");
    assert!(text.contains("关键词：报告,财务"), "{text}");
    assert!(text.contains("创建工具：页见 PageLens"), "{text}");
    let _ = std::fs::remove_dir_all(&dir);
}
