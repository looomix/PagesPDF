# 页见 PageLens

> 每一页，都看得见、改得动。

**页见 PageLens** 是一款开源、离线、中文优先的 PDF 工作台：轻快阅读、批注审阅、表单填写、页面整理、密文与签名、离线 OCR、格式转换与批量处理，全部在本机完成。无账号、无广告、无遥测。

- **平台**：Windows 10/11 x64（先行）+ Android（一期同源）
- **技术**：Rust 自研 PDF 内核 + Kotlin / Compose Multiplatform 共享 UI + 手写 JNI 绑定
- **协议**：[Apache-2.0](LICENSE)
- **状态**：M3——内核已覆盖阅读与批注、表单展平、页面整理、水印/页眉页脚/页尺寸统一、密文涂黑、压缩、AES-256 加密、文档属性、数字签名与验签、离线 OCR 与双层可搜索 PDF、图片/文本/HTML 导出、图片转 PDF 与 CLI 批处理；**v0.3 首次公开版** 范围见 [docs/PRD.md](docs/PRD.md)

## 规划能力（v0.3 首次公开版 = M1 + M2 + M3）

- **阅读与审阅**：多标签、单页/连续/双页/全屏、夜间与纸感主题、大纲/缩略图/全文搜索、文本选择复制、打印
- **批注**：高亮/下划线/删除线/波浪线、便签、文本框、手绘、形状、印章，批注列表与摘要导出
- **表单**：AcroForm 填写、保存与展平；XFA 基础渲染与填写（标注限制）
- **页面**：重排、增删、旋转、裁剪、提取、拆分、合并、水印、页眉页脚/页码
- **安全**：AES-256 加密与权限、密文涂黑（真正删除内容）、文档清理、手写签名、数字签名与验签
- **输出**：压缩、文档对比、导出图片/文本/HTML、图片转 PDF
- **OCR 与批处理**：离线中文 OCR、扫描预处理、双层可搜索 PDF、置信度校对、批量队列、命令行 `pagelens`

后续 v1.0（M4）：正文行/框级编辑、图片与对象编辑、表单设计器。**v0.3 不包含** 云同步、在线 AI、Word 级整篇重排。

## 当前进度（M3 内核与共享 UI）

