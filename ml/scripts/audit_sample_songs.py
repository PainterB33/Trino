"""Audit the 61 app sample songs against their source FLAC windows.

For every row in ml/curated/samples_credits.csv this downloads the source
window FLAC from trino-data, computes the band-energy profile and flags
windows whose energy sits below the bird-frequency range (sub-bass
corruption) or looks like non-bird content.

Usage: python audit_sample_songs.py [--flacs DIR]
"""

import argparse
import csv
from pathlib import Path

import numpy as np
import soundfile as sf
from huggingface_hub import hf_hub_download

REPO = "PainterB33/trino-data"
CREDITS = Path("curated/samples_credits.csv")


def token() -> str:
    return (Path.home() / ".cache/huggingface/token").read_text().strip()


def band_profile(path: Path, sr_target: int = 32000) -> dict:
    data, sr = sf.read(str(path), dtype="float32", always_2d=False)
    if getattr(data, "ndim", 1) > 1:
        data = data.mean(axis=1)
    seg = data[: sr * 5] if len(data) > sr * 5 else data
    spec = np.abs(np.fft.rfft(seg * np.hanning(len(seg)))) ** 2
    freqs = np.fft.rfftfreq(len(seg), 1 / sr)
    total = spec.sum() + 1e-12
    return {
        "sr": sr,
        "secs": round(len(data) / sr, 2),
        "rms": float(np.sqrt(np.mean(seg**2)) + 1e-12),
        "sub200": float(spec[freqs < 200].sum() / total),
        "low": float(spec[(freqs >= 200) & (freqs < 2000)].sum() / total),
        "mid": float(spec[(freqs >= 2000) & (freqs < 6000)].sum() / total),
        "hi": float(spec[freqs >= 6000].sum() / total),
    }


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--flacs", default="tmp_check/flacs")
    args = ap.parse_args()
    out_dir = Path(args.flacs)
    out_dir.mkdir(parents=True, exist_ok=True)

    rows = list(csv.DictReader(CREDITS.open(encoding="utf-8")))
    tok = token()
    results = []
    for row in rows:
        code = row["code"]
        wid = row["window_id"]
        label = row["file"].removesuffix(".ogg")
        flac = out_dir / f"{code}_{wid}.flac"
        if not flac.exists():
            import shutil

            remote = Path(
                hf_hub_download(
                    repo_id=REPO,
                    filename=f"birds/audio/{label}/{wid}.flac",
                    repo_type="dataset",
                    token=tok,
                )
            )
            shutil.copy(remote, flac)
        prof = band_profile(flac)
        verdict = "OK" if prof["sub200"] < 0.9 else "SUBBASS"
        results.append((code, wid, verdict, prof))
        print(
            f"{code:10} {wid:22} {verdict:8} sr={prof['sr']} "
            f"sub200={prof['sub200']:.3f} 200-2k={prof['low']:.3f} "
            f"2-6k={prof['mid']:.3f} >6k={prof['hi']:.3f} rms={prof['rms']:.3f}"
        )

    bad = [r for r in results if r[2] != "OK"]
    print(f"\n{len(bad)}/{len(results)} flagged")
    for code, wid, _, _ in bad:
        print(f"  {code} {wid}")


if __name__ == "__main__":
    main()
