# Evaluation report · exp-04

- model: `effnet` (best.pt)
- created: 2026-12-19T16:13:59+00:00 · git `f1a1a868b2a7`
- calibration: calibration.json, T=0.7531, tau=0.458182

## Focal test split (species-only metrics, no threshold)

| unit | n | top-1 | top-3 | F1 macro |
| --- | --- | --- | --- | --- |
| windows | 1963 | 0.8467 | 0.9185 | 0.8342 |
| recordings | 1963 | 0.8467 | 0.9185 | 0.8342 |

no_bird argmax on bird windows: 0.0005

## Field soundscapes (no threshold)

- segments: 1615
- top-3 segment accuracy: 0.5981
- species evaluable (>= 10 positives): 29

## Rejection (test negatives, calibrated policy)

| group | n | false acceptance |
| --- | --- | --- |
| esc50 | 262 | 0.1031 |
| musan_music | 55 | 0.0909 |
| musan_speech | 55 | 0.0364 |
| synthetic | 256 | 0.0000 |
| **overall** | 628 | 0.0541 |

- bird coverage on focal test: 0.9012
- false-acceptance limit (<= 10% non-birds accepted): PASS

Per-species window metrics: `per_species.csv`. Per-species field recall@3: `field.csv`.
