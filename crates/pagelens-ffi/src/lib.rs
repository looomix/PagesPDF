//! 页见 PageLens 的 FFI / JNI 边界。
//!
//! Windows 桌面（JVM）与 Android 共用同一套 JNI 导出方法，对应 Kotlin 侧
//! `com.loomix.yejian.core.NativeBridge` 的 native 方法。文档以不透明句柄（`jlong`）
//! 登记在进程内会话表中，由 Kotlin 侧在关闭文档时显式释放；无效或已关闭的句柄
//! 会返回异常而不是解引用野指针。
//!
//! 同时保留稳定的 C ABI 版本探针，供未来非 JVM 前端与打包脚本自检使用。

// 仅本 crate 的 FFI 导出需要 `#[unsafe(no_mangle)]`；其余代码仍禁止 unsafe。
#![allow(unsafe_code)]

use std::collections::HashMap;
use std::ffi::c_char;
use std::path::Path;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, LazyLock, Mutex};

use jni::JNIEnv;
use jni::objects::{JByteArray, JIntArray, JObject, JObjectArray, JString};
use jni::sys::{jboolean, jbyteArray, jfloat, jint, jlong, jstring};

use laminapdf::{Document, MergeInput, MergeOptions, SaveOptions};
use pagelens_annot::{AnnotationKind, AnnotationRequest, Rect, add_annotations, list_annotations};
use pagelens_core::{ABI_VERSION, PageLensError, Result, VERSION, entropy_seed, read_file, write_atomic};
use pagelens_meta::{MetaPatch, read_metadata, write_metadata};
use pagelens_render::{page_count, page_sizes, render_page_png};
use pagelens_security::{EncryptPermissions, decrypt, encrypt};
use pagelens_text::{extract_text, outline, page_lines, search};
use pagelens_tools::{
    delete_pages, extract_pages, flatten_form, insert_blank_pages, reorder_pages, rotate_pages,
    sanitise,
};

mod m2;
mod m3;
mod m4;

static VERSION_C: &[u8] = concat!(env!("CARGO_PKG_VERSION"), "\0").as_bytes();

/// 句柄到文档字节的会话表。句柄单调递增，不复用，避免关闭后的旧句柄命中新文档。
static SESSIONS: LazyLock<Mutex<HashMap<jlong, Arc<Vec<u8>>>>> =
    LazyLock::new(|| Mutex::new(HashMap::new()));
static NEXT_HANDLE: AtomicI64 = AtomicI64::new(1);

fn lock_sessions() -> std::sync::MutexGuard<'static, HashMap<jlong, Arc<Vec<u8>>>> {
    SESSIONS
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
}

fn insert_session(bytes: Vec<u8>) -> jlong {
    let handle = NEXT_HANDLE.fetch_add(1, Ordering::Relaxed);
    lock_sessions().insert(handle, Arc::new(bytes));
    handle
}

fn session_bytes(handle: jlong) -> Result<Arc<Vec<u8>>> {
    lock_sessions().get(&handle).cloned().ok_or_else(|| {
        PageLensError::invalid(format!("无效的文档会话句柄（可能已关闭）：{handle}"))
    })
}

fn remove_session(handle: jlong) -> bool {
    lock_sessions().remove(&handle).is_some()
}

/// 打开字节内容前先验证可解析并记入会话表。
fn open_session_bytes(bytes: Vec<u8>) -> Result<jlong> {
    page_count(&bytes)?;
    Ok(insert_session(bytes))
}

fn open_session_path(path: &str) -> Result<jlong> {
    open_session_bytes(read_file(path)?)
}

/// 用打开密码解密后建立文档会话（用于打开带打开密码的 PDF）。
fn open_session_bytes_with_password(bytes: Vec<u8>, password: &str) -> Result<jlong> {
    let unlocked = decrypt(&bytes, password)?;
    open_session_bytes(unlocked)
}

