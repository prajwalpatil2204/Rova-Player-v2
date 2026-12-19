#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MODULE_MAIN="$ROOT/ffmpeg-decoder/src/main"
FFMPEG_DIR="$MODULE_MAIN/jni/ffmpeg"
FFMPEG_TAG="n6.0"
FFMPEG_COMMIT="ea3d24bbe3c58b171e55fe2151fc7ffaca3ab3d2"
NDK_VERSION="27.2.12479018"
ANDROID_API=26
DECODERS=(aac alac flac mp3 opus vorbis ac3 eac3 truehd dca amrnb amrwb pcm_mulaw pcm_alaw)
if command -v sha256sum >/dev/null 2>&1; then
  BUILD_SCRIPT_HASH="$(sha256sum "$MODULE_MAIN/jni/build_ffmpeg.sh" | awk '{print $1}')"
else
  BUILD_SCRIPT_HASH="$(shasum -a 256 "$MODULE_MAIN/jni/build_ffmpeg.sh" | awk '{print $1}')"
fi
SIGNATURE="ffmpeg=$FFMPEG_COMMIT;ndk=$NDK_VERSION;api=$ANDROID_API;buildscript=$BUILD_SCRIPT_HASH;decoders=${DECODERS[*]}"

ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
NDK_PATH="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-${NDK_HOME:-}}}"
if [[ -z "$NDK_PATH" && -n "$ANDROID_HOME" ]]; then
  NDK_PATH="$ANDROID_HOME/ndk/$NDK_VERSION"
fi
if [[ -z "$NDK_PATH" || ! -f "$NDK_PATH/source.properties" ]]; then
  echo "Android NDK $NDK_VERSION not found. Set ANDROID_NDK_HOME or install it under ANDROID_HOME/ndk/$NDK_VERSION." >&2
  exit 1
fi
ndk_revision="$(sed -n 's/^Pkg.Revision *= *//p' "$NDK_PATH/source.properties" | head -n 1)"
if [[ "$ndk_revision" != "$NDK_VERSION" ]]; then
  echo "Expected Android NDK $NDK_VERSION, found ${ndk_revision:-unknown} at $NDK_PATH." >&2
  exit 1
fi

case "$(uname -s)" in
  Linux) HOST_PLATFORM="linux-x86_64" ;;
  Darwin)
    if [[ -d "$NDK_PATH/toolchains/llvm/prebuilt/darwin-arm64" ]]; then
      HOST_PLATFORM="darwin-arm64"
    else
      HOST_PLATFORM="darwin-x86_64"
    fi
    ;;
  *)
    echo "The pinned Media3 FFmpeg build script supports Linux and macOS. Use WSL on Windows." >&2
    exit 1
    ;;
esac

if [[ ! -d "$FFMPEG_DIR" ]]; then
  git clone --depth 1 --branch "$FFMPEG_TAG" https://github.com/FFmpeg/FFmpeg.git "$FFMPEG_DIR"
fi
if git -C "$FFMPEG_DIR" rev-parse --is-inside-work-tree >/dev/null 2>&1; then
  actual_commit="$(git -C "$FFMPEG_DIR" rev-parse HEAD)"
elif [[ -f "$FFMPEG_DIR/.rova-source-commit" && "$(cat "$FFMPEG_DIR/RELEASE" 2>/dev/null || true)" == "6.0" ]]; then
  actual_commit="$(cat "$FFMPEG_DIR/.rova-source-commit")"
else
  echo "Expected the pinned FFmpeg Git checkout or a verified Rova source bundle at $FFMPEG_DIR." >&2
  exit 1
fi
if [[ "$actual_commit" != "$FFMPEG_COMMIT" ]]; then
  echo "FFmpeg source at $FFMPEG_DIR is $actual_commit, expected $FFMPEG_COMMIT ($FFMPEG_TAG)." >&2
  exit 1
fi
printf '%s\n' "$FFMPEG_COMMIT" > "$FFMPEG_DIR/.rova-source-commit"

built_libraries=true
for abi in arm64-v8a armeabi-v7a x86_64; do
  for name in avutil swresample avcodec; do
    [[ -s "$FFMPEG_DIR/android-libs/$abi/lib$name.a" ]] || built_libraries=false
  done
done
stamp="$FFMPEG_DIR/.rova-build-signature"
if [[ "$built_libraries" == true && -f "$stamp" && "$(cat "$stamp")" == "$SIGNATURE" ]]; then
  echo "FFmpeg $FFMPEG_TAG is already built for NDK $NDK_VERSION."
  exit 0
fi

bash "$MODULE_MAIN/jni/build_ffmpeg.sh" \
  "$MODULE_MAIN" "$NDK_PATH" "$HOST_PLATFORM" "$ANDROID_API" "${DECODERS[@]}"
printf '%s\n' "$SIGNATURE" > "$stamp"

echo "Built the LGPL FFmpeg decoder set (${DECODERS[*]}) for the Android ABIs in this project."
