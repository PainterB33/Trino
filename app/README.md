# Trino app

Android app that recognizes bird song offline and collects species in an album.

## Modules

- `:app` — UI (Jetpack Compose), audio capture, ONNX Runtime inference, Room,
  Firebase sync. Package `io.github.PainterB33.trino`.
- `:core` — pure Kotlin domain module (album rules, recognition policy).
  No Android, Firebase, Room or ONNX imports allowed (enforced by tests).

## Requirements

- Android Studio (latest stable) with Android SDK.
- JDK 17+ (the Gradle wrapper uses the JBR bundled with Android Studio).
- Motorola Edge 50 Fusion or any device with minSdk 26+ for on-device tests.

## Build

```bash
./gradlew assembleDebug
```

## Spike check

Before real training, the debug build verifies that the ONNX front-end +
model runs on the device and matches the PC. One-time setup:

```bash
# from the repo root, with the project venv active
trino-ml spike-export --out app/app/src/debug/assets/spike
```

This writes `spike_model.onnx`, `spike_input.wav` and `spike_expected.json`
into the debug assets (the `.onnx`/`.wav` are git-ignored; regenerate them
with the same command).

Then install the debug build and launch the spike screen:

```bash
./gradlew installDebug
adb shell am start -n io.github.PainterB33.trino.dev/.SpikeActivity
```

The screen shows the max logit difference vs the PC expected values (the
parity target is ≤ 1e-4; record the numbers), whether top-1 matches, and
the mean inference time in ms.

## Build variants and cloud config

- **debug** builds use `applicationId` `io.github.PainterB33.trino.dev`
  (suffix `.dev`) and read `app/app/src/debug/google-services.json`.
- **release** builds keep `io.github.PainterB33.trino` and read
  `app/app/src/release/google-services.json`.
- Both `google-services.json` files are git-ignored; each folder ships a
  `google-services.json.example` template. The `com.google.gms.google-services`
  Gradle plugin only activates when at least one real file exists, so CI
  and fresh clones build without Firebase config.
- Release signing reads `~/.trino/keystore.properties` (outside the repo,
  one `key=value` pair per line) with keys `storeFile`, `storePassword`,
  `keyAlias`, `keyPassword`, or the `TRINO_STORE_FILE`, `TRINO_STORE_PASSWORD`,
  `TRINO_KEY_ALIAS` and `TRINO_KEY_PASSWORD` environment variables. Without
  them the release build stays unsigned. If the properties file is created
  after a build already ran, stop the daemon once (`./gradlew --stop`) so
  the signing config is picked up.
- `firebase/` holds the Firestore rules file path, emulator ports and the
  project aliases (`.firebaserc`, git-ignored; see `.firebaserc.example`).
