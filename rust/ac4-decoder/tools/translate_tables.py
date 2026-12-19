#!/usr/bin/env python3
"""Translate the static AC-4 table declarations from Librempeg's C header.

Usage:
  python3 rust/ac4-decoder/tools/translate_tables.py /path/to/ac4dec_data.h \
      > rust/ac4-decoder/src/tables.rs

This deliberately handles only the static data declarations in that header;
algorithm and decoder functions are ported separately.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

TYPE_MAP = {
    "uint8_t": "u8",
    "int8_t": "i8",
    "uint16_t": "u16",
    "uint32_t": "u32",
    "float": "f32",
    "int": "i32",
}
DECLARATION = re.compile(
    r"\bstatic\s+const\s+(?P<type>[A-Za-z_]\w*)\s+"
    r"(?P<pointer>\*\s*)?(?P<name>[A-Za-z_]\w*)\s*"
    r"(?P<dimensions>(?:\[[^\]]*\]\s*)*)=\s*\{",
    re.MULTILINE,
)
FLOAT_SUFFIX = re.compile(
    r"(?<![A-Za-z0-9_.])((?:\d+\.\d*|\.\d+|\d+[eE][+-]?\d+)"
    r"(?:[eE][+-]?\d+)?)[fF]\b"
)


def strip_comments(source: str) -> str:
    source = re.sub(r"/\*.*?\*/", "", source, flags=re.DOTALL)
    return re.sub(r"//[^\n]*", "", source)


def find_declarations(source: str):
    for match in DECLARATION.finditer(source):
        depth = 1
        cursor = match.end()
        while cursor < len(source) and depth:
            if source[cursor] == "{":
                depth += 1
            elif source[cursor] == "}":
                depth -= 1
            cursor += 1
        if depth:
            raise ValueError(f"unclosed initializer for {match.group('name')}")
        yield match, source[match.end() : cursor - 1].strip()


def dimensions_for(text: str) -> list[int | None]:
    result: list[int | None] = []
    for value in re.findall(r"\[\s*([^\]]*)\s*\]", text):
        value = value.strip()
        result.append(int(value) if value else None)
    return result


def split_values(initializer: str) -> list[str]:
    values: list[str] = []
    depth = 0
    start = 0
    for index, character in enumerate(initializer):
        if character == "{":
            depth += 1
        elif character == "}":
            depth -= 1
        elif character == "," and depth == 0:
            value = initializer[start:index].strip()
            if value:
                values.append(value)
            start = index + 1
    final = initializer[start:].strip()
    if final:
        values.append(final)
    return values


def validate_shape(initializer: str, dimensions: list[int | None], name: str) -> None:
    values = split_values(initializer)
    if dimensions and dimensions[0] is not None and len(values) != dimensions[0]:
        raise ValueError(
            f"{name} declares {dimensions[0]} elements at this dimension, found {len(values)}"
        )
    if len(dimensions) <= 1:
        return
    for value in values:
        value = value.strip()
        if not (value.startswith("{") and value.endswith("}")):
            raise ValueError(f"expected nested initializer in {name}: {value[:40]!r}")
        validate_shape(value[1:-1], dimensions[1:], name)


def rust_nested_type(base: str, dimensions: list[int]) -> str:
    result = base
    for length in reversed(dimensions):
        result = f"[{result}; {length}]"
    return result


def normalize_initializer(initializer: str) -> str:
    text = FLOAT_SUFFIX.sub(r"\1", initializer)
    text = re.sub(r"(?<![A-Za-z0-9_.])([+-]?)\.(\d+)", r"\g<1>0.\2", text)
    text = re.sub(r"(\d+)\.(?=\s*[,}])", r"\1.0", text)
    return text.replace("{", "[").replace("}", "]")


def translate(match: re.Match[str], initializer: str) -> str:
    c_type = match.group("type")
    name = match.group("name")
    pointer = match.group("pointer") is not None
    dimensions = dimensions_for(match.group("dimensions"))
    rust_name = name.upper()

    if c_type == "AVRational":
        pairs = re.findall(r"\{\s*(\d+)\s*,\s*(\d+)\s*\}", initializer)
        if len(pairs) != len(split_values(initializer)):
            raise ValueError(f"unexpected rational initializer shape for {name}")
        if dimensions and dimensions[0] is not None and len(pairs) != dimensions[0]:
            raise ValueError(f"unexpected rational count for {name}: {len(pairs)}")
        if not pairs:
            raise ValueError(f"no rational pairs found for {name}")
        values = ",\n".join(
            f"    ResamplingRatio {{ numerator: {num}, denominator: {den} }}"
            for num, den in pairs
        )
        return (
            f"pub(super) static {rust_name}: [ResamplingRatio; {len(pairs)}] = [\n"
            f"{values},\n];"
        )

    validate_shape(initializer, dimensions, name)
    if c_type not in TYPE_MAP:
        raise ValueError(f"unsupported C type {c_type!r} for {name}")
    rust_base = TYPE_MAP[c_type]

    if pointer:
        if not dimensions or any(dimension is None for dimension in dimensions):
            raise ValueError(f"unexpected pointer shape for {name}: {dimensions}")
        values = re.findall(r"\b[A-Za-z_]\w*\b", initializer)
        if not values:
            raise ValueError(f"no pointees found for {name}")
        references = ",\n".join(f"    &{value.upper()}" for value in values)
        rust_type = "[&'static [" + rust_base + "]; " + str(dimensions[0]) + "]"
        return f"pub(super) static {rust_name}: {rust_type} = [\n{references},\n];"

    if not dimensions:
        raise ValueError(f"missing dimensions for {name}")
    normalized = "[" + normalize_initializer(initializer) + "]"
    if dimensions[0] is None:
        dimensions[0] = len(split_values(initializer))
    if any(dimension is None for dimension in dimensions):
        raise ValueError(f"unsized inner dimension for {name}: {dimensions}")
    rust_type = rust_nested_type(rust_base, [int(d) for d in dimensions])
    return f"pub(super) static {rust_name}: {rust_type} = {normalized};"


def main() -> None:
    if len(sys.argv) != 2:
        raise SystemExit("expected path to upstream ac4dec_data.h")
    path = Path(sys.argv[1])
    source = strip_comments(path.read_text(encoding="utf-8"))
    declarations = list(find_declarations(source))
    if len(declarations) != 162:
        raise SystemExit(
            f"expected 162 upstream table declarations, found {len(declarations)}; "
            "check the pinned source revision before regenerating"
        )

    print("// Generated Rust translation of Librempeg AC-4 static tables.")
    print("// Source: dmt-ffmpeg commit 19bc1d553183df5ff2cfa1ceef9d1a9b8c86d8ae")
    print("// Copyright (c) 2019 Paul B. Mahol; GPL-3.0-or-later.")
    print("// Regenerate with rust/ac4-decoder/tools/translate_tables.py.\n")
    print("use crate::timing::ResamplingRatio;\n")
    for match, initializer in declarations:
        print(translate(match, initializer))


if __name__ == "__main__":
    main()
