//! 页见 PageLens 文档安全（M2 内核能力）。
//!
//! 当前提供标准 PDF 加密：打开密码（用户口令）、权限密码（所有者口令）与权限位，
//! 通过 `laminapdf` 的稳定操作接口整篇重写，并使用系统随机数作为加密熵源。

use laminapdf::{
    Document, EncryptionPermissions, Op, OpenOptions, PrintPermission, RemoveEncryption, SaveMode,
    SaveOptions, SetEncryption,
};
use pagelens_core::{PageLensError, Result};

/// 加密后的权限选项（仅对不知道所有者密码的读者生效）。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct EncryptPermissions {
    /// 是否允许打印。
    pub allow_print: bool,
    /// 允许打印时为高分辨率（`true`）还是仅低分辨率（`false`）。
    pub allow_high_resolution_print: bool,
    /// 是否允许复制文本与图像。
    pub allow_copy: bool,
    /// 是否允许填写表单。
    pub allow_fill_forms: bool,
    /// 是否允许添加批注与评论。
    pub allow_comment: bool,
    /// 是否允许装配页面（插入、旋转、删除页面）。
    pub allow_assemble: bool,
}

impl Default for EncryptPermissions {
    fn default() -> Self {
        Self {
            allow_print: true,
            allow_high_resolution_print: true,
            allow_copy: true,
            allow_fill_forms: true,
            allow_comment: true,
            allow_assemble: true,
        }
    }
}

/// 为文档设置打开密码与权限密码并整篇重写。
///
/// `user_password` 是打开文件所需的口令，`owner_password` 是修改权限所需的口令；
/// 二者不能同时为空（`owner_password` 传空字符串表示由库自动生成所有者口令）。
pub fn encrypt(
    bytes: &[u8],
    user_password: &str,
    owner_password: &str,
    permissions: &EncryptPermissions,
) -> Result<Vec<u8>> {
    if user_password.is_empty() && owner_password.is_empty() {
        return Err(PageLensError::invalid(
            "加密：打开密码与权限密码不能同时为空",
        ));
    }
    let print = if !permissions.allow_print {
        PrintPermission::None
    } else if permissions.allow_high_resolution_print {
        PrintPermission::HighResolution
    } else {
        PrintPermission::LowResolution
    };
    let permission_set = EncryptionPermissions::default()
        .with_print(print)
        .with_copy(permissions.allow_copy)
        .with_fill_forms(permissions.allow_fill_forms)
        .with_comment(permissions.allow_comment)
        .with_assemble(permissions.allow_assemble);
    let op = SetEncryption::new(user_password, owner_password).with_permissions(permission_set);
    let mut doc = Document::open_bytes(bytes.to_vec(), OpenOptions::new())
        .map_err(|error| PageLensError::operation(format!("无法打开 PDF：{error}")))?;
    doc.apply(vec![Op::from(op)])
        .map_err(|error| PageLensError::operation(format!("加密失败：{error}")))?;
    let mut seed = [0u8; 32];
    getrandom::fill(&mut seed)
        .map_err(|error| PageLensError::operation(format!("获取加密随机数失败：{error}")))?;
    Ok(doc
        .save(
            &SaveOptions::new()
                .with_mode(SaveMode::FullRewrite)
                .with_entropy_seed(seed),
        )
        .map_err(|error| PageLensError::operation(format!("保存加密 PDF 失败：{error}")))?
        .bytes)
}

/// 解除文档密码保护并整篇重写为未加密 PDF。
///
/// `password` 可为打开密码或所有者密码；若文档使用打开密码保护，需提供正确口令。
pub fn decrypt(bytes: &[u8], password: &str) -> Result<Vec<u8>> {
    let options = if password.is_empty() {
        OpenOptions::new()
    } else {
        OpenOptions::new().with_password(password)
    };
    let mut doc = Document::open_bytes(bytes.to_vec(), options)
        .map_err(|error| PageLensError::operation(format!("无法打开 PDF（密码错误或文件损坏）：{error}")))?;
    if !doc.is_encrypted() {
        return Err(PageLensError::invalid("文档未加密，无需移除密码保护"));
    }
    doc.apply(vec![Op::from(RemoveEncryption::new())])
        .map_err(|error| PageLensError::operation(format!("移除密码保护失败：{error}")))?;
    let mut seed = [0u8; 32];
    getrandom::fill(&mut seed)
        .map_err(|error| PageLensError::operation(format!("获取加密随机数失败：{error}")))?;
    Ok(doc
        .save(
            &SaveOptions::new()
                .with_mode(SaveMode::FullRewrite)
                .with_entropy_seed(seed),
        )
        .map_err(|error| PageLensError::operation(format!("保存未加密 PDF 失败：{error}")))?
        .bytes)
}

#[cfg(test)]
mod tests {
    use super::*;
    use laminapdf::{BuildOptions, Builder, PageSize, PointPt, Pt, Standard14};

    fn sample_pdf() -> Vec<u8> {
        let mut builder = Builder::new(BuildOptions::new());
        let font = builder.standard_font(Standard14::Helvetica).unwrap();
        let mut page = builder.page(PageSize::A4);
        page.surface()
            .text(
                "PageLens security",
                &font,
                Pt::new(24.0),
                PointPt::from_points(72.0, 120.0),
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
    fn encrypts_with_passwords_and_permissions() {
        let bytes = sample_pdf();
        assert!(matches!(
            encrypt(&bytes, "", "", &EncryptPermissions::default()),
            Err(PageLensError::InvalidInput(_))
        ));
        let locked = encrypt(
            &bytes,
            "open-sesame",
            "owner-key",
            &EncryptPermissions {
                allow_print: true,
                allow_high_resolution_print: false,
                allow_copy: false,
                ..EncryptPermissions::default()
            },
        )
        .unwrap();
        assert!(locked.starts_with(b"%PDF-"));
        assert!(locked.windows(8).any(|w| w == b"/Encrypt"));
        assert_ne!(locked, bytes);
    }
#[test]
    fn decrypts_with_password() {
        let bytes = sample_pdf();
        let locked = encrypt(&bytes, "open-sesame", "owner-key", &EncryptPermissions::default()).unwrap();
        assert!(decrypt(&locked, "wrong").is_err());
        let plain = decrypt(&locked, "owner-key").expect("所有者密码应能解密");
        assert!(plain.starts_with(b"%PDF-"));
        assert!(!plain.windows(8).any(|w| w == b"/Encrypt"));
        assert!(matches!(decrypt(&plain, ""), Err(PageLensError::InvalidInput(_))));
    }
}