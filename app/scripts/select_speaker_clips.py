#!/usr/bin/env python3
"""Select the 30 speaker-test clips a priori (before any results are seen).

Reads ``windows.parquet`` from the local trino-data checkout and writes
``docs/evidence/speaker_clips.csv``. Selection rule (fixed, no peeking at
model outputs):

- split == "test" (held out from training/validation by construction)
- no secondary eBird codes (single-species windows only)
- 30 species chosen by ``random.Random(20250117).sample`` over the sorted
  species list
- per species, the test window with the highest RMS (loud enough to be
  reproduced by a laptop speaker at normal volume)

Run from the repo root with the ml venv::

    ../ml/.venv/Scripts/python app/scripts/select_speaker_clips.py
"""

import csv
import random
import sys
from pathlib import Path

import pandas as pd

REPO_ROOT = Path(__file__).resolve().parents[2]
WINDOWS_PARQUET = REPO_ROOT.parent / "trino-data" / "birds" / "windows.parquet"
OUT_CSV = REPO_ROOT / "docs" / "evidence" / "speaker_clips.csv"
N_CLIPS = 30
SEED = 20250117


def main() -> int:
    if not WINDOWS_PARQUET.is_file():
        print(f"missing {WINDOWS_PARQUET}", file=sys.stderr)
        return 1
    df = pd.read_parquet(WINDOWS_PARQUET)
    test = df[(df["split"] == "test") & df["ebird_codes_secondary"].isna()]
    species = sorted(test["label"].unique().tolist())
    chosen = random.Random(SEED).sample(species, N_CLIPS)

    rows = []
    for i, label in enumerate(chosen, start=1):
        pool = test[test["label"] == label]
        best = pool.loc[pool["rms"].idxmax()]
        rows.append(
            {
                "clip_id": f"S{i:02d}",
                "window_id": best["window_id"],
                "recording_id": best["recording_id"],
                "expected_species_code": label,
                "audio_path": f"birds/audio/{label}/{best['window_id']}.flac",
                "rms": round(float(best["rms"]), 5),
            }
        )

    OUT_CSV.parent.mkdir(parents=True, exist_ok=True)
    with OUT_CSV.open("w", newline="", encoding="utf-8") as fh:
        writer = csv.DictWriter(fh, fieldnames=list(rows[0].keys()))
        writer.writeheader()
        writer.writerows(rows)
    print(f"wrote {len(rows)} clips to {OUT_CSV}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
