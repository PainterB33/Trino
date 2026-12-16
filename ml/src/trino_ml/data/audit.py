"""Leakage audit for splits.csv (R4 / RN-09).

Hard failures: a recording_id appearing in more than one split, and
duplicate audio files by content hash (when an audio dir is given).
Informational: authors shared across splits per species (expected for
species that fell back to per-recording splits).
"""

import hashlib
from pathlib import Path

import pandas as pd

AUDIO_SUFFIXES = {".ogg", ".flac", ".wav", ".mp3"}


def audit_splits(splits: pd.DataFrame, audio_dir: Path | None = None) -> dict:
    """Run the audit. Returns a report; `ok` is False on hard failures."""
    report: dict = {"ok": True, "errors": [], "warnings": [], "stats": {}}

    # 1. Same recording in more than one split.
    dup_recordings = splits.groupby("recording_id")["split"].nunique()
    leaked = dup_recordings[dup_recordings > 1]
    report["stats"]["recordings_in_multiple_splits"] = int(len(leaked))
    if len(leaked):
        report["ok"] = False
        report["errors"].append(
            f"{len(leaked)} recording_ids appear in more than one split "
            f"(e.g. {list(leaked.index[:5])})"
        )

    # 2. Authors shared across splits, per species (informational).
    shared = (
        splits.groupby(["ebird_code", "recordist"])["split"].nunique().reset_index(name="n_splits")
    )
    shared = shared[shared["n_splits"] > 1]
    per_species = shared.groupby("ebird_code").size().to_dict()
    report["stats"]["species_with_shared_authors"] = {
        k: int(v) for k, v in sorted(per_species.items())
    }
    report["stats"]["authors_in_multiple_splits"] = int(len(shared))

    # 3. Duplicate audio files by content hash (only with --audio-dir).
    if audio_dir is not None:
        hashes: dict[str, list[str]] = {}
        for path in sorted(audio_dir.rglob("*")):
            if path.is_file() and path.suffix.lower() in AUDIO_SUFFIXES:
                digest = hashlib.sha256()
                with path.open("rb") as fh:
                    for chunk in iter(lambda: fh.read(1 << 20), b""):
                        digest.update(chunk)
                hashes.setdefault(digest.hexdigest(), []).append(str(path))
        duplicates = {h: p for h, p in hashes.items() if len(p) > 1}
        report["stats"]["audio_files_hashed"] = sum(len(v) for v in hashes.values())
        report["stats"]["duplicate_audio_hashes"] = int(len(duplicates))
        if duplicates:
            report["ok"] = False
            report["errors"].append(f"{len(duplicates)} audio file hashes appear more than once")
    else:
        report["stats"]["audio_files_hashed"] = "skipped (no --audio-dir)"

    return report


def print_report(report: dict) -> None:
    for key, value in report["stats"].items():
        print(f"  {key}: {value}")
    for warning in report["warnings"]:
        print(f"[WARN] {warning}")
    for error in report["errors"]:
        print(f"[FAIL] {error}")
    print("audit-splits:", "OK" if report["ok"] else "FAILED")
