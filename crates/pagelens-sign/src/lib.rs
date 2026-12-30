//! 页见 PageLens 数字签名与验签（M2 内核能力）。
//!
//! 基于 laminapdf 0.9 的签名子系统：
//!
//! - **签名**（[`sign_document`]）：用 ECDSA P-256 / P-384 的 PKCS#8 私钥与证书链，在指定页
//!   新建不可见签名域并写入 PAdES B-B（`ETSI.CAdES.detached`，SHA-256）签名；
//!   结果为在原文件之上追加增量修订，原有内容与既有签名不被破坏。
//! - **验签**（[`verify_signatures`]）：逐条返回每个签名的完整性、密码学有效性、签名人、
//!   签名时间与可信度说明；不联网、不读系统时钟，`now_unix` 与信任锚由调用方给出。
//!
//! 私钥只以字节传入内核、从不写入日志或错误信息。

use laminapdf::{
    CryptoVerdict, Document, ModificationLevel, Op, OpenOptions, PdfDate, Sign, SignParams,
    SignatureIntegrity, SignatureTrust, SigningTime, SoftwareSigner, SoftwareVerifier, TrustAnchor,
    UserSpaceRect, ValidateOptions,
};
use pagelens_core::{PageLensError, Result};

/// 从 Unix 秒计算 UTC 公历年月日（Howard Hinnant 算法）。
fn civil_from_days(days: i64) -> (i64, u32, u32) {
    let z = days + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let doe = z - era * 146_097;
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let y = yoe + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let year = if m <= 2 { y + 1 } else { y };
    (year, m as u32, d as u32)
}

/// 把 Unix 秒格式化为 UTC 的 PDF 日期字符串（`D:YYYYMMDDHHMMSSZ`）。
pub fn format_pdf_date(unix_secs: i64) -> String {
    let days = unix_secs.div_euclid(86_400);
    let rem = unix_secs.rem_euclid(86_400);
    let (year, month, day) = civil_from_days(days);
    let hour = rem / 3600;
    let minute = (rem % 3600) / 60;
    let second = rem % 60;
    format!("D:{year:04}{month:02}{day:02}{hour:02}{minute:02}{second:02}Z")
}

fn open_document(bytes: &[u8]) -> Result<Document> {
    Document::open_bytes(bytes.to_vec(), OpenOptions::new())
        .map_err(|error| PageLensError::operation(format!("无法打开 PDF：{error}")))
}

/// 签名参数；`certs_der` 为 DER 编码的证书链（签名者自己的证书在前）。
#[derive(Debug, Clone)]
pub struct SignOptions {
    /// 证书链（DER），至少包含签名者本人的证书。
    pub certs_der: Vec<Vec<u8>>,
    /// 签名原因（`/Reason`）。
    pub reason: Option<String>,
    /// 签名地点（`/Location`）。
    pub location: Option<String>,
    /// 联系方式（`/ContactInfo`）。
    pub contact: Option<String>,
    /// 不可见签名域挂载的页（0 起始）。
    pub page_index: usize,
    /// 签名声明时间（Unix 秒，UTC）。
    pub claimed_time: i64,
}

/// 在 `page_index` 页新建不可见签名域并签名，返回带签名的完整 PDF 字节。
///
/// - `pkcs8_der`：未加密的 ECDSA P-256 / P-384 PKCS#8 私钥（DER）。
/// - 若文档已有同名域，会自动改用不冲突的新名称（`PageLensSig1`、`PageLensSig2`…）。
pub fn sign_document(bytes: &[u8], pkcs8_der: &[u8], options: &SignOptions) -> Result<Vec<u8>> {
    if pkcs8_der.is_empty() {
        return Err(PageLensError::invalid("签名：私钥不能为空"));
    }
    if options.certs_der.is_empty() {
        return Err(PageLensError::invalid("签名：至少需要提供一张证书"));
    }
    let mut doc = open_document(bytes)?;
    let pages = doc
        .page_infos()
        .map_err(|error| PageLensError::operation(format!("读取页面树失败：{error}")))?;
    if options.page_index >= pages.len() {
        return Err(PageLensError::invalid(format!(
            "签名：页码越界（第 {} 页，文档共 {} 页）",
            options.page_index + 1,
            pages.len()
        )));
    }
    let page_id = pages[options.page_index].id.clone();

    let existing: Vec<String> = doc
        .form()
        .map(|form| form.fields.into_iter().map(|field| field.name).collect())
        .unwrap_or_default();
    let mut serial = 1usize;
    let field_name = loop {
        let candidate = format!("PageLensSig{serial}");
        if !existing.iter().any(|name| name == &candidate) {
            break candidate;
        }
        serial += 1;
    };

    let when_text = format_pdf_date(options.claimed_time);
    let when: PdfDate = when_text
        .parse()
        .map_err(|error| PageLensError::invalid(format!("签名时间无效：{error}")))?;
    let mut params = SignParams::new(when);
    if let Some(reason) = options
        .reason
        .as_deref()
        .filter(|text| !text.trim().is_empty())
    {
        params = params.with_reason(reason.trim());
    }
    if let Some(location) = options
        .location
        .as_deref()
        .filter(|text| !text.trim().is_empty())
    {
        params = params.with_location(location.trim());
    }
    if let Some(contact) = options
        .contact
        .as_deref()
        .filter(|text| !text.trim().is_empty())
    {
        params = params.with_contact(contact.trim());
    }

    let sign_op = Sign::new_field(
        page_id,
        UserSpaceRect::from_corners(0.0, 0.0, 0.0, 0.0),
        field_name,
        params,
    );
    doc.apply(vec![Op::from(sign_op)])
        .map_err(|error| PageLensError::operation(format!("创建签名域失败：{error}")))?;

    let signer = SoftwareSigner::from_pkcs8_der(pkcs8_der, options.certs_der.clone())
        .map_err(|error| PageLensError::invalid(format!("签名私钥不可用：{error}")))?;
    doc.sign(&signer)
        .map_err(|error| PageLensError::operation(format!("签名失败：{error}")))
}

