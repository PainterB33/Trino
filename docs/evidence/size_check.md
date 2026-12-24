# Size and permissions check — release APK

Covers release size and permissions: model ≤ 30 MB, APK ≤ 150 MB,
minimal permissions.
Run against the **signed release build** produced per `scripts/release.md`.

Status: **passed** — measured against the published GitHub Release asset
(`app-release.apk`, tag `v1.0.0`).

Executor: ________ · Date: 2026-12-24 · Device/PC: PC · Commit: 21eb41b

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
| APK size | ≤ 150 MB | 90,756,124 B (86.5 MiB) | yes |
| `model.onnx` size | ≤ 30 MB | 21,339,054 B (20.4 MiB, uncompressed in APK) | yes |
| Dangerous permissions | RECORD_AUDIO only | RECORD_AUDIO is the only runtime permission; INTERNET, ACCESS_NETWORK_STATE, WAKE_LOCK, RECEIVE_BOOT_COMPLETED, FOREGROUND_SERVICE, USE_BIOMETRIC, USE_FINGERPRINT and library permissions are normal/install-time | yes |
| Signature | release keystore | verified with `apksigner verify --print-certs` (v1+v2 scheme, signer cert present) | yes |
| SHA-256 | recorded for release notes | `AA34D7C2EEF4604BC11B441054CE55E8F411176070999656B49C70AD1593C5A1` — recomputed on the downloaded release asset, matches | n/a |

## Notes

- The published APK was installed on the test device before release and
  smoke-tested: listening, album and sign-in all work.
- The release APK ships `arm64-v8a` and `armeabi-v7a` native libraries
  only; x86/x86_64 are excluded to stay under the size budget (debug
  builds keep all ABIs for emulators).
- Permissions merged from libraries (e.g. WorkManager, Firebase,
  Credential Manager) may appear in `aapt dump permissions`; they are
  normal/install-time permissions. The only runtime (dangerous)
  permission the app requests is `RECORD_AUDIO`.
