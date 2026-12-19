# Evaluation report · cnn-001

- model: `cnn` (best.pt)
- created: 2026-12-19T16:12:34+00:00 · git `f1a1a868b2a7`
- calibration: fitted_on_validation, T=1.3842, tau=0.266152

## Focal test split (species-only metrics, no threshold)

| unit | n | top-1 | top-3 | F1 macro |
| --- | --- | --- | --- | --- |
| windows | 1963 | 0.2985 | 0.4855 | 0.2803 |
| recordings | 1963 | 0.2985 | 0.4855 | 0.2803 |

no_bird argmax on bird windows: 0.0015

## Field soundscapes (no threshold)

- segments: 1615
- top-3 segment accuracy: 0.3251
- species evaluable (>= 10 positives): 29

## Rejection (test negatives, calibrated policy)

| group | n | false acceptance |
| --- | --- | --- |
| esc50 | 262 | 0.1145 |
| musan_music | 55 | 0.0000 |
| musan_speech | 55 | 0.0000 |
| synthetic | 256 | 0.0000 |
| **overall** | 628 | 0.0478 |

- bird coverage on focal test: 0.3174
- false-acceptance limit (<= 10% non-birds accepted): PASS

Per-species window metrics: `per_species.csv`. Per-species field recall@3: `field.csv`.
