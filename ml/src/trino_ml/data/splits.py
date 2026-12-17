"""Leakage-free split assignment (R4): ~70% train / 15% val / 15% test,
seeded, grouped by author+place+duration when possible."""

import hashlib
import random
from pathlib import Path

import pandas as pd

from trino_ml import store
from trino_ml.config import MergeRule, SpeciesConfig
from trino_ml.settings import Settings

SPLIT_NAMES = ("train", "val", "test")
TARGET = {"train": 0.70, "val": 0.15, "test": 0.15}
MIN_SPLIT_RECORDINGS = 8
SEED = 42


class SpeciesMismatchError(Exception):
    """The species eligible under RN-01 do not match species.yaml."""


def apply_merge(df: pd.DataFrame, merge: list[MergeRule]) -> pd.DataFrame:
    """Relabel recordings of dropped codes to their keep code."""
    out = df.copy()
    for rule in merge:
        mask = out["ebird_code"].isin(rule.drop)
        out.loc[mask, "ebird_code"] = rule.keep
    return out


def author_group_id(row: pd.Series) -> str:
    """Recordings with the same author, place and duration are one group
    (BirdSet metadata has no date column, so date cannot be used)."""
    key = f"{row['recordist']}|{row['lat']:.3f}|{row['lon']:.3f}|{row['duration_s']:.1f}"
    return hashlib.sha1(key.encode("utf-8")).hexdigest()[:12]


def _assign_units(unit_sizes: dict[str, int], seed: int) -> dict[str, str]:
    """Assign each unit to the split with the largest remaining deficit."""
    total = sum(unit_sizes.values())
    units = list(unit_sizes)
    random.Random(seed).shuffle(units)
    assignment: dict[str, str] = {}
    counts = dict.fromkeys(SPLIT_NAMES, 0)
    for unit in units:
        size = unit_sizes[unit]
        # need = target - current; ties prefer the earlier split (train > val > test)
        split = max(
            SPLIT_NAMES,
            key=lambda s: (TARGET[s] * total - counts[s], -SPLIT_NAMES.index(s)),
        )
        assignment[unit] = split
        counts[split] += size
    return assignment


def _split_sizes(assignment: dict[str, str], unit_sizes: dict[str, int]) -> dict[str, int]:
    sizes = dict.fromkeys(SPLIT_NAMES, 0)
    for unit, split in assignment.items():
        sizes[split] += unit_sizes[unit]
    return sizes


def _split_species(df: pd.DataFrame, seed: int) -> tuple[pd.Series, pd.Series, str | None]:
    """Assign a split and group_id to every row of one species.

    Returns (split per row, group_id per row, fallback_note or None).
    """
    code = df["ebird_code"].iloc[0]
    work = df.copy()
    work["_unit"] = work.apply(author_group_id, axis=1)

    unit_sizes = work.groupby("_unit").size().to_dict()
    assignment = _assign_units(unit_sizes, seed)
    sizes = _split_sizes(assignment, unit_sizes)

    note = None
    if sizes["val"] < MIN_SPLIT_RECORDINGS or sizes["test"] < MIN_SPLIT_RECORDINGS:
        note = (
            f"{code}: author grouping cannot reach >={MIN_SPLIT_RECORDINGS} "
            f"recordings in val/test (val={sizes['val']}, test={sizes['test']}); "
            "split by recording"
        )
        unit_sizes = {rid: 1 for rid in work["recording_id"]}
        assignment = _assign_units(unit_sizes, seed)
        work["_unit"] = work["recording_id"]

    work["group_id"] = work["_unit"]
    work["split"] = work["_unit"].map(assignment)
    return work["split"], work["group_id"], note


def make_splits(
    manifest: pd.DataFrame,
    merge: list[MergeRule],
    min_recordings: int,
    album_codes: set[str],
    seed: int = SEED,
) -> tuple[pd.DataFrame, pd.DataFrame, dict]:
    """Build splits.csv content and updated species counts.

    Returns (splits_df, counts_df, report).
    """
    df = apply_merge(manifest, merge)

    counts = (
        df.groupby("ebird_code")
        .agg(
            n_recordings=("recording_id", "size"),
            n_recordists=("recordist", "nunique"),
        )
        .reset_index()
    )
    eligible = set(counts.loc[counts["n_recordings"] >= min_recordings, "ebird_code"])
    expected = set(album_codes)
    if eligible != expected:
        raise SpeciesMismatchError(
            f"RN-01 mismatch: only_eligible={sorted(eligible - expected)} "
            f"only_expected={sorted(expected - eligible)}"
        )

    counts["in_album"] = counts["ebird_code"].isin(album_codes)

    pieces = []
    notes: list[str] = []
    for _, group in df.groupby("ebird_code", sort=True):
        sub = group.copy()
        sub["split"], sub["group_id"], note = _split_species(sub, seed=seed)
        if note:
            notes.append(note)
        pieces.append(sub)

    splits = pd.concat(pieces, ignore_index=True)
    out = splits[["recording_id", "ebird_code", "recordist", "group_id", "split"]].copy()
    out = out.sort_values(["ebird_code", "recording_id"]).reset_index(drop=True)

    report = {
        "n_species_in_album": int(counts["in_album"].sum()),
        "fallback_species": notes,
        "rows": int(len(out)),
        "splits": {k: int(v) for k, v in out["split"].value_counts().items()},
    }
    return out, counts.sort_values("ebird_code").reset_index(drop=True), report


def run_splits(
    settings: Settings,
    species: SpeciesConfig,
    manifests_dir: Path,
    force: bool = False,
) -> dict:
    """Download the manifest, build splits, upload and audit."""
    from huggingface_hub import hf_hub_download

    from trino_ml.data import audit as audit_mod

    data_repo = settings.hf_data_repo
    if not data_repo:
        raise ValueError("HF_DATA_REPO is not defined")
    manifest_path = hf_hub_download(
        repo_id=data_repo,
        filename="manifests/manifest_raw.parquet",
        repo_type="dataset",
        token=settings.hf_token,
    )
    manifest = pd.read_parquet(manifest_path)

    splits_df, counts_df, report = make_splits(
        manifest,
        merge=species.merge,
        min_recordings=species.min_recordings,
        album_codes=set(species.effective_codes),
    )

    manifests_dir.mkdir(parents=True, exist_ok=True)
    splits_path = manifests_dir / "splits.csv"
    counts_path = manifests_dir / "species_counts.csv"
    splits_df.to_csv(splits_path, index=False)
    counts_df.to_csv(counts_path, index=False)

    uploads = [
        (splits_path, "manifests/splits.csv"),
        (counts_path, "manifests/species_counts.csv"),
    ]
    if not force and all(store.file_exists(data_repo, p, "dataset", settings) for _, p in uploads):
        print(
            "splits.csv and species_counts.csv already exist in "
            f"{data_repo}; upload skipped (use --force to redo)."
        )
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
            print(f"Uploaded: {data_repo}/{path_in_repo}")

    audit = audit_mod.audit_splits(splits_df)
    audit_mod.print_report(audit)
    if not audit["ok"]:
        raise RuntimeError("split audit failed; see errors above")

    print(f"N (species in album): {report['n_species_in_album']}")
    print(f"Rows: {report['rows']}; splits: {report['splits']}")
    for note in report["fallback_species"]:
        print(f"[fallback] {note}")
    return report
