# ADR-001 · Native Android app with Kotlin and Jetpack Compose

Status: accepted

## Context

Trino needs to capture microphone audio, run an ONNX classifier on-device,
render a live spectrogram and ship an installable APK with zero server cost.
The project was evaluated by someone who knows Kotlin, Flutter and React.
The app must work fully offline, ship photos and sample songs inside the
APK, and support a demo mode without an account.

## Decision

Build a native Android app in Kotlin with Jetpack Compose for the UI, Hilt
for dependency injection, Room for local persistence and ONNX Runtime
(`onnxruntime-android`) for inference. The project uses Gradle with Kotlin
DSL, a version catalog (`libs.versions.toml`) and two modules: `:app`
(platform) and `:core` (pure Kotlin domain rules, with an architecture test
that forbids Android, Firebase, Room and ONNX imports).

Flutter was considered but rejected: ONNX Runtime bindings on Flutter are
third-party, audio capture APIs are less direct than `AudioRecord`, and the
goal is a single-device APK rather than cross-platform reach (iOS is out of
scope).

## Consequences

- Only Android is supported; no iOS port exists.
- Kotlin toolchain knowledge is required to maintain the app.
- `:core` stays JVM-testable, so the album rules run in CI without a device.
- Compose tooling and Kotlin version upgrades must be tracked manually.
