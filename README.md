# Rova Player

A native Android music player built with Kotlin and Jetpack Compose, using the supplied Rova Player design. The Rust audio engine handles the real-time PCM DSP through JNI; Kotlin owns the Android UI, Media3 playback service and system integration. Package: `com.ppdev.rovaplayerv2`.

## Features

- Home, Library, Search and Audio Studio tabs, with independent navigation history and an adaptive navigation rail / library detail layout on larger screens.
- Private local-library access through Android’s system folder picker. Rova scans only folders you grant, caches tags and artwork, and lets you rescan or revoke access without changing your music files.
- Songs, albums, album artists, genres, folders, playlists and liked songs; multi-term, accent-insensitive search across titles, artists, genres, file names and folders; recent history; queue controls; system media notification, headset and Bluetooth transport controls.
- Playback with Media3 ExoPlayer, a Settings choice of Android or FFmpeg audio decoding, audio focus and pause-on-disconnect; backend-aware stream checks; Android-reported output routes and capabilities.
- App-local volume, playback-speed and pitch controls; a 10-band equalizer, preamp, stereo center-reduction effect and linked peak compressor in the PCM processing chain.
- Synchronized lyrics from a matching `.lrc` file beside a song. Tap a line to seek.
- Dark, light and system themes, optional artwork tint and optional Material You accent colours.

## Build and run

Install Java 17, Git, Android Studio with Android SDK Platform 36, NDK `27.2.12479018` and CMake 3.22.1, plus the Rust stable toolchain. Add the Android Rust targets once:

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
```

Before the first APK/AAB build, run `bash scripts/setup-ffmpeg.sh`. It fetches the pinned FFmpeg n6.0 source, verifies the Android NDK version, and builds the configured LGPL decoder set for the app ABIs. The FFmpeg source and static libraries are generated locally and ignored by Git; do not delete them before Gradle packaging. The build script supports Linux and macOS and needs network access to GitHub on the first run.

Open the repository in Android Studio, sync Gradle, and run the `app` configuration on an Android device or emulator. Gradle builds the Rust static library for `arm64-v8a`, `armeabi-v7a` and `x86_64`, links the JNI bridge with the Android NDK, and packages the shared libraries in the app. The project uses Android Gradle Plugin 8.10.1, Gradle 8.11.1, `minSdk` 26, and `compileSdk`/`targetSdk` 36. The JNI shared libraries are linked with 16 KB ELF segment alignment for modern Android devices. The equivalent verification commands are:

```sh
./gradlew :domain:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease :app:bundleRelease
cargo test --manifest-path rust/audio-engine/Cargo.toml --locked
```

GitHub Actions runs Android unit tests and lint, builds and retains the debug APK plus its matching FFmpeg LGPL source/relink bundle, and tests the Rust DSP crate. GitHub Actions downloads artifacts as ZIP archives, so the retained `rova-player-debug` artifact contains the `.apk` inside a ZIP and `ffmpeg-lgpl-relink-bundle` contains the compliance archive. For direct downloads, manually dispatch the workflow on a branch; `publish_debug_release` defaults to true and creates a draft QA prerelease with both the raw `.apk` and matching source/relink bundle attached. Draft releases are not public: users need write access to this public repository to access them. Publishing that draft makes the assets publicly downloadable. The optional Dropbox path uploads both files via `publish_debug_to_dropbox` after configuring the Dropbox secrets in [`RELEASE.md`](RELEASE.md). Signed, minified release APK/AAB packages remain separate and are built only for `vMAJOR.MINOR.PATCH` tags; they require the four `ROVA_RELEASE_*` secrets described there. CI uses the tag for `versionName` and its run number for `versionCode`; local release builds should set both Gradle properties explicitly.

On first use, choose a music folder in the system picker. Grant notification permission when Rova first starts playback if you want Android’s playback notification and lock-screen controls.

## Audio and format notes

Kotlin/Media3 owns playback, media sessions and Android audio routing. Settings lets you select exactly one audio decoder: Android's `MediaCodecAudioRenderer` or the bundled FFmpeg `FfmpegAudioRenderer`. The choice is persisted; switching it rescans the library and rebuilds the player while preserving its queue and playback position. There is deliberately no automatic fallback to the other decoder. The FFmpeg renderer is built from Media3 1.8.0 and shares the same custom `DefaultAudioSink` and `RovaProcessor` as Android. Settings offers `Default` or `Float 32` PCM output; the latter requests float PCM where the decoder and route support it. Rust processes PCM16 or Float32 with the 10-band EQ, preamp, stereo center reduction and linked 4:1 peak compressor; playback speed and pitch are handled separately by Media3. The app-volume slider changes Rova's player level without changing Android's system media volume. Android may still convert audio for the active route. If the DSP library is unavailable, decoded audio bypasses DSP unchanged. Audio is delivered through Android's system mixer; this is **not** an exclusive or bit-perfect path, and Android may resample audio. ReplayGain tags, pause fades, forced output sample rates, exclusive USB/DoP/Native DSD, and PCM24/PCM32 output selection are not implemented.

The Android decoder probe checks the current device's non-encoder `MediaCodec` list. The FFmpeg probe asks the packaged native library whether the MIME type maps to an enabled decoder, so track filtering and the decoder report follow the chosen backend and this exact FFmpeg build. The LGPL FFmpeg build enables AAC, ALAC, FLAC, MP3, Opus, Vorbis, AC-3, E-AC-3, TrueHD, DTS, AMR-NB/WB, and G.711 μ-law/A-law decoders. Media3 maps E-AC-3 JOC through the E-AC-3 decoder; this PCM path does not provide Dolby Atmos passthrough. AC-4 is not mapped by Media3's FFmpeg renderer. A codec label is read from the audio stream, not inferred from its filename. Hi-Res labels describe a lossless stream above 48 kHz; they do not certify a recording or promise a matching output rate. Output capabilities describe the route reported by Android.

Synced lyrics are read from a same-folder `.lrc` sidecar; embedded lyrics and online lyric services are not included.

## Project structure

- `:app` — Android entry point, SAF library scanning and index, preferences, Media3 service, JNI bridge and Android audio routes.
- `rust/audio-engine` — dependency-free Rust PCM16/Float32 EQ/preamp engine with a C ABI and native unit tests; the Android NDK links its static library into per-ABI JNI shared libraries.
- `:domain` — music, playlist, playback, audio settings and LRC models.
- `:core:designsystem` — Rova colour, typography, icons and reusable Compose components.
- `:feature:library`, `:feature:player`, `:feature:studio` — library, playback/queue/lyrics and audio settings screens.
- `:ffmpeg-decoder` — Media3 1.8.0 FFmpeg audio renderer, JNI bridge and Android NDK/CMake integration.
- `scripts/setup-ffmpeg.sh` — reproducible FFmpeg source checkout and native decoder build; `scripts/package-ffmpeg-relink.sh` creates the corresponding source/relink bundle.

The Inter, Inter Tight and JetBrains Mono font licences are bundled with the design-system resources. AndroidX and the copied Media3 decoder sources are Apache 2.0. The native FFmpeg libraries are configured without GPL components and distributed under LGPL 2.1-or-later; the full LGPL text is in Settings → Open-source licences. When distributing an APK, include the matching `ffmpeg-lgpl-relink-bundle.tar.gz` (FFmpeg source, build configuration and relinkable static libraries). CI attaches that bundle beside QA APKs and keeps it with release build artifacts. See [`ffmpeg-decoder/README.md`](ffmpeg-decoder/README.md) for provenance and build details.
