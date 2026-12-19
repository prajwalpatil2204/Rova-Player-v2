# Release checklist

Rova does not contain a signing key. Never commit a keystore or signing passwords. The release build is minified and resource-shrunk; without signing variables it is intentionally unsigned so CI can verify packaging without publishing an installable production artifact.

## Build a candidate

1. For CI, push a `vMAJOR.MINOR.PATCH` tag after review. The tag supplies `rovaVersionName`; the GitHub Actions run number supplies an increasing `rovaVersionCode`. For a local release build, pass both `-ProvaVersionCode=<positive integer>` and `-ProvaVersionName=<version>` explicitly.
2. Install JDK 17, Git, Android SDK Platform 36, NDK `27.2.12479018`, CMake 3.22.1, Rust stable and the three Android Rust targets listed in `README.md`.
3. Run `bash scripts/setup-ffmpeg.sh` once to fetch the pinned FFmpeg source and build its LGPL decoder set. The resulting source and native libraries are ignored by Git but required for APK/AAB packaging. Run `bash scripts/package-ffmpeg-relink.sh` to create the matching source/relink archive.
4. Run the complete local gate:

   ```sh
   ./gradlew --no-daemon :domain:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease :app:bundleRelease
   cargo test --manifest-path rust/audio-engine/Cargo.toml --locked
   ```

5. For a signed build, provide these environment variables from a secret store only:
   - `ROVA_RELEASE_STORE_FILE` — path to the keystore file available to the build.
   - `ROVA_RELEASE_STORE_PASSWORD`
   - `ROVA_RELEASE_KEY_ALIAS`
   - `ROVA_RELEASE_KEY_PASSWORD`

   Do not print the variables or upload the keystore as an ordinary CI artifact. Prefer Play App Signing for Play Store distribution. Without all four variables the release outputs are unsigned.

6. To sign GitHub Actions builds with the same key, add these repository Actions secrets:
   - `ROVA_RELEASE_KEYSTORE_BASE64` — the one-line Base64 encoding of `rova-release.p12` (for example, `base64 -w 0 rova-release.p12`).
   - `ROVA_RELEASE_STORE_PASSWORD`
   - `ROVA_RELEASE_KEY_ALIAS`
   - `ROVA_RELEASE_KEY_PASSWORD`

   CI always builds and retains a debug APK artifact and its matching `ffmpeg-lgpl-relink-bundle` for testing; the APK uses the distinct `.debug` application ID and debug key and is not a production release. GitHub Actions artifacts are downloaded as ZIP files. A manual `workflow_dispatch` on a branch creates a separate draft QA prerelease by default and attaches both the raw `rova-player-debug-<short-commit>.apk` and matching `ffmpeg-lgpl-relink-bundle-<short-commit>.tar.gz`. Draft releases on this public repository require write access; publishing one makes both assets public. The QA tag uses the `qa-debug-*` prefix and does not invoke the signed-release workflow. Set `publish_debug_release` to false to skip creating a draft. Signed release APK/AAB packaging remains limited to `v*` tags (or a manual dispatch on a tag), reconstructs the keystore under the runner's temporary directory, and uses the same Gradle signing variables. Pull-request and ordinary branch builds never receive release secrets. A tagged release fails early if any required secret is missing; it never silently publishes an unsigned release. Signed release build artifacts also include the matching LGPL source/relink bundle; the Dropbox path below remains an optional destination for debug QA builds.

   To set the release-signing secrets with GitHub CLI from the repository root:

   ```sh
   set -a
   . ./.release-signing.env
   set +a
   base64 < rova-release.p12 | tr -d '\n' | gh secret set ROVA_RELEASE_KEYSTORE_BASE64 --repo prajwalpatil2204/Rova-Player-v2
   printf '%s' "$ROVA_RELEASE_STORE_PASSWORD" | gh secret set ROVA_RELEASE_STORE_PASSWORD --repo prajwalpatil2204/Rova-Player-v2
   printf '%s' "$ROVA_RELEASE_KEY_ALIAS" | gh secret set ROVA_RELEASE_KEY_ALIAS --repo prajwalpatil2204/Rova-Player-v2
   printf '%s' "$ROVA_RELEASE_KEY_PASSWORD" | gh secret set ROVA_RELEASE_KEY_PASSWORD --repo prajwalpatil2204/Rova-Player-v2
   ```

## Download a raw APK from the draft QA release

Run **Build and test** with `workflow_dispatch` on a branch. `publish_debug_release` is enabled by default. After the package job succeeds, the workflow creates a draft prerelease tagged `qa-debug-<run-id>-<attempt>` and attaches `rova-player-debug-<short-commit>.apk` as a raw APK asset—not as the Actions artifact ZIP—plus `ffmpeg-lgpl-relink-bundle-<short-commit>.tar.gz` for the matching static FFmpeg build. Keep the two assets together; the source/relink bundle is part of the LGPL distribution. The draft is available to repository users with write access. Because this repository is public, publishing the draft makes both assets publicly downloadable. The APK is a debug build, not a production-signed release; CI uses a distinct `.debug` application ID and does not provide a stable debug signing key, so testers may need to uninstall an older debug build before installing a new one.

## Publish a debug build to Dropbox (optional)

Debug APKs and their matching source/relink archives are retained as the `rova-player-debug` and `ffmpeg-lgpl-relink-bundle` GitHub Actions artifacts. To copy both to the private `/Rova Player/Debug Builds` folder, configure a Dropbox app with Full Dropbox access, only the `files.content.write` scope, and offline refresh-token access. Add `ROVA_DROPBOX_APP_KEY`, `ROVA_DROPBOX_APP_SECRET`, and `ROVA_DROPBOX_REFRESH_TOKEN` as GitHub Actions secrets; never put these values in Git or chat. In Actions, run **Build and test** on the desired branch and enable `publish_debug_to_dropbox`; the APK and matching archive are uploaded as `rova-player-debug-<short-commit>.apk` and `ffmpeg-lgpl-relink-bundle-<short-commit>.tar.gz`. The Dropbox step does not create a public share link.

## Before publishing

- Run the signed APK/AAB on a physical API 26 device and a current Android version. Exercise SAF grant/revoke, empty/corrupt preference recovery, queue restoration after process death, notification/lock-screen controls, wired/Bluetooth route changes, and representative formats with both Android and FFmpeg selected. Verify the selection is exclusive and switching decoders preserves queue and position.
- Verify the equalizer and preamp on PCM16 with both renderers and confirm unsupported formats are reported/filtered for the selected backend; compare a release build with minification enabled.
- Inspect the final AAB/APK contents for all three native ABIs, verify ELF `LOAD` segments for both `librova_audio_engine.so` and `libffmpegJNI.so` and APK ZIP alignment are 16 KB compatible, and confirm both JNI exports remain callable after shrinking.
- Review app version, Play listing, privacy disclosures, screenshots, accessibility, and applicable third-party notices. The app uses only user-selected document trees for music access and does not declare network permission.
- Confirm CI is green for the exact release commit. Build success does not replace device, store-policy, accessibility, or signing review.