/// 单条签名的验签结果（供 UI 直接展示）。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SignatureSummary {
    /// 签名域名称。
    pub field_name: String,
    /// 文件完整且密码学签名有效。
    pub valid: bool,
    /// 签名人证书主题（`CN=…`），无法读取时为空。
    pub signer: String,
    /// 声称的签名时间（`YYYY-MM-DD HH:MM:SS UTC`），未知时为空。
    pub signed_at: String,
    /// 可信度说明（受信任 / 未受信任原因 / 证书过期等）。
    pub trust: String,
    /// 完整性、算法与签名后修改情况的综合说明。
    pub detail: String,
}

fn format_unix_utc(unix_secs: i64) -> String {
    let days = unix_secs.div_euclid(86_400);
    let rem = unix_secs.rem_euclid(86_400);
    let (year, month, day) = civil_from_days(days);
    format!(
        "{year:04}-{month:02}-{day:02} {:02}:{:02}:{:02} UTC",
        rem / 3600,
        (rem % 3600) / 60,
        rem % 60
    )
}

fn describe_trust(trust: &SignatureTrust) -> String {
    match trust {
        SignatureTrust::Trusted { source } => format!("可信（{source}）"),
        SignatureTrust::Untrusted(reason) => format!("未受信任：{reason}"),
        SignatureTrust::Expired => "证书已过期".to_string(),
        SignatureTrust::Revoked => "证书已吊销".to_string(),
        SignatureTrust::Unknown(reason) => format!("无法判断：{reason}"),
        SignatureTrust::NotChecked => "未校验".to_string(),
        _ => "未校验".to_string(),
    }
}

fn describe_detail(report: &laminapdf::SignatureReport) -> String {
    let mut parts: Vec<String> = Vec::new();
    match &report.integrity {
        SignatureIntegrity::Intact => parts.push("文件未被改动".to_string()),
        SignatureIntegrity::Broken(reason) => parts.push(format!("文件被改动：{reason}")),
        SignatureIntegrity::Malformed(reason) => parts.push(format!("签名结构损坏：{reason}")),
        SignatureIntegrity::Unchecked(reason) => parts.push(format!("未校验：{reason}")),
        _ => parts.push("未校验完整性".to_string()),
    }
    match &report.cryptography {
        CryptoVerdict::Valid { digest } => parts.push(format!("签名算法有效（{digest:?}）")),
        CryptoVerdict::Invalid(reason) => parts.push(format!("签名校验失败：{reason}")),
        CryptoVerdict::Unsupported(reason) => parts.push(format!("算法不受支持：{reason}")),
        CryptoVerdict::NotChecked => parts.push("未校验签名值".to_string()),
        _ => {}
    }
    match report.modifications {
        ModificationLevel::None => {}
        ModificationLevel::PermittedLtv => parts.push("签名后仅补充了验证数据".to_string()),
        ModificationLevel::FormFill => parts.push("签名后有表单填写或追加签名".to_string()),
        ModificationLevel::Annotations => parts.push("签名后添加了批注".to_string()),
        ModificationLevel::NotChecked => {}
        _ => parts.push("签名后存在可疑修改".to_string()),
    }
    if let Some(code) = report.code() {
        parts.push(format!("代码：{code}"));
    }
    for warning in &report.warnings {
        parts.push(format!("提示：{warning}"));
    }
    parts.join("；")
}

