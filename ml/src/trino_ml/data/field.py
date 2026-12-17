"""Field soundscape segments (R4): BirdSet NES test_5s positive segments.

`test_5s` is one tar.gz shard of 5 s soundscape .ogg files; its metadata
parquet already has one row per segment with multilabel eBird codes. We keep
only segments with at least one album species, store them as FLAC under
trino-data/field/audio/, and write segments.parquet + field_support.csv.

Field data is for evaluation only (RN-09, RNF-003): it is never used for
training or tuning. Species with >= FIELD_EVALUABLE_MIN positive segments are
evaluable in the field. Budget: field <= 0.3 GB in trino-data/field/.
"""

import io
import json
import tarfile
from collections import defaultdict
from pathlib import Path

import numpy as np
import pandas as pd
import soundfile as sf
from huggingface_hub.hf_api import RepoFile

from trino_ml import store
from trino_ml.data.birdset import fetch_field
from trino_ml.data.negatives import _RowWriter, resample_to_32k
from trino_ml.data.windows import (
    AUDIO_SUFFIXES,
    EST_BYTES_PER_WINDOW,
    SAMPLE_RATE,
    WINDOW_S,
    allocate_caps,
    member_names,
    rms,
)
from trino_ml.settings import Settings

SMOKE_MAX_SEGMENTS = 200
FIELD_EVALUABLE_MIN = 10
BUDGET_SAFETY = 0.98  # reselect with this margin when the real size overflows


def load_field_metadata(parquet_path: Path) -> pd.DataFrame:
    """test_5s metadata: one row per 5 s segment, index = filepath."""
    df = pd.read_parquet(parquet_path).rename_axis("filepath").reset_index()
    if df["filepath"].duplicated().any():
        raise RuntimeError("test_5s metadata has duplicate filepaths")
    return df


def _code_list(codes) -> list[str]:
    if codes is None:
        return []
    return sorted({str(c) for c in codes})


def positive_segments(meta: pd.DataFrame, album_codes: list[str]) -> pd.DataFrame:
    """Segments with >=1 album species; labels = album codes only."""
    album = set(album_codes)
    rows = []
    for filepath, codes in zip(meta["filepath"], meta["ebird_code_multilabel"], strict=True):
        labels = [c for c in _code_list(codes) if c in album]
        if labels:
            rows.append(
                {
                    "segment_id": Path(filepath).stem,
                    "source_file": filepath,
                    "labels": labels,
                }
            )
    df = pd.DataFrame(rows)
    if df.empty:
        raise RuntimeError("No test_5s segment has an album species; check the metadata.")
    if df["segment_id"].duplicated().any():
        raise RuntimeError("test_5s segment_ids are not unique")
    return df.reset_index(drop=True)


def _by_label(pos: pd.DataFrame) -> dict[str, list[str]]:
    """label -> sorted segment_ids (deterministic order)."""
    mapping: dict[str, list[str]] = defaultdict(list)
    for segment_id, labels in zip(pos["segment_id"], pos["labels"], strict=True):
        for label in labels:
            mapping[label].append(segment_id)
    return {label: sorted(ids) for label, ids in mapping.items()}


def select_segments(pos: pd.DataFrame, budget_segments: int) -> set[str]:
    """Pick <= budget_segments keeping per-species proportional quotas.

    Each species keeps up to its allocate_caps quota, chosen as evenly spaced
    segment_ids (spreads across soundscapes). The union of per-species picks
    is at most the sum of the caps, i.e. <= budget_segments.
    """
    by_label = _by_label(pos)
    caps = allocate_caps({label: len(ids) for label, ids in by_label.items()}, budget_segments)
    selected: set[str] = set()
    for label in sorted(caps):
        ids = by_label[label]
        cap = caps[label]
        if cap >= len(ids):
            selected.update(ids)
            continue
        if cap <= 0:
            continue
        idx = np.unique(np.linspace(0, len(ids) - 1, cap).round().astype(int))
        selected.update(ids[i] for i in idx)
    return selected


def field_support(df: pd.DataFrame) -> pd.DataFrame:
    """Positive segments per species in the final field set."""
    support = (
        df.explode("labels")["labels"]
        .value_counts()
        .rename_axis("ebird_code")
        .reset_index(name="segments")
    )
    return support.sort_values(["segments", "ebird_code"], ascending=[False, True]).reset_index(
        drop=True
    )