- **Rust 内核**：`pagelens-core / render / text / annot / tools / security / meta / stamp / paper / redact / optimize / sign / ocr / convert / cli / ffi` 十六个 crate；渲染、文本提取（NFKC 归一化）、全文搜索、合并、大纲、文本行坐标、批注读写、表单展平、页面旋转/增删/重排/提取/插空白页、水印、页眉页脚、页尺寸统一、密文涂黑（转高分辨率图像并真正移除原文）、无损/栅格压缩、AES-256 加密与权限、文档属性读写、数字签名（PKCS#8 + X.509）与验签、扫描件检测、离线 OCR（RapidOCR PP-OCRv4：检测/方向/识别）与双层可搜索 PDF（支持校对改字写回文字层）、JPEG/PNG 导出、TXT/HTML 导出、图片转 PDF（JPG/PNG/WebP/BMP/TIFF）
- **CLI**：三个可执行文件——`pagelens`（阅读、批注、页面整理、水印、页眉页脚、页尺寸、密文涂黑、压缩、OCR、图片导出、图片转 PDF 与 `batch` 批处理）、`pagelens-admin`（加密、文档属性、数字签名与验签）、`pagelens-export`（PNG/JPEG、文本、HTML、图片转 PDF）
- **JNI 绑定**：`pagelens-ffi` 导出 `com.loomix.yejian.core.NativeBridge` 的版本探针、打开（路径/字节）、页数、渲染 PNG、文本提取、搜索、合并、大纲、文本行、批注、页面整理、加密、文档属性、水印/页眉页脚/页尺寸、密文涂黑、压缩、签名与验签、扫描检测、OCR 识别与可搜索 PDF、图片/文本导出、图片转 PDF、读取字节、保存、关闭
- **双端 UI**：Compose Multiplatform 共享界面，桌面端按金山 PDF 式布局重做：顶部「开始 / 页面 / 批注 / 工具 / 查看」标签与功能区、左侧页面/书签/批注/搜索/文本导航窗格（带真实页面缩略图）、中央纸张画布、底部状态栏；加密、文档属性、水印、页眉页脚、页尺寸、密文涂黑、压缩、数字签名、OCR 校对、导出图片/文本、图片转 PDF 等均为独立对话框，不再堆在右侧长面板。支持单实例、未保存修改标记与退出确认
- **OCR 模型**：不随源码入库，由 `scripts/fetch-ocr-models.py` 从 PyPI 的 `rapidocr_onnxruntime` 包下载 PP-OCRv4 三个 ONNX 模型与字典；Android 端在启动时把模型从 APK assets 释放到应用私有目录并设置给内核；Windows 桌面分发包会将原生库、DirectML 与 OCR 模型一起打包进 `app/resources`，安装后离线可用
- **文件关联与 Windows 安装包**：`packaging/windows/PageLens.iss` 使用 Inno Setup 生成中文 EXE 安装器（`dist-installer/PageLens-Setup-0.0.1-x64.exe`），按当前用户安装到 `%LOCALAPPDATA%\Programs\PageLens`、无需管理员权限；选择任意文件夹时自动追加 `PageLens` 子目录；可选把页见 PageLens 加入 `.pdf` 的「打开方式」候选（Windows 10/11 的默认应用仍以系统设置为准）并创建桌面快捷方式；带中文卸载程序并清理关联；不再使用 jpackage MSI。Android 声明 `application/pdf` 的 VIEW Intent 并直接打开传入的 PDF
- **CI**：Rust（Linux + Windows）、Compose Desktop + JNI 集成测试（Linux + Windows）、Windows Inno Setup 中文 EXE 安装包（上传 artifact）、Android Debug APK；构建前自动拉取 OCR 模型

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
pagelens to-image <PDF> -o out/page --format jpeg --dpi 150 --all
pagelens ocr <PDF> --searchable -o 可搜索.pdf --dpi 300
pagelens img2pdf -o 图片合集.pdf --paper a4 --margin 10 a.jpg b.png
pagelens batch to-image --input 文件夹/ --output-dir out/ --format jpeg --json
pagelens-export jpeg <PDF> --all --dpi 150 -o out/page.png
pagelens-export html <PDF> -o paper.html
pagelens-admin encrypt <PDF> -o 加密.pdf --user-password 口令 --no-copy
```

更多命令与参数见 [docs/CLI-COMMANDS.md](docs/CLI-COMMANDS.md)。

### 桌面端（Windows / Linux JVM）

```bash
cargo build -p pagelens-ffi --release
# Linux: target/release/libpagelens_ffi.so
# Windows: target\release\pagelens_ffi.dll
export PAGELENS_NATIVE_LIB="$PWD/target/release/libpagelens_ffi.so"
gradle -p apps :composeApp:run          # 启动桌面界面
gradle -p apps :composeApp:desktopTest  # 运行 JNI 集成测试
```

### Windows 中文安装包（Inno Setup EXE）

需要 Inno Setup 6（`ISCC.exe`），默认安装在 `C:\Program Files (x86)\Inno Setup 6`。桌面包会自动把 `PAGELENS_NATIVE_LIB` 指向的原生库（及同目录的 `DirectML.dll`）和 `crates/pagelens-ocr/models` 打进 `app/resources`，安装后无需任何环境变量即可离线运行与 OCR。

```powershell
cargo build -p pagelens-ffi --release
python scripts/fetch-ocr-models.py
$env:PAGELENS_NATIVE_LIB = "$PWD\target\release\pagelens_ffi.dll"
powershell -ExecutionPolicy Bypass -File packaging\windows\build-installer.ps1
# 产物：dist-installer\PageLens-Setup-0.0.1-x64.exe
# 静默安装示例：PageLens-Setup-0.0.1-x64.exe /VERYSILENT /SUPPRESSMSGBOXES /NORESTART /DIR="D:\Apps"
# 静默卸载示例："%LOCALAPPDATA%\Programs\PageLens\unins000.exe" /VERYSILENT
```

安装器默认按当前用户安装，无需管理员权限；`/DIR` 选择任意文件夹时会自动在其下创建 `PageLens` 子目录；勾选关联任务后会把页见 PageLens 登记为 `.pdf` 打开方式候选（Windows 10/11 可能仍需用户在「打开方式」或「默认应用」里确认一次）；卸载会在控制面板「应用」中显示「页见 PageLens」，并清理 `.pdf` 关联候选项与快捷方式。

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
  pagelens-core     错误/版本/原子写文件
  pagelens-render   hayro 纯 Rust 渲染（单页 PNG）
  pagelens-text     laminapdf 文本提取、NFKC 归一化、全文搜索
  pagelens-annot    批注读写、表单展平、安全分享副本
  pagelens-tools    页面旋转/增删/重排/提取/插空白页
  pagelens-meta     文档属性读写
  pagelens-security AES-256 加密与权限
  pagelens-stamp    文字水印
  pagelens-paper    页眉页脚、页码与页尺寸统一
  pagelens-redact   密文涂黑（栅格重绘并移除原文）
  pagelens-optimize 无损/栅格压缩
  pagelens-sign     数字签名与验签
  pagelens-ocr      离线 OCR（ort + RapidOCR PP-OCRv4）与双层可搜索 PDF
  pagelens-convert  JPEG/PNG 导出、TXT/HTML 导出、图片转 PDF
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
