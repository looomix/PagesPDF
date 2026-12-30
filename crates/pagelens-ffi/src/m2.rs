//! M2 内核扩展的 JNI 导出：文字水印、页眉页脚、页面尺寸统一。
//!
//! 三个入口都遵循同一约定：读取会话字节 → 生成新 PDF → 登记为新会话并返回新句柄，
//! 原会话保持不变；出错时向 JVM 抛出 `RuntimeException` 并返回 0。

use jni::JNIEnv;
use jni::objects::{JByteArray, JIntArray, JObject, JObjectArray, JString};
use jni::sys::{jboolean, jdouble, jlong};

use pagelens_core::{PageLensError, Result};
use pagelens_paper::resize_pages;
use pagelens_stamp::{header_footer, text_watermark};

use crate::{collect_int_array, insert_session, java_string, session_bytes, throw_runtime};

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
