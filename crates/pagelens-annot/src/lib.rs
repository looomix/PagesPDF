//! 页见 PageLens 批注、表单与安全层（M0 骨架）。
//!
//! M1 落地批注/AcroForm，M2 落地密文、清理与签名；当前仅提供共享几何类型与校验，
//! 为后续 `DocumentSession` 事务层预留稳定接口。

use pagelens_core::{PageLensError, Result};

/// 浮点矩形（坐标单位 pt，原点位于页面左上角）。
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Rect {
    /// 左上角 x。
    pub x: f32,
    /// 左上角 y。
    pub y: f32,
    /// 宽度（必须大于 0）。
    pub width: f32,
    /// 高度（必须大于 0）。
    pub height: f32,
}

impl Rect {
    /// 校验矩形尺寸是否为有限正数。
    pub fn validate(&self) -> Result<()> {
        let finite = self.x.is_finite()
            && self.y.is_finite()
            && self.width.is_finite()
            && self.height.is_finite();
        if !finite || self.width <= 0.0 || self.height <= 0.0 {
            return Err(PageLensError::invalid(format!(
                "矩形区域无效：x={}, y={}, width={}, height={}",
                self.x, self.y, self.width, self.height
            )));
        }
        Ok(())
    }
}

/// 密文（Redaction）标记区域；应用时会真正移除底层文字与图像。
#[derive(Debug, Clone, PartialEq)]
pub struct RedactionMark {
    /// 0 起始页索引。
    pub page_index: usize,
    /// 页面上的密文区域。
    pub rect: Rect,
}

impl RedactionMark {
    /// 校验页码与矩形。
    pub fn validate(&self, page_count: usize) -> Result<()> {
        if self.page_index >= page_count {
            return Err(PageLensError::invalid(format!(
                "密文页码超出范围：第 {} 页，文档共 {page_count} 页",
                self.page_index + 1
            )));
        }
        self.rect.validate()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rejects_zero_sized_rect() {
        let rect = Rect {
            x: 0.0,
            y: 0.0,
            width: 0.0,
            height: 10.0,
        };
        assert!(matches!(
            rect.validate(),
            Err(PageLensError::InvalidInput(_))
        ));
    }

    #[test]
    fn validates_redaction_page_bounds() {
        let mark = RedactionMark {
            page_index: 3,
            rect: Rect {
                x: 1.0,
                y: 1.0,
                width: 5.0,
                height: 5.0,
            },
        };
        assert!(mark.validate(5).is_ok());
        assert!(matches!(
            mark.validate(2),
            Err(PageLensError::InvalidInput(_))
        ));
    }
}
