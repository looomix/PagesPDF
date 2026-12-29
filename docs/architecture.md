# 页见 PageLens · 技术架构

**决策**：路线 C（Rust 自研内核）+ 前端 C1（Kotlin / Compose Multiplatform 共享 UI）；Windows 先行 + Android 一期双端；Apache-2.0。

## 1. 分层

```
┌────────────────────────── UI 前端（Compose Multiplatform）──────────────────────────┐
│ apps/shared-ui   主题/组件/工具栏/侧栏/对话框/画布（瓦片位图显示 + 手势/选择层）        │
│ apps/windows     多标签、文件关联、拖拽、打印、缩放、最近文件、自绘安装器             │
│ apps/android     SAF、Share Intent、系统打印、触控/手写笔、离线（不声明 INTERNET）     │
└───────────────────────────────┬─────────────────────────────────────────────────────┘
                                │ UniFFI(Kotlin 绑定) 或 JNI + 直接 ByteBuffer/共享内存
┌───────────────────────────────▼─────────────────────────────────────────────────────┐
│                          Rust 内核（Apache-2.0，100% 自研编排）                        │
│ pagelens-core    COS/对象模型、xref/xref stream、流过滤器、加密、页面树、原子/增量保存   │
│ pagelens-render  瓦片调度、LRU 缓存、多线程预取；hayro 后端（预留 PDFium 后端接口）      │
│ pagelens-text    文本提取、阅读顺序、搜索索引、ToUnicode/CMap、NFKC 归一化              │
│ pagelens-annot   批注、AcroForm/XFA(基础)、密文涂黑、清理、签名/验签                    │
│ pagelens-edit    内容流解析与编辑、对象增删移转（M4）                                    │
│ pagelens-ocr     ONNX Runtime + RapidOCR 模型、扫描预处理、双层 PDF、置信度校对          │
│ pagelens-convert 图片/文本/HTML 导出；图片→PDF；Office 转换走可选 LibreOffice sidecar    │
│ pagelens-cli     `pagelens` 子命令；可被 GUI 复用                                       │
│ pagelens-ffi     句柄/会话/错误类型/取消令牌；UniFFI 或 JNI 导出                        │
│ pagelens-testkit 语料回归（pdf.js/PDFBOX 子集 + 自建中文样本）、像素/文本对比、基准       │
└─────────────────────────────────────────────────────────────────────────────────────┘
```

## 2. 关键设计

### 2.1 文档会话与撤销
- `DocumentSession`：打开文档 → 解析（惰性页面树）→ 渲染/文本/批注/表单操作 → 保存。
- 操作事务化：每次编辑生成 `Op`，可撤销/重做；批注/表单/页面操作使用同一事务层。
- 句柄隔离：UI 只持有 `doc_id`/`page_id`/资源 id，不传裸指针；FFI 边界做长度/范围校验。

### 2.2 渲染与性能
- 页瓦片（如 512px）+ LRU 位图缓存 + 相邻页预取；缩略图低分辨率另行队列。
- 多线程：渲染线程池 + 文本/搜索/OCR/转换后台任务；OCR/转换独立子进程（内存上限、可取消）。
- 渲染后端抽象 trait：`RenderBackend`（hayro 默认；PDFium 可选，仅在遇到 hayro 已知限制文件时启用）。
- 已知限制（hayro 0.10）：isolated/knockout 透明组等少数特性；以回归语料统计并记录。

### 2.3 文本、搜索与中文
- 提取顺序以页面内容流 + 几何布局为准；`ToUnicode`/CMap/CID 字体完整解析。
- **NFKC 归一化**：实测发现部分中文 PDF 的 ToUnicode 映射到康熙部首/兼容区字符（如「⾼」U+2F7C 而非「高」U+9AD8）。`pagelens-text` 对显示/搜索/复制提供归一化视图，同时保留原文映射，避免搜索不到、复制异常。
- 搜索：分页异步建立字符/词索引，支持跨页命中列表、大小写与整词选项。

### 2.4 保存与安全
- 原子保存：写临时文件 → fsync → 重命名替换；保存前保留恢复快照（`recovery/`）。
- 破坏性操作（密文、清理、压缩、展平、签名）：默认另存副本，不覆盖原文件，除非用户显式选择「覆盖」。
- 密文：真正移除对应文本/图像绘制指令及资源引用，而非覆盖黑框；应用后自动做可搜索校验。
- 安全模式：默认不执行 PDF JavaScript、不打开外链、不运行外部程序；受限文档在核内校验权限位。
- 加密：AES-256（V5/R6）读写；密码仅驻留内存，默认不落盘。

### 2.5 OCR 与转换
- RapidOCR：`ort` 加载检测/方向分类/识别 ONNX 模型；中文简繁 + 英文模型随包；图像预处理在 Rust 侧完成（缩放、去斜、二值化可选）。
- 双层 PDF：将识别文本以不可见文字（渲染模式 3）写回页面，正确生成字体/ToUnicode/坐标；不改变原图外观。
- Office 转换：Windows 可选组件安装 LibreOffice，由独立进程 headless 调用；主包不捆绑。
- 图片→PDF：Rust 原生编码写入；不依赖外部程序。

### 2.6 Windows 安装与卸载
- 自绘现代安装器（Rust + egui，MIT/Apache），适配品牌配色；单文件自包含；按用户安装到 `%LOCALAPPDATA%\Programs\PageLens`（免管理员）；可选开始菜单/桌面快捷方式、PDF 文件关联；内置卸载器并可选删除用户数据（配置/缓存/最近记录）。
- 发布前在 Windows 本机完成：构建 → 安装 → 校验文件/快捷方式/卸载登记 → 启动 → 卸载清理。
- 另提供便携 ZIP；代码签名后续再补。

## 3. 依赖与许可策略

- 仅引入 MIT / Apache-2.0 / BSD 系兼容许可；每个依赖登记到 `THIRD_PARTY_NOTICES.md`。
- 已实测：`hayro 0.10.0`（Apache-2.0 OR MIT）、`laminapdf 0.9.0`（MIT OR Apache-2.0，评估中）。
- 待评估：UniFFI（MPL-2.0，文件级弱著佐权）vs 手写 JNI（`jni` crate，MIT/Apache-2.0）；ONNX Runtime（MIT）；RapidOCR 模型（Apache-2.0）；Tesseract（Apache-2.0，可选）。
- 禁止：MuPDF / Ghostscript / Poppler 等 AGPL/GPL 库。

## 4. 构建与工程

- Rust workspace（`crates/*`）；UI 为 Gradle 多模块（`apps/shared-ui`、`apps/windows`、`apps/android`）。
- Android：`cargo-ndk` 交叉编译 arm64-v8a（必须）、armeabi-v7a（按需）、x86_64（模拟器）；JNI 库由 Gradle 任务触发构建。
- Windows：Rust 内核 `cdylib` 随桌面端打包；桌面端用 Compose Multiplatform 打包 + 自绘安装器封装。
- CI：GitHub Actions（windows-latest + ubuntu-latest）；`cargo fmt --check`、`cargo clippy -D warnings`、`cargo test`；Gradle 构建；发布 tag `v*` 触发资产构建。
- 测试：单元测试 + 语料回归（`pagelens-testkit`）+ 真机/本机手工验收记录（`docs/testing/`）。
