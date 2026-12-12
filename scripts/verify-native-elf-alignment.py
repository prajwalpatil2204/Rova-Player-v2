#!/usr/bin/env python3
"""Fail if a packaged native library has ELF LOAD segments incompatible with 16 KB pages."""
from __future__ import annotations

import argparse
import subprocess
from pathlib import Path

ABIS = ("arm64-v8a", "armeabi-v7a", "x86_64")
LIBRARY = "librova_audio_engine.so"
PAGE_SIZE = 16 * 1024


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", type=Path, required=True, help="Pinned Android NDK directory")
    parser.add_argument("--jni-libs", type=Path, default=Path("app/build/generated/rustJniLibs"))
    parser.add_argument("--host-tag", default="linux-x86_64", help="NDK LLVM prebuilt host tag")
    args = parser.parse_args()

    readelf = args.ndk / "toolchains/llvm/prebuilt" / args.host_tag / "bin/llvm-readelf"
    if not readelf.is_file():
        parser.error(f"llvm-readelf not found: {readelf}")

    failed = False
    for abi in ABIS:
        library = args.jni_libs / abi / LIBRARY
        if not library.is_file():
            print(f"FAIL {abi}: missing {library}")
            failed = True
            continue
        result = subprocess.run(
            [str(readelf), "--program-headers", "--wide", str(library)],
            check=False, capture_output=True, text=True,
        )
        if result.returncode:
            print(f"FAIL {abi}: llvm-readelf failed: {result.stderr.strip()}")
            failed = True
            continue
        alignments = []
        for line in result.stdout.splitlines():
            columns = line.split()
            if columns and columns[0] == "LOAD":
                try:
                    alignments.append(int(columns[-1], 0))
                except ValueError:
                    pass
        if not alignments:
            print(f"FAIL {abi}: no ELF LOAD segments found")
            failed = True
        elif any(value < PAGE_SIZE or value % PAGE_SIZE for value in alignments):
            print(f"FAIL {abi}: LOAD segment alignments are {alignments}; require multiples of {PAGE_SIZE}")
            failed = True
        else:
            print(f"PASS {abi}: LOAD segment alignments {alignments}")

    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