def process_field(
    shard: Path,
    pos: pd.DataFrame,
    out_dir: Path,
    writer: _RowWriter,
    smoke: bool = False,
) -> int:
    """Decode wanted test_5s members to FLAC. Returns files written."""
    wanted = set(pos["source_file"])
    wanted_names = {Path(name).name for name in wanted}
    meta_by_stem = pos.set_index("segment_id")
    audio_dir = out_dir / "audio"
    audio_dir.mkdir(parents=True, exist_ok=True)
    existing = {f.stem for f in audio_dir.glob("*.flac")}

    written = 0
    members_seen = 0
    kept = 0
    with tarfile.open(shard, "r:gz") as tar:
        for member in tar:
            members_seen += 1
            if members_seen % 2000 == 0:
                print(
                    f"  field scan: {members_seen} members, {kept} wanted, at {member.name[-60:]}",
                    flush=True,
                )
            if not member.isfile():
                continue
            name = Path(member.name).name
            if Path(name).suffix.lower() not in AUDIO_SUFFIXES or name not in wanted_names:
                continue
            segment_id = Path(name).stem
            source_key = f"field:{name}"
            if source_key in writer.done:
                continue
            if smoke and written >= SMOKE_MAX_SEGMENTS:
                break
            extracted = tar.extractfile(member)
            if extracted is None:
                writer.mark_done(source_key)
                continue
            try:
                audio, sr = sf.read(io.BytesIO(extracted.read()), dtype="float32", always_2d=False)
            except Exception:
                writer.mark_done(source_key)
                continue
            if audio.ndim > 1:
                audio = audio.mean(axis=1)
            audio = resample_to_32k(audio.astype(np.float32), sr)
            n = int(WINDOW_S * SAMPLE_RATE)
            if len(audio) < n * 0.5:
                writer.mark_done(source_key)
                continue
            segment = audio[:n]
            if len(segment) < n:
                padded = np.zeros(n, dtype=np.float32)
                padded[: len(segment)] = segment
                segment = padded
            if segment_id in existing:
                writer.mark_done(source_key)
                continue
            sf.write(
                str(audio_dir / f"{segment_id}.flac"),
                segment,
                SAMPLE_RATE,
                format="FLAC",
                subtype="PCM_16",
            )
            meta = meta_by_stem.loc[segment_id]
            writer.write_row(
                {
                    "segment_id": segment_id,
                    "source_file": meta["source_file"],
                    "start_s": 0.0,
                    "end_s": WINDOW_S,
                    "labels": list(meta["labels"]),
                    "rms": rms(segment),
                    "source": "birdset_test5s",
                }
            )
            writer.mark_done(source_key)
            written += 1
            kept += 1
            if written % 200 == 0:
                print(f"  field progress: {written} segments written", flush=True)
    return written


def _all_rows(out_dir: Path) -> pd.DataFrame:
    rows_path = out_dir / "segments_rows.jsonl"
    rows = []
    if rows_path.exists():
        for line in rows_path.read_text(encoding="utf-8").splitlines():
            if line.strip():
                rows.append(json.loads(line))
    if not rows:
        raise RuntimeError("No field segments were produced; check the test_5s shard.")
    return pd.DataFrame(rows).drop_duplicates("segment_id").reset_index(drop=True)


def _enforce_budget(
    df: pd.DataFrame, pos: pd.DataFrame, out_dir: Path, max_bytes: int
) -> pd.DataFrame:
    """Reselect with a smaller segment budget until the FLACs fit.

    Selection is deterministic per budget, so shrinking the budget and
    diffing against the current set keeps per-species proportions balanced.
    """
    audio_dir = out_dir / "audio"
    on_disk = {f.stem for f in audio_dir.glob("*.flac")}
    df = df[df["segment_id"].isin(on_disk)].reset_index(drop=True)

    def total() -> int:
        return sum(f.stat().st_size for f in audio_dir.rglob("*.flac"))

    while total() > max_bytes and not df.empty:
        affordable = int(len(df) * max_bytes / total() * BUDGET_SAFETY)
        keep_ids = select_segments(pos, max(1, affordable))
        drop = df[~df["segment_id"].isin(keep_ids)]
        if drop.empty:
            break
        for segment_id in drop["segment_id"]:
            (audio_dir / f"{segment_id}.flac").unlink(missing_ok=True)
        df = df[df["segment_id"].isin(keep_ids)].reset_index(drop=True)
        print(f"Budget trim: kept {len(df)} segments, {total() / 1e9:.2f} GB")
    return df


