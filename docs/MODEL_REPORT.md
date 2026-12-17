# Model report · Trino (draft)

> Draft started at T1.5. Validation metrics come from `metrics.json` of each
> run in `trino-runs`; nothing here is estimated. Test-split and field
> numbers arrive with the T1.8 final evaluation.

## Validation comparison (N+1 classes, incl. `no_bird`)

| Model | run_id | top-1 | top-3 | F1 macro | epochs | notes |
| --- | --- | --- | --- | --- | --- | --- |
| Baseline (band stats + logreg) | baseline-001 | 0.4101 | 0.6184 | 0.3419 | — | C=1.0, no augmentations |
| CNN (~1.2M params) | cnn-001 | _pending_ | _pending_ | _pending_ | _pending_ | |
| EfficientNet-B0 (ImageNet, 1ch) | effnet-001 | _pending_ | _pending_ | _pending_ | _pending_ | head-only stage then full |

## Training recipe (R5)

AdamW, weight decay 1e-2, cosine schedule with warmup, label smoothing
0.1, batch 64, early stopping on validation F1 macro (patience 5),
waveform augmentations + SpecAugment per `configs/train.yaml`, seed 42.
EfficientNet stage 1 trains only the head for 2 epochs.

## Decisions log

- _Pending T1.6 experiments._
