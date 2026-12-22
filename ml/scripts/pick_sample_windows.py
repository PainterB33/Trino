"""Re-pick app sample songs using detected-event overlap + spectral checks.

The original picker chose the train window with max RMS, which favours loud
low-frequency rumble (and occasionally speech). This script instead:

1. Scores every candidate window (windows.parquet, train split,
   redistributable license, xc_id) by how much of its 5 s span overlaps
   detected_events whose event_cluster is not -1 (the target-species
   cluster; -1 marks rejected/other sounds in the BirdSet metadata).
2. Downloads the top candidates per species and measures the fraction of
   spectral energy in the bird band (200 Hz - 8 kHz).
3. Writes picks.csv with the best window per species plus diagnostics.

Usage: python pick_sample_windows.py [--per-species 8] [--out picks.csv]
"""

import argparse
import csv
import shutil
from pathlib import Path

import numpy as np
import pandas as pd
import soundfile as sf
from huggingface_hub import hf_hub_download

from trino_ml.data.samples import is_redistributable_license

REPO = "PainterB33/trino-data"
SNAP = Path.home() / ".cache/huggingface/hub/datasets--PainterB33--trino-data"
CREDITS = Path("curated/samples_credits.csv")
WINDOW_S = 5.0
BIRD_LO, BIRD_HI = 200.0, 8000.0


def token() -> str:
    return (Path.home() / ".cache/huggingface/token").read_text().strip()


def hf_parquet(name: str) -> pd.DataFrame:
    p = hf_hub_download(repo_id=REPO, filename=name, repo_type="dataset", token=token())
    return pd.read_parquet(p)


def event_pairs(ev) -> list[tuple[float, float]]:
    if ev is None:
        return []
    try:
        return [(float(a), float(b)) for a, b in ev]
    except (TypeError, ValueError):
        return []


def cluster_ints(cl) -> list[int]:
    if cl is None:
        return []
    try:
        return [int(c) for c in np.asarray(cl).ravel()]
    except (TypeError, ValueError):
        return []


def target_overlap(start: float, events: list, clusters: list[int]) -> float:
    """Seconds of [start, start+WINDOW_S] covered by non-(-1) cluster events."""
    end = start + WINDOW_S
    covered = 0.0
    for (e0, e1), c in zip(events, clusters, strict=False):
        if c == -1:
            continue
        covered += max(0.0, min(e1, end) - max(e0, start))
    return covered


def bird_band(path: Path) -> float:
    data, sr = sf.read(str(path), dtype="float32", always_2d=False)
    if getattr(data, "ndim", 1) > 1:
        data = data.mean(axis=1)
    seg = data[: sr * 5] if len(data) > sr * 5 else data
    spec = np.abs(np.fft.rfft(seg * np.hanning(len(seg)))) ** 2
    freqs = np.fft.rfftfreq(len(seg), 1 / sr)
    total = spec.sum() + 1e-12
    return float(spec[(freqs >= BIRD_LO) & (freqs <= BIRD_HI)].sum() / total)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--per-species", type=int, default=8)
    ap.add_argument("--out", default="curated/picks.csv")
    args = ap.parse_args()

    windows = hf_parquet("birds/windows.parquet")
    manifest = hf_parquet("manifests/manifest_raw.parquet")
    meta = manifest[
        ["recording_id", "xc_id", "recordist", "license", "source", "quality"]
    ].drop_duplicates("recording_id")
    ev_map = {
        r["recording_id"]: (
            event_pairs(r["detected_events"]),
            cluster_ints(r["event_cluster"]),
        )
        for _, r in manifest.iterrows()
    }

    df = windows.merge(meta, on="recording_id", how="left")
    df = df[df["split"] == "train"]
    df = df[
        df["license"].map(is_redistributable_license)
        & df["xc_id"].notna()
        & (df["xc_id"].astype(str).str.strip() != "")
    ].copy()

    overlaps = []
    for _, row in df.iterrows():
        events, clusters = ev_map.get(row["recording_id"], ([], []))
        overlaps.append(target_overlap(float(row["start_s"]), events, clusters))
    df["target_overlap"] = overlaps

    # current picks for comparison
    current = {r["code"]: r["window_id"] for r in csv.DictReader(CREDITS.open(encoding="utf-8"))}

    cache = Path("tmp_check/cands")
    cache.mkdir(parents=True, exist_ok=True)
    tok = token()

    rows_out = []
    for label, grp in df.groupby("label"):
        # prefer quality A recordings, then target overlap, spread recordings
        grp = grp.sort_values(["target_overlap", "rms"], ascending=[False, False])
        picked = []
        seen_rec: dict[str, int] = {}
        for _, row in grp.iterrows():
            rec = row["recording_id"]
            if seen_rec.get(rec, 0) >= 2:
                continue
            seen_rec[rec] = seen_rec.get(rec, 0) + 1
            picked.append(row)
            if len(picked) >= args.per_species:
                break

        def fetch(row, label=label) -> tuple:
            wid = row["window_id"]
            local = cache / f"{label}_{wid}.flac"
            if not local.exists():
                remote = hf_hub_download(
                    repo_id=REPO,
                    filename=f"birds/audio/{label}/{wid}.flac",
                    repo_type="dataset",
                    token=tok,
                )
                shutil.copy(remote, local)
            return local, bird_band(local)

        from concurrent.futures import ThreadPoolExecutor

        with ThreadPoolExecutor(max_workers=8) as pool:
            scored = list(pool.map(fetch, picked))

        best = None
        for row, (_local, score) in zip(picked, scored, strict=True):
            wid = row["window_id"]
            cand = {
                "label": label,
                "window_id": wid,
                "recording_id": row["recording_id"],
                "xc_id": str(row["xc_id"]).strip(),
                "start_s": row["start_s"],
                "rms": row["rms"],
                "overlap": row["target_overlap"],
                "bird_band": score,
                "quality": row.get("quality"),
            }
            if best is None or (score, cand["overlap"]) > (
                best["bird_band"],
                best["overlap"],
            ):
                best = cand
        cur = current.get(label)
        flag = "KEEP" if cur == best["window_id"] else "SWITCH"
        best["current_window"] = cur
        best["action"] = flag
        rows_out.append(best)
        print(
            f"{label:10} {flag:6} best={best['window_id']} "
            f"band={best['bird_band']:.3f} ovl={best['overlap']:.1f} "
            f"(was {cur})"
        )

    out = Path(args.out)
    with out.open("w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=list(rows_out[0].keys()))
        w.writeheader()
        w.writerows(rows_out)
    print(f"\nwrote {out}")


if __name__ == "__main__":
    main()