def _write_outputs(df: pd.DataFrame, out_dir: Path) -> tuple[pd.DataFrame, pd.DataFrame]:
    """Write segments.parquet + field_support.csv; return (df, support)."""
    kept_ids = set(df["segment_id"])
    for f in (out_dir / "audio").rglob("*.flac"):
        if f.stem not in kept_ids:
            f.unlink()

    out = df[["segment_id", "source_file", "start_s", "end_s", "labels", "rms", "source"]].copy()
    out = out.sort_values("segment_id").reset_index(drop=True)
    out.to_parquet(out_dir / "segments.parquet", index=False)

    support = field_support(out)
    support.to_csv(out_dir / "field_support.csv", index=False)
    return out, support


def run_field(
    settings: Settings,
    raw_dir: Path,
    compact_dir: Path,
    max_gb: float = 0.3,
    smoke: bool = False,
    force: bool = False,
) -> dict:
    """Build field soundscape segments and upload to trino-data/field/."""
    from trino_ml.config import load_configs

    out_dir = compact_dir / ("field_smoke" if smoke else "field")
    out_dir.mkdir(parents=True, exist_ok=True)

    data_repo = settings.hf_data_repo
    done_remote = False
    parquet_remote = (
        data_repo
        and not smoke
        and not force
        and store.file_exists(data_repo, "field/segments.parquet", "dataset", settings)
    )
    if parquet_remote:
        try:
            n_remote = sum(
                1
                for item in store.api_for(settings).list_repo_tree(
                    data_repo,
                    path_in_repo="field/audio",
                    repo_type="dataset",
                    recursive=True,
                )
                if isinstance(item, RepoFile)
            )
            from huggingface_hub import hf_hub_download

            pq = hf_hub_download(
                repo_id=data_repo,
                filename="field/segments.parquet",
                repo_type="dataset",
                token=settings.hf_token,
            )
            expected = len(pd.read_parquet(pq))
            done_remote = n_remote == expected and expected > 0
            if not done_remote:
                print(
                    f"field/ is incomplete on HF ({n_remote} audio files "
                    f"vs {expected} segments); rebuilding."
                )
        except Exception:
            done_remote = False
    if done_remote:
        # An earlier run may have died after uploading field/ but before
        # manifests/field_support.csv; repair just that file.
        if data_repo and not store.file_exists(
            data_repo, "manifests/field_support.csv", "dataset", settings
        ):
            try:
                from huggingface_hub import hf_hub_download

                remote_csv = hf_hub_download(
                    repo_id=data_repo,
                    filename="field/field_support.csv",
                    repo_type="dataset",
                    token=settings.hf_token,
                )
                store.upload_file(
                    Path(remote_csv),
                    data_repo,
                    "manifests/field_support.csv",
                    "dataset",
                    settings,
                    commit_message="data: add field_support.csv to manifests",
                )
                print("Repaired manifests/field_support.csv")
            except Exception as e:
                print(f"Warning: could not repair manifests/field_support.csv ({e})")
        print(f"field/ already exists in {data_repo}; nothing to do.")
        print("(use --force to rebuild)")
        return {"skipped": True}

    configs = load_configs()
    revision = configs.sources.birdset.revision or ""
    meta_path, shard = fetch_field(raw_dir, revision)
    print(f"test_5s shard: {shard} ({shard.stat().st_size / 1e9:.2f} GB)")

    meta = load_field_metadata(meta_path)
    pos = positive_segments(meta, configs.species.effective_codes)
    print(f"Segments with >=1 album species: {len(pos)}")
    n_labels = pos.explode("labels")["labels"].nunique()
    print(f"Album species present: {n_labels}")

    budget_segments = SMOKE_MAX_SEGMENTS if smoke else int(max_gb * 1e9 / EST_BYTES_PER_WINDOW)
    selected = select_segments(pos, budget_segments)
    pos_sel = pos[pos["segment_id"].isin(selected)].reset_index(drop=True)
    print(
        f"Selected {len(pos_sel)} segments "
        f"(~{len(pos_sel) * EST_BYTES_PER_WINDOW / 1e9:.2f} GB est, budget {max_gb} GB)"
    )

    # Safety protocol: verify every wanted segment exists BEFORE decoding,
    # using the cached shard listing (fast after the first scan).
    listings = member_names(shard, out_dir / "shardlists")
    wanted_names = {Path(name).name for name in pos_sel["source_file"]}
    missing = wanted_names - listings
    if missing:
        raise RuntimeError(
            f"{len(missing)} test_5s files not found in the shard "
            f"(e.g. {sorted(missing)[:5]}); check the BirdSet download."
        )

    writer = _RowWriter(out_dir, rows_name="segments_rows.jsonl")
    try:
        n_written = process_field(shard, pos_sel, out_dir, writer, smoke=smoke)
    finally:
        writer.close()
    print(f"Field: {n_written} files -> segments written")

    df = _all_rows(out_dir)
    df = df[df["segment_id"].isin(set(pos_sel["segment_id"]))].reset_index(drop=True)
    df = _enforce_budget(df, pos_sel, out_dir, int(max_gb * 1e9))

    out, support = _write_outputs(df, out_dir)
    total_bytes = sum(f.stat().st_size for f in (out_dir / "audio").rglob("*.flac"))
    print(f"Segments written: {len(out)}")
    print(f"Audio size: {total_bytes / 1e9:.2f} GB (budget {max_gb} GB)")
    if total_bytes > max_gb * 1e9:
        raise RuntimeError(f"Final size {total_bytes / 1e9:.2f} GB exceeds budget {max_gb} GB")

    print("\nSupport per species (positive segments):")
    print(support.to_string(index=False))
    evaluable = support[support["segments"] >= FIELD_EVALUABLE_MIN]
    print(f"\nField-evaluable species (>={FIELD_EVALUABLE_MIN} segments): {len(evaluable)}")
    print(", ".join(evaluable["ebird_code"]))

    if smoke:
        print("Smoke run: files kept local, nothing uploaded.")
        return {"smoke": True, "segments": len(out), "bytes": total_bytes}

    if data_repo:
        store.upload_file(
            out_dir / "segments.parquet",
            data_repo,
            "field/segments.parquet",
            "dataset",
            settings,
            commit_message="data: add field segments.parquet",
        )
        store.upload_file(
            out_dir / "field_support.csv",
            data_repo,
            "field/field_support.csv",
            "dataset",
            settings,
            commit_message="data: add field support table",
        )
        store.upload_file(
            out_dir / "field_support.csv",
            data_repo,
            "manifests/field_support.csv",
            "dataset",
            settings,
            commit_message="data: add field_support.csv to manifests",
        )
        api = store.api_for(settings)
        # Prune remote files no longer in segments.parquet (same as negatives/).
        try:
            remote_files = [
                item.path
                for item in api.list_repo_tree(
                    data_repo,
                    path_in_repo="field/audio",
                    repo_type="dataset",
                    recursive=True,
                )
                if isinstance(item, RepoFile)
            ]
            expected = {f"field/audio/{sid}.flac" for sid in out["segment_id"]}
            stale = [p for p in remote_files if p not in expected]
            for i in range(0, len(stale), 2000):
                api.delete_files(
                    data_repo,
                    stale[i : i + 2000],
                    repo_type="dataset",
                    commit_message="data: remove stale field audio segments",
                )
            if stale:
                print(f"Removed {len(stale)} stale remote files under field/audio/")
        except Exception as e:
            print(f"Warning: could not prune remote audio ({e})")
        api.upload_folder(
            folder_path=str(out_dir / "audio"),
            path_in_repo="field/audio",
            repo_id=data_repo,
            repo_type="dataset",
            commit_message="data: add field audio segments",
        )
        print(f"Uploaded audio folder to {data_repo}/field/audio/")
    return {"segments": len(out), "bytes": total_bytes}
