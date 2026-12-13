# Release checklist

Rova does not contain a signing key. Never commit a keystore or signing passwords. The release build is minified and resource-shrunk; without signing variables it is intentionally unsigned so CI can verify packaging without publishing an installable production artifact.

## Build a candidate

1. Set a unique, increasing `rovaVersionCode` and user-facing `rovaVersionName` in the release job or Gradle command.
2. Install JDK 17, Android SDK Platform 36, NDK `27.2.12479018`, Rust stable and the three Android Rust targets listed in `README.md`.
3. Run the complete local gate:

   ```sh
   ./gradlew --no-daemon :domain:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease :app:bundleRelease
   cargo test --manifest-path rust/audio-engine/Cargo.toml --locked
   ```

4. For a signed build, provide these environment variables from a secret store only:
   - `ROVA_RELEASE_STORE_FILE` — path to the keystore file available to the build.
   - `ROVA_RELEASE_STORE_PASSWORD`
   - `ROVA_RELEASE_KEY_ALIAS`
   - `ROVA_RELEASE_KEY_PASSWORD`

   Do not print the variables or upload the keystore as an ordinary CI artifact. Prefer Play App Signing for Play Store distribution. Without all four variables the release outputs are unsigned.

5. To sign GitHub Actions builds with the same key, add these repository Actions secrets:
   - `ROVA_RELEASE_KEYSTORE_BASE64` — the one-line Base64 encoding of `rova-release.p12` (for example, `base64 -w 0 rova-release.p12`).
   - `ROVA_RELEASE_STORE_PASSWORD`
   - `ROVA_RELEASE_KEY_ALIAS`
   - `ROVA_RELEASE_KEY_PASSWORD`

   The package job reconstructs the keystore under the runner's temporary directory and uses the same Gradle signing variables. It only exposes signing secrets to trusted `push` and `workflow_dispatch` runs; pull-request builds remain unsigned. Trusted package runs fail early until all four secrets are configured, rather than silently producing an unsigned release.

   To set them with GitHub CLI from the repository root:

   ```sh
   set -a
   . ./.release-signing.env
   set +a
   base64 < rova-release.p12 | tr -d '\n' | gh secret set ROVA_RELEASE_KEYSTORE_BASE64 --repo prajwalpatil2204/Rova-Player-v2
   printf '%s' "$ROVA_RELEASE_STORE_PASSWORD" | gh secret set ROVA_RELEASE_STORE_PASSWORD --repo prajwalpatil2204/Rova-Player-v2
   printf '%s' "$ROVA_RELEASE_KEY_ALIAS" | gh secret set ROVA_RELEASE_KEY_ALIAS --repo prajwalpatil2204/Rova-Player-v2
   printf '%s' "$ROVA_RELEASE_KEY_PASSWORD" | gh secret set ROVA_RELEASE_KEY_PASSWORD --repo prajwalpatil2204/Rova-Player-v2
   ```

## Before publishing

- Run the signed APK/AAB on a physical API 26 device and a current Android version. Exercise SAF grant/revoke, empty/corrupt preference recovery, queue restoration after process death, notification/lock-screen controls, wired/Bluetooth route changes, and playback of representative formats.
- Verify the equalizer and preamp on PCM16 and confirm unsupported renderer formats still play without DSP; compare a release build with minification enabled.
- Inspect the final AAB/APK contents for all three native ABIs, verify ELF `LOAD` segments and APK ZIP alignment are 16 KB compatible, and confirm the Rust JNI exports remain callable after shrinking.
- Review app version, Play listing, privacy disclosures, screenshots, accessibility, and applicable third-party notices. The app uses only user-selected document trees for music access and does not declare network permission.
- Confirm CI is green for the exact release commit. Build success does not replace device, store-policy, accessibility, or signing review.
