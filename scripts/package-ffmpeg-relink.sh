#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
FFMPEG_DIR="$ROOT/ffmpeg-decoder/src/main/jni/ffmpeg"
FFMPEG_COMMIT="ea3d24bbe3c58b171e55fe2151fc7ffaca3ab3d2"
NDK_VERSION="27.2.12479018"
OUTPUT="${1:-$ROOT/ffmpeg-lgpl-relink-bundle.tar.gz}"

if git -C "$FFMPEG_DIR" rev-parse --is-inside-work-tree >/dev/null 2>&1; then
  actual_commit="$(git -C "$FFMPEG_DIR" rev-parse HEAD)"
elif [[ -f "$FFMPEG_DIR/.rova-source-commit" && "$(cat "$FFMPEG_DIR/RELEASE" 2>/dev/null || true)" == "6.0" ]]; then
  actual_commit="$(cat "$FFMPEG_DIR/.rova-source-commit")"
else
  echo "Pinned FFmpeg source is missing. Run scripts/setup-ffmpeg.sh first." >&2
  exit 1
fi
if [[ "$actual_commit" != "$FFMPEG_COMMIT" ]]; then
  echo "Pinned FFmpeg source does not match $FFMPEG_COMMIT." >&2
  exit 1
fi
for abi in arm64-v8a armeabi-v7a x86_64; do
  for name in avutil swresample avcodec; do
    if [[ ! -s "$FFMPEG_DIR/android-libs/$abi/lib$name.a" ]]; then
      echo "Missing relinkable FFmpeg library: $FFMPEG_DIR/android-libs/$abi/lib$name.a" >&2
      exit 1
    fi
  done
done

mkdir -p "$(dirname "$OUTPUT")"
stage="$(mktemp -d)"
trap 'rm -rf "$stage"' EXIT

# Keep the module sources, pinned FFmpeg source and matching .a files; omit its local Git history.
tar -C "$ROOT" \
  --exclude='ffmpeg-decoder/src/main/jni/ffmpeg/.git' \
  --exclude='ffmpeg-decoder/src/main/jni/ffmpeg/.git/*' \
  --exclude='ffmpeg-decoder/build' \
  --exclude='ffmpeg-decoder/.gradle' \
  -cf - ffmpeg-decoder scripts/setup-ffmpeg.sh scripts/package-ffmpeg-relink.sh | tar -C "$stage" -xf -

cat > "$stage/RELINK-BUNDLE-README.txt" <<EOF
Rova Player FFmpeg LGPL relink bundle

FFmpeg: n6.0, commit $FFMPEG_COMMIT
Media3 renderer source: 1.8.0
Android NDK: $NDK_VERSION

This bundle includes the exact FFmpeg source and configured static libraries used by the
matching APK, plus the Media3/JNI/CMake sources and scripts needed to rebuild or relink
libffmpegJNI.so. The complete LGPL 2.1 license is at ffmpeg-decoder/LICENSE-LGPL-2.1.

Use the Android NDK and CMake versions above. The source tree and compiled libraries are
under ffmpeg-decoder/src/main/jni/ffmpeg. The app build enables only the LGPL decoder list
in scripts/setup-ffmpeg.sh. See ffmpeg-decoder/README.md for configuration details.

The bundle is paired with the APK from the same build. Do not substitute a bundle from a
different source revision or build configuration.
EOF

tar -czf "$OUTPUT" -C "$stage" .
echo "Created LGPL source/relink bundle: $OUTPUT"
