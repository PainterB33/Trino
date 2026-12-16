# Data Card · Trino (preliminary version)

> Status: being built during F0. The final version with all figures is
> delivered at T0.12. This early version documents the `yebela1` exclusion
> decided at T0.5.

## Data sources

- **BirdSet, NES configuration** (Hugging Face, `DBD-research-group/BirdSet`,
  `data` branch, revision `806ed2cda4ddcbe6efa194ccafff930aa0e557ce`):
  focal xeno-canto recordings from the Colombia–Costa Rica region, with
  license and author per recording. Dataset license: CC-BY-NC-4.0.
  Loading details: `docs/decisions/birdset-loading.md`.
- **ESC-50** (GitHub, `karolpiczak/ESC-50`) and **MUSAN** (OpenSLR SLR17 /
  `FluidInference/musan` mirror): negatives, added at T0.9.

## Processing applied

- Recordings with an ND license are skipped (none in NES train) and
  recordings without an author (empty `recordist`: 185 rows, of which 184
  belong to `yebela1`).
- Leakage-free splits by author/recording (seed 42): T0.7.
- 5 s windows centered on detected events: T0.8.

## `yebela1` exclusion (Thomas's decision, T0.5)

`yebela1` (Yellow-bellied Elaenia) had 195 recordings in the NES metadata,
but 184 have no author recorded in BirdSet. After the no-author filter only
11 remain, below `min_recordings: 80`.

Decision: **the species is left out of the album**. N = 61, not 62 as the
development guide's Annex A suggested (which counts unfiltered recordings).
The project was not extended to recover authors via the xeno-canto API.
`yebela1` is listed in `out_of_album_codes` and may be used as an
informative "other bird".

## Splits (T0.7, confirmed)

- `splits.csv` and `species_counts.csv` live in `trino-data/manifests/` and a
  copy is committed in `ml/data_manifests/`.
- Seed 42, grouped by author+place+duration (~70/15/15):
  train 11,156 / val 2,402 / test 2,373 recordings (15,931 total).
- Audit (`trino-ml audit-splits`): 0 recordings in more than one split.
- **N = 61 confirmed** (album species after RN-01, `yebela1` excluded).
- No album species needed the per-recording fallback. Species that did fall
  back (all outside the album): blctan1, bucmot2, buvhum1, crfpar, flrtan1,
  grhcha1, higmot1, hofwoo1, pregrs2, rebpig1, rehbar1, runwre1, scrtan1,
  stvhum2, wegspa1, whcpar, yebela1, yeceup1.

## Figures (as of T0.5, over the NES train metadata)

- Input recordings: 16,116
- Discarded for ND license: 0
- Discarded for missing author: 185
- Kept recordings: 15,931
- Species with data after filters: 89 (including out-of-album and expansion)
