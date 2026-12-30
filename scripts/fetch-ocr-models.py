#!/usr/bin/env python3
"""下载 RapidOCR 离线 OCR 模型（PP-OCRv4 中文简繁 + 英文）到 crates/pagelens-ocr/models。

只使用 Python 标准库：从 PyPI 下载固定版本的 rapidocr_onnxruntime wheel，解压其中的
三个 ONNX 模型并校验大小。若目标目录缺少 keys.txt，则从 rec 模型的 ONNX 元数据
（metadata_props 的 character 字段）提取字符表写出，结果与仓库内 keys.txt 字节一致。
"""

from __future__ import annotations

import argparse
import io
import json
import sys
import urllib.request
import zipfile
from pathlib import Path


def _force_utf8_console() -> None:
    """Windows 控制台/CI 默认编码可能不是 UTF-8，避免打印中文时抛 UnicodeEncodeError。"""
    for stream in (sys.stdout, sys.stderr):
        reconfigure = getattr(stream, "reconfigure", None)
        if reconfigure is not None:
            try:
                reconfigure(encoding="utf-8", errors="replace")
            except (OSError, ValueError):
                pass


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


def _read_varint(data: bytes, index: int) -> tuple[int, int]:
    result = 0
    shift = 0
    while True:
        byte = data[index]
        index += 1
        result |= (byte & 0x7F) << shift
        if byte < 0x80:
            return result, index
        shift += 7


def _iter_fields(data: bytes):
    index = 0
    length = len(data)
    while index < length:
        tag, index = _read_varint(data, index)
        field = tag >> 3
        wire = tag & 7
        if wire == 0:
            _, index = _read_varint(data, index)
        elif wire == 1:
            index += 8
        elif wire == 5:
            index += 4
        elif wire == 2:
            size, index = _read_varint(data, index)
            yield field, data[index : index + size]
            index += size
        else:
            raise RuntimeError(f"ONNX 元数据解析失败：未知 protobuf wire type {wire}")


def extract_character_table(model_bytes: bytes) -> bytes:
    """从 PaddleOCR 识别模型 ONNX metadata_props 的 character 字段提取字符表。"""
    table: bytes | None = None
    for field, payload in _iter_fields(model_bytes):
        if field != 14:  # ModelProto.metadata_props
            continue
        entry: dict[int, bytes] = {}
        for sub_field, sub_payload in _iter_fields(payload):
            if sub_field in (1, 2):
                entry[sub_field] = sub_payload
        if entry.get(1) == b"character":
            table = entry.get(2, b"")
    if not table:
        raise RuntimeError("识别模型缺少 character 元数据，无法生成 keys.txt")
    return table if table.endswith(b"\n") else table + b"\n"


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
    _force_utf8_console()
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
    rec_bytes: bytes | None = None
    with zipfile.ZipFile(io.BytesIO(wheel_bytes)) as archive:
        for member in archive.namelist():
            name = Path(member).name
            if name in missing:
                found[name] = archive.read(member)
                if name == MODEL_FILES[2]:
                    rec_bytes = found[name]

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
        rec_path = out / MODEL_FILES[2]
        if rec_bytes is None and rec_path.is_file():
            rec_bytes = rec_path.read_bytes()
        if rec_bytes is None:
            raise RuntimeError(f"缺少识别模型 {MODEL_FILES[2]}，无法生成 keys.txt")
        table = extract_character_table(rec_bytes)
        (out / "keys.txt").write_bytes(table)
        print(f"  keys.txt: {len(table):,} 字节（取自识别模型 character 元数据）")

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
