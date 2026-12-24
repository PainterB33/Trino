# Size and permissions check — release APK

Covers release size and permissions: model ≤ 30 MB, APK ≤ 150 MB,
minimal permissions.
Run against the **signed release build** produced per `scripts/release.md`.

Status: **pending** — template created; results to be filled after the
release build is produced and inspected.

Executor: ________ · Date: ________ · Device/PC: ________ · Commit: ________

## Procedure

1. Build the release APK:
   `cd app && ./gradlew assembleRelease`
   (Windows: `gradlew.bat assembleRelease`). Signing requires
   `~/.trino/keystore.properties` or the `TRINO_*` environment variables.
2. Record the APK size:
   `ls -la app/app/build/outputs/apk/release/app-release.apk`
3. Record the model size inside the APK:
   `unzip -l app/app/build/outputs/apk/release/app-release.apk | grep model.onnx`
   (the uncompressed size of `assets/model/model.onnx` is the figure to
   compare against 30 MB).
4. List declared permissions:
   `aapt dump permissions app/app/build/outputs/apk/release/app-release.apk`
5. Verify the signature:
   `apksigner verify --print-certs app/app/build/outputs/apk/release/app-release.apk`
6. Compute the SHA-256 (Windows):
   `certutil -hashfile app/app/build/outputs/apk/release/app-release.apk SHA256`
7. Install on the device (`adb install -r ...`) and smoke-test:
   listen once, open the album, confirm no crash.

## Results

| check | limit | measured | pass? |
| --- | --- | --- | --- |
| APK size | ≤ 150 MB | ________ | ________ |
| `model.onnx` size | ≤ 30 MB | ________ | ________ |
| Dangerous permissions | RECORD_AUDIO only | ________ | ________ |
| Signature | release keystore | ________ | ________ |
| SHA-256 | recorded for release notes | ________ | n/a |

## Notes

- The release APK ships `arm64-v8a` and `armeabi-v7a` native libraries
  only; x86/x86_64 are excluded to stay under the size budget (debug
  builds keep all ABIs for emulators).
- Permissions merged from libraries (e.g. WorkManager, Firebase,
  Credential Manager) may appear in `aapt dump permissions`; they are
  normal/install-time permissions. The only runtime (dangerous)
  permission the app requests is `RECORD_AUDIO`.
