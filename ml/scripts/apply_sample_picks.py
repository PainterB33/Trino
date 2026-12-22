"""Apply curated/picks.csv: encode new sample Oggs and rebuild credits.

Reads the per-species winning window from picks.csv, encodes the cached
FLAC (tmp_check/cands/) to the app's samples/ assets as Ogg Vorbis and
rewrites ml/curated/samples_credits.csv with the new xeno-canto credits.

Usage: python apply_sample_picks.py
"""

import csv
import shutil
import zipfile
from pathlib import Path

import pandas as pd
from huggingface_hub import hf_hub_download

from trino_ml.data.samples import _encode_ogg, license_label

REPO = "PainterB33/trino-data"
ROOT = Path(__file__).resolve().parents[2]
PICKS = ROOT / "ml" / "curated" / "picks.csv"
CREDITS = ROOT / "ml" / "curated" / "samples_credits.csv"
SAMPLES_DIR = ROOT / "app" / "app" / "src" / "main" / "assets" / "species" / "samples"
CAND_DIR = ROOT / "ml" / "tmp_check" / "cands"
ZIP_OUT = ROOT / "ml" / "tmp_check" / "samples" / "samples.zip"


def token() -> str:
    return (Path.home() / ".cache/huggingface/token").read_text().strip()


def manifest_meta() -> dict:
    p = hf_hub_download(
        repo_id=REPO,
        filename="manifests/manifest_raw.parquet",
        repo_type="dataset",
        token=token(),
    )
    m = pd.read_parquet(p)
    return {
        r["recording_id"]: (r["recordist"], r["license"])
        for _, r in m.drop_duplicates("recording_id").iterrows()
    }


def main() -> None:
    picks = list(csv.DictReader(PICKS.open(encoding="utf-8")))
    meta = manifest_meta()
    SAMPLES_DIR.mkdir(parents=True, exist_ok=True)
    ZIP_OUT.parent.mkdir(parents=True, exist_ok=True)

    credits = []
    for row in picks:
        code = row["label"]
        wid = row["window_id"]
        flac = CAND_DIR / f"{code}_{wid}.flac"
        if not flac.exists():
            # sthwoo1 kept its old window; fall back to the HF copy
            remote = hf_hub_download(
                repo_id=REPO,
                filename=f"birds/audio/{code}/{wid}.flac",
                repo_type="dataset",
                token=token(),
            )
            shutil.copy(remote, flac)
        ogg = SAMPLES_DIR / f"{code}.ogg"
        _encode_ogg(flac, ogg)

        recordist, license_str = meta[row["recording_id"]]
        xc_id = str(row["xc_id"]).strip()
        credits.append(
            {
                "code": code,
                "file": f"{code}.ogg",
                "author": recordist,
                "license": license_label(license_str),
                "url": f"https://xeno-canto.org/{xc_id}",
                "xc_id": xc_id,
                "recording_id": row["recording_id"],
                "window_id": wid,
                "start_s": row["start_s"],
                "rms": row["rms"],
            }
        )
        print(f"  {code}: {wid} -> {ogg.name} ({ogg.stat().st_size} B)")

    credits.sort(key=lambda r: r["code"])
    with CREDITS.open("w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=list(credits[0].keys()))
        w.writeheader()
        w.writerows(credits)

    with zipfile.ZipFile(ZIP_OUT, "w", zipfile.ZIP_DEFLATED) as zf:
        for c in credits:
            zf.write(SAMPLES_DIR / c["file"], c["file"])
        zf.write(CREDITS, "samples_credits.csv")
    shutil.copy(CREDITS, ZIP_OUT.parent / "samples_credits.csv")
    print(f"wrote {CREDITS} and {ZIP_OUT}")


if __name__ == "__main__":
    main()