/// 校验文档中的全部签名；未签名文档返回空列表。
///
/// `now_unix` 为校验时刻（Unix 秒，UTC）；`anchors_der` 为调用方信任的根证书（DER）。
pub fn verify_signatures(
    bytes: &[u8],
    now_unix: i64,
    anchors_der: &[Vec<u8>],
) -> Result<Vec<SignatureSummary>> {
    let doc = open_document(bytes)?;
    let mut options = ValidateOptions::new(now_unix);
    if !anchors_der.is_empty() {
        options = options.with_anchors(
            anchors_der
                .iter()
                .map(|der| TrustAnchor::new("用户提供的证书", der.clone()))
                .collect(),
        );
    }
    let verifier = SoftwareVerifier;
    let reports = doc
        .validate_signatures(&options, &verifier)
        .map_err(|error| PageLensError::operation(format!("验签失败：{error}")))?;
    Ok(reports
        .into_iter()
        .map(|report| {
            let signer = report
                .signer
                .as_ref()
                .map(|info| info.certificate.subject.clone())
                .unwrap_or_default();
            let signed_at = match &report.time {
                SigningTime::Claimed { unix } | SigningTime::Timestamp { unix, .. } => {
                    format_unix_utc(*unix)
                }
                _ => String::new(),
            };
            SignatureSummary {
                field_name: report
                    .field_name
                    .clone()
                    .unwrap_or_else(|| "未命名签名域".to_string()),
                valid: report.is_valid(),
                signer,
                signed_at,
                trust: describe_trust(&report.trust),
                detail: describe_detail(&report),
            }
        })
        .collect())
}

/// 把 `pem` 文本中的所有 PEM 块解码为 DER 字节（私钥、证书通用）。
///
/// 忽略块外文本；没有 `-----BEGIN` / `-----END` 成对标记时返回错误。
pub fn pem_to_der_blocks(pem: &str) -> Result<Vec<Vec<u8>>> {
    const BEGIN: &str = "-----BEGIN ";
    const END: &str = "-----END ";
    let mut blocks = Vec::new();
    let mut rest = pem;
    while let Some(start) = rest.find(BEGIN) {
        let after_begin = &rest[start + BEGIN.len()..];
        let header_end = after_begin
            .find("-----")
            .ok_or_else(|| PageLensError::invalid("PEM 头部不完整"))?;
        let body_and_tail = &after_begin[header_end + 5..];
        let end = body_and_tail
            .find(END)
            .ok_or_else(|| PageLensError::invalid("PEM 缺少结束标记"))?;
        let body: String = body_and_tail[..end]
            .chars()
            .filter(|ch| !ch.is_whitespace())
            .collect();
        blocks.push(base64_decode(&body)?);
        rest = &body_and_tail[end + END.len()..];
    }
    if blocks.is_empty() {
        return Err(PageLensError::invalid("未找到 PEM 块"));
    }
    Ok(blocks)
}

