# How BirdSet is loaded (T0.5 decision)

Consulted on: 2026-12-16.

## What is on Hugging Face

The `DBD-research-group/BirdSet` repo (dataset, CC-BY-NC-4.0 license) has two
relevant branches:

- `main`: only contains the loading script `BirdSet.py`, `classes.py`,
  `descriptions.py` and the README. **There is no data on main.**
- `data`: the actual files (516 files). NES lives there in `NES/` (26 files).

## Why we do NOT use `datasets` or `trust_remote_code`

1. The dataset is one of the "script datasets": everything useful is inside
   `BirdSet.py`, which is executed as remote code.
2. Hugging Face itself no longer serves the dataset: it responds
   `Dataset scripts are no longer supported, but found BirdSet.py`. The
   dataset card notes that BirdSet supports `datasets<=3.6.0` and Colab ships
   `datasets==5.0.1`. The guide's plan A (datasets 2.x + trust_remote_code)
   is unviable without forcing a `datasets` downgrade in Colab, which could
   break other preinstalled packages.
3. Project rule: remote code is never executed. Downloading concrete files
   by sha is safer and more auditable than running an entire script.

## What BirdSet.py actually does (read in full before deciding)

- Base URL: `https://huggingface.co/datasets/DBD-research-group/BirdSet/resolve/data`.
- For the `NES` config (no suffixes) it downloads:
  - `NES_metadata_train.parquet`, `NES_metadata_test.parquet`,
    `NES_metadata_test_5s.parquet` (the metadata files are small: 0.17 /
    0.17 / 3.0 MB).
  - Audio in `tar.gz` shards: 13 for train (~1.07 GB each), 8 for test
    (~0.05–0.26 GB each) and 1 for test5s (1.06 GB). Total NES ≈ 16.3 GB.
- It unpacks each tar.gz into a flat folder (one `.ogg` per recording,
  32 kHz mono) and pairs each audio file with its metadata row by filename.
- Metadata columns (verified by reading `NES_metadata_train.parquet`):
  `filepath`, `start_time`, `end_time`, `low_freq`, `high_freq`, `lat`,
  `long`, `length` (duration in s), `call_type`, `sex`, `license`,
  `local_time`, `ebird_code`, `ebird_code_multilabel`,
  `ebird_code_secondary`, `quality`, `microphone`, `source`,
  `detected_events` ([start, end] pairs in s, from bambird),
  `event_cluster`, `peaks`, `recordist`, `order`, `species_group`, `genus`.
- `test_5s` is for soundscapes: in the script `ebird_code` comes out `None`
  and the multilabel labels are in `ebird_code_multilabel`. It will be used
  at T0.10.
- Revision pinned in `sources.yaml`: `806ed2cda4ddcbe6efa194ccafff930aa0e557ce`
  (head of the `data` branch on 2026-12-16).

## Decision

Plan B: direct file download with `huggingface_hub.hf_hub_download`
(revision pinned by sha), without running remote code. The
`trino-ml data fetch-birdset` command downloads the 3 metadata parquets and
the 22 audio shards into `/content/raw/birdset/NES/`; with `--smoke` it
downloads only the metadata and the first train shard (~1.1 GB). tar.gz
extraction will be done on demand by the task that needs it (T0.8), not at
download time.

`trino-ml data manifest` only needs `NES_metadata_train.parquet`
(3 MB): the manifest can be built in full even without the audio.

## `yebela1` exclusion (Thomas's decision, T0.5)

When building the manifest with the guide's filters (no ND license, no
author), `yebela1` was left with only 11 of its 195 NES recordings: 184 have
no `recordist`. Since they fall below `min_recordings: 80`, the species is
left out of the album and **N = 61** (not 62 as Annex A suggested, which
counts unfiltered recordings). The project was not extended to recover
authors via the xeno-canto API. `yebela1` moves to `out_of_album_codes` in
`species.yaml` and can serve as an informative "other bird". Full details in
`docs/DATA_CARD.md`.
