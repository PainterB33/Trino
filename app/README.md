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

## Spike check (T1.2)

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
adb shell am start -n io.github.PainterB33.trino/.SpikeActivity
```

The screen shows the max logit difference vs the PC expected values (must be
≤ 1e-4 for top-1 parity in later phases; for the spike record the numbers),
whether top-1 matches, and the mean inference time in ms.
