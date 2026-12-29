# 页见 PageLens

> 每一页，都看得见、改得动。

**页见 PageLens** 是一款开源、离线、中文优先的 PDF 工作台：轻快阅读、批注审阅、表单填写、页面整理、密文与签名、离线 OCR、格式转换与批量处理，全部在本机完成。无账号、无广告、无遥测。

- **平台**：Windows 10/11 x64（先行）+ Android（一期同源）
- **技术**：Rust 自研 PDF 内核 + Kotlin / Compose Multiplatform 共享 UI + 手写 JNI 绑定
- **协议**：[Apache-2.0](LICENSE)
- **状态**：M1——在 M0 双端阅读壳之上完成大纲、文本行坐标、批注写入/读取（高亮/下划线/删除线/波浪线/便签）、另存为；**v0.3 首次公开版** 范围见 [docs/PRD.md](docs/PRD.md)

## 规划能力（v0.3 首次公开版 = M1 + M2 + M3）

- **阅读与审阅**：多标签、单页/连续/双页/全屏、夜间与纸感主题、大纲/缩略图/全文搜索、文本选择复制、打印
- **批注**：高亮/下划线/删除线/波浪线、便签、文本框、手绘、形状、印章，批注列表与摘要导出
- **表单**：AcroForm 填写、保存与展平；XFA 基础渲染与填写（标注限制）
- **页面**：重排、增删、旋转、裁剪、提取、拆分、合并、水印、页眉页脚/页码
- **安全**：AES-256 加密与权限、密文涂黑（真正删除内容）、文档清理、手写签名、数字签名与验签
- **输出**：压缩、文档对比、导出图片/文本/HTML、图片转 PDF
- **OCR 与批处理**：离线中文 OCR、扫描预处理、双层可搜索 PDF、置信度校对、批量队列、命令行 `pagelens`

后续 v1.0（M4）：正文行/框级编辑、图片与对象编辑、表单设计器。**v0.3 不包含** 云同步、在线 AI、Word 级整篇重排。

## 当前进度（M1）

- **Rust 内核**：`pagelens-core / render / text / annot / ocr / convert / cli / ffi` 八个 crate；渲染、文本提取（NFKC 归一化）、全文搜索、合并、页面文本行坐标、大纲读取、批注读写（高亮/下划线/删除线/波浪线/便签）已可用
- **CLI**：`pagelens info / render / extract-text / search / merge / outline / annot list / annot add`
- **JNI 绑定**：`pagelens-ffi` 导出 `com.loomix.yejian.core.NativeBridge` 的版本探针、打开（路径/字节）、页数、渲染 PNG、文本提取、搜索、合并、大纲、文本行、批注列表、添加批注、读取字节、保存、关闭
- **双端 UI**：Compose Multiplatform 共享界面——打开 PDF、分页渲染、缩放、页面列表、全文文本、全文搜索；**M1 新增** 大纲面板、批注面板（按文本行加高亮/下划线/删除线/便签并填写批注文字）、已有批注列表跳转、另存为；桌面宽屏三栏（页面 / 画布 / 文本·大纲·批注·搜索），移动端底部三标签（阅读 / 文本 / 搜索）
- **文件关联**：Windows 安装器（MSI）注册 `.pdf` 默认打开方式；Android 声明 `application/pdf` 的 VIEW Intent 并直接打开传入的 PDF
- **CI**：Rust（Linux + Windows）、Compose Desktop + JNI 集成测试（Linux + Windows）、Android Debug APK

## 文档

- [产品需求文档（PRD）](docs/PRD.md)
- [技术架构](docs/architecture.md)
- [技术验证记录](docs/spikes.md)
- [第三方许可说明](THIRD_PARTY_NOTICES.md)

## 开发

### 环境

- Rust 1.97+（edition 2024）
- JDK 17+（CI 使用 Temurin 21）
- Gradle 8.13（CI 通过 `gradle/actions/setup-gradle` 安装）
- Android 构建另需 Android SDK 35、Build-Tools 35.0.0、NDK r27 与 `cargo-ndk`

### Rust 内核与 CLI

```bash
cargo build -p pagelens-cli
cargo test --workspace
cargo run -p pagelens-cli -- --help
```

```bash
pagelens info <PDF>                                  # 页数与文件大小
pagelens render <PDF> <页码> -o out.png --scale 1.5  # 渲染单页为 PNG（页码从 1 开始）
pagelens extract-text <PDF> -o out.txt               # 提取整篇文本（NFKC 归一化，--raw 输出原文）
pagelens search <PDF> 关键词                         # 全文搜索（命中页与摘要）
pagelens merge -o 合集.pdf a.pdf b.pdf               # 合并多个 PDF
pagelens outline <PDF>                               # 查看书签大纲
pagelens annot list <PDF>                            # 列出批注
pagelens annot add <PDF> --page 1 --kind highlight --rect 72,500,300,530 -c 重点 -o out.pdf
```

### 桌面端（Windows / Linux JVM）

```bash
cargo build -p pagelens-ffi --release
# Linux: target/release/libpagelens_ffi.so
# Windows: target\release\pagelens_ffi.dll
export PAGELENS_NATIVE_LIB="$PWD/target/release/libpagelens_ffi.so"
gradle -p apps :composeApp:run          # 启动桌面界面
gradle -p apps :composeApp:desktopTest  # 运行 JNI 集成测试
```

### Android

```bash
cargo ndk -t arm64-v8a -t x86_64 \
  -o apps/composeApp/src/androidMain/jniLibs \
  build --release -p pagelens-ffi
gradle -p apps :composeApp:assembleDebug
```

### 仓库结构

```text
crates/
  pagelens-core     错误/版本/原子写文件（COS 与对象模型后续落地）
  pagelens-render   hayro 纯 Rust 渲染（单页 PNG）
  pagelens-text     laminapdf 文本提取、NFKC 归一化、全文搜索
  pagelens-annot    批注/表单/密文共享类型（M1/M2 落地）
  pagelens-ocr      离线 OCR 选项与边界（M3 接入 ort + RapidOCR）
  pagelens-convert  导出参数与边界（M3 落地）
  pagelens-cli      `pagelens` 命令行工具
  pagelens-ffi      C ABI 版本探针 + 手写 JNI 导出（Windows JVM / Android 共用）
apps/
  composeApp        共享 Compose Multiplatform UI（commonMain / desktopMain / androidMain）
                    desktopTest 内含真实 JNI 往返测试
docs/               PRD、架构、技术验证记录
```

## 参与与反馈

欢迎通过 GitHub Issues 反馈问题与建议。

## 许可证

[Apache-2.0](LICENSE)。第三方组件许可见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
