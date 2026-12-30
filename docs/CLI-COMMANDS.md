# 页见 PageLens 命令行命令速查（M2–M3 阶段）

版本保持 `0.0.1`，不因功能补充提升版本号。可执行文件由 `crates/pagelens-cli` 提供，共三个：

## 1. `pagelens`（主命令）

| 命令 | 说明 |
|---|---|
| `info <PDF>` | 页数与文件大小 |
| `render <PDF> <页码> [-o 输出.png] [--scale 倍数]` | 单页渲染 PNG |
| `extract-text <PDF> [-o 输出.txt] [--raw]` | 提取整篇文本（默认 NFKC 归一化） |
| `search <PDF> <关键词>` | 全文搜索 |
| `merge -o <输出.pdf> <PDF>...` | 合并多个 PDF |
| `outline <PDF>` | 查看大纲 |
| `annot list <PDF>` / `annot add ...` | 列出 / 添加批注 |
| `pages rotate <PDF> --pages 1,3 --angle 90 -o 输出.pdf` | 旋转页面（90 的倍数） |
| `pages delete <PDF> --pages 1,3 -o 输出.pdf` | 删除页面 |
| `pages extract <PDF> --pages 1,3 -o 输出.pdf` | 按顺序提取页面 |
| `pages reorder <PDF> --order 3,1,2 -o 输出.pdf` | 重排全部页面 |
| `pages insert <PDF> --at 2 [--count 1] [--size a4] -o 输出.pdf` | 插入空白页（`--at` 为总页数+1 表示追加） |
| `pages split <PDF> --every 2 -o 前缀.pdf` | 按固定页数拆分，输出 `前缀-1.pdf`、`前缀-2.pdf` … |
| `flatten <PDF> -o 输出.pdf` | 展平表单 |
| `sanitise <PDF> -o 输出.pdf` | 生成安全分享副本（清理元数据/批注/脚本/隐藏内容） |
| `watermark <PDF> --text 文字 -o 输出.pdf [--size 48] [--opacity 30] [--angle 45] [--pages 1,3] [--font 字体]` | 文字水印 |
| `compress <PDF> -o 输出.pdf [--mode lossless\|raster] [--dpi 150] [--quality 75]` | 无损结构压缩 / 栅格 JPEG 压缩 |
| `redact <PDF> --page N --rect x,y,w,h [--rect ...] [--dpi 150] -o 输出.pdf` | 密文涂黑（永久不可恢复） |

## 2. `pagelens-admin`（安全与文档属性）

- `encrypt <PDF> -o 输出.pdf [--user-password 口令] [--owner-password 口令] [--no-print | --low-print] [--no-copy] [--no-fill] [--no-comment] [--no-assemble]`
  - 打开密码与权限密码不能同时为空；`--owner-password` 留空表示由库自动生成所有者口令。
- `meta show <PDF>`：显示标题、作者、主题、关键词、创建工具、生成工具。
- `meta set <PDF> -o 输出.pdf [--title 标题] [--authors 作者1,作者2] [--subject 主题] [--keywords 关键词] [--creator 应用名]`
  - 未指定的项保持原值；传空串表示清空该项。
- `sign <PDF> -o 输出.pdf --key 私钥.pem --cert 证书.pem [--page 1] [--reason 原因] [--location 地点] [--contact 联系方式]`：写入数字签名。
- `verify <PDF> [--anchor 信任根.pem]`：验证全部签名并输出结果。

## 3. `pagelens-export`（导出）

- `png <PDF> [--page N | --pages 1,3 | --all] [--dpi 150] -o 输出`：导出页面 PNG（`--all` 输出 `前缀-1.png`、`前缀-2.png` …）。
- `jpeg <PDF> [--page N | --pages 1,3 | --all] [--dpi 150] [--quality 88] -o 输出`：导出页面 JPEG。
- `text <PDF> [-o 输出.txt]`：导出整篇文本。
- `html <PDF> [-o 输出.html]`：导出基础 HTML。
- `img2pdf -o 输出.pdf [--paper a4|image] [--margin 10] [--dpi 96] 图片...`：JPG/PNG/WebP/BMP/TIFF 合成为 PDF（每图一页）。
- `pages <PDF>`：显示页数。

## 4. 批处理与 OCR（主命令 `pagelens`）

- `to-image <PDF> -o 前缀 [--format png|jpeg] [--dpi 150] [--quality 88] [--pages 1,3 | --all]`
- `ocr <PDF> [--pages 1,3] [--dpi 300] [--model-dir 目录] [-o 文本.txt]`；加 `--searchable -o 输出.pdf [--font 字体] [--quality 80]` 生成双层可搜索 PDF。
- `batch <to-image|ocr|compress|watermark> --input 文件/目录/通配符... --output-dir 目录 [--template 模板] [--json]`：目录递归与 `*`/`?`/`**` 通配符输入，模板支持 `{name}` `{ext}` `{action}` `{index}` `{page}`。

## Windows 文件关联

`packaging/windows/register-file-associations.ps1 -ExePath <安装目录>\PageLens.exe` 在安装后把 `.pdf`
（及后续扩展到 `-Extensions` 的兼容格式）的默认打开方式注册为页见 PageLens；
`unregister-file-associations.ps1` 在卸载时只清理本软件写入的注册表键。

## 已知边界

- 密文涂黑以整页高分辨率栅格重绘实现，被涂内容不可恢复、不可复制或搜索（该页文字层随之移除）。
- OCR 模型不随源码入库，需先运行 `python scripts/fetch-ocr-models.py`（或通过 `--model-dir` / 环境变量 `PAGELENS_OCR_MODELS` 指定模型目录）。
- JPEG/PNG 批量导出、图片转 PDF、离线 OCR 与双层可搜索 PDF、批处理（`pagelens batch`）均已接入；Office 转换（LibreOffice sidecar）为可选 Beta 项。
