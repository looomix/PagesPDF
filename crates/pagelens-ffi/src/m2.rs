//! M2 内核扩展的 JNI 导出：文字水印、页眉页脚、页面尺寸统一、密文涂黑、
//! 压缩、签名与验签。
//!
//! 三个入口都遵循同一约定：读取会话字节 → 生成新 PDF → 登记为新会话并返回新句柄，
//! 原会话保持不变；出错时向 JVM 抛出 `RuntimeException` 并返回 0。

use jni::JNIEnv;
use jni::objects::{JByteArray, JDoubleArray, JIntArray, JObject, JObjectArray, JString};
use jni::sys::{jboolean, jdouble, jint, jlong, jstring};

use pagelens_core::{PageLensError, Result};
use pagelens_convert::extract_embedded_images;
use pagelens_optimize::{compress_lossless, compress_raster};
use pagelens_paper::resize_pages;
use pagelens_redact::{RedactRect, redact_page};
use pagelens_annot::{delete_annotation, reply_annotation, set_annotation_state, set_annotation_visible};
use pagelens_security::decrypt;
use pagelens_tools::{
    add_bookmark, add_image_signature, add_ink_signature, added_objects_text, create_form_field,
    crop_pages, delete_added_object, delete_bookmark, edit_text_run, fill_form_json, form_fields_text,
    insert_image_box, insert_link_box, insert_pdf_pages, insert_shape_box, insert_text_box,
    move_added_object, outline_items_text, rename_bookmark, replace_pdf_pages, text_runs_text,
};
use pagelens_sign::{SignOptions, pem_to_der_blocks, sign_document, verify_signatures};
use pagelens_stamp::{
    header_footer, image_background, image_watermark, page_numbers, remove_watermarks, text_watermark,
};

use crate::{
    collect_int_array, insert_session, java_string, new_java_string, session_bytes, throw_runtime,
    unique_output_path,
};

/// 把 JNI 字节数组转成可选的字体字节：空数组与 null 都视为“未提供字体”。
fn optional_font(env: &mut JNIEnv<'_>, array: &JByteArray<'_>) -> Result<Option<Vec<u8>>> {
    if array.is_null() {
        return Ok(None);
    }
    let bytes = env
        .convert_byte_array(array)
        .map_err(|error| PageLensError::operation(format!("读取字体字节失败：{error}")))?;
    Ok(if bytes.is_empty() { None } else { Some(bytes) })
}

/// 读取 6 个页眉页脚槽位（顶部左/中/右、底部左/中/右）；null 元素或短数组按空槽处理。
fn read_slots(env: &mut JNIEnv<'_>, slots: &JObjectArray<'_>) -> Result<[Option<String>; 6]> {
    let mut out: [Option<String>; 6] = [None, None, None, None, None, None];
    if slots.is_null() {
        return Ok(out);
    }
    let length = env
        .get_array_length(slots)
        .map_err(|error| PageLensError::operation(format!("读取页眉页脚槽位失败：{error}")))?;
    for index in 0..length.min(6) {
        let element = env
            .get_object_array_element(slots, index)
            .map_err(|error| PageLensError::operation(format!("读取页眉页脚槽位失败：{error}")))?;
        if element.is_null() {
            continue;
        }
        let text = JString::from(element);
        let value = java_string(env, &text).map_err(PageLensError::invalid)?;
        if !value.trim().is_empty() {
            out[index as usize] = Some(value);
        }
    }
    Ok(out)
}

