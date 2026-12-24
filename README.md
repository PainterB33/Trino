# Trino

[![Android CI](https://github.com/PainterB33/Trino/actions/workflows/android.yml/badge.svg)](https://github.com/PainterB33/Trino/actions/workflows/android.yml)
[![ML CI](https://github.com/PainterB33/Trino/actions/workflows/ml.yml/badge.svg)](https://github.com/PainterB33/Trino/actions/workflows/ml.yml)
[![License: PolyForm Noncommercial 1.0.0](https://img.shields.io/badge/license-PolyForm%20Noncommercial%201.0.0-blue)](LICENSE)
[![ES](https://img.shields.io/badge/lang-ES-yellow)](README.es.md)

Trino is an Android app that identifies bird species from their songs using a
machine learning model that runs entirely on the device, offline, and collects
every confirmed identification in a field-guide album. It is a portfolio and
educational project — **non-commercial use only** (see [LICENSE](LICENSE)).

**Languages:** [English](README.md) · [Español](README.es.md) ·
**Site:** <https://painterb33.github.io/Trino/> ·
**Releases:** <https://github.com/PainterB33/Trino/releases>

## Demo

Full demo video and all screenshots on the [project site](https://painterb33.github.io/Trino/).
The video is distributed as a GitHub Release asset (it exceeds the repository's
file-size policy, so it is not committed).

<p align="center">
  <img src="site/assets/shot-1.webp" width="220" alt="Listening screen">
  <img src="site/assets/shot-3.webp" width="220" alt="Species album">
  <img src="site/assets/shot-4.webp" width="220" alt="Species detail">
</p>

*Listening, album and species detail. The site has the full set plus a demo
video.*

## What it does

- **Listen.** Point the phone at a singing bird. Trino analyzes 5-second
  windows of audio in real time, shows a live spectrogram, and returns the
  most likely species with calibrated confidence — or an honest "not sure" /
  "not a bird" answer for speech, music and noise.
- **Album.** Every confirmed identification becomes a discovery card with the
  species photo, names in English and Spanish, a sample song and full credits.
  The album holds 61 species.
- **Upload.** Analyze an audio file from the device instead of the microphone.
- **Demo mode.** A fully separate, seeded album for trying the app without
  touching real data.
- **Account (optional).** Email/password or Google sign-in syncs the album and
  listening log to Firestore; everything works without an account.
- **Private by construction.** Audio never leaves the phone: inference runs
  on-device and the sync layer only carries metadata (species code,
  confidence, timestamps). No ads, no trackers, no analytics.

## Architecture

Two Gradle modules plus a Python ML pipeline and a static site:

```
┌────────────────────────────── app/ (Android) ──────────────────────────────┐
│                                                                            │
│  :app  (platform)              :core  (pure Kotlin/JVM, no Android imports) │
│  ├─ ui/     Compose screens    ├─ domain models, RecognitionPolicy,        │
│  ├─ audio/   capture, buffer,  │   ConfirmDiscovery, AlbumSpec              │
│  │          resample, spec.    ├─ repository & classifier interfaces        │
│  ├─ data/   Room, Firestore,   └─ unit-tested in CI without a device        │
│  │          Auth, sync (WorkManager)                                       │
│  └─ inference/ OrtClassifier (ONNX Runtime, CPU)                           │
└────────────────────────────────────────────────────────────────────────────┘
        │ model.onnx + model_meta.json (assets, Git LFS)
        ▼
┌────────────────────────────── ml/ (Python) ────────────────────────────────┐
│  trino-ml: fetch → manifest → splits → windows → negatives → field →      │
│  lock → pull → train → calibrate → evaluate → export → import-run          │
└────────────────────────────────────────────────────────────────────────────┘
        │
        ▼
   site/  static bilingual page → GitHub Pages (deploys from main only)
```

Full details: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) ·
Design decisions: [docs/adr/](docs/adr/) (ADR-001 … ADR-005)

## Tech stack

### Android app (`app/`)

| Component | Version | Source |
| --- | --- | --- |
| Language | Kotlin 2.2.10 | `app/gradle/libs.versions.toml` |
| Android Gradle Plugin | 9.2.1 | `app/gradle/libs.versions.toml` |
| compileSdk / minSdk / targetSdk | 36 / 26 / 36 | `app/app/build.gradle.kts` |
| UI | Jetpack Compose (BOM 2026.02.01), Navigation Compose 2.9.1 | `libs.versions.toml` |
| Async | Coroutines 1.11.0, StateFlow | `libs.versions.toml` |
| DI | Hilt 2.61 (KSP) | `libs.versions.toml` |
| Local DB | Room 2.8.5 | `libs.versions.toml` |
| Settings | DataStore 1.3.0 | `libs.versions.toml` |
| Background | WorkManager 2.11.2 + Hilt Work 1.3.0 | `libs.versions.toml` |
| Inference | ONNX Runtime Android 1.32.0 | `libs.versions.toml` |
| Backend | Firebase BOM 35.2.0 (Auth 24.2.0, Firestore 27.2.0), Google Services 4.6.0 | `libs.versions.toml` |
| Sign-in | Credential Manager 1.6.0, Google ID 1.2.0 | `libs.versions.toml` |
| Quality | ktlint plugin 14.2.0, detekt 1.23.8, unit tests (JUnit 4, Robolectric) | `libs.versions.toml` |

### ML pipeline (`ml/`)

Python ≥ 3.11, packaged as `trino-ml` (`ml/pyproject.toml`, `uv.lock`):

| Area | Packages |
| --- | --- |
| Data | numpy ≥2.0, pandas ≥2.2, pyarrow ≥17, soundfile ≥0.12, scipy ≥1.14 |
| Validation | pydantic ≥2.10, pydantic-settings ≥2.7, PyYAML ≥6.0, typer ≥0.15 |
| Hub | huggingface-hub ≥1.33, hf-xet ≥1.1 |
| Training (`[train]`) | torch ≥2.4, timm ≥1.0, onnx ≥1.17, onnxscript ≥0.7, onnxruntime ≥1.20, matplotlib ≥3.8 |
| Dev (`[dev]`) | pytest 9.2.0, ruff 0.17.6, pre-commit 4.7.0, torchaudio ≥2.9 |

### Site (`site/`)

Static HTML/CSS/vanilla JS — no framework, no third-party requests, CSP in a
`<meta>` tag. Validated with `html-validate` and a custom link checker; deployed
to GitHub Pages by `.github/workflows/site.yml`.

## Design patterns

| Pattern | Where |
| --- | --- |
| UDF / MVVM with `StateFlow` | `ui/` — one ViewModel per screen exposing immutable UI state |
| Repository | `data/` — `AlbumRepository`, `ListeningRepository` hide Room/Firestore behind interfaces declared in `:core` |
| Use Case | `:core` — `ConfirmDiscovery`, `RecognitionPolicy`, `ComputeDashboard` (dormant, see IDEAS) |
| Strategy | `Classifier` interface with `OrtClassifier` (ONNX) as the on-device implementation |
| Adapter / Mapper | `data/` — Room entities ↔ domain models, Firestore documents ↔ rows |
| Dependency injection | Hilt modules in `di/`; `Clock` and `Classifier` injected for testability |
| Observer with Flow | audio capture → circular buffer → inference as cold `Flow`s collected by ViewModels |
| Sealed types | `RecognitionResult` (Accepted / Uncertain / NotBird), `AuthError`, sync states |
| Transactional boundary | discovery confirmation + listening insert in one Room transaction before any animation |

## The model

The recognizer is a neural network trained to identify birds from their
song. Audio is converted to a **log-mel spectrogram** (a 128-band
frequency-over-time image) by a front-end baked into the exported model, so
training and on-device preprocessing are identical. The network outputs 62
logits — 61 species plus a `no_bird` class — and a calibrated policy
(temperature-scaled softmax + threshold τ) decides accept / uncertain /
not-a-bird. The same math runs in PyTorch during training and in ONNX Runtime
on the phone.

Three candidates were trained and compared; numbers below are the final
one-shot test evaluation from `ml/results/*/metrics.json` (nothing estimated):

| Candidate | Focal top-1 | Focal top-3 | Focal F1 | Field top-3 | False accept |
| --- | --- | --- | --- | --- | --- |
| Baseline (log-mel stats + logistic regression) | 39.9% | 60.7% | 0.370 | 36.2% | 5.6% |
| CNN (~1.2M params, from scratch) | 29.9% | 48.6% | 0.280 | 32.5% | 4.8% |
| **EfficientNet-B0 (transfer learning, exp-04)** | **84.7%** | **91.8%** | **0.834** | **59.8%** | **5.4%** |

- **Focal test**: 1,963 held-out bird windows — the optimistic bound.
- **Field**: 1,615 real soundscape segments with several birds and noise —
  the realistic field condition. See `docs/MODEL_REPORT.md` for the gap
  analysis.
- **False accept**: share of 628 non-bird sounds (ESC-50, MUSAN music/speech,
  synthetic) wrongly accepted as a bird. Gate was ≤10%; measured 5.4%.
- **Calibration**: temperature T = 0.753, threshold τ = 0.458, ECE = 0.015,
  bird coverage under the policy = 90.1%.
- **On-device**: 100% top-1 parity vs PC on 100 golden clips
  (`docs/evidence/parity_check.md`); inference p95 = 304.8 ms over 201
  inferences (`docs/evidence/latency.md`); speaker-replay top-3 hit rate
  73.9% (`docs/evidence/speaker_test.md`).

Full write-up: [docs/MODEL_CARD.md](docs/MODEL_CARD.md) ·
[docs/MODEL_REPORT.md](docs/MODEL_REPORT.md) ·
[docs/DATA_CARD.md](docs/DATA_CARD.md)

## Data and model artifacts

The public datasets above are combined into a single compact training set —
about 3 GB of 5-second FLAC windows plus Parquet tables — versioned in a
private Hugging Face dataset repository (`trino-data`) with a manifest lock
file (`ml/data_manifests/`). Training runs, checkpoints, metrics and
evaluation reports live in a second private repository (`trino-runs`). The
exported `model.onnx` + `model_meta.json` ship inside the app via Git LFS.
Everything is reproducible from a clean machine: `trino-ml data pull`
restores the locked dataset, and training uses a fixed seed (42).

## Known limitations

- The album covers **61 species**; other birds are answered as "other birds"
  or rejected. Expanding the album is future work ([docs/IDEAS.md](docs/IDEAS.md)).
- Field accuracy (59.8% top-3 on soundscapes) is well below focal accuracy —
  real habitats are harder than clean recordings. This gap is documented, not
  hidden.
- Speaker replay and cheap microphones degrade recognition (73.9% top-3 through
  a laptop speaker vs ~92% focal top-3).
- Speech and music can occasionally produce a false acceptance; the calibrated
  threshold keeps it rare but not zero.
- iOS is not supported; the app targets Android only.

## Reproducing the project

### Data (`ml/`, `trino-ml`)

```bash
cd ml
uv sync --extra train --extra dev        # or: pip install -e ".[train,dev]"
cp .env.example .env                     # HF_TOKEN, HF_DATA_REPO, HF_RUNS_REPO
trino-ml data pull                       # download the compact dataset (~3 GB)
trino-ml data status                     # verify manifests and locks
```

Pipeline: `data fetch-birdset` → `manifest` → `splits` → `windows` →
`negatives` → `field` → `samples` → `lock`. Splits are manifest-locked and
audited for leakage (`audit-splits` must report 0).

### Train, calibrate, evaluate, export

```bash
trino-ml train --config configs/train.yaml     # writes runs/{run_id}/ in trino-runs
trino-ml calibrate <run_id>                    # temperature + tau on validation only
trino-ml evaluate <run_id>                     # one-shot focal/field/rejection metrics
trino-ml export <run_id>                       # model.onnx + model_meta.json
trino-ml import-run <bundle.zip>               # ship artifacts into app assets
```

### Android app

```bash
git lfs install                               # required: model.onnx (~20 MB) is in LFS
cd app && ./gradlew assembleDebug             # Windows: gradlew.bat
./gradlew ktlintCheck detekt test             # quality gates
```

Release APK: see [scripts/release.md](scripts/release.md) (signing config lives
outside the repo).

### Site

```bash
cd site && npm install && npm run validate    # html-validate + link check
```

Deploys automatically to GitHub Pages on push to `main` (`site/**` changes).

## Security and privacy

- Permissions: `RECORD_AUDIO` (runtime), `INTERNET`, `ACCESS_NETWORK_STATE`,
  and optional `ACCESS_COARSE_LOCATION` (rounded to ~1 km, off by default).
- **No audio ever leaves the device.** Inference is on-device (ONNX Runtime);
  the sync layer uploads only metadata whitelisted by
  `app/firebase/firestore.rules`. There is no Firebase Storage, no analytics
  SDK and no third-party requests in the app or on the site.
- `allowBackup=false`, cleartext traffic disabled, R8 shrinking with
  ONNX Runtime keep rules, release logs carry no personal data.
- Firestore rules deny everything by default and whitelist every field, type
  and range under `users/{uid}/...`; rule tests run in CI
  (`.github/workflows/rules.yml`).
- Secrets stay out of the repo: gitleaks in pre-commit and CI; `google-services.json`,
  keystores and `.env` are git-ignored.

## Credits and licenses

Code is [PolyForm Noncommercial 1.0.0](LICENSE). Full attribution for datasets,
photos, sample songs, fonts, icons and pretrained weights is in
[CREDITS.md](CREDITS.md); per-species photo/song credits ship inside the app.
Key sources: [BirdSet](https://github.com/DBD-research-group/BirdSet) (NES
soundscapes and focal recordings via Xeno-Canto/iNaturalist),
[ESC-50](https://github.com/karolpiczak/ESC-50),
[MUSAN](https://www.openslr.org/17/), ImageNet-pretrained weights via
[timm](https://github.com/huggingface/pytorch-image-models).

## Repository layout

```
app/            Android app (:app platform + :core pure-Kotlin domain)
ml/             trino-ml Python pipeline (data, train, evaluate, export)
site/           bilingual static page → GitHub Pages
docs/           DATA_CARD, MODEL_CARD, MODEL_REPORT, IDEAS, ARCHITECTURE,
                adr/ (ADR-001…005), evidence/ (test logs and checklists)
scripts/        release.md and helper scripts
.github/        CI workflows (ml, android, rules, secrets, site) + Dependabot
```

## Evidence

Every business rule and non-functional requirement is backed by a file —
index at [docs/evidence/README.md](docs/evidence/README.md). Highlights:
parity 100%, latency p95 304.8 ms, offline/force-close checks passed,
accessibility pass, size check pending the signed release build.

## Future work

Ideas deliberately left out of this release (history screen, dashboard
charts, approximate location, share-species-card, album expansion) are
documented in [docs/IDEAS.md](docs/IDEAS.md).