fn base64_decode(input: &str) -> Result<Vec<u8>> {
    fn value(byte: u8) -> Option<u8> {
        match byte {
            b'A'..=b'Z' => Some(byte - b'A'),
            b'a'..=b'z' => Some(byte - b'a' + 26),
            b'0'..=b'9' => Some(byte - b'0' + 52),
            b'+' => Some(62),
            b'/' => Some(63),
            _ => None,
        }
    }
    let bytes = input.as_bytes();
    if bytes.len() % 4 != 0 {
        return Err(PageLensError::invalid("PEM 的 Base64 长度无效"));
    }
    let mut out = Vec::with_capacity(bytes.len() / 4 * 3);
    let (chunks, _) = bytes.as_chunks::<4>();
    for chunk in chunks {
        let mut acc = 0u32;
        let mut padding = 0usize;
        for &symbol in chunk {
            acc <<= 6;
            if symbol == b'=' {
                padding += 1;
            } else {
                let digit = value(symbol)
                    .ok_or_else(|| PageLensError::invalid("PEM 含非法 Base64 字符"))?;
                acc |= u32::from(digit);
            }
        }
        out.push((acc >> 16) as u8);
        if padding < 2 {
            out.push((acc >> 8) as u8);
        }
        if padding < 1 {
            out.push(acc as u8);
        }
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use laminapdf::{BuildOptions, Builder, PageSize, PointPt, Pt, SaveOptions, Standard14};

    const KEY_PEM: &str = include_str!("../tests/fixtures/key.pem");
    const CERT_PEM: &str = include_str!("../tests/fixtures/cert.pem");

    fn key_der() -> Vec<u8> {
        pem_to_der_blocks(KEY_PEM).unwrap().remove(0)
    }

    fn cert_der() -> Vec<u8> {
        pem_to_der_blocks(CERT_PEM).unwrap().remove(0)
    }

    fn sample_pdf() -> Vec<u8> {
        let mut builder = Builder::new(BuildOptions::new());
        let font = builder.standard_font(Standard14::Helvetica).unwrap();
        let mut page = builder.page(PageSize::A4);
        page.surface()
            .text(
                "sign me",
                &font,
                Pt::new(12.0),
                PointPt::from_points(40.0, 60.0),
            )
            .unwrap();
        page.finish().unwrap();
        builder
            .finish()
            .unwrap()
            .save(&SaveOptions::new())
            .unwrap()
            .bytes
    }

    #[test]
    fn formats_pdf_date() {
        assert_eq!(format_pdf_date(0), "D:19700101000000Z");
        assert_eq!(format_pdf_date(1_796_083_200), "D:20261201000000Z");
    }

    #[test]
    fn signs_and_verifies() {
        let pdf = sample_pdf();
        assert!(
            verify_signatures(&pdf, 1_796_083_200, &[])
                .unwrap()
                .is_empty()
        );

        let key = key_der();
        let cert = cert_der();
        let options = SignOptions {
            certs_der: vec![cert.clone()],
            reason: Some("测试签署".to_string()),
            location: Some("深圳".to_string()),
            contact: None,
            page_index: 0,
            claimed_time: 1_796_083_200,
        };
        let signed = sign_document(&pdf, &key, &options).unwrap();
        let reports = verify_signatures(&signed, 1_796_083_200, &[]).unwrap();
        assert_eq!(reports.len(), 1);
        assert!(reports[0].valid, "detail={}", reports[0].detail);
        assert!(reports[0].signer.contains("PageLens Test"));
        assert!(reports[0].signed_at.contains("2026-12-01"));
        assert!(reports[0].trust.contains("未受信任"));

        // 以自签证书自身为信任锚（且在有效期内校验）时应为可信
        let reports = verify_signatures(&signed, 1_800_000_000, &[cert]).unwrap();
        assert!(reports[0].valid);
        assert!(
            reports[0].trust.contains("可信"),
            "trust={}",
            reports[0].trust
        );
    }

    #[test]
    fn detects_tampering_and_bad_key() {
        let pdf = sample_pdf();
        let options = SignOptions {
            certs_der: vec![cert_der()],
            reason: None,
            location: None,
            contact: None,
            page_index: 0,
            claimed_time: 1_796_083_200,
        };
        assert!(sign_document(&pdf, b"not a key", &options).is_err());
        assert!(
            sign_document(
                &pdf,
                &key_der(),
                &SignOptions {
                    certs_der: vec![],
                    ..options.clone()
                }
            )
            .is_err()
        );
        assert!(
            sign_document(
                &pdf,
                &key_der(),
                &SignOptions {
                    page_index: 5,
                    ..options.clone()
                }
            )
            .is_err()
        );

        let signed = sign_document(&pdf, &key_der(), &options).unwrap();
        // 篡改已签名内容中的一个字符，完整性校验必须失败
        let mut tampered = signed.clone();
        let marker = b"sign me";
        let at = tampered
            .windows(marker.len())
            .position(|window| window == marker)
            .expect("签名文件中应能找到原文");
        tampered[at + 5] = b'E';
        assert_ne!(tampered, signed);
        let reports = verify_signatures(&tampered, 1_796_083_200, &[]).unwrap();
        assert_eq!(reports.len(), 1);
        assert!(!reports[0].valid, "detail={}", reports[0].detail);
    }

    #[test]
    fn decodes_pem_blocks() {
        let pem = "-----BEGIN CERTIFICATE-----\nAQID\n-----END CERTIFICATE-----\n";
        let blocks = pem_to_der_blocks(pem).unwrap();
        assert_eq!(blocks, vec![vec![1u8, 2, 3]]);
        assert!(pem_to_der_blocks("no pem here").is_err());
    }

    #[test]
    fn text_still_readable_after_signing() {
        let pdf = sample_pdf();
        let options = SignOptions {
            certs_der: vec![cert_der()],
            reason: None,
            location: None,
            contact: None,
            page_index: 0,
            claimed_time: 1_796_083_200,
        };
        let signed = sign_document(&pdf, &key_der(), &options).unwrap();
        let doc = open_document(&signed).unwrap();
        let text = doc
            .page_text(0, &laminapdf::extract::TextOptions::default())
            .unwrap()
            .lines()
            .join("\n");
        assert!(text.contains("sign me"));
    }
}
