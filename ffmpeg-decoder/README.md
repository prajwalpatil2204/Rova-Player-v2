# FFmpeg audio decoder integration

This module contains the Media3 FFmpeg audio decoder sources and JNI bridge, plus the native CMake integration. The Java renderer/decoder/JNI wrapper is based on AndroidX Media3 **1.8.0** (`androidx/media` commit `b7bbc6e2bc3e45ff3ed99884c114c50f03bba5c9`) and retains its Apache 2.0 notices. The local addition to `FfmpegLibrary` exposes the actual configured decoder name to Rova's track probe.

## Pinned native build

`scripts/setup-ffmpeg.sh` checks out FFmpeg **n6.0**, commit `ea3d24bbe3c58b171e55fe2151fc7ffaca3ab3d2`, and invokes the Media3 1.8.0 `build_ffmpeg.sh` with Android NDK `27.2.12479018` and API 26. The enabled decoders are AAC, ALAC, FLAC, MP3, Opus, Vorbis, AC-3, E-AC-3, TrueHD, DTS, AMR-NB, AMR-WB, PCM μ-law and PCM A-law. The build disables every decoder first and enables only this list; it does not enable GPL components or external codec libraries. AC-4 is not mapped by the Media3 renderer.

Run from the repository root:

```sh
bash scripts/setup-ffmpeg.sh
```

The script supports Linux and macOS. It builds static `avcodec`, `avutil` and `swresample` libraries for the Android ABIs, under `ffmpeg-decoder/src/main/jni/ffmpeg/android-libs/`. Those generated files are ignored by Git and required before packaging. Gradle fails Android APK/AAB packaging with a direct instruction if any required ABI library is absent. The build signature covers the pinned source revision, NDK, API, decoder list and build script; if you edit the FFmpeg source itself, remove `ffmpeg-decoder/src/main/jni/ffmpeg/.rova-build-signature` to force a rebuild.

## Licensing and redistribution

FFmpeg is distributed under LGPL 2.1-or-later when built without GPL components. The complete license text is included as `LICENSE-LGPL-2.1` and in the app's Open-source licences screen. Media3's copied Java and JNI wrapper sources remain under Apache 2.0.

Because the LGPL libraries are statically linked into the separate `libffmpegJNI.so`, distribute the matching `ffmpeg-lgpl-relink-bundle.tar.gz` alongside every APK that contains this decoder. The bundle includes the corresponding FFmpeg source, native static libraries, FFmpeg build script/configuration, and JNI wrapper/CMake sources needed to rebuild and relink `libffmpegJNI.so`. CI creates the bundle and attaches it beside draft QA APKs and to release build artifacts. Keep the APK and bundle from the same workflow run together; the bundle is not a substitute for reviewing the license obligations for any changed decoder list or distribution channel.

FFmpeg source and generated native archives are deliberately not checked into this repository. The bundle can be regenerated with:

```sh
bash scripts/setup-ffmpeg.sh
bash scripts/package-ffmpeg-relink.sh
```