/// `NativeBridge.nativeWatermark(handle, pages, text, size, opacity, angle, hideable, fontBytes): Long`
///
/// 在 `pages`（0 起始，空表示全部页）叠加文字水印；`fontBytes` 可传系统 CJK 字体字节以绘制中文。
#[allow(clippy::too_many_arguments)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeWatermark<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    pages: JIntArray<'local>,
    text: JString<'local>,
    size: jdouble,
    opacity: jdouble,
    angle: jdouble,
    hideable: jboolean,
    font: JByteArray<'local>,
) -> jlong {
    let text = match java_string(&mut env, &text) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        let pages = collect_int_array(&mut env, &pages)?;
        let font = optional_font(&mut env, &font)?;
        let bytes = session_bytes(handle)?;
        let updated = text_watermark(
            &bytes,
            &pages,
            &text,
            size,
            opacity,
            angle,
            hideable != 0,
            font.as_deref(),
        )?;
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

/// `NativeBridge.nativeImageWatermark(handle, pages, imageBytes, opacity, angle, hideable): Long`
///
/// 在 `pages`（0 起始，空表示全部页）叠加图片水印；`imageBytes` 为 JPEG/PNG 字节。
#[allow(clippy::too_many_arguments)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeImageWatermark<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    pages: JIntArray<'local>,
    image: JByteArray<'local>,
    opacity: jdouble,
    angle: jdouble,
    hideable: jboolean,
) -> jlong {
    let result = (|| -> Result<jlong> {
        let pages = collect_int_array(&mut env, &pages)?;
        let image = env
            .convert_byte_array(&image)
            .map_err(|error| PageLensError::operation(format!("读取水印图片失败：{error}")))?;
        let bytes = session_bytes(handle)?;
        let updated = image_watermark(&bytes, &pages, &image, opacity, angle, hideable != 0)?;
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

/// `NativeBridge.nativeRemoveWatermark(handle, pages): Long`
///
/// 删除 `pages`（0 起始，空表示全部页）上由页面标记写入的水印。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeRemoveWatermark<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    pages: JIntArray<'local>,
) -> jlong {
    let result = (|| -> Result<jlong> {
        let pages = collect_int_array(&mut env, &pages)?;
        let bytes = session_bytes(handle)?;
        let updated = remove_watermarks(&bytes, &pages)?;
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

/// `NativeBridge.nativeHeaderFooter(handle, pages, slots, size, date, file, fontBytes): Long`
///
/// 写入页眉页脚；`slots` 为长度 6 的字符串数组（顶部左/中/右、底部左/中/右，null 或空串表示空槽），
/// 文本中可用 `{page}` `{pages}` `{label}` `{date}` `{file}` 占位符。
#[allow(clippy::too_many_arguments)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeHeaderFooter<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    pages: JIntArray<'local>,
    slots: JObjectArray<'local>,
    size: jdouble,
    date: JString<'local>,
    file: JString<'local>,
    font: JByteArray<'local>,
) -> jlong {
    let date = match java_string(&mut env, &date) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let file = match java_string(&mut env, &file) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        let pages = collect_int_array(&mut env, &pages)?;
        let slots = read_slots(&mut env, &slots)?;
        let font = optional_font(&mut env, &font)?;
        let bytes = session_bytes(handle)?;
        let updated = header_footer(&bytes, &pages, slots, size, &date, &file, font.as_deref())?;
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

/// `NativeBridge.nativeResizePages(handle, pages, sizeName): Long`
///
/// 把 `pages`（0 起始，空表示全部页）的纸张统一为 `sizeName`（a3/a4/a5/a6/letter/legal），
/// 内容等比缩放并居中。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeResizePages<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    pages: JIntArray<'local>,
    size_name: JString<'local>,
) -> jlong {
    let size_name = match java_string(&mut env, &size_name) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        let pages = collect_int_array(&mut env, &pages)?;
        let bytes = session_bytes(handle)?;
        let updated = resize_pages(&bytes, &pages, &size_name)?;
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

/// 当前 UTC 时间（Unix 秒）；仅用于签名时间等展示性默认值。
fn unix_now() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|duration| duration.as_secs() as i64)
        .unwrap_or(0)
}

/// 读取 JNI 双精度数组（可为空）。
fn collect_double_array(env: &mut JNIEnv<'_>, array: &JDoubleArray<'_>) -> Result<Vec<f64>> {
    if array.is_null() {
        return Ok(Vec::new());
    }
    let length = env
        .get_array_length(array)
        .map_err(|error| PageLensError::operation(format!("读取浮点数组失败：{error}")))?;
    if length <= 0 {
        return Ok(Vec::new());
    }
    let mut values = vec![0f64; length as usize];
    env.get_double_array_region(array, 0, &mut values)
        .map_err(|error| PageLensError::operation(format!("读取浮点数组失败：{error}")))?;
    Ok(values)
}

/// 把字节数组原样读出；null 视为空数组（由内核给出字段级错误提示）。
fn raw_bytes(env: &mut JNIEnv<'_>, array: &JByteArray<'_>) -> Result<Vec<u8>> {
    if array.is_null() {
        return Ok(Vec::new());
    }
    env.convert_byte_array(array)
        .map_err(|error| PageLensError::operation(format!("读取字节数组失败：{error}")))
}

/// 私钥输入：PEM 文本（PKCS#8 私钥块）或原始 PKCS#8 DER 字节。
fn decode_private_key(input: &[u8]) -> Result<Vec<u8>> {
    if input.starts_with(b"-----BEGIN") {
        let text = std::str::from_utf8(input)
            .map_err(|_| PageLensError::invalid("私钥 PEM 不是合法文本"))?;
        return pem_to_der_blocks(text)?
            .into_iter()
            .next()
            .ok_or_else(|| PageLensError::invalid("私钥 PEM 中没有密钥块"));
    }
    Ok(input.to_vec())
}

/// 证书输入：PEM 文本（可含多张证书组成链）或单张 DER 证书。
fn decode_certificates(input: &[u8]) -> Result<Vec<Vec<u8>>> {
    if input.is_empty() {
        return Ok(Vec::new());
    }
    let trimmed = input
        .iter()
        .position(|byte| !byte.is_ascii_whitespace())
        .map(|at| &input[at..])
        .unwrap_or(input);
    if trimmed.starts_with(b"-----BEGIN") {
        let text = std::str::from_utf8(trimmed)
            .map_err(|_| PageLensError::invalid("证书 PEM 不是合法文本"))?;
        return pem_to_der_blocks(text);
    }
    Ok(vec![input.to_vec()])
}

/// `NativeBridge.nativeRedact(handle, pageIndex, rects): Long`
///
/// 对 `pageIndex`（0 起始）页应用密文涂黑；`rects` 为扁平的 `[x, y, width, height, ...]`
/// （pt，左上角原点），个数必须是 4 的倍数。目标页会被替换为涂黑后的栅格页，
/// 被涂内容永久不可提取。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeRedact<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    page_index: jint,
    rects: JDoubleArray<'local>,
) -> jlong {
    let result = (|| -> Result<jlong> {
        if page_index < 0 {
            return Err(PageLensError::invalid(format!(
                "页码不能为负：{page_index}"
            )));
        }
        let values = collect_double_array(&mut env, &rects)?;
        if values.is_empty() || values.len() % 4 != 0 {
            return Err(PageLensError::invalid(
                "密文涂黑：矩形参数必须是 [x, y, 宽, 高] 的整数倍",
            ));
        }
        let (chunks, _) = values.as_chunks::<4>();
        let areas: Vec<RedactRect> = chunks
            .iter()
            .map(|chunk| RedactRect {
                x: chunk[0] as f32,
                y: chunk[1] as f32,
                width: chunk[2] as f32,
                height: chunk[3] as f32,
            })
            .collect();
        let bytes = session_bytes(handle)?;
        // 默认 150 DPI，清晰度与体积均衡。
        let updated = redact_page(&bytes, page_index as usize, &areas, 150.0)?;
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

/// `NativeBridge.nativeCompress(handle, mode, dpi, quality): Long`
///
/// `mode` 为 `"lossless"`（无损结构压缩）或 `"raster"`（栅格化为 JPEG，丢文字层）；
/// `dpi` 与 `quality` 仅在栅格化模式使用。
#[allow(clippy::too_many_arguments)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeCompress<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    mode: JString<'local>,
    dpi: jdouble,
    quality: jint,
) -> jlong {
    let mode = match java_string(&mut env, &mode) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        let bytes = session_bytes(handle)?;
        let updated = match mode.trim().to_ascii_lowercase().as_str() {
            "lossless" => compress_lossless(&bytes)?,
            "raster" => {
                let clamped = quality.clamp(0, 100) as u8;
                compress_raster(&bytes, dpi as f32, clamped)?
            }
            other => {
                return Err(PageLensError::invalid(format!(
                    "未知的压缩模式：{other}（支持 lossless / raster）"
                )));
            }
        };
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

/// `NativeBridge.nativeSign(handle, pageIndex, keyBytes, certBytes, reason, location, contact, claimedTime): Long`
///
/// 在 `pageIndex` 页新建不可见签名域并签名；`keyBytes` 为 PKCS#8 ECDSA 私钥（PEM 或 DER），
/// `certBytes` 为签名者证书（PEM 链或 DER），`claimedTime` 为 Unix 秒（<=0 时取当前时间）。
#[allow(clippy::too_many_arguments)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeSign<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    page_index: jint,
    key_bytes: JByteArray<'local>,
    cert_bytes: JByteArray<'local>,
    reason: JString<'local>,
    location: JString<'local>,
    contact: JString<'local>,
    claimed_time: jlong,
) -> jlong {
    let reason = match java_string(&mut env, &reason) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let location = match java_string(&mut env, &location) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let contact = match java_string(&mut env, &contact) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        if page_index < 0 {
            return Err(PageLensError::invalid(format!(
                "页码不能为负：{page_index}"
            )));
        }
        let key_raw = raw_bytes(&mut env, &key_bytes)?;
        let cert_raw = raw_bytes(&mut env, &cert_bytes)?;
        let key_der = decode_private_key(&key_raw)?;
        let certs_der = decode_certificates(&cert_raw)?;
        let claimed_time = if claimed_time > 0 {
            claimed_time
        } else {
            unix_now()
        };
        let bytes = session_bytes(handle)?;
        let updated = sign_document(
            &bytes,
            &key_der,
            &SignOptions {
                certs_der,
                reason: Some(reason),
                location: Some(location),
                contact: Some(contact),
                page_index: page_index as usize,
                claimed_time,
            },
        )?;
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

/// `NativeBridge.nativeVerifySignatures(handle, nowUnix, anchorBytes): String`
///
/// 返回文档中每条签名的摘要：记录之间用 `\u{1e}` 分隔，字段之间用 `\u{1f}` 分隔，
/// 字段依次为 签名域名称、是否有效（`1`/`0`）、签名人、签名时间、可信度、详情。
/// `nowUnix` <= 0 时取当前时间；未签名文档返回空字符串。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeVerifySignatures<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    now_unix: jlong,
    anchor_bytes: JByteArray<'local>,
) -> jstring {
    let result = (|| -> Result<String> {
        let anchors_raw = raw_bytes(&mut env, &anchor_bytes)?;
        let anchors = decode_certificates(&anchors_raw)?;
        let now_unix = if now_unix > 0 { now_unix } else { unix_now() };
        let bytes = session_bytes(handle)?;
        let reports = verify_signatures(&bytes, now_unix, &anchors)?;
        let text = reports
            .into_iter()
            .map(|report| {
                [
                    report.field_name,
                    if report.valid {
                        "1".to_string()
                    } else {
                        "0".to_string()
                    },
                    report.signer,
                    report.signed_at,
                    report.trust,
                    report.detail,
                ]
                .join("\u{1f}")
            })
            .collect::<Vec<_>>()
            .join("\u{1e}");
        Ok(text)
    })();
    match result {
        Ok(text) => new_java_string(&mut env, &text),
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            std::ptr::null_mut()
        }
    }
}

/// `NativeBridge.nativeDecrypt(handle, password): Long`
///
/// 解除文档密码保护并返回新句柄；`password` 为打开密码或所有者密码。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeDecrypt<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    password: JString<'local>,
) -> jlong {
    let password = match java_string(&mut env, &password) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        let bytes = session_bytes(handle)?;
        let updated = decrypt(&bytes, &password)?;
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

/// `NativeBridge.nativeInsertPdfPages(handle, at, sourceBytes, sourcePages): Long`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeInsertPdfPages<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    at: jint,
    source: JByteArray<'local>,
    source_pages: JIntArray<'local>,
) -> jlong {
    let result = (|| -> Result<jlong> {
        let at = usize::try_from(at)
            .map_err(|_| PageLensError::invalid(format!("无效插入位置：{at}")))?;
        let source = env
            .convert_byte_array(&source)
            .map_err(|error| PageLensError::operation(format!("读取源 PDF 失败：{error}")))?;
        let source_pages = collect_int_array(&mut env, &source_pages)?;
        let bytes = session_bytes(handle)?;
        let updated = insert_pdf_pages(&bytes, at, &source, &source_pages)?;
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

/// `NativeBridge.nativeReplacePdfPages(handle, targets, sourceBytes, sourcePages): Long`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeReplacePdfPages<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    targets: JIntArray<'local>,
    source: JByteArray<'local>,
    source_pages: JIntArray<'local>,
) -> jlong {
    let result = (|| -> Result<jlong> {
        let targets = collect_int_array(&mut env, &targets)?;
        let source = env
            .convert_byte_array(&source)
            .map_err(|error| PageLensError::operation(format!("读取源 PDF 失败：{error}")))?;
        let source_pages = collect_int_array(&mut env, &source_pages)?;
        let bytes = session_bytes(handle)?;
        let updated = replace_pdf_pages(&bytes, &targets, &source, &source_pages)?;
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

/// `NativeBridge.nativeExtractImages(handle, pages, outputDir): String`
///
/// 提取指定页（空表示全部页）中嵌入的图片并写入 `outputDir`，返回每行 `文件名\t字节数`。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeExtractImages<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    pages: JIntArray<'local>,
    output_dir: JString<'local>,
) -> jstring {
    let output_dir = match java_string(&mut env, &output_dir) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return std::ptr::null_mut();
        }
    };
    let result = (|| -> Result<String> {
        let pages = collect_int_array(&mut env, &pages)?;
        let bytes = session_bytes(handle)?;
        let dir = std::path::Path::new(output_dir.trim());
        if dir.as_os_str().is_empty() {
            return Err(PageLensError::invalid("请选择导出目录"));
        }
        std::fs::create_dir_all(dir).map_err(|error| PageLensError::io(dir, error))?;
        let images = extract_embedded_images(&bytes, &pages)?;
        let mut lines = Vec::with_capacity(images.len());
        for image in images {
            let path = unique_output_path(dir, &image.file_name);
            std::fs::write(&path, &image.bytes).map_err(|error| PageLensError::io(&path, error))?;
            let name = path
                .file_name()
                .and_then(|value| value.to_str())
                .unwrap_or(&image.file_name);
            lines.push(format!("{}\t{}", name, image.bytes.len()));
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

/// `NativeBridge.nativeImageBackground(handle, pages, imageBytes, opacity, hideable): Long`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeImageBackground<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    pages: JIntArray<'local>,
    image: JByteArray<'local>,
    opacity: jdouble,
    hideable: jboolean,
) -> jlong {
    let result = (|| -> Result<jlong> {
        let pages = collect_int_array(&mut env, &pages)?;
        let image = env
            .convert_byte_array(&image)
            .map_err(|error| PageLensError::operation(format!("读取背景图片失败：{error}")))?;
        let bytes = session_bytes(handle)?;
        let updated = image_background(&bytes, &pages, &image, opacity, hideable != 0)?;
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

/// `NativeBridge.nativePageNumbers(handle, pages, start, prefix, suffix, digits, slot, size, fontBytes): Long`
#[allow(clippy::too_many_arguments)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativePageNumbers<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    pages: JIntArray<'local>,
    start: jlong,
    prefix: JString<'local>,
    suffix: JString<'local>,
    digits: jint,
    slot: JString<'local>,
    size: jdouble,
    font: JByteArray<'local>,
) -> jlong {
    let prefix = match java_string(&mut env, &prefix) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let suffix = match java_string(&mut env, &suffix) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let slot = match java_string(&mut env, &slot) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        let pages = collect_int_array(&mut env, &pages)?;
        let font = optional_font(&mut env, &font)?;
        let start_number = u64::try_from(start)
            .map_err(|_| PageLensError::invalid(format!("无效起始页码：{start}")))?;
        let digits = u8::try_from(digits)
            .map_err(|_| PageLensError::invalid(format!("无效页码位数：{digits}")))?;
        let bytes = session_bytes(handle)?;
        let updated = page_numbers(
            &bytes,
            &pages,
            start_number,
            &prefix,
            &suffix,
            digits,
            &slot,
            size,
            font.as_deref(),
        )?;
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

/// `NativeBridge.nativeCropPages(handle, targets, top, right, bottom, left): Long`（边距单位 mm）
#[allow(clippy::too_many_arguments)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeCropPages<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    targets: JIntArray<'local>,
    top: jdouble,
    right: jdouble,
    bottom: jdouble,
    left: jdouble,
) -> jlong {
    let result = (|| -> Result<jlong> {
        let targets = collect_int_array(&mut env, &targets)?;
        let bytes = session_bytes(handle)?;
        let updated = crop_pages(&bytes, &targets, top, right, bottom, left)?;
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

/// `NativeBridge.nativeImageSignature(handle, page, imageBytes, widthMm, heightMm, anchor, marginMm): Long`
#[allow(clippy::too_many_arguments)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeImageSignature<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    page: jint,
    image: JByteArray<'local>,
    width_mm: jdouble,
    height_mm: jdouble,
    anchor: JString<'local>,
    margin_mm: jdouble,
) -> jlong {
    let anchor = match java_string(&mut env, &anchor) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        let page = usize::try_from(page)
            .map_err(|_| PageLensError::invalid(format!("无效签名页码：{page}")))?;
        let image = env
            .convert_byte_array(&image)
            .map_err(|error| PageLensError::operation(format!("读取签名图片失败：{error}")))?;
        let bytes = session_bytes(handle)?;
        let updated = add_image_signature(&bytes, page, &image, width_mm, height_mm, &anchor, margin_mm)?;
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

/// `NativeBridge.nativeInkSignature(handle, page, strokes, widthMm, heightMm, anchor, marginMm, r, g, b, lineWidth): Long`
#[allow(clippy::too_many_arguments)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeInkSignature<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    page: jint,
    strokes_text: JString<'local>,
    width_mm: jdouble,
    height_mm: jdouble,
    anchor: JString<'local>,
    margin_mm: jdouble,
    red: jdouble,
    green: jdouble,
    blue: jdouble,
    line_width: jdouble,
) -> jlong {
    let strokes_text = match java_string(&mut env, &strokes_text) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let anchor = match java_string(&mut env, &anchor) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        let page = usize::try_from(page)
            .map_err(|_| PageLensError::invalid(format!("无效签名页码：{page}")))?;
        let mut strokes: Vec<Vec<(f32, f32)>> = Vec::new();
        for line in strokes_text.lines() {
            let mut stroke = Vec::new();
            for pair in line.split_whitespace() {
                let mut parts = pair.split(',');
                if let (Some(Ok(x)), Some(Ok(y))) = (
                    parts.next().map(str::parse::<f32>),
                    parts.next().map(str::parse::<f32>),
                ) {
                    stroke.push((x, y));
                }
            }
            if stroke.len() >= 2 {
                strokes.push(stroke);
            }
        }
        let bytes = session_bytes(handle)?;
        let updated = add_ink_signature(
            &bytes,
            page,
            &strokes,
            width_mm,
            height_mm,
            &anchor,
            margin_mm,
            (red, green, blue),
            line_width,
        )?;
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

/// `NativeBridge.nativeReplyAnnotation(handle, id, contents, author): Long`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeReplyAnnotation<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    id: JString<'local>,
    contents: JString<'local>,
    author: JString<'local>,
) -> jlong {
    let id = match java_string(&mut env, &id) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let contents = match java_string(&mut env, &contents) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let author = match java_string(&mut env, &author) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        let bytes = session_bytes(handle)?;
        let updated = reply_annotation(&bytes, &id, &contents, &author)?;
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

/// `NativeBridge.nativeSetAnnotationState(handle, id, state, author): Long`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeSetAnnotationState<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    id: JString<'local>,
    state: JString<'local>,
    author: JString<'local>,
) -> jlong {
    let id = match java_string(&mut env, &id) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let state = match java_string(&mut env, &state) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let author = match java_string(&mut env, &author) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        let bytes = session_bytes(handle)?;
        let updated = set_annotation_state(&bytes, &id, &state, &author)?;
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

/// `NativeBridge.nativeSetAnnotationVisible(handle, id, visible): Long`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeSetAnnotationVisible<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    id: JString<'local>,
    visible: jboolean,
) -> jlong {
    let id = match java_string(&mut env, &id) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        let bytes = session_bytes(handle)?;
        let updated = set_annotation_visible(&bytes, &id, visible != 0)?;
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

/// `NativeBridge.nativeDeleteAnnotation(handle, id): Long`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeDeleteAnnotation<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    id: JString<'local>,
) -> jlong {
    let id = match java_string(&mut env, &id) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        let bytes = session_bytes(handle)?;
        let updated = delete_annotation(&bytes, &id)?;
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
// ======================= 第二批：表单 / 插入内容 / 原生文本编辑 =======================

/// `NativeBridge.nativeFormFields(handle): String`
///
/// 列出交互表单字段，每行 `id\tname\tkind\tvalue\toptions\tpage\tx0\ty0\tx1\ty1`。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeFormFields<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
) -> jstring {
    let result = (|| -> Result<String> {
        let bytes = session_bytes(handle)?;
        form_fields_text(&bytes)
    })();
    match result {
        Ok(text) => new_java_string(&mut env, &text),
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            std::ptr::null_mut()
        }
    }
}

/// `NativeBridge.nativeFillForm(handle, json): Long`
///
/// 按表单数据 JSON 填写交互表单并返回新句柄。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeFillForm<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    json: JString<'local>,
) -> jlong {
    let json = match java_string(&mut env, &json) {
        Ok(value) => value,
        Err(error) => {
            throw_runtime(&mut env, error);
            return 0;
        }
    };
    let result = (|| -> Result<jlong> {
        let bytes = session_bytes(handle)?;
        let updated = fill_form_json(&bytes, &json)?;
        Ok(insert_session(updated))
    })();
    match result {
        Ok(new_handle) => new_handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

/// `NativeBridge.nativeCreateFormField(handle, name, kind, pageIndex, widthMm, heightMm, anchor, marginMm, options, defaultValue, fontSize): Long`
#[allow(clippy::too_many_arguments)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeCreateFormField<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    name: JString<'local>,
    kind: JString<'local>,
    page_index: jint,
    width_mm: jdouble,
    height_mm: jdouble,
    anchor: JString<'local>,
    margin_mm: jdouble,
    options: JString<'local>,
    default_value: JString<'local>,
    font_size: jdouble,
) -> jlong {
    let name = match java_string(&mut env, &name) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let kind = match java_string(&mut env, &kind) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let anchor = match java_string(&mut env, &anchor) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let options = match java_string(&mut env, &options) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let default_value = match java_string(&mut env, &default_value) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let result = (|| -> Result<jlong> {
        if page_index < 0 {
            return Err(PageLensError::invalid("页码不能为负"));
        }
        let items: Vec<String> = options.lines().map(|line| line.to_string()).collect();
        let bytes = session_bytes(handle)?;
        let updated = create_form_field(
            &bytes,
            &name,
            &kind,
            page_index as usize,
            width_mm,
            height_mm,
            &anchor,
            margin_mm,
            &items,
            &default_value,
            font_size,
        )?;
        Ok(insert_session(updated))
    })();
    match result {
        Ok(new_handle) => new_handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

/// `NativeBridge.nativeInsertTextBox(handle, pageIndex, text, widthMm, heightMm, anchor, marginMm, fontSize, r, g, b, align, fontBytes): Long`
#[allow(clippy::too_many_arguments)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeInsertTextBox<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    page_index: jint,
    text: JString<'local>,
    width_mm: jdouble,
    height_mm: jdouble,
    anchor: JString<'local>,
    margin_mm: jdouble,
    font_size: jdouble,
    red: jdouble,
    green: jdouble,
    blue: jdouble,
    align: JString<'local>,
    font: JByteArray<'local>,
) -> jlong {
    let text = match java_string(&mut env, &text) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let anchor = match java_string(&mut env, &anchor) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let align = match java_string(&mut env, &align) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let font = match optional_font(&mut env, &font) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e.to_string()); return 0; } };
    let result = (|| -> Result<jlong> {
        if page_index < 0 {
            return Err(PageLensError::invalid("页码不能为负"));
        }
        let bytes = session_bytes(handle)?;
        let updated = insert_text_box(
            &bytes,
            page_index as usize,
            &text,
            width_mm,
            height_mm,
            &anchor,
            margin_mm,
            font_size,
            (red, green, blue),
            &align,
            font.as_deref(),
        )?;
        Ok(insert_session(updated))
    })();
    match result {
        Ok(new_handle) => new_handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

/// `NativeBridge.nativeInsertImage(handle, pageIndex, widthMm, heightMm, anchor, marginMm, imageBytes): Long`
#[allow(clippy::too_many_arguments)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeInsertImage<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    page_index: jint,
    width_mm: jdouble,
    height_mm: jdouble,
    anchor: JString<'local>,
    margin_mm: jdouble,
    image: JByteArray<'local>,
) -> jlong {
    let anchor = match java_string(&mut env, &anchor) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let image = match env.convert_byte_array(&image) {
        Ok(v) => v,
        Err(e) => { throw_runtime(&mut env, format!("读取图片字节失败：{e}")); return 0; }
    };
    let result = (|| -> Result<jlong> {
        if page_index < 0 {
            return Err(PageLensError::invalid("页码不能为负"));
        }
        let bytes = session_bytes(handle)?;
        let updated = insert_image_box(&bytes, page_index as usize, &image, width_mm, height_mm, &anchor, margin_mm)?;
        Ok(insert_session(updated))
    })();
    match result {
        Ok(new_handle) => new_handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

/// `NativeBridge.nativeInsertShape(handle, pageIndex, shape, widthMm, heightMm, anchor, marginMm, r, g, b, strokeWidth, filled): Long`
#[allow(clippy::too_many_arguments)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeInsertShape<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    page_index: jint,
    shape: JString<'local>,
    width_mm: jdouble,
    height_mm: jdouble,
    anchor: JString<'local>,
    margin_mm: jdouble,
    red: jdouble,
    green: jdouble,
    blue: jdouble,
    stroke_width: jdouble,
    filled: jboolean,
) -> jlong {
    let shape = match java_string(&mut env, &shape) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let anchor = match java_string(&mut env, &anchor) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let result = (|| -> Result<jlong> {
        if page_index < 0 {
            return Err(PageLensError::invalid("页码不能为负"));
        }
        let bytes = session_bytes(handle)?;
        let updated = insert_shape_box(
            &bytes,
            page_index as usize,
            &shape,
            width_mm,
            height_mm,
            &anchor,
            margin_mm,
            (red, green, blue),
            stroke_width,
            filled != 0,
        )?;
        Ok(insert_session(updated))
    })();
    match result {
        Ok(new_handle) => new_handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

/// `NativeBridge.nativeInsertLink(handle, pageIndex, widthMm, heightMm, anchor, marginMm, linkKind, target): Long`
#[allow(clippy::too_many_arguments)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeInsertLink<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    page_index: jint,
    width_mm: jdouble,
    height_mm: jdouble,
    anchor: JString<'local>,
    margin_mm: jdouble,
    link_kind: JString<'local>,
    target: JString<'local>,
) -> jlong {
    let anchor = match java_string(&mut env, &anchor) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let link_kind = match java_string(&mut env, &link_kind) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let target = match java_string(&mut env, &target) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let result = (|| -> Result<jlong> {
        if page_index < 0 {
            return Err(PageLensError::invalid("页码不能为负"));
        }
        let bytes = session_bytes(handle)?;
        let updated = insert_link_box(&bytes, page_index as usize, width_mm, height_mm, &anchor, margin_mm, &link_kind, &target)?;
        Ok(insert_session(updated))
    })();
    match result {
        Ok(new_handle) => new_handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

/// `NativeBridge.nativeAddedObjects(handle, pageIndex): String`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeAddedObjects<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    page_index: jint,
) -> jstring {
    let result = (|| -> Result<String> {
        if page_index < 0 {
            return Err(PageLensError::invalid("页码不能为负"));
        }
        let bytes = session_bytes(handle)?;
        added_objects_text(&bytes, page_index as usize)
    })();
    match result {
        Ok(text) => new_java_string(&mut env, &text),
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            std::ptr::null_mut()
        }
    }
}

/// `NativeBridge.nativeDeleteAdded(handle, pageIndex, id): Long`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeDeleteAdded<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    page_index: jint,
    id: JString<'local>,
) -> jlong {
    let id = match java_string(&mut env, &id) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let result = (|| -> Result<jlong> {
        if page_index < 0 {
            return Err(PageLensError::invalid("页码不能为负"));
        }
        let bytes = session_bytes(handle)?;
        let updated = delete_added_object(&bytes, page_index as usize, &id)?;
        Ok(insert_session(updated))
    })();
    match result {
        Ok(new_handle) => new_handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

/// `NativeBridge.nativeMoveAdded(handle, pageIndex, id, x0, y0, x1, y1): Long`
#[allow(clippy::too_many_arguments)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeMoveAdded<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    page_index: jint,
    id: JString<'local>,
    x0_mm: jdouble,
    y0_mm: jdouble,
    x1_mm: jdouble,
    y1_mm: jdouble,
) -> jlong {
    let id = match java_string(&mut env, &id) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let result = (|| -> Result<jlong> {
        if page_index < 0 {
            return Err(PageLensError::invalid("页码不能为负"));
        }
        let bytes = session_bytes(handle)?;
        let updated = move_added_object(&bytes, page_index as usize, &id, x0_mm, y0_mm, x1_mm, y1_mm)?;
        Ok(insert_session(updated))
    })();
    match result {
        Ok(new_handle) => new_handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

/// `NativeBridge.nativeOutlineItems(handle): String`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeOutlineItems<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
) -> jstring {
    let result = (|| -> Result<String> {
        let bytes = session_bytes(handle)?;
        outline_items_text(&bytes)
    })();
    match result {
        Ok(text) => new_java_string(&mut env, &text),
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            std::ptr::null_mut()
        }
    }
}

/// `NativeBridge.nativeAddBookmark(handle, title, pageIndex): Long`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeAddBookmark<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    title: JString<'local>,
    page_index: jint,
) -> jlong {
    let title = match java_string(&mut env, &title) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let result = (|| -> Result<jlong> {
        if page_index < 0 {
            return Err(PageLensError::invalid("页码不能为负"));
        }
        let bytes = session_bytes(handle)?;
        let updated = add_bookmark(&bytes, &title, page_index as usize)?;
        Ok(insert_session(updated))
    })();
    match result {
        Ok(new_handle) => new_handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

/// `NativeBridge.nativeRenameBookmark(handle, id, title): Long`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeRenameBookmark<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    id: JString<'local>,
    title: JString<'local>,
) -> jlong {
    let id = match java_string(&mut env, &id) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let title = match java_string(&mut env, &title) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let result = (|| -> Result<jlong> {
        let bytes = session_bytes(handle)?;
        let updated = rename_bookmark(&bytes, &id, &title)?;
        Ok(insert_session(updated))
    })();
    match result {
        Ok(new_handle) => new_handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

/// `NativeBridge.nativeDeleteBookmark(handle, id): Long`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeDeleteBookmark<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    id: JString<'local>,
) -> jlong {
    let id = match java_string(&mut env, &id) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let result = (|| -> Result<jlong> {
        let bytes = session_bytes(handle)?;
        let updated = delete_bookmark(&bytes, &id)?;
        Ok(insert_session(updated))
    })();
    match result {
        Ok(new_handle) => new_handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}

/// `NativeBridge.nativeTextRuns(handle, pageIndex): String`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeTextRuns<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    page_index: jint,
) -> jstring {
    let result = (|| -> Result<String> {
        if page_index < 0 {
            return Err(PageLensError::invalid("页码不能为负"));
        }
        let bytes = session_bytes(handle)?;
        text_runs_text(&bytes, page_index as usize)
    })();
    match result {
        Ok(text) => new_java_string(&mut env, &text),
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            std::ptr::null_mut()
        }
    }
}

/// `NativeBridge.nativeEditTextRun(handle, pageIndex, runIndex, newText): Long`
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_loomix_yejian_core_NativeBridge_nativeEditTextRun<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    page_index: jint,
    run_index: jint,
    new_text: JString<'local>,
) -> jlong {
    let new_text = match java_string(&mut env, &new_text) { Ok(v) => v, Err(e) => { throw_runtime(&mut env, e); return 0; } };
    let result = (|| -> Result<jlong> {
        if page_index < 0 || run_index < 0 {
            return Err(PageLensError::invalid("页码与片段序号不能为负"));
        }
        let bytes = session_bytes(handle)?;
        let updated = edit_text_run(&bytes, page_index as usize, run_index as usize, &new_text)?;
        Ok(insert_session(updated))
    })();
    match result {
        Ok(new_handle) => new_handle,
        Err(error) => {
            throw_runtime(&mut env, error.to_string());
            0
        }
    }
}
