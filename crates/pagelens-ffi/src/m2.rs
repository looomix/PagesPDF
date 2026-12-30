//! M2 内核扩展的 JNI 导出：文字水印、页眉页脚、页面尺寸统一、密文涂黑、
//! 压缩、签名与验签。
//!
//! 三个入口都遵循同一约定：读取会话字节 → 生成新 PDF → 登记为新会话并返回新句柄，
//! 原会话保持不变；出错时向 JVM 抛出 `RuntimeException` 并返回 0。

use jni::JNIEnv;
use jni::objects::{JByteArray, JDoubleArray, JIntArray, JObject, JObjectArray, JString};
use jni::sys::{jboolean, jdouble, jint, jlong, jstring};

use pagelens_core::{PageLensError, Result};
use pagelens_optimize::{compress_lossless, compress_raster};
use pagelens_paper::resize_pages;
use pagelens_redact::{RedactRect, redact_page};
use pagelens_sign::{SignOptions, pem_to_der_blocks, sign_document, verify_signatures};
use pagelens_stamp::{header_footer, text_watermark};

use crate::{
    collect_int_array, insert_session, java_string, new_java_string, session_bytes, throw_runtime,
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