fn open_session_path_with_password(path: &str, password: &str) -> Result<jlong> {
    let bytes = read_file(path)?;
    open_session_bytes_with_password(bytes, password)
}

/// 如果目标文件名已存在，自动追加 `-2`、`-3`… 后缀，避免目录导出静默覆盖已有文件。
pub(crate) fn unique_output_path(dir: &Path, file_name: &str) -> std::path::PathBuf {
    let candidate = dir.join(file_name);
    if !candidate.exists() {
        return candidate;
    }
    let path = Path::new(file_name);
    let stem = path.file_stem().and_then(|value| value.to_str()).unwrap_or("output");
    let extension = path.extension().and_then(|value| value.to_str());
    for suffix in 2..10000u32 {
        let name = match extension {
            Some(ext) => format!("{stem}-{suffix}.{ext}"),
            None => format!("{stem}-{suffix}"),
        };
        let candidate = dir.join(name);
        if !candidate.exists() {
            return candidate;
        }
    }
    dir.join(file_name)
}

fn normalize_search_output(bytes: &[u8], query: &str) -> Result<String> {
    let hits = search(bytes, query)?;
    let mut lines = Vec::with_capacity(hits.len());
    for hit in hits {
        let snippet = hit
            .snippet
            .replace(['\r', '\n'], " ")
            .split_whitespace()
            .collect::<Vec<_>>()
            .join(" ");
        lines.push(format!("{}\t{snippet}", hit.page));
    }
    Ok(lines.join("\n"))
}

fn merge_documents(input_paths: &[String], output_path: &str) -> Result<usize> {
    if input_paths.is_empty() {
        return Err(PageLensError::invalid("合并至少需要一个输入 PDF"));
    }
    let mut merge_inputs = Vec::with_capacity(input_paths.len());
    for path in input_paths {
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
        .map_err(|error| PageLensError::operation(format!("读取合并结果页数失败：{error}")))?
        as usize;
    let saved = merged
        .save(&SaveOptions::new().with_entropy_seed(entropy_seed()?))
        .map_err(|error| PageLensError::operation(format!("保存合并结果失败：{error}")))?;
    write_atomic(output_path, &saved.bytes)?;
    Ok(pages)
}

fn merge_byte_documents(documents: &[Vec<u8>]) -> Result<Vec<u8>> {
    if documents.is_empty() {
        return Err(PageLensError::invalid("合并至少需要一个输入 PDF"));
    }
    let inputs: Vec<MergeInput> = documents
        .iter()
        .enumerate()
        .map(|(index, bytes)| MergeInput::new(bytes.clone()).with_title(format!("document-{}", index + 1)))
        .collect();
    let mut merged = Document::merge(inputs, MergeOptions::default())
        .map_err(|error| PageLensError::operation(format!("合并失败：{error}")))?;
    merged
        .save(&SaveOptions::new().with_entropy_seed(entropy_seed()?))
        .map(|saved| saved.bytes)
        .map_err(|error| PageLensError::operation(format!("保存合并结果失败：{error}")))
}

fn throw_runtime(env: &mut JNIEnv<'_>, message: impl AsRef<str>) {
    let _ = env.throw_new("java/lang/RuntimeException", message.as_ref());
}

fn byte_array(env: &mut JNIEnv<'_>, bytes: &[u8]) -> jbyteArray {
    match env.byte_array_from_slice(bytes) {
        Ok(array) => array.into_raw(),
        Err(error) => {
            throw_runtime(env, format!("创建字节数组失败：{error}"));
            std::ptr::null_mut()
        }
    }
}

fn new_java_string(env: &mut JNIEnv<'_>, value: &str) -> jstring {
    match env.new_string(value) {
        Ok(text) => text.into_raw(),
        Err(error) => {
            throw_runtime(env, format!("创建 Java 字符串失败：{error}"));
            std::ptr::null_mut()
        }
    }
}

fn java_string(env: &mut JNIEnv<'_>, value: &JString<'_>) -> std::result::Result<String, String> {
    env.get_string(value)
        .map(Into::into)
        .map_err(|error| format!("读取 Java 字符串失败：{error}"))
}

// ---------------------------------------------------------------------------
// C ABI 版本探针
// ---------------------------------------------------------------------------

/// 返回 FFI ABI 版本号（不兼容变更时递增）。
#[unsafe(no_mangle)]
pub extern "C" fn pagelens_abi_version() -> u32 {
    ABI_VERSION
}

/// 返回以 NUL 结尾的 UTF-8 版本字符串指针（静态存储，调用方不得释放）。
#[unsafe(no_mangle)]
pub extern "C" fn pagelens_version() -> *const c_char {
    VERSION_C.as_ptr().cast::<c_char>()
}

/// 返回 crate 版本号（供 Rust 侧测试/诊断使用）。
pub fn version() -> &'static str {
    VERSION
}

