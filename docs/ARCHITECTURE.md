# Architecture

Trino is an Android app (`app/`), a Python ML pipeline (`ml/`) and a static
site (`site/`). This page summarizes how the pieces fit; decisions live in
`docs/adr/`.

## Modules

| Module | Language | Responsibility |
| --- | --- | --- |
| `app/core` | Kotlin (JVM, no Android) | Domain: album rules, `RecognitionPolicy`, `ConfirmDiscovery`, repository and classifier interfaces. Guarded by `ArchitectureTest` so it never imports Android/Firebase/Room/ONNX. |
| `app/app` | Kotlin + Compose | Platform: UI, audio capture, Room, Firestore/Auth sync, `OrtClassifier`, Hilt wiring. |
| `ml` | Python 3.11 | `trino-ml` CLI: dataset build, training, calibration, evaluation, ONNX export, artifact import. |
| `site` | HTML/CSS/JS | Bilingual static page; reads `config.json` + `data/*.json`; deployed to GitHub Pages from `main`. |

## Audio and inference path

```
AudioRecord (mono, 32 kHz preferred; 48/44.1 kHz → polyphase FIR resample)
   → CircularBuffer (5 s) ──every 1 s──▶ Spectrogram windows
   → OrtClassifier.inference (model.onnx, CPU, 2–4 threads)
   → logits (62) → temperature softmax → RecognitionPolicy(τ)
   → Accepted(top-3) / Uncertain / NotBird → ViewModel StateFlow → UI
```

- Inference only runs on windows that pass a silence gate; verdicts end the
  listening session, `Uncertain` keeps it alive (auto-stop after ~20 s
  without a verdict).
- The on-screen spectrogram is **visual only** — it does not feed the model.
- File analysis uses the system document picker (`OpenDocument`),
  `MediaExtractor`/`MediaCodec` decode, the same resampler and 5 s windows
  with 1 s hop; results are tagged `FILE`, never `MIC`.
- The model front-end (log-mel) is baked into the ONNX graph, so training and
  on-device preprocessing are identical — this is what makes the ≥98% parity
  gate achievable.

## Domain rules (`:core`)

- `AlbumSpec` is built from `model_meta.json` labels (N = labels − 1 = 61
  species + `no_bird`).
- `RecognitionPolicy` applies the calibrated temperature and threshold τ;
  probabilities are averaged over the last 3 windows before deciding.
- `ConfirmDiscovery` creates a discovery only for `MIC` origin and only once
  per (owner, species); every listen is still logged. `FILE`/`DEMO` origins
  can never create real discoveries.
- All of the above is plain Kotlin with an injected `Clock`, fully unit-tested
  in CI.

## Persistence and sync

- **Room is the source of truth.** Two tables matter: `listenings` (id, owner,
  species, confidence, origin, timestamp, model version, duration, sync
  state, soft-delete flag) and `discoveries` (owner + species code, unique).
- A discovery is written and the listening inserted in **one transaction
  before** the celebration animation — force-closing mid-animation loses
  nothing.
- Demo mode uses a **separate database file** (`trino_demo.db`) seeded from
  `demo_seed.json`; demo data can never mix with the real album.
- Optional sync (signed-in users only): WorkManager uploads `PENDING` rows as
  idempotent Firestore `set()`s under `users/{uid}/...`, then downloads and
  merges (last `updatedAt` wins for listens; discoveries union keeping the
  oldest `discoveredAt`). Sign-in adopts local rows; sign-out wipes the
  account's local data. Only metadata crosses the wire — never audio.
- Firestore rules whitelist every field, type and range; the same rules are
  exercised by `@firebase/rules-unit-testing` in CI.

## ML pipeline (`ml/`)

`trino-ml` is a Typer CLI over Hugging Face-hosted datasets:

```
fetch-birdset → manifest → splits → windows → negatives → field
             → samples → lock → pull → train → calibrate → evaluate → export
             → import-run  (bundle → app assets)
```

- **Focal** windows: clean per-species recordings (the easy exam).
- **Field**: real soundscape segments with several birds and noise (the real
  exam).
- **Negatives**: ESC-50 + MUSAN + synthetic non-bird sounds for the rejection
  policy.
- Splits are manifest-locked; `audit-splits` proves zero leakage between train,
  calibration, test and field sets. Calibration (temperature, τ) uses
  validation only; the test evaluation is one-shot.
- The winner (`exp-04`, EfficientNet-B0 without speaker simulation) is exported
  to `model.onnx` + `model_meta.json`, stored in **Git LFS** inside the app
  assets (~20 MB).

## Site (`site/`)

Dependency-free static files. `index.html`/`es.html` render real metrics from
`data/models.json` (copied from `ml/results/*/metrics.json`) and the download
button from `config.json` (version, APK URL, SHA-256). No third-party requests;
CSP via `<meta>`. `site.yml` validates HTML/links on PRs and deploys Pages only
from `main`.

## Release

`scripts/release.md` documents the signed release build. The APK and the demo
video are distributed as **GitHub Release assets** (both exceed the repo's
2 MB file policy); `site/config.json` carries the download URL and SHA-256.
See `docs/adr/ADR-005`.
