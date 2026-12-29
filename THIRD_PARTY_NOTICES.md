# 页见 PageLens · 第三方许可说明（持续更新）

本项目以 Apache-2.0 发布。下列组件在构建或运行中使用/评估，实际随包发布的组件以各版本 Release 的 NOTICE 为准。

| 组件 | 版本 | 许可证 | 用途 | 状态 |
|---|---|---|---|---|
| [hayro](https://github.com/LaurenzV/hayro) | 0.10.0 | Apache-2.0 OR MIT | 纯 Rust PDF 光栅化 | 已验证采用（核心渲染后端） |
| vello_cpu | 0.4.x | Apache-2.0 OR MIT | hayro 的 CPU 光栅化后端 | 随 hayro 引入 |
| [laminapdf](https://github.com/laudebugs/laminapdf) | 0.9.0 | MIT OR Apache-2.0 | 文本提取/阅读顺序、页面合并、表单/编辑等加速库（M0 已用于文本提取与合并） | 采用前持续复核 |
| [unicode-normalization](https://crates.io/crates/unicode-normalization) | 0.1.x | MIT OR Apache-2.0 | 文本搜索/复制视图的 NFKC 归一化（康熙部首/兼容区字符修复） | 已采用 |
| [jni](https://crates.io/crates/jni) | 0.21.1 | MIT OR Apache-2.0 | Windows JVM 与 Android 共用的 Rust ↔ Kotlin JNI 绑定（手写导出，未采用 UniFFI） | 已采用 |
| [Kotlin](https://kotlinlang.org/) / [Compose Multiplatform](https://www.jetbrains.com/lp/compose-multiplatform/) | Kotlin 2.1.21 / Compose 1.8.2 | Apache-2.0 | Windows + Android 共享 UI | 已采用 |
| [kotlinx-coroutines](https://github.com/Kotlin/kotlinx.coroutines) | 1.10.1 | Apache-2.0 | 协程与后台渲染调度 | 已采用 |
| AndroidX Activity Compose | 1.10.1 | Apache-2.0 | Android 入口与系统文件选择器 | 已采用 |
| ONNX Runtime（`ort` crate） | 待定 | MIT | 本地 OCR 推理 | 计划 |
| RapidOCR 模型 | 待定 | Apache-2.0 | 离线中英文 OCR 模型 | 计划 |
| Tesseract | 待定 | Apache-2.0 | 可选 OCR 备选引擎 | 可选 |
| LibreOffice（headless） | 待定 | MPL-2.0 | Windows 可选 Office 转换组件（独立进程、按需安装、不默认打包） | 可选 |

## 明确不引入

- MuPDF（AGPL-3.0 / 商业许可）
- Ghostscript（AGPL-3.0）
- Poppler（GPL-2.0/3.0）
- 任何未经许可核实的 GPL/AGPL 组件（若未来引入，须先评估并征得维护者同意）

## 合规要求

1. 新增依赖必须在 PR 中登记：名称、版本、许可证、用途、来源。
2. 随安装包附带本文件与对应许可证原文；保留上游版权声明。
3. 锁版本（Cargo.lock / Gradle 版本目录），定期复核上游许可变更。
4. 仅参考商业软件（金山 PDF 专业版、福昕阅读器等）的公开功能与本人使用观察，不反编译、不复制其代码、图标、文案与资源。