// ---------------------------------------------------------------------------
// JNI：com.loomix.yejian.core.NativeBridge
// ---------------------------------------------------------------------------

/// `NativeBridge.nativeAbiVersion(): Int`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeAbiVersion<'local>(
    _env: JNIEnv<'local>,
    _this: JObject<'local>,
) -> jint {
    ABI_VERSION as jint
}

/// `NativeBridge.nativeVersion(): String`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeVersion<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
) -> jstring {
    new_java_string(&mut env, VERSION)
}

/// `NativeBridge.nativeOpenPath(path: String): Long`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeOpenPath<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    path: JString<'local>,
) -> jlong {
    let path = match java_string(&mut env, &path) {
        Ok(path) => path,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    match open_session_path(&path) {
        Ok(handle) => handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

/// `NativeBridge.nativeOpenBytes(bytes: ByteArray): Long`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeOpenBytes<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    bytes: JByteArray<'local>,
) -> jlong {
    let bytes = match env.convert_byte_array(&bytes) {
        Ok(bytes) => bytes,
        Err(error) => {
            throw_runtime(&mut env, format!("读取字节数组失败：{error}"));
            return 0;
        }
    };
    match open_session_bytes(bytes) {
        Ok(handle) => handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

/// `NativeBridge.nativeOpenBytesWithPassword(bytes: ByteArray, password: String): Long`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeOpenBytesWithPassword<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    bytes: JByteArray<'local>,
    password: JString<'local>,
) -> jlong {
    let password = match java_string(&mut env, &password) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let bytes = match env.convert_byte_array(&bytes) {
        Ok(bytes) => bytes,
        Err(error) => {
            throw_runtime(&mut env, format!("读取字节数组失败：{error}"));
            return 0;
        }
    };
    match open_session_bytes_with_password(bytes, &password) {
        Ok(handle) => handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

/// `NativeBridge.nativeOpenPathWithPassword(path: String, password: String): Long`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeOpenPathWithPassword<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    path: JString<'local>,
    password: JString<'local>,
) -> jlong {
    let path = match java_string(&mut env, &path) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let password = match java_string(&mut env, &password) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    match open_session_path_with_password(&path, &password) {
        Ok(handle) => handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

/// `NativeBridge.nativePageSizes(handle): String` —— 每页一行 `宽\t高`（pt，已含旋转）。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativePageSizes<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
) -> jstring {
    let result = (|| -> Result<String> {
        let bytes = session_bytes(handle)?;
        let sizes = page_sizes(&bytes)?;
        Ok(sizes
            .into_iter()
            .map(|(width, height)| format!("{width}\t{height}"))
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

/// `NativeBridge.nativePageCount(handle: Long): Int`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativePageCount<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
) -> jint {
    let result = session_bytes(handle).and_then(|bytes| page_count(&bytes));
    match result {
        Ok(pages) => pages as jint,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

/// `NativeBridge.nativeRenderPagePng(handle: Long, pageIndex: Int, scale: Float): ByteArray`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeRenderPagePng<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    page_index: jint,
    scale: jfloat,
) -> jbyteArray {
    let result = (|| -> Result<Vec<u8>> {
        let page_index = usize::try_from(page_index)
            .map_err(|_| PageLensError::invalid(format!("无效页码：{page_index}")))?;
        let bytes = session_bytes(handle)?;
        Ok(render_page_png(&bytes, page_index, scale)?.png)
    })();
    match result {
        Ok(png) => match env.byte_array_from_slice(&png) {
            Ok(array) => array.into_raw(),
            Err(error) => {
                throw_runtime(&mut env, format!("创建字节数组失败：{error}"));
                std::ptr::null_mut()
            }
        },
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            std::ptr::null_mut()
        }
    }
}

/// `NativeBridge.nativeExtractText(handle: Long, raw: Boolean): String`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeExtractText<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    raw: jboolean,
) -> jstring {
    let result = (|| -> Result<String> {
        let bytes = session_bytes(handle)?;
        let extracted = extract_text(&bytes)?;
        Ok(if raw != 0 {
            extracted.raw_text
        } else {
            extracted.text
        })
    })();
    match result {
        Ok(text) => new_java_string(&mut env, &text),
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            std::ptr::null_mut()
        }
    }
}

/// `NativeBridge.nativeSearch(handle: Long, query: String): String`
///
/// 返回每页首次命中的文本：每行 `页码\t摘要`（页码从 1 开始）。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeSearch<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    query: JString<'local>,
) -> jstring {
    let query = match java_string(&mut env, &query) {
        Ok(query) => query,
        Err(error) => {
            throw_runtime(&mut env, error);
            return std::ptr::null_mut();
        }
    };
    let result = (|| -> Result<String> {
        let bytes = session_bytes(handle)?;
        normalize_search_output(&bytes, &query)
    })();
    match result {
        Ok(text) => new_java_string(&mut env, &text),
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            std::ptr::null_mut()
        }
    }
}

/// `NativeBridge.nativeMerge(inputPaths: Array<String>, outputPath: String): Int`
///
/// 合并多个 PDF 并原子写出到 `outputPath`，返回合并后的总页数。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeMerge<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    input_paths: JObjectArray<'local>,
    output_path: JString<'local>,
) -> jint {
    let output_path = match java_string(&mut env, &output_path) {
        Ok(path) => path,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let paths = match collect_string_array(&mut env, &input_paths) {
        Ok(paths) => paths,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    match merge_documents(&paths, &output_path) {
        Ok(pages) => pages as jint,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

/// 合并多个内存中的 PDF 字节数组并返回合并结果的字节数组，供界面直接替换文档而无需落盘。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeMergeBytes<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    inputs: JObjectArray<'local>,
) -> jbyteArray {
    let result = (|| -> Result<Vec<u8>> {
        let count = env
            .get_array_length(&inputs)
            .map_err(|error| PageLensError::operation(format!("读取合并输入数量失败：{error}")))?;
        let mut documents = Vec::with_capacity(count as usize);
        for index in 0..count {
            let element = env
                .get_object_array_element(&inputs, index)
                .map_err(|error| PageLensError::operation(format!("读取合并输入失败：{error}")))?;
            let array: JByteArray = element.into();
            let bytes = env
                .convert_byte_array(&array)
                .map_err(|error| PageLensError::operation(format!("读取合并输入字节失败：{error}")))?;
            documents.push(bytes);
        }
        merge_byte_documents(&documents)
    })();
    match result {
        Ok(bytes) => match env.byte_array_from_slice(&bytes) {
            Ok(array) => array.into_raw(),
            Err(error) => {
                throw_runtime(&mut env, format!("创建合并结果字节数组失败：{error}"));
                std::ptr::null_mut()
            }
        },
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            std::ptr::null_mut()
        }
    }
}

/// `NativeBridge.nativeClose(handle: Long)`
///
/// 释放文档会话；重复关闭同一句柄是安全的空操作。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeClose<'local>(
    _env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
) {
    let _ = remove_session(handle);
}

fn sanitize_field(value: &str) -> String {
    value.replace(['\t', '\r', '\n'], " ")
}

fn rect_xyxy(rect: &Rect) -> String {
    format!(
        "{:.2},{:.2},{:.2},{:.2}",
        rect.x,
        rect.y,
        rect.x + rect.width,
        rect.y + rect.height
    )
}

fn outline_string(bytes: &[u8]) -> Result<String> {
    let entries = outline(bytes)?;
    let lines: Vec<String> = entries
        .into_iter()
        .map(|entry| {
            let page = entry
                .page_index
                .map(|index| index.to_string())
                .unwrap_or_else(|| "-1".to_owned());
            format!(
                "{}\t{}\t{}",
                entry.depth,
                page,
                sanitize_field(&entry.title)
            )
        })
        .collect();
    Ok(lines.join("\n"))
}

fn page_lines_string(bytes: &[u8], page_index: usize) -> Result<String> {
    let lines = page_lines(bytes, page_index)?;
    let formatted: Vec<String> = lines
        .into_iter()
        .map(|line| {
            format!(
                "{:.2},{:.2},{:.2},{:.2}\t{}",
                line.x0,
                line.y0,
                line.x1,
                line.y1,
                sanitize_field(&line.text)
            )
        })
        .collect();
    Ok(formatted.join("\n"))
}

fn annotations_string(bytes: &[u8]) -> Result<String> {
    let annotations = list_annotations(bytes)?;
    let lines: Vec<String> = annotations
        .into_iter()
        .map(|annotation| {
            let rect = annotation
                .rect
                .map(|rect| rect_xyxy(&rect))
                .unwrap_or_else(|| "0.00,0.00,0.00,0.00".to_owned());
            format!(
                "{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}",
                annotation.page_index,
                sanitize_field(&annotation.subtype),
                rect,
                sanitize_field(&annotation.id),
                annotation.flags,
                sanitize_field(&annotation.state),
                sanitize_field(&annotation.reply_to),
                sanitize_field(&annotation.contents)
            )
        })
        .collect();
    Ok(lines.join("\n"))
}

fn add_annotation_bytes(
    bytes: &[u8],
    page_index: usize,
    kind: &str,
    corners: [f32; 4],
    comment: &str,
) -> Result<Vec<u8>> {
    let [x0, y0, x1, y1] = corners;
    let kind = AnnotationKind::parse(kind)?;
    let left = x0.min(x1);
    let top = y0.min(y1);
    let width = (x1 - x0).abs().max(1.0);
    let height = (y1 - y0).abs().max(1.0);
    let request = AnnotationRequest {
        page_index,
        kind,
        rect: Rect {
            x: left,
            y: top,
            width,
            height,
        },
        comment: comment.to_owned(),
    };
    add_annotations(bytes, &[request], "PageLens")
}

fn collect_string_array(
    env: &mut JNIEnv<'_>,
    paths: &JObjectArray<'_>,
) -> std::result::Result<Vec<String>, String> {
    let length = env
        .get_array_length(paths)
        .map_err(|error| format!("读取字符串数组长度失败：{error}"))?;
    let mut values = Vec::with_capacity(length as usize);
    for index in 0..length {
        let element = env
            .get_object_array_element(paths, index)
            .map_err(|error| format!("读取字符串数组元素失败：{error}"))?;
        let element = JString::from(element);
        values.push(java_string(env, &element)?);
    }
    Ok(values)
}

/// `NativeBridge.nativeOutline(handle: Long): String` —— 每行 `depth\tpageIndex\ttitle`。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeOutline<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
) -> jstring {
    let result = session_bytes(handle).and_then(|bytes| outline_string(&bytes));
    match result {
        Ok(text) => new_java_string(&mut env, &text),
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            std::ptr::null_mut()
        }
    }
}

/// `NativeBridge.nativePageLines(handle: Long, pageIndex: Int): String`
/// —— 每行 `x0,y0,x1,y1\ttext`（pt，左上角原点）。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativePageLines<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    page_index: jint,
) -> jstring {
    let result = (|| -> Result<String> {
        let page_index = usize::try_from(page_index)
            .map_err(|_| PageLensError::invalid(format!("无效页码：{page_index}")))?;
        let bytes = session_bytes(handle)?;
        page_lines_string(&bytes, page_index)
    })();
    match result {
        Ok(text) => new_java_string(&mut env, &text),
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            std::ptr::null_mut()
        }
    }
}

