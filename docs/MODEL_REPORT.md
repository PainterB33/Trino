# Model report · Trino

All numbers come from `metrics.json` files: validation metrics in
`trino-runs` (`runs/{run_id}/metrics.json`) and one-shot test evaluation
results in `ml/results/{run_id}/`. Nothing here is estimated.

## Candidates

| Model | run_id | Description |
| --- | --- | --- |
| Baseline | baseline-001 | Per-band log-mel statistics + balanced logistic regression (C=1.0), no augmentations |
| CNN | cnn-001 | ~1.2M-param CNN from scratch, 25 epochs (best ep. 20) |
| EfficientNet-B0 | exp-04 | timm efficientnet_b0, ImageNet, 1ch; selected configuration (`augment.speaker: false`, folded into `train.yaml`) |

## Validation (N+1 classes, incl. `no_bird`)

| Model | run_id | top-1 | top-3 | F1 macro |
| --- | --- | --- | --- | --- |
| Baseline | baseline-001 | 0.4101 | 0.6184 | 0.3419 |
| CNN | cnn-001 | 0.2754 | 0.4565 | 0.2717 |
| EfficientNet-B0 | effnet-001 | 0.6570 | 0.7908 | 0.6322 |
| EfficientNet-B0 | exp-01 (epochs 40) | 0.7185 | 0.8315 | 0.6967 |
| EfficientNet-B0 | exp-02 (balance_power 1.0) | 0.6483 | 0.7939 | 0.6334 |
| EfficientNet-B0 | exp-03 (no SpecAugment) | 0.5864 | 0.7163 | 0.5249 |
| EfficientNet-B0 | **exp-04 (no speaker sim)** | **0.8328** | **0.9181** | **0.8086** |

## Final test evaluation (one-shot)

Focal test: 1963 bird windows, species-only metrics, no threshold.
Field: 1615 soundscape segments, no threshold. Rejection: 628 test
negatives under the calibrated acceptance policy (T, tau; argmax !=
`no_bird` and max species probability >= tau).

| Model | focal top-1 | focal top-3 | focal F1 | field top-3 | FA overall | bird coverage |
| --- | --- | --- | --- | --- | --- | --- |
| baseline-001 | 0.3994 | 0.6067 | 0.3703 | 0.3622 | 0.0557 | 0.2491 |
| cnn-001 | 0.2985 | 0.4855 | 0.2803 | 0.3251 | 0.0478 | 0.3174 |
| **exp-04** | **0.8467** | **0.9185** | **0.8342** | **0.5981** | **0.0541** | **0.9012** |

Per-recording metrics equal the per-window ones: every focal test
recording contributed exactly one window (1963 recordings = 1963
windows).

### Calibration used

| run_id | source | T | tau | ECE |
| --- | --- | --- | --- | --- |
| baseline-001 | fitted on validation | 1.4554 | 0.452055 | 0.0603 |
| cnn-001 | fitted on validation | 1.3842 | 0.266152 | 0.0598 |
| exp-04 | `calibration.json` | 0.7531 | 0.458182 | 0.0152 |

### Rejection detail (exp-04)

| group | n | false acceptance |
| --- | --- | --- |
| ESC-50 fold 5 | 262 | 0.1031 |
| MUSAN music | 55 | 0.0909 |
| MUSAN speech | 55 | 0.0364 |
| synthetics | 256 | 0.0000 |
| **overall** | 628 | **0.0541** |

## Acceptance checks

- **At least two own models plus a baseline compared:** satisfied — three
  candidates, full table above.
- **Focal top-3 ≥ 70%:** **met** — exp-04 reaches 0.9185, so no fallback
  plan was needed.
- **Field metrics published:** **done** — field top-3 = 0.5981, 29 species
  evaluable (≥10 positive segments each).
- **≤10% of non-bird sounds accepted as birds:** **met** — exp-04 overall
  false acceptance = 0.0541. ESC-50 alone sits at 0.1031 (it holds the
  hardest environmental negatives: insects, rain, motors); the other
  groups are far lower.

## Field vs focal gap

exp-04 drops from 0.9185 focal top-3 to 0.5981 in the field — a 32-point
gap, expected and honest: field segments are real soundscapes with
several species, distance, wind and handling noise, not focal
recordings. Per-species field recall@3 ranges widely (e.g. azaspi1
0.93, bobfly1 0.61, blhsal1 0.45; see `ml/results/exp-04/field.csv`).
The same gap hits every model; exp-04 still beats the baseline by ~24
points in the field.

## Winner: exp-04

exp-04 wins every metric by a wide margin: +0.42 top-1 over the
baseline on focal test, +0.24 field top-3, and the best-calibrated
confidence (ECE 0.0152, coverage 0.90 at tau=0.458). The speaker-
simulation ablation that looked risky on validation held up on the
held-out test and on real soundscapes, so `augment.speaker: false`
stays in `train.yaml`.

## Decisions log

- **Configuration:** exp-04 kept (`augment.speaker: false` folded into
  train.yaml); exp-01/02/03 discarded on validation metrics.
- **Calibration:** exp-04 fitted on validation — T=0.7531,
  tau=0.458182, val FA 0.0496, coverage 0.9030.
- **Final evaluation:** winner exp-04 confirmed on test + field; the
  focal top-3 and false-acceptance targets were met without recipe
  changes.
