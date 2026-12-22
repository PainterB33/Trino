# Model card · Trino (`exp-04`)

Model version `exp-04` — EfficientNet-B0 (timm, ImageNet weights, 1-channel
input) fine-tuned on Trino's bird-song dataset. Exported to
`model.onnx` (opset 18, float32, 21.3 MB) and shipped inside the Android
app. All figures below are copied from `ml/results/exp-04/metrics.json` and
`app/app/src/main/assets/model/model_meta.json`; nothing is estimated.

## Intended use

- **What:** identify which of 61 album bird species is singing in a 5 s
  audio window, or answer "not sure" / "not a bird".
- **Who:** the Trino Android app, running fully on-device. The model sees
  only a 32 kHz mono waveform; it never sends audio anywhere.
- **Restrictions:** **non-commercial use only** (PolyForm Noncommercial
  1.0.0). Not intended for scientific monitoring, species counts or any
  high-stakes decision — it is a portfolio/educational classifier trained
  on a regional (Colombia–Costa Rica) dataset.

## Training data

- **BirdSet NES** (Hugging Face `DBD-research-group/BirdSet`, revision
  `806ed2cd`): focal xeno-canto recordings, 32 kHz mono, CC-BY-NC-4.0
  dataset license with per-recording licenses; ND-licensed and
  authorless recordings excluded.
- **Negatives:** ESC-50 (non-bird classes, folds split by fold) and MUSAN
  music/speech (split by file), plus seeded synthetic silence/noise.
- **Field data:** BirdSet `test_5s` soundscapes, used **only** for
  evaluation, never for training.
- Splits are leakage-free by author/recording group (seed 42): 11,156 train
  / 2,402 val / 2,373 test recordings. See `docs/DATA_CARD.md`.

## Metrics (one-shot test evaluation)

| Metric | Value |
| --- | --- |
| Focal test top-1 (1963 windows) | 0.8467 |
| Focal test top-3 | **0.9185** (target ≥0.70: met) |
| Focal test F1 macro | 0.8342 |
| Field soundscape top-3 (1615 segments, no threshold) | 0.5981 |
| False acceptance on 628 test negatives | **0.0541** (limit ≤0.10: met) |
| Bird coverage under calibrated policy | 0.9012 |
| Calibration | T = 0.7531, τ = 0.458182, ECE = 0.0152 |

Rejection detail: ESC-50 10.3%, MUSAN music 9.1%, MUSAN speech 3.6%,
synthetics 0.0%.

## On-device parity

- PC (ONNX Runtime) vs PyTorch logits on 100 golden clips: max |Δ| =
  8.8e-05 (≤1e-4).
- Motorola Edge 50 Fusion (Android 16, ORT 1.32.0, debug build): top-1
  match **100/100** at 32 kHz and **100/100** at 48 kHz through the FIR
  resampler (parity gate ≥98%: met). Mean inference 79.7 ms, p95 204.6 ms.
  Details: `docs/evidence/parity_check.md`.

## Limitations

- **Album only:** 61 species of the Colombia–Costa Rica region. Any other
  bird — including the excluded `yebela1` and the 78-species expansion
  list — is out of distribution and may be rejected or misclassified.
- **Focal vs field gap:** top-3 drops from 0.9185 on clean focal
  recordings to 0.5981 on real soundscapes (distance, wind, overlapping
  species). Per-species field recall@3 varies widely.
- **Speaker test pending:** recognition from a loudspeaker replay
  (target ≥60% top-3) is planned for the field-test phase; results are not
  in this card yet.
- **Rejection is calibrated, not perfect:** ~5% of hard environmental
  negatives (insects, rain, motors in ESC-50) are still accepted as birds.
- Confidence values are calibrated (ECE 0.015) but should not be read as
  field-verified probabilities.
- **Training-data noise (minor):** a small number of training windows
  may contain non-target sounds (low-frequency rumble, speech) because
  windows were built from all detected events, including rejected
  clusters. The effect on this model's metrics was judged negligible;
  details and reuse warnings in `docs/DATA_CARD.md`.

## Ethics and provenance

Trained only on openly licensed recordings with author attribution; every
species card carries credits. The model and app are distributed under
PolyForm Noncommercial 1.0.0. See `docs/MODEL_REPORT.md` for the full
candidate comparison.
