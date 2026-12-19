#!/usr/bin/env python3
"""Fail if native libraries have ELF LOAD segments incompatible with 16 KB pages."""
from __future__ import annotations

import argparse
import subprocess
import tempfile
import zipfile
from pathlib import Path

ABIS = ("arm64-v8a", "armeabi-v7a", "x86_64")
RUST_LIBRARY = "librova_audio_engine.so"
PAGE_SIZE = 16 * 1024


def verify(readelf: Path, abi: str, name: str, library: Path) -> bool:
    if not library.is_file():
        print(f"FAIL {abi}: missing {library}")
        return False
    result = subprocess.run(
        [str(readelf), "--program-headers", "--wide", str(library)],
        check=False, capture_output=True, text=True,
    )
    if result.returncode:
        print(f"FAIL {abi}/{name}: llvm-readelf failed: {result.stderr.strip()}")
        return False
    alignments = []
    for line in result.stdout.splitlines():
        columns = line.split()
        if columns and columns[0] == "LOAD":
            try:
                alignments.append(int(columns[-1], 0))
            except ValueError:
                pass
    if not alignments:
        print(f"FAIL {abi}/{name}: no ELF LOAD segments found")
        return False
    if any(value < PAGE_SIZE or value % PAGE_SIZE for value in alignments):
        print(f"FAIL {abi}/{name}: LOAD alignments are {alignments}; require multiples of {PAGE_SIZE}")
        return False
    print(f"PASS {abi}/{name}: LOAD alignments {alignments}")
    return True


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", type=Path, required=True, help="Pinned Android NDK directory")
    parser.add_argument("--jni-libs", type=Path, default=Path("app/build/generated/rustJniLibs"))
    parser.add_argument("--apk", type=Path, help="Also inspect every native library packaged in this APK")
    parser.add_argument("--host-tag", default="linux-x86_64", help="NDK LLVM prebuilt host tag")
    args = parser.parse_args()

    readelf = args.ndk / "toolchains/llvm/prebuilt" / args.host_tag / "bin/llvm-readelf"
    if not readelf.is_file():
        parser.error(f"llvm-readelf not found: {readelf}")

    failed = False
    for abi in ABIS:
        rust_library = args.jni_libs / abi / RUST_LIBRARY
        failed |= not verify(readelf, abi, RUST_LIBRARY, rust_library)

    if args.apk:
        if not args.apk.is_file():
            parser.error(f"APK not found: {args.apk}")
        try:
            with zipfile.ZipFile(args.apk) as archive, tempfile.TemporaryDirectory(prefix="rova-native-elf-") as temp:
                entries = [
                    entry for entry in archive.namelist()
                    if entry.startswith("lib/") and entry.endswith(".so")
                    and len(Path(entry).parts) == 3 and Path(entry).parts[1] in ABIS
                ]
                for abi in ABIS:
                    abi_entries = [entry for entry in entries if Path(entry).parts[1] == abi]
                    if not abi_entries:
                        print(f"FAIL {abi}: no packaged native libraries found in {args.apk}")
                        failed = True
                        continue
                    for entry in abi_entries:
                        name = Path(entry).name
                        library = Path(temp) / abi / name
                        library.parent.mkdir(parents=True, exist_ok=True)
                        library.write_bytes(archive.read(entry))
                        failed |= not verify(readelf, abi, name, library)
        except (OSError, zipfile.BadZipFile) as error:
            parser.error(f"Could not inspect APK {args.apk}: {error}")

    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
