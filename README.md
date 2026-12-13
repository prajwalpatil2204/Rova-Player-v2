# Rova Player

A native Android music player built with Kotlin and Jetpack Compose, using the supplied Rova Player design. The Rust audio engine handles the real-time PCM DSP through JNI; Kotlin owns the Android UI, Media3 playback service and system integration. Package: `com.ppdev.rovaplayerv2`.

## Features

- Home, Library, Search and Audio Studio tabs, with independent navigation history and an adaptive navigation rail / library detail layout on larger screens.
- Private local-library access through Android’s system folder picker. Rova scans only folders you grant, caches tags and artwork, and lets you rescan or revoke access without changing your music files.
- Songs, albums, album artists, folders, playlists and liked songs; search; recent history; queue controls; system media notification, headset and Bluetooth transport controls.
- Playback with Media3 ExoPlayer, audio focus and pause-on-disconnect settings; actual stream metadata and decoder checks; Android-reported output routes and capabilities.
- A 10-band equalizer, preamp, PCM processing chain and settings for appearance, library and playback.
- Synchronized lyrics from a matching `.lrc` file beside a song. Tap a line to seek.
- Dark, light and system themes, optional artwork tint and optional Material You accent colours.

## Build and run

Install Java 17, Android Studio with Android SDK Platform 36 and NDK `27.2.12479018`, plus the Rust stable toolchain. Add the Android Rust targets once:

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
```

Open the repository in Android Studio, sync Gradle, and run the `app` configuration on an Android device or emulator. Gradle builds the Rust static library for `arm64-v8a`, `armeabi-v7a` and `x86_64`, links the JNI bridge with the Android NDK, and packages the shared libraries in the app. The project uses Android Gradle Plugin 8.10.1, Gradle 8.11.1, `minSdk` 26, and `compileSdk`/`targetSdk` 36. The JNI shared libraries are linked with 16 KB ELF segment alignment for modern Android devices. The equivalent verification commands are:

```sh
./gradlew :domain:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease :app:bundleRelease
cargo test --manifest-path rust/audio-engine/Cargo.toml --locked
```

GitHub Actions runs Android unit tests and lint, builds and retains a debug APK artifact on CI runs, and tests the Rust DSP crate. For a private QA copy in Dropbox, run `workflow_dispatch` with `publish_debug_to_dropbox` enabled after configuring the Dropbox secrets in [`RELEASE.md`](RELEASE.md). Signed, minified release APK/AAB packages are built only for `vMAJOR.MINOR.PATCH` tags and require the four `ROVA_RELEASE_*` secrets described there. CI uses the tag for `versionName` and its run number for `versionCode`; local release builds should set both Gradle properties explicitly.

On first use, choose a music folder in the system picker. Grant notification permission when Rova first starts playback if you want Android’s playback notification and lock-screen controls.

## Audio and format notes

Kotlin/Media3 owns playback, format decoding, media sessions and Android audio routing. Decoded interleaved PCM16 passes through the JNI bridge to the allocation-free Rust DSP engine for the 10-band EQ and preamp; decoded audio bypasses the DSP unchanged when its native library is unavailable. Audio is still delivered through Android’s system mixer. This is **not** an exclusive or bit-perfect output path, and Android may resample audio. A codec label is read from the audio stream, not inferred from its filename. Hi-Res labels describe a lossless stream above 48 kHz; they do not certify a recording or promise a matching output rate. Output capabilities and decoder checks are the values reported by Android for the connected device.

Synced lyrics are read from a same-folder `.lrc` sidecar; embedded lyrics and online lyric services are not included. Dolby formats are not advertised as supported without a verified platform decoder.

## Project structure

- `:app` — Android entry point, SAF library scanning and index, preferences, Media3 service, JNI bridge and Android audio routes.
- `rust/audio-engine` — dependency-free Rust PCM16 EQ/preamp engine with a C ABI and native unit tests; the Android NDK links its static library into per-ABI JNI shared libraries.
- `:domain` — music, playlist, playback, audio settings and LRC models.
- `:core:designsystem` — Rova colour, typography, icons and reusable Compose components.
- `:feature:library`, `:feature:player`, `:feature:studio` — library, playback/queue/lyrics and audio settings screens.

The Inter, Inter Tight and JetBrains Mono font licences are bundled with the design-system resources. AndroidX and Media3 dependencies are distributed under Apache 2.0.
