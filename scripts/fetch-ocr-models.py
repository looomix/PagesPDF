#!/usr/bin/env python3
"""下载 RapidOCR 离线 OCR 模型（PP-OCRv4 中文简繁 + 英文）到 crates/pagelens-ocr/models。

只使用 Python 标准库：从 PyPI 下载固定版本的 rapidocr_onnxruntime wheel，解压其中的
三个 ONNX 模型并校验大小。keys.txt 随仓库文本提交，无需下载；若目标目录缺少 keys.txt
且 PyPI 包内提供字典文件则一并复制。
"""

from __future__ import annotations

import argparse
import io
import json
import sys
import urllib.request
import zipfile
from pathlib import Path

VERSION = "1.4.4"
PACKAGE = "rapidocr_onnxruntime"
MODEL_FILES = [
    "ch_PP-OCRv4_det_infer.onnx",
    "ch_ppocr_mobile_v2.0_cls_infer.onnx",
    "ch_PP-OCRv4_rec_infer.onnx",
]
MIN_SIZES = {
    "ch_PP-OCRv4_det_infer.onnx": 1_000_000,
    "ch_ppocr_mobile_v2.0_cls_infer.onnx": 200_000,
    "ch_PP-OCRv4_rec_infer.onnx": 5_000_000,
}
DICT_CANDIDATES = ["keys.txt", "ppocr_keys_v1.txt", "ch_PP-OCRv4_rec_infer_dict.txt"]


def fetch(url: str, timeout: int = 60) -> bytes:
    request = urllib.request.Request(url, headers={"User-Agent": "PageLens-OCR-Model-Fetcher/1.0"})
    with urllib.request.urlopen(request, timeout=timeout) as response:
        return response.read()


def find_wheel_url(version: str) -> str:
    meta = json.loads(fetch(f"https://pypi.org/pypi/{PACKAGE}/{version}/json").decode("utf-8"))
    for entry in meta.get("urls", []):
        name = entry.get("filename", "")
        if name.endswith(".whl") and "py3-none-any" in name:
            return entry["url"]
    raise RuntimeError(f"PyPI 上未找到 {PACKAGE} {version} 的通用 wheel")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--output",
        default=str(Path(__file__).resolve().parent.parent / "crates" / "pagelens-ocr" / "models"),
        help="模型输出目录",
    )
    parser.add_argument("--version", default=VERSION, help="rapidocr_onnxruntime 版本")
    parser.add_argument("--force", action="store_true", help="已存在也重新下载")
    args = parser.parse_args()

    out = Path(args.output).resolve()
    out.mkdir(parents=True, exist_ok=True)

    missing = [name for name in MODEL_FILES if args.force or not (out / name).is_file()]
    need_dict = not (out / "keys.txt").is_file()
    if not missing and not need_dict:
        print(f"OCR 模型已就绪：{out}")
        return 0

    wheel_url = find_wheel_url(args.version)
    print(f"下载 {PACKAGE} {args.version} wheel…")
    wheel_bytes = fetch(wheel_url, timeout=120)
    print(f"已下载 {len(wheel_bytes) / 1024 / 1024:.1f} MB，解压模型…")

    found: dict[str, bytes] = {}
    with zipfile.ZipFile(io.BytesIO(wheel_bytes)) as archive:
        for member in archive.namelist():
            name = Path(member).name
            if name in missing or (need_dict and name in DICT_CANDIDATES):
                found[name] = archive.read(member)

    for name in MODEL_FILES:
        target = out / name
        if args.force or not target.is_file():
            data = found.get(name)
            if data is None:
                raise RuntimeError(f"wheel 中缺少模型 {name}")
            if len(data) < MIN_SIZES[name]:
                raise RuntimeError(f"模型 {name} 大小异常：{len(data)} 字节")
            tmp = target.with_suffix(target.suffix + ".tmp")
            tmp.write_bytes(data)
            tmp.replace(target)
            print(f"  {name}: {len(data):,} 字节")

    if need_dict:
        for candidate in DICT_CANDIDATES:
            if candidate in found:
                (out / "keys.txt").write_bytes(found[candidate])
                print(f"  keys.txt ← {candidate}")
                break

    missing_after = [name for name in MODEL_FILES if not (out / name).is_file()]
    if missing_after:
        raise RuntimeError(f"模型仍缺失：{', '.join(missing_after)}")
    if not (out / "keys.txt").is_file():
        print("警告：缺少 keys.txt（仓库应自带该文本文件）", file=sys.stderr)
        return 1
    print(f"OCR 模型已就绪：{out}")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as error:  # noqa: BLE001
        print(f"下载 OCR 模型失败：{error}", file=sys.stderr)
        sys.exit(1)
