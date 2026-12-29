# 页见 PageLens · 技术验证记录（Spike Log）

环境：云主机 Linux x86_64，3.9 GB 内存，Rust 1.101.0；样例为真实中文 PDF 产品手册（47 页、23 MB、1920×1080 幻灯片、中德混排、嵌入字体、渐变/透明阴影），仅用于技术验证，不随仓库分发。

## Spike 1 · 纯 Rust 渲染（hayro 0.10.0）— 通过

- 代码：`hayro::render` 渲染单页为 1.5× PNG；release 构建 6 分 20 秒（`-j1`），产物 9.7 MB。
- 结果：
  - 读取 23 MB：186 ms；解析 47 页：10 ms
  - 单页渲染：第 0 页 91.7 ms、第 10 页 92.4 ms、第 20 页 76.2 ms、第 46 页 159.9 ms
  - 连续 12 页（含 12 次进程启动 + 重读文件）：2.09 s，12/12 成功
  - 视觉：中文/德文/图标/渐变/阴影渲染正确
- 备注：hayro 文档声明已知限制含 isolated/knockout 透明组；后续在 `pagelens-render` 预留 PDFium 兜底后端。

## Spike 2 · 文本提取与中文兼容字符（laminapdf 0.9.0）— 通过（发现 1 个必须修复的问题）

- `Document::open_bytes` + `extract(&ExtractOptions::new()).to_text().text`
- 结果：打开 169 ms，47 页全量提取 79.7 ms，共 6,168 字符。
- 内容抽样（第 11 页）：中文标题与正文文本基本与渲染页面一致。
- **发现**：提取文本中大量字符为康熙部首/兼容区码位（如「⾼」「⽂」「⽀」而非「高」「文」「支」）。若直接用于搜索/复制，用户按正常汉字输入会搜不到。
- **对策**：`pagelens-text` 建立归一化层（NFKC 或显式兼容映射），搜索/复制使用归一化文本，同时保留原码位映射回内容流；列入 M1 必做与回归用例。

## Spike 3 · 合并与保存往返（laminapdf 0.9.0）— 通过

- 将样例与自身合并（带书签）并保存：94 页，598.7 ms，输出 42 MB。
- 产物复验：hayro 重新解析 94 页（963 µs），第 50 页渲染 32.7 ms；laminapdf 重新提取 94 页 81.8 ms、12,337 字符（约为 2×6,168，符合预期）。

## Spike 4 · 离线中文 OCR（RapidOCR Python 参考实现）— 通过（参考值）

- `rapidocr_onnxruntime`（ONNX Runtime CPU）识别由 Spike 1 渲染的页面图：
  - 第 11 页（1.5×，含中文正文 + 德文小说截图）：35 个文本块，4.00 s（检测 1.61 s / 方向分类 0.05 s / 识别 2.13 s）；关键中文行置信度 0.96–1.00 且识别正确；德文小字存在个别错误。
  - 第 47 页（联系方式页）：2 个文本块，1.23 s，全部正确。
- 说明：这是 Python 参考实现（云主机 CPU），用于验证模型可用性与中文效果；正式实现将走 Rust `ort` + RapidOCR 模型，并做并行/区域裁剪优化。
- 待办：Rust OCR 集成基准、300 dpi 清晰印刷体字准率统计、双层 PDF 生成与跨阅读器校验。

## 待完成的 Spike（M0/M1 前）

1. AcroForm 填写 + 保存往返（laminapdf 表单 API），在 Chrome/Adobe/福昕 中确认外观与值。
2. 签名/密文/加密 API 评估（laminapdf 的 sign / redaction 功能与自研方案的取舍）。
3. Android 构建链路：安装 Android SDK/NDK、`cargo-ndk` 交叉编译 + CMP/Kotlin 调通「打开样张→显示首页」。
4. Windows 本机构建链路：安装 rustup + VS Build Tools + JDK 17；CMP Desktop 能启动并调用 Rust 内核。
5. Windows 自绘安装器原型（品牌配色/按用户安装/卸载可选保留数据）。
