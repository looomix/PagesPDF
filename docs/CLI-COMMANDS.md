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

## 2. `pagelens-admin`（安全与文档属性）

- `encrypt <PDF> -o 输出.pdf [--user-password 口令] [--owner-password 口令] [--no-print | --low-print] [--no-copy] [--no-fill] [--no-comment] [--no-assemble]`
  - 打开密码与权限密码不能同时为空；`--owner-password` 留空表示由库自动生成所有者口令。
- `meta show <PDF>`：显示标题、作者、主题、关键词、创建工具、生成工具。
- `meta set <PDF> -o 输出.pdf [--title 标题] [--authors 作者1,作者2] [--subject 主题] [--keywords 关键词] [--creator 应用名]`
  - 未指定的项保持原值；传空串表示清空该项。

## 3. `pagelens-export`（导出）

- `png <PDF> [--page N | --all] [--dpi 150] -o 输出`：导出页面 PNG（`--all` 输出 `前缀-1.png`、`前缀-2.png` …；`--page` 与 `--all` 互斥）。
- `text <PDF> [-o 输出.txt]`：导出整篇文本。
- `pages <PDF>`：显示页数。

## Windows 文件关联

`packaging/windows/register-file-associations.ps1 -ExePath <安装目录>\PageLens.exe` 在安装后把 `.pdf`
（及后续扩展到 `-Extensions` 的兼容格式）的默认打开方式注册为页见 PageLens；
`unregister-file-associations.ps1` 在卸载时只清理本软件写入的注册表键。

## 已知边界

- 真正应用密文涂黑需后续用整页栅格化重绘或自研内容流删除实现（`laminapdf 0.9.0` 稳定 API 只能标记）。
- JPEG/PNG 批量导出、图片转 PDF、离线 OCR 与双层可搜索 PDF、批处理（`pagelens batch`）已接入；Office 转换（LibreOffice sidecar）为可选 Beta 项。
