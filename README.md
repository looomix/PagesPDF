<p align="center">
  <img src="packaging/windows/PageLens.png" width="128" alt="PagesPDF Logo">
</p>

<h1 align="center">PagesPDF</h1>

<p align="center">开源、完全离线、无需登录的 PDF 工作台</p>

PagesPDF 是一款本地优先的开源 PDF 工具，所有文档处理均在本机完成：不上传文件、无账号、无广告、无遥测；Android 主程序不声明 `INTERNET` 权限。项目基于 Rust 自研 PDF 内核与 Kotlin / Compose Multiplatform 共享界面，采用 Apache-2.0 协议开源。

## 功能

- **阅读与审阅**：多标签、单页 / 连续 / 双页布局、全屏演示、夜间与纸感主题、大纲、缩略图、全文搜索、文本选择复制、打印。
- **批注与编辑**：高亮、下划线、删除线、波浪线、便签、文本框、手绘、形状、印章、书签；插入文字 / 图片 / 链接 / 形状；原生文本编辑。
- **页面管理**：插入 / 替换 / 删除 / 旋转 / 重排 / 裁剪页面，拆分、提取、合并、页面尺寸统一、导出长图。
- **表单与签名**：表单填写与创建、表单展平、手写 / 图片签名、数字签名与验签。
- **安全与清理**：AES-256 加密 / 解密与权限控制、密文涂黑、压缩、安全副本、附件与图层管理、水印 / Bates 编号 / Code128 条码。
- **转换与导出**：批量转换、导出 / 提取图片、导出文本与 HTML、基础 Word / Excel / PPT 导出、图片转 PDF。
- **OCR**：离线 RapidOCR PP-OCRv4，支持可搜索 PDF 与识别结果校对。

## 平台与安装

- **Windows 10/11 x64**：使用 Inno Setup 生成中文安装包，产物为 `dist-installer/PagesPDF-Setup-0.0.1-x64.exe`。安装时可选任意目录并自动创建 `PagesPDF` 子目录，默认按当前用户安装、无需管理员权限。
- **Android**：与桌面端共用同一套源码与界面，需 Android SDK 35、NDK r27，当前待后续调试。

## 构建

环境要求：Rust 1.97+（edition 2024）、JDK 17+、Gradle 8.13、Inno Setup 6（仅 Windows 安装包）。

```powershell
git clone https://github.com/looomix/PagesPDF.git
cd PagesPDF

cargo build -p pagelens-ffi --release
python scripts/fetch-ocr-models.py

$env:PAGELENS_NATIVE_LIB = "$PWD\target\release\pagelens_ffi.dll"
powershell -ExecutionPolicy Bypass -File packaging\windows\build-installer.ps1
```

Android 构建：

```bash
cargo ndk -t arm64-v8a -t x86_64 \
  -o apps/composeApp/src/androidMain/jniLibs \
  build --release -p pagelens-ffi
gradle -p apps :composeApp:assembleDebug
```

## 文档

- [产品需求文档](docs/PRD.md)
- [技术架构](docs/architecture.md)
- [CLI 命令](docs/CLI-COMMANDS.md)
- [技术验证记录](docs/spikes.md)
- [第三方许可说明](THIRD_PARTY_NOTICES.md)

## 参与与反馈

欢迎通过 GitHub Issues 反馈问题与建议。

## 免责声明

使用 PagesPDF（以下简称“本软件”）即表示您已阅读、理解并同意以下条款：

1. **按现状提供**：本软件及其源代码、文档、安装包按“现状”和“现有可用”提供，不附带任何明示或默示的保证，包括但不限于适销性、特定用途适用性、权利完整性、不侵权、准确性、完整性、无错误、不中断、兼容性、安全性或满足特定标准。
2. **使用风险自负**：您应自行评估并承担使用本软件的全部风险。在打开、编辑、转换、压缩、合并、拆分、加密、解密、涂黑、签署、OCR 或导出任何文档前，请自行备份原始文件并核验输出结果。
3. **结果需复核**：本软件的转换、OCR、密文涂黑、电子 / 数字签名、加密、解密、压缩及页面处理等功能可能存在技术限制或误差；涉及法律、合同、财务、档案、取证、医疗、工程或其他重要用途时，您应另行委托具备资质的专业人士复核，不应将本软件输出作为唯一依据。
4. **不构成专业意见**：本软件不提供法律、合规、税务、会计、档案、取证或安全审计意见，亦不保证输出文件符合电子签名、PDF/A、档案管理、数据保护或其他特定法规、标准或司法辖区要求；相关合规义务由您自行判断并承担。
5. **合法使用**：您保证对输入文档享有合法权利或已取得充分授权，不得利用本软件从事侵权、违法解密、绕过访问控制、伪造、欺诈或其他违法活动。因您的输入内容、使用行为或侵犯第三方权利、违反法律所产生的责任，由您自行承担。
6. **责任限制**：在适用法律允许的最大范围内，作者、贡献者、维护者及版权持有人不对因使用或无法使用本软件而产生的任何直接、间接、附带、特殊、惩罚性或后果性损失承担责任，包括但不限于数据丢失、文件损坏、业务中断、利润或商誉损失、第三方索赔及替代服务费用，无论其基于合同、侵权、严格责任或其他理论，也无论是否已被告知该等损失的可能性。
7. **第三方组件**：本软件包含或依赖的第三方开源组件依其各自许可证提供，本软件不对此等组件作额外保证；第三方组件的许可条款见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 及随附许可文件。
8. **条款可分割与法定权利**：若任何条款被认定无效、非法或不可执行，不影响其余条款的效力；本免责声明不排除或限制依法不得排除或限制的责任，亦不排除或限制您作为消费者依法享有的强制性权利。在部分不允许排除默示保证或限制后果性损失的司法辖区，本条按法律允许的最大限度适用。

## 许可证

[Apache-2.0](LICENSE)。第三方组件许可见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