/// `NativeBridge.nativeListAnnotations(handle: Long): String`
/// —— 每行 `pageIndex\tsubtype\tx0,y0,x1,y1\tcontents`。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeListAnnotations<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
) -> jstring {
    let result = session_bytes(handle).and_then(|bytes| annotations_string(&bytes));
    match result {
        Ok(text) => new_java_string(&mut env, &text),
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            std::ptr::null_mut()
        }
    }
}

/// `NativeBridge.nativeAddAnnotation(handle, pageIndex, kind, x0, y0, x1, y1, comment): Long`
/// —— 返回写入了批注的新文档会话句柄；调用方用完应关闭旧句柄。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeAddAnnotation<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    page_index: jint,
    kind: JString<'local>,
    x0: jfloat,
    y0: jfloat,
    x1: jfloat,
    y1: jfloat,
    comment: JString<'local>,
) -> jlong {
    let kind = match java_string(&mut env, &kind) {
        Ok(kind) => kind,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let comment = match java_string(&mut env, &comment) {
        Ok(comment) => comment,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        let page_index = usize::try_from(page_index)
            .map_err(|_| PageLensError::invalid(format!("无效页码：{page_index}")))?;
        let bytes = session_bytes(handle)?;
        let updated = add_annotation_bytes(&bytes, page_index, &kind, [x0, y0, x1, y1], &comment)?;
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

fn collect_int_array(env: &mut JNIEnv<'_>, array: &JIntArray<'_>) -> Result<Vec<usize>> {
    if array.is_null() {
        return Ok(Vec::new());
    }
    let length = env
        .get_array_length(array)
        .map_err(|error| PageLensError::operation(format!("读取整数数组失败：{error}")))?;
    if length <= 0 {
        return Ok(Vec::new());
    }
    let mut values = vec![0i32; length as usize];
    env.get_int_array_region(array, 0, &mut values)
        .map_err(|error| PageLensError::operation(format!("读取整数数组失败：{error}")))?;
    values
        .into_iter()
        .map(|value| {
            usize::try_from(value)
                .map_err(|_| PageLensError::invalid(format!("页索引不能为负数：{value}")))
        })
        .collect()
}

/// 把页面整理操作作用在会话字节上，返回新的 PDF 字节。
fn organise_session(
    bytes: &[u8],
    op: &str,
    pages: &[usize],
    a: i32,
    b: i32,
    text: &str,
) -> Result<Vec<u8>> {
    match op {
        "rotate" => rotate_pages(bytes, pages, a),
        "delete" => delete_pages(bytes, pages),
        "extract" => extract_pages(bytes, pages),
        "reorder" => reorder_pages(bytes, pages),
        "insert" => {
            let at = usize::try_from(a)
                .map_err(|_| PageLensError::invalid(format!("无效插入位置：{a}")))?;
            let count = u32::try_from(b)
                .map_err(|_| PageLensError::invalid(format!("无效插入页数：{b}")))?;
            insert_blank_pages(bytes, at, count, text)
        }
        "flatten" => flatten_form(bytes),
        "sanitise" => sanitise(bytes).map(|(_, clean)| clean),
        other => Err(PageLensError::invalid(format!(
            "未知整理操作：{other}（可用 rotate / delete / extract / reorder / insert / flatten / sanitise）"
        ))),
    }
}

/// `NativeBridge.nativeOrganise(handle, op, pages, a, b, text): Long`
///
/// 对会话执行页面整理并返回新会话句柄（原会话保持不变）：
/// - `rotate`：旋转 `pages`，`a` 为角度（90 的倍数）；
/// - `delete` / `extract` / `reorder`：`pages` 分别为待删页、提取页、完整新顺序（0 起始）；
/// - `insert`：`a` 为插入位置（0 起始，可等于页数），`b` 为页数，`text` 为尺寸名；
/// - `flatten`：展平表单；`sanitise`：生成安全分享副本（这三项忽略其余参数）。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeOrganise<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    op: JString<'local>,
    pages: JIntArray<'local>,
    a: jint,
    b: jint,
    text: JString<'local>,
) -> jlong {
    let op = match java_string(&mut env, &op) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let text = match java_string(&mut env, &text) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        let pages = collect_int_array(&mut env, &pages)?;
        let bytes = session_bytes(handle)?;
        let updated = organise_session(&bytes, &op, &pages, a, b, &text)?;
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

/// `NativeBridge.nativeBytes(handle: Long): ByteArray` —— 取当前会话的完整 PDF 字节。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeBytes<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
) -> jbyteArray {
    let result = session_bytes(handle).map(|bytes| bytes.as_ref().clone());
    match result {
        Ok(bytes) => match env.byte_array_from_slice(&bytes) {
            Ok(array) => array.into_raw(),
            Err(error) => {
                throw_runtime(&mut env, format!("创建字节数组失败：{error}"));
                std::ptr::null_mut()
            }
        },
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            std::ptr::null_mut()
        }
    }
}

/// `NativeBridge.nativeSave(handle: Long, path: String)` —— 把当前会话字节原子写入文件。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeSave<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    path: JString<'local>,
) {
    let path = match java_string(&mut env, &path) {
        Ok(path) => path,
        Err(error) => {
            throw_runtime(&mut env, error);
            return;
        }
    };
    let result = (|| -> Result<()> {
        let bytes = session_bytes(handle)?;
        write_atomic(&path, &bytes)
    })();
    if let Err(error) = result {
        throw_runtime(&mut env, error.to_string());
    }
}

