# Release build — Trino APK

Step-by-step to produce the signed release APK that gets published on
GitHub Releases and linked from the project page.

## Prerequisites

- `app/app/src/release/google-services.json` present (git-ignored; the
  `google-services` plugin only activates when the file exists).
- Release signing configured. The build reads
  `~/.trino/keystore.properties` (one `key=value` per line: `storeFile`,
  `storePassword`, `keyAlias`, `keyPassword`) or the `TRINO_STORE_FILE`,
  `TRINO_STORE_PASSWORD`, `TRINO_KEY_ALIAS`, `TRINO_KEY_PASSWORD`
  environment variables. If the properties file was created after a
  build already ran, stop the daemon once: `gradlew --stop`.
- Keep a backup of the keystore (`~/.trino/trino-release.jks`) and the
  properties file outside the repo — losing the `.jks` means no more
  updates for that signing identity.

## Build

From the `app/` directory:

```bash
./gradlew assembleRelease        # Windows: gradlew.bat assembleRelease
```

Output: `app/app/build/outputs/apk/release/app-release.apk`

What the release variant does differently from debug:

- `applicationId` without the `.dev` suffix
  (`io.github.PainterB33.trino`).
- R8 minification and resource shrinking enabled.
- Only `arm64-v8a` and `armeabi-v7a` native libraries are packaged —
  the x86/x86_64 ONNX Runtime binaries are excluded because they would
  push the APK past the 150 MB budget; debug builds keep all ABIs so
  emulators still work.
- Signed with the release keystore when the signing properties above
  are present; unsigned otherwise.

## Verify

```bash
# Signature (SDK build-tools; adjust the path to your SDK)
apksigner verify --print-certs app/app/build/outputs/apk/release/app-release.apk

# Declared permissions
aapt dump permissions app/app/build/outputs/apk/release/app-release.apk

# SHA-256 for the GitHub Release notes (Windows)
certutil -hashfile app/app/build/outputs/apk/release/app-release.apk SHA256
```

Expected gates: APK ≤ 150 MB, `model.onnx` inside `assets/` ≤ 30 MB,
no dangerous permissions beyond `RECORD_AUDIO`, and the SHA-256 copied
into the release description and `site/config.json`.

## Install on a device

```bash
adb install -r app/app/build/outputs/apk/release/app-release.apk
```

The APK is never committed to the repo; it is attached to the GitHub
Release and downloaded from the project page.
