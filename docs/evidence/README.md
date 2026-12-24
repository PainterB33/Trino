# Evidence index

Every business rule and non-functional requirement is demonstrated by a file.
This index maps each requirement to its evidence; figures are copied from
`metrics.json`, `calibration.json` and logs — never estimated.

The device-side files were produced by running the documented protocols on an
Android test device (Motorola Edge 50 Fusion, Android 16 / API 36) and a PC.
Each template documents the exact procedure so any result can be re-run.

## Evidence files

| File | Demonstrates | Status |
| --- | --- | --- |
| `parity_check.md` | On-device ONNX output matches PC reference | 100% top-1 match on 100 golden clips |
| `golden_expected.json` | PC reference outputs for the golden clips | committed |
| `speaker_test.md` + `speaker_clips.csv` | Recognition through a laptop speaker (field condition) | PASS — 73.9% top-3 hit rate (gate ≥60%) |
| `latency.md` + `inference_log.csv` | On-device inference latency | PASS — p95 = 304.8 ms over 201 inferences (gate ≤3 s) |
| `usability.md` | TalkBack walkthrough + first-identification tap count | PASS (informal device pass) |
| `offline_check.md` | Listening, file analysis and demo mode in airplane mode | PASS |
| `persistence_check.md` | Discovery survives force-close in all scenarios | PASS (all 4 scenarios) |
| `size_check.md` | Release APK/model size, permissions, signature, SHA-256 | **pending** — fill after the signed release build |

## Requirement map

| Requirement | Evidence |
| --- | --- |
| Album covers ≥80 recordings per species | `ml/configs/species.yaml` (`min_recordings: 80`) + album-generation tests in `ml/tests` |
| Acceptance threshold and non-bird rejection | `calibration` block of `ml/results/exp-04/metrics.json` (T = 0.753, τ = 0.458, ECE = 0.015) + rejection metrics + `speaker_test.md` |
| Each discovery recorded once | JVM tests for `ConfirmDiscovery` and the discovery UI (`app/core`, `app/app` test sources) |
| Audio never leaves the device | Structural: `app/firebase/firestore.rules` whitelists metadata-only fields — no audio path exists in the sync schema (see `docs/adr/ADR-004`); `:core` purity enforced by `ArchitectureTest.kt`. Manual traffic inspection was not performed; the guarantee holds by construction |
| File and demo listens marked | JVM tests for `ListeningOrigin` and the separate demo database |
| Species credits complete | `ml/curated/species_media.yaml` + `samples_credits.csv` (test fails on a missing credit) + in-app credits screen |
| Non-commercial use only | `LICENSE` (PolyForm Noncommercial 1.0.0), in-app notice, site footer |
| No leakage into the test split | `ml/data_manifests/splits.csv` + `audit-splits` = 0 + manifest lock `dataset_lock.json` |
| At least two models plus a baseline | `docs/MODEL_REPORT.md` comparison table |
| Focal top-3 ≥ 70% | `docs/MODEL_REPORT.md` decision record (exp-04: 91.8%) |
| Field-soundscape metrics published | `ml/results/exp-04/field.csv` + gap analysis in `MODEL_REPORT.md` + site data section |
| ≤10% of non-bird sounds accepted | `rejection.false_acceptance` = 5.4% in `ml/results/exp-04/metrics.json` |
| Speaker-replay top-3 ≥ 60% | `speaker_test.md` (73.9%) |
| Device/PC parity ≥ 98% | `parity_check.md` (100%) |
| Inference p95 ≤ 3 s | `latency.md` (304.8 ms) |
| Model ≤ 30 MB, APK ≤ 150 MB | `size_check.md` — pending release build |
| Fully offline | `offline_check.md` |
| Zero bytes of audio uploaded | Same structural evidence as "audio never leaves the device" |
| Only own data in the cloud | `app/firebase/firestore.rules` + `.github/workflows/rules.yml` tests in CI |
| Safe force-close | `persistence_check.md` |
| ≤2 taps to first ID + accessibility | `usability.md` |
| Platform-free domain rules | `app/core/src/test/.../ArchitectureTest.kt` (fails on Android/Firebase/Room/ONNX imports in `:core`) |
| Every rule has a test | JVM unit tests running in `.github/workflows/android.yml` and `ml.yml` |
| Reproducibility | `ml/data_manifests/*`, fixed seed in training configs, `trino-ml data pull` |
| Local listening log | duration/result/model-version columns + `inference_log.csv` |
