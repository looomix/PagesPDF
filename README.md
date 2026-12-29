# 页见 PageLens

> 每一页，都看得见、改得动。

**页见 PageLens** 是一款开源、离线、中文优先的 PDF 工作台：轻快阅读、批注审阅、表单填写、页面整理、密文与签名、离线 OCR、格式转换与批量处理，全部在本机完成。无账号、无广告、无遥测。

- **平台**：Windows 10/11 x64（先行）+ Android（一期同源）
- **技术**：Rust 自研 PDF 内核 + Kotlin / Compose Multiplatform 共享 UI
- **协议**：[Apache-2.0](LICENSE)
- **状态**：立项完成，M0 基础工程阶段；**v0.3 首次公开版** 范围见 [docs/PRD.md](docs/PRD.md)

## 规划能力（v0.3 首次公开版 = M1 + M2 + M3）

- **阅读与审阅**：多标签、单页/连续/双页/全屏、夜间与纸感主题、大纲/缩略图/全文搜索、文本选择复制、打印
- **批注**：高亮/下划线/删除线/波浪线、便签、文本框、手绘、形状、印章，批注列表与摘要导出
- **表单**：AcroForm 填写、保存与展平；XFA 基础渲染与填写（标注限制）
- **页面**：重排、增删、旋转、裁剪、提取、拆分、合并、水印、页眉页脚/页码
- **安全**：AES-256 加密与权限、密文涂黑（真正删除内容）、文档清理、手写签名、数字签名与验签
- **输出**：压缩、文档对比、导出图片/文本/HTML、图片转 PDF
- **OCR 与批处理**：离线中文 OCR、扫描预处理、双层可搜索 PDF、置信度校对、批量队列、命令行 `pagelens`

后续 v1.0（M4）：正文行/框级编辑、图片与对象编辑、表单设计器。**v0.3 不包含** 云同步、在线 AI、Word 级整篇重排。

## 文档

- [产品需求文档（PRD）](docs/PRD.md)
- [技术架构](docs/architecture.md)
- [技术验证记录](docs/spikes.md)
- [第三方许可说明](THIRD_PARTY_NOTICES.md)

## 开发

仓库处于 M0 搭建阶段，工具链与环境要求将随首个可构建骨架补齐。规划中的仓库结构：

```
crates/          # Rust workspace：core / render / text / edit / annot / ocr / convert / cli / ffi / testkit
apps/shared-ui/  # Compose Multiplatform 共享 UI
apps/windows/    # Windows 桌面壳与安装器
apps/android/    # Android 壳
docs/            # PRD、架构、决策记录
```

## 参与与反馈

欢迎通过 GitHub Issues 反馈问题与建议。

## 许可证

[Apache-2.0](LICENSE)。第三方组件许可见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
