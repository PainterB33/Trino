# Evaluation report · baseline-001

- model: `baseline` (model.joblib)
- created: 2026-12-19T16:10:07+00:00 · git `f1a1a868b2a7`
- calibration: fitted_on_validation, T=1.4554, tau=0.452055

## Focal test split (species-only metrics, no threshold)

| unit | n | top-1 | top-3 | F1 macro |
| --- | --- | --- | --- | --- |
| windows | 1963 | 0.3994 | 0.6067 | 0.3703 |
| recordings | 1963 | 0.3994 | 0.6067 | 0.3703 |

no_bird argmax on bird windows: 0.0122

## Field soundscapes (no threshold)

- segments: 1615
- top-3 segment accuracy: 0.3622
- species evaluable (>= 10 positives): 29

## Rejection (test negatives, calibrated policy)

| group | n | false acceptance |
| --- | --- | --- |
| esc50 | 262 | 0.1031 |
| musan_music | 55 | 0.0182 |
| musan_speech | 55 | 0.0000 |
| synthetic | 256 | 0.0273 |
| **overall** | 628 | 0.0557 |

- bird coverage on focal test: 0.2491
- false-acceptance limit (<= 10% non-birds accepted): PASS

Per-species window metrics: `per_species.csv`. Per-species field recall@3: `field.csv`.
