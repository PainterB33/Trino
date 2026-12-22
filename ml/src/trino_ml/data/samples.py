"""Sample songs for the app.

Picks the highest-energy training window per album species from the
compact dataset, encodes it as a small Ogg Vorbis file (~64 kbps, 5 s)
and uploads `samples.zip` + `samples_credits.csv` to `trino-data/samples/`.

Only train-split windows are used (never val/test) and only recordings
whose license allows redistribution (CC BY, BY-SA, BY-NC, BY-NC-SA or
CC0/public domain; never ND).
"""

import re
import zipfile
from pathlib import Path

import pandas as pd
import soundfile as sf
from huggingface_hub import hf_hub_download

from trino_ml import paths, store
from trino_ml.config import SpeciesConfig
from trino_ml.settings import Settings

SAMPLE_RATE = 32000
SMOKE_SPECIES = 5
OGG_SUBTYPE = "VORBIS"

_CREDIT_COLS = ["recording_id", "xc_id", "recordist", "license", "source"]


def is_redistributable_license(license_str: object) -> bool:
    """True if the license allows redistribution (never ND, never empty)."""
    if not isinstance(license_str, str) or not license_str.strip():
        return False
    tokens = set(re.split(r"[/\-_\s.]+", license_str.lower()))
    if "nd" in tokens:
        return False
    return bool({"by", "publicdomain", "zero", "cc0"} & tokens)


def license_label(license_str: object) -> str:
    """Human-readable license for credits, e.g. 'CC BY-NC-SA 4.0'."""
    if not isinstance(license_str, str) or not license_str.strip():
        return ""
    text = license_str.strip()
    match = re.search(r"/licenses/([a-z\-]+)/([\d.]+)/?$", text.lower())
    if match:
        slug, version = match.groups()
        return f"CC {slug.upper()} {version}"
    if "publicdomain/zero" in text.lower() or "cc0" in text.lower():
        return "CC0 1.0"
    return text


def _hf_parquet(settings: Settings, filename: str) -> pd.DataFrame:
    return pd.read_parquet(_hf_file(settings, filename))


def _hf_file(settings: Settings, filename: str) -> Path:
    repo = settings.hf_data_repo
    if not repo:
        raise ValueError("HF_DATA_REPO is not defined")
    return Path(
        hf_hub_download(
            repo_id=repo, filename=filename, repo_type="dataset", token=settings.hf_token
        )
    )


def select_samples(
    windows: pd.DataFrame,
    manifest: pd.DataFrame,
    album_codes: list[str],
) -> pd.DataFrame:
    """One row per species: the train-split window with the highest RMS
    whose recording has a redistributable license and an xc_id."""
    meta = manifest[_CREDIT_COLS].drop_duplicates("recording_id")
    df = windows.merge(meta, on="recording_id", how="left")
    df = df[(df["split"] == "train") & df["label"].isin(album_codes)]
    if df.empty:
        return df
    df = df[
        df["license"].map(is_redistributable_license)
        & df["xc_id"].notna()
        & (df["xc_id"].astype(str).str.strip() != "")
    ]
    if df.empty:
        return df
    idx = df.groupby("label")["rms"].idxmax()
    return df.loc[idx].sort_values("label").reset_index(drop=True)


def _encode_ogg(flac_path: Path, out_path: Path) -> None:
    data, file_sr = sf.read(str(flac_path), dtype="float32", always_2d=False)
    if file_sr != SAMPLE_RATE:
        raise ValueError(f"{flac_path} has {file_sr} Hz, expected {SAMPLE_RATE} Hz")
    if getattr(data, "ndim", 1) > 1:
        data = data.mean(axis=1)
    sf.write(str(out_path), data, SAMPLE_RATE, format="OGG", subtype=OGG_SUBTYPE)


def _credits_row(row: pd.Series) -> dict:
    xc_id = str(row["xc_id"]).strip()
    return {
        "code": row["label"],
        "file": f"{row['label']}.ogg",
        "author": row["recordist"],
        "license": license_label(row["license"]),
        "url": f"https://xeno-canto.org/{xc_id}",
        "xc_id": xc_id,
        "recording_id": row["recording_id"],
        "window_id": row["window_id"],
        "start_s": row["start_s"],
        "rms": row["rms"],
    }


def run_samples(
    settings: Settings,
    species: SpeciesConfig,
    smoke: bool = False,
    force: bool = False,
) -> dict:
    """Build samples.zip and samples_credits.csv and upload to trino-data."""
    data_repo = settings.hf_data_repo
    if not data_repo:
        raise ValueError("HF_DATA_REPO is not defined")
    if (
        not smoke
        and not force
        and store.file_exists(data_repo, "samples/samples.zip", "dataset", settings)
    ):
        print(f"samples/ already exists in {data_repo}; nothing to do.")
        print("(use --force to rebuild)")
        return {"skipped": True}

    if not store.file_exists(data_repo, "birds/windows.parquet", "dataset", settings):
        raise RuntimeError(
            "birds/windows.parquet not found in trino-data; run 'trino-ml data windows' first."
        )

    windows = _hf_parquet(settings, "birds/windows.parquet")
    manifest = _hf_parquet(settings, "manifests/manifest_raw.parquet")

    codes = sorted(species.effective_codes)
    if smoke:
        codes = codes[:SMOKE_SPECIES]
    chosen = select_samples(windows, manifest, codes)
    missing = sorted(set(codes) - set(chosen["label"])) if not chosen.empty else codes
    if missing:
        raise RuntimeError(
            f"No usable train window for {len(missing)} species "
            f"(e.g. {missing[:5]}); check windows.parquet and licenses."
        )
    print(f"Selected {len(chosen)} sample windows ({len(codes)} species, smoke={smoke})")

    out_dir = paths.compact_dir() / ("samples_smoke" if smoke else "samples")
    out_dir.mkdir(parents=True, exist_ok=True)

    credits = []
    total_bytes = 0
    for _, row in chosen.iterrows():
        label = row["label"]
        flac = _hf_file(settings, f"birds/audio/{label}/{row['window_id']}.flac")
        ogg_path = out_dir / f"{label}.ogg"
        _encode_ogg(flac, ogg_path)
        total_bytes += ogg_path.stat().st_size
        credits.append(_credits_row(row))
        print(
            f"  {label}: {row['window_id']} rms={row['rms']:.4f} "
            f"license={license_label(row['license'])} -> {ogg_path.name}"
        )

    credits_df = pd.DataFrame(credits)
    csv_path = out_dir / "samples_credits.csv"
    credits_df.to_csv(csv_path, index=False)

    zip_path = out_dir / "samples.zip"
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as zf:
        for code in chosen["label"]:
            zf.write(out_dir / f"{code}.ogg", arcname=f"{code}.ogg")

    print(
        f"samples.zip: {zip_path.stat().st_size / 1e6:.2f} MB, "
        f"{len(chosen)} Ogg files, audio {total_bytes / 1e6:.2f} MB"
    )

    if smoke:
        print("Smoke run: files kept local, nothing uploaded.")
        return {"smoke": True, "species": len(chosen), "zip": str(zip_path)}

    store.upload_files(
        [(zip_path, "samples/samples.zip"), (csv_path, "samples/samples_credits.csv")],
        data_repo,
        "dataset",
        settings,
        commit_message="data: add species sample songs",
    )
    print(f"Uploaded: {data_repo}/samples/samples.zip and samples_credits.csv")
    return {"species": len(chosen), "zip": str(zip_path)}
