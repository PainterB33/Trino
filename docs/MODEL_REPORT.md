# Model report · Trino (draft)

> Draft started at T1.5. Validation metrics come from `metrics.json` of each
> run in `trino-runs`; nothing here is estimated. Test-split and field
> numbers arrive with the T1.8 final evaluation.

## Validation comparison (N+1 classes, incl. `no_bird`)

| Model | run_id | top-1 | top-3 | F1 macro | epochs | notes |
| --- | --- | --- | --- | --- | --- | --- |
| Baseline (band stats + logreg) | baseline-001 | 0.4101 | 0.6184 | 0.3419 | — | C=1.0, no augmentations |
| CNN (~1.2M params) | cnn-001 | 0.2754 | 0.4565 | 0.2717 | 25 (best ep. 20) | from scratch, ~66 s/epoch |
| EfficientNet-B0 (ImageNet, 1ch) | effnet-001 | 0.6570 | 0.7908 | 0.6322 | 19 (best ep. 13, early stop) | head-only stage then full, ~66 s/epoch |

## Training recipe (R5)

AdamW, weight decay 1e-2, cosine schedule with warmup, label smoothing
0.1, batch 64, early stopping on validation F1 macro (patience 5),
waveform augmentations + SpecAugment per `configs/train.yaml`, seed 42.
EfficientNet stage 1 trains only the head for 2 epochs.

## Observations

- `cnn-001` finished all 25 epochs without early stopping (F1 still rising
  at the end of cosine) but lands **below** `baseline-001` on all three
  metrics. Expected: ~1.2M params trained from scratch vs hand-crafted band
  stats + tuned linear model.
- `effnet-001` is the clear winner: **0.657 top-1 / 0.632 F1 macro**, roughly
  double the baseline, with early stopping at epoch 19 (best epoch 13).
  Confirms that ImageNet-pretrained features transfer strongly to bird-song
  spectrograms even at 1 channel.
- Both neural runs share the same recipe, so differences come from the
  architectures and initialization only.
- T1.5 takeaway: keep `effnet` as the primary model going into T1.6
  experiments (more epochs, augmentation tuning, maybe longer head-only
  stage); `cnn` stays as a lightweight fallback.

## T1.6 controlled experiments (effnet base = effnet-001)

Each experiment changes exactly one key vs `configs/train.yaml` (merged via
`train --config configs/exp_NN_*.yaml`). Selection uses validation metrics
only. Runs are executed one at a time in notebook 02, steps 9–12.

| run_id | config | single change | top-1 | top-3 | F1 macro | epochs (best) | decision |
| --- | --- | --- | --- | --- | --- | --- | --- |
| effnet-001 | train.yaml (reference) | — | 0.6570 | 0.7908 | 0.6322 | 19 (13) | reference |
| exp-01 | exp_01_epochs40.yaml | `training.epochs` 25 → 40 | 0.7185 | 0.8315 | 0.6967 | 40 (37) | **keep — new best** |
| exp-02 | exp_02_balance_power.yaml | `dataset.balance_power` 0.5 → 1.0 | 0.6483 | 0.7939 | 0.6334 | 25 (20) | discard — tie vs baseline |
| exp-03 | exp_03_no_specaugment.yaml | `augment.spec_augment` true → false | 0.5864 | 0.7163 | 0.5249 | 22 (16) | discard — much worse |
| exp-04 | exp_04_no_speaker.yaml | `augment.speaker` true → false | 0.8328 | 0.9181 | 0.8086 | 25 | **winner** |

`audio.yaml` is frozen from T1.6 on; the winning configuration becomes the
new baseline for T1.7 calibration.

## Decisions log

- _Pending T1.6 experiment results._