/// 权限位掩码：打印 / 高分辨率打印 / 复制 / 填写表单 / 批注 / 装配页面。
const PERM_PRINT: jint = 1;
const PERM_HIGH_RES_PRINT: jint = 2;
const PERM_COPY: jint = 4;
const PERM_FILL_FORMS: jint = 8;
const PERM_COMMENT: jint = 16;
const PERM_ASSEMBLE: jint = 32;

fn permissions_from_mask(mask: jint) -> EncryptPermissions {
    let allow_print = mask & PERM_PRINT != 0;
    EncryptPermissions {
        allow_print,
        allow_high_resolution_print: allow_print && (mask & PERM_HIGH_RES_PRINT != 0),
        allow_copy: mask & PERM_COPY != 0,
        allow_fill_forms: mask & PERM_FILL_FORMS != 0,
        allow_comment: mask & PERM_COMMENT != 0,
        allow_assemble: mask & PERM_ASSEMBLE != 0,
    }
}

/// `NativeBridge.nativeEncrypt(handle, userPassword, ownerPassword, permissionsMask): Long`
///
/// 为会话设置打开密码与权限密码并返回新会话句柄（原会话保持不变）。
/// 权限位见 `PERM_*`；`ownerPassword` 传空串时由内核自动生成所有者口令。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeEncrypt<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    user_password: JString<'local>,
    owner_password: JString<'local>,
    permissions_mask: jint,
) -> jlong {
    let user_password = match java_string(&mut env, &user_password) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let owner_password = match java_string(&mut env, &owner_password) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        let bytes = session_bytes(handle)?;
        let permissions = permissions_from_mask(permissions_mask);
        let locked = encrypt(&bytes, &user_password, &owner_password, &permissions)?;
        Ok(insert_session(locked))
    })();
    match result {
        Ok(handle) => handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

/// `NativeBridge.nativeMetaRead(handle): String`
///
/// 返回 `字段\t值` 逐行文本，字段依次为 title / authors / subject / keywords / creator / producer，
/// 缺失字段值为空串；authors 以 `; ` 连接。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeMetaRead<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
) -> jstring {
    let result = (|| -> Result<String> {
        let bytes = session_bytes(handle)?;
        let meta = read_metadata(&bytes)?;
        let clean = |value: Option<String>| -> String {
            value.unwrap_or_default().replace(['\r', '\n', '\t'], " ")
        };
        let lines = [
            format!("title\t{}", clean(meta.title)),
            format!("authors\t{}", clean(Some(meta.authors.join("; ")))),
            format!("subject\t{}", clean(meta.subject)),
            format!("keywords\t{}", clean(meta.keywords)),
            format!("creator\t{}", clean(meta.creator)),
            format!("producer\t{}", clean(meta.producer)),
        ];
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

/// `NativeBridge.nativeMetaWrite(handle, title, authors, subject, keywords, creator): Long`
///
/// 写入文档属性并返回新会话句柄（原会话保持不变）；`authors` 以 `;` 分隔多个作者。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeMetaWrite<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    title: JString<'local>,
    authors: JString<'local>,
    subject: JString<'local>,
    keywords: JString<'local>,
    creator: JString<'local>,
) -> jlong {
    let read_all = |env: &mut JNIEnv<'local>| -> std::result::Result<(String, String, String, String, String), String> {
        Ok((
            java_string(env, &title)?,
            java_string(env, &authors)?,
            java_string(env, &subject)?,
            java_string(env, &keywords)?,
            java_string(env, &creator)?,
        ))
    };
    let (title, authors, subject, keywords, creator) = match read_all(&mut env) {
        Ok(values) => values,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        let bytes = session_bytes(handle)?;
        let author_list: Vec<String> = authors
            .split(';')
            .map(|author| author.trim().to_owned())
            .filter(|author| !author.is_empty())
            .collect();
        let patch = MetaPatch {
            title: Some(title),
            authors: Some(author_list),
            subject: Some(subject),
            keywords: Some(keywords),
            creator: Some(creator),
        };
        let updated = write_metadata(&bytes, &patch)?;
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn exposes_consistent_version() {
        assert_eq!(pagelens_abi_version(), ABI_VERSION);
        assert!(!version().is_empty());
        assert!(VERSION_C.ends_with(&[0]));
    }

    #[test]
    fn session_registry_rejects_unknown_and_closed_handles() {
        let handle = insert_session(b"session-data".to_vec());
        assert_eq!(
            session_bytes(handle).expect("句柄应存在").as_slice(),
            b"session-data"
        );
        assert!(remove_session(handle));
        assert!(!remove_session(handle));
        assert!(matches!(
            session_bytes(handle),
            Err(PageLensError::InvalidInput(_))
        ));
    }

    #[test]
    fn organise_rejects_unknown_operation() {
        assert!(matches!(
            organise_session(b"%PDF-1.4", "unknown", &[], 0, 0, ""),
            Err(PageLensError::InvalidInput(_))
        ));
    }

    #[test]
    fn merge_rejects_empty_inputs() {
        assert!(matches!(
            merge_documents(&[], "/tmp/should-not-exist.pdf"),
            Err(PageLensError::InvalidInput(_))
        ));
    }
}

