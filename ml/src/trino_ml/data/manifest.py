"""Construye manifest_raw.parquet y species_counts.csv desde la metadata de
BirdSet NES y los sube a trino-data/manifests/."""

import re
from pathlib import Path

import pandas as pd

from trino_ml import store
from trino_ml.settings import Settings

METADATA_TRAIN = "NES/NES_metadata_train.parquet"


def is_nd_license(license_str: object) -> bool:
    """True si la licencia Creative Commons es NoDerivatives (ND)."""
    if not isinstance(license_str, str) or not license_str.strip():
        return False
    tokens = re.split(r"[/\-]", license_str.lower())
    return "nd" in tokens


def _xc_id(filepath: object) -> str | None:
    if not isinstance(filepath, str):
        return None
    match = re.search(r"(\d+)", Path(filepath).stem)
    return match.group(1) if match else None


def _as_list(value: object) -> list | None:
    if value is None:
        return None
    if isinstance(value, str):
        return [value]
    try:
        return [str(v) for v in value]
    except TypeError:
        return [str(value)]


def _as_pairs(value: object) -> list | None:
    """detected_events: lista de [inicio, fin] en segundos, o None."""
    if value is None:
        return None
    pairs = []
    for event in value:
        start, end = float(event[0]), float(event[1])
        pairs.append([start, end])
    return pairs


def _as_ints(value: object) -> list | None:
    if value is None:
        return None
    return [int(v) for v in value]


def build_manifest(df: pd.DataFrame) -> tuple[pd.DataFrame, pd.DataFrame, dict]:
    """Filtra y proyecta la metadata cruda. Devuelve (manifest, counts, stats)."""
    work = df.copy()
    work["_nd"] = work["license"].map(is_nd_license)
    work["_no_author"] = work["recordist"].isna() | (
        work["recordist"].astype(str).str.strip() == ""
    )

    discarded_nd = int(work["_nd"].sum())
    discarded_no_author = int((work["_no_author"] & ~work["_nd"]).sum())
    kept = work[~work["_nd"] & ~work["_no_author"]].copy()

    manifest = pd.DataFrame(
        {
            "recording_id": kept["filepath"],
            "xc_id": kept["filepath"].map(_xc_id),
            "ebird_code": kept["ebird_code"],
            "ebird_codes_secondary": kept["ebird_code_secondary"].map(_as_list),
            "recordist": kept["recordist"],
            "license": kept["license"],
            "source": kept["source"],
            "lat": kept["lat"],
            "lon": kept["long"],
            "duration_s": kept["length"].astype(float),
            "detected_events": kept["detected_events"].map(_as_pairs),
            "event_cluster": kept["event_cluster"].map(_as_ints),
            "call_type": kept["call_type"],
            "quality": kept["quality"],
        }
    )

    counts = (
        manifest.groupby("ebird_code")
        .agg(
            n_recordings=("recording_id", "size"),
            n_recordists=("recordist", "nunique"),
            licenses=("license", lambda s: "|".join(sorted(set(s.dropna().astype(str))))),
        )
        .reset_index()
        .sort_values("ebird_code")
    )

    stats = {
        "input_rows": int(len(df)),
        "discarded_nd": discarded_nd,
        "discarded_no_author": discarded_no_author,
        "kept_rows": int(len(manifest)),
        "n_species": int(counts.shape[0]),
    }
    return manifest, counts, stats


def run_manifest(
    settings: Settings,
    raw_dir: Path,
    min_recordings: int,
    force: bool = False,
) -> dict:
    """Lee la metadata de BirdSet, construye los archivos y los sube a HF."""
    metadata_path = raw_dir / "birdset" / METADATA_TRAIN
    if not metadata_path.exists():
        raise FileNotFoundError(
            f"No existe {metadata_path}; ejecuta antes 'trino-ml data fetch-birdset'."
        )
    df = pd.read_parquet(metadata_path)
    manifest, counts, stats = build_manifest(df)

    out_dir = raw_dir / "manifests"
    out_dir.mkdir(parents=True, exist_ok=True)
    manifest_path = out_dir / "manifest_raw.parquet"
    counts_path = out_dir / "species_counts.csv"
    manifest.to_parquet(manifest_path, index=False)
    counts.to_csv(counts_path, index=False)

    data_repo = settings.hf_data_repo
    if not data_repo:
        raise ValueError("HF_DATA_REPO no está definido")
    uploads = [
        (manifest_path, "manifests/manifest_raw.parquet"),
        (counts_path, "manifests/species_counts.csv"),
    ]
    existing = [
        path_in_repo
        for _, path_in_repo in uploads
        if store.file_exists(data_repo, path_in_repo, "dataset", settings)
    ]
    if existing and not force:
        print(f"Ya existe en {data_repo}: {', '.join(existing)}. Se omite la subida.")
        print("(usa --force para volver a subir)")
    else:
        for local, path_in_repo in uploads:
            store.upload_file(
                local,
                data_repo,
                path_in_repo,
                "dataset",
                settings,
                commit_message=f"data: update {path_in_repo}",
            )
            print(f"Subido: {data_repo}/{path_in_repo}")

    eligible = counts[counts["n_recordings"] >= min_recordings]
    print(
        f"Filas: {stats['input_rows']} -> {stats['kept_rows']} "
        f"(descartadas ND={stats['discarded_nd']}, sin autor={stats['discarded_no_author']})"
    )
    print(f"Especies con datos: {stats['n_species']}")
    print(f"Especies con >={min_recordings} grabaciones: {len(eligible)}")
    for _, row in eligible.iterrows():
        print(
            f"  {row['ebird_code']}: {row['n_recordings']} grabaciones, "
            f"{row['n_recordists']} autores"
        )
    return stats
