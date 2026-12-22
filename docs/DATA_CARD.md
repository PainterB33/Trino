# Data Card · Trino (preliminary version)

> Status: preliminary. This version documents the data sources, filters and
> splits already applied, including the `yebela1` exclusion.

## Data sources

- **BirdSet, NES configuration** (Hugging Face, `DBD-research-group/BirdSet`,
  `data` branch, revision `806ed2cda4ddcbe6efa194ccafff930aa0e557ce`):
  focal xeno-canto recordings from the Colombia–Costa Rica region, with
  license and author per recording. Dataset license: CC-BY-NC-4.0.
  Loading details: `docs/decisions/birdset-loading.md`.
- **ESC-50** (GitHub, `karolpiczak/ESC-50`) and **MUSAN** (OpenSLR SLR17 /
  `FluidInference/musan` mirror): negatives for the `no_bird` class.

## Processing applied

- Recordings with an ND license are skipped (none in NES train) and
  recordings without an author (empty `recordist`: 185 rows, of which 184
  belong to `yebela1`).
- Leakage-free splits by author/recording group (seed 42).
- 5 s windows centered on detected events.

## `yebela1` exclusion

`yebela1` (Yellow-bellied Elaenia) had 195 recordings in the NES metadata,
but 184 have no author recorded in BirdSet. After the no-author filter only
11 remain, below `min_recordings: 80`.

Decision: **the species is left out of the album**. N = 61, not 62 as the
original unfiltered album list suggested. The project was not extended to
recover authors via the xeno-canto API. `yebela1` is listed in
`out_of_album_codes` and may be used as an informative "other bird".

## Splits

- `splits.csv` and `species_counts.csv` live in `trino-data/manifests/` and a
  copy is committed in `ml/data_manifests/`.
- Seed 42, grouped by author+place+duration (~70/15/15):
  train 11,156 / val 2,402 / test 2,373 recordings (15,931 total).
- Audit (`trino-ml audit-splits`): 0 recordings in more than one split.
- **N = 61** (album species after the album filters, `yebela1` excluded).
- No album species needed the per-recording fallback. Species that did fall
  back (all outside the album): blctan1, bucmot2, buvhum1, crfpar, flrtan1,
  grhcha1, higmot1, hofwoo1, pregrs2, rebpig1, rehbar1, runwre1, scrtan1,
  stvhum2, wegspa1, whcpar, yebela1, yeceup1.

## Figures (over the NES train metadata)

- Input recordings: 16,116
- Discarded for ND license: 0
- Discarded for missing author: 185
- Kept recordings: 15,931
- Species with data after filters: 89 (including out-of-album and expansion)

## Known limitations

- **Training-window noise (minor, partially audited):** the 5 s windows
  were built on every detected event in the source metadata, including
  events whose `event_cluster` is `-1` — rejected/other sounds such as
  low-frequency rumble, speech or noise, not necessarily the target
  species. A targeted audit of the shipped sample songs found a small
  number of affected windows and those were replaced; the same
  construction rule was used for the training windows in
  `windows.parquet`, so a similar low-rate contamination is plausible
  there but has not been quantified.
- **No retrain was needed for this model:** the downstream metrics
  (focal F1, field soundscape top-3, calibrated rejection) were
  measured on the trained model and meet the project's targets, so the
  noise was judged immaterial at this scale and for this use case.
- **Warning for future use:** this dataset should not be treated as
  fully clean. Before reusing it to train another model, for a more
  demanding task, or for any scientific purpose, each candidate
  window/recording should first be audited (e.g. bird-band energy,
  cluster-overlap scoring) to confirm the target species is actually
  present. See `docs/MODEL_CARD.md` for the model-side summary.
