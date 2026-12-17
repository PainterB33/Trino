"""Bird-window extraction (R4): 5 s FLAC windows centered on detected events,
leakage-free splits, per-species caps to respect the size budget."""

import json
import math
import tarfile
import tempfile
from collections import defaultdict
from pathlib import Path

import numpy as np
import pandas as pd
import soundfile as sf
from huggingface_hub.hf_api import RepoFile

from trino_ml import store
from trino_ml.config import SpeciesConfig
from trino_ml.settings import Settings

SAMPLE_RATE = 32000
WINDOW_S = 5.0
HOP_LONG_EVENT_S = 2.5
MERGE_GAP_S = 5.0
MAX_WINDOWS_PER_RECORDING = 2
SMOKE_MAX_RECORDINGS = 200
EST_BYTES_PER_WINDOW = 180_000  # measured ~172 KB/window on BirdSet NES (T0.8)
AUDIO_SUFFIXES = {".ogg", ".flac", ".wav"}


def merge_events(events: list, merge_gap: float = MERGE_GAP_S) -> list[tuple[float, float]]:
    """Merge [start, end] events separated by less than merge_gap seconds."""
    if not events:
        return []
    spans = sorted((float(s), float(e)) for s, e in events)
    merged = [list(spans[0])]
    for start, end in spans[1:]:
        if start - merged[-1][1] < merge_gap:
            merged[-1][1] = max(merged[-1][1], end)
        else:
            merged.append([start, end])
    return [(s, e) for s, e in merged]


def event_window_starts(merged: list[tuple[float, float]], duration: float) -> list[float]:
    """5 s window start positions for merged events, clamped to the audio."""
    max_start = max(0.0, duration - WINDOW_S)
    starts: list[float] = []
    for start, end in merged:
        length = end - start
        if length <= WINDOW_S:
            center = (start + end) / 2
            starts.append(min(max(center - WINDOW_S / 2, 0.0), max_start))
        else:
            # Long event: 5 s windows with 2.5 s hop covering [start, end].
            pos = start
            while pos + WINDOW_S < end:
                starts.append(min(max(pos, 0.0), max_start))
                pos += HOP_LONG_EVENT_S
            starts.append(min(max(end - WINDOW_S, 0.0), max_start))
    return sorted(set(round(s, 3) for s in starts))


def rms(segment: np.ndarray) -> float:
    return float(np.sqrt(np.mean(segment**2))) if segment.size else 0.0


def max_energy_start(audio: np.ndarray, sr: int) -> float:
    """Start (seconds) of the 5 s window with the highest RMS (hop 2.5 s)."""
    n = int(WINDOW_S * sr)
    if len(audio) < n:
        return 0.0
    hop = int(HOP_LONG_EVENT_S * sr)
    best_start, best_rms = 0.0, -1.0
    for start in range(0, len(audio) - n + 1, hop):
        value = rms(audio[start : start + n])
        if value > best_rms:
            best_rms, best_start = value, start / sr
    return best_start


def candidate_windows(audio: np.ndarray, sr: int, events: list, duration: float) -> list[dict]:
    """Candidate 5 s windows for one recording: positions + RMS, filtered and
    capped at MAX_WINDOWS_PER_RECORDING."""
    merged = merge_events(events)
    starts = event_window_starts(merged, duration) if merged else [max_energy_start(audio, sr)]

    n = int(WINDOW_S * sr)
    rows = []
    for start in starts:
        segment = audio[int(start * sr) : int(start * sr) + n]
        if len(segment) < n * 0.5:  # window mostly outside the audio
            continue
        rows.append({"start_s": float(start), "rms": rms(segment)})
    if not rows:
        return []

    # Discard windows in the lowest 10% RMS of this recording; keep the best.
    values = np.array([r["rms"] for r in rows])
    threshold = np.percentile(values, 10)
    kept = [r for r in rows if r["rms"] >= threshold] or [max(rows, key=lambda r: r["rms"])]
    kept.sort(key=lambda r: r["rms"], reverse=True)
    return kept[:MAX_WINDOWS_PER_RECORDING]


def estimate_windows(manifest: pd.DataFrame) -> dict[str, int]:
    """Candidate window counts per species without decoding audio."""
    counts: dict[str, int] = defaultdict(int)
    for _, row in manifest.iterrows():
        events = row["detected_events"] if isinstance(row["detected_events"], list) else []
        merged = merge_events(events)
        # Approximate: one window per merged event, capped at 2 (no events -> 1).
        n = min(len(merged), MAX_WINDOWS_PER_RECORDING) if merged else 1
        counts[row["ebird_code"]] += n
    return dict(counts)


def allocate_caps(candidate_counts: dict[str, int], budget_windows: int) -> dict[str, int]:
    """Per-species window caps, proportional to candidates (largest remainder)."""
    total = sum(candidate_counts.values())
    if total <= budget_windows:
        return dict(candidate_counts)
    quotas = {c: budget_windows * n / total for c, n in candidate_counts.items()}
    caps = {c: int(math.floor(q)) for c, q in quotas.items()}
    remainder = budget_windows - sum(caps.values())
    for code in sorted(quotas, key=lambda c: (quotas[c] - caps[c], c), reverse=True)[:remainder]:
        caps[code] += 1
    # Never exceed the candidate count.
    return {c: min(caps[c], candidate_counts[c]) for c in candidate_counts}


def shard_paths(raw_dir: Path) -> list[Path]:
    birdset_dir = raw_dir / "birdset" / "NES"
    return sorted(birdset_dir.glob("NES_train_shard_*.tar.gz"))


def member_names(shard: Path, cache_dir: Path) -> set[str]:
    """Audio member basenames of a shard, cached on disk.

    Scanning a .tar.gz requires decompressing it sequentially, so the listing
    is saved once and reused by every later run.
    """
    cache = cache_dir / f"{shard.name}.files.txt"
    if cache.exists():
        return set(cache.read_text(encoding="utf-8").split())
    names: set[str] = set()
    with tarfile.open(shard, "r:gz") as tar:
        for member in tar:
            if member.isfile():
                name = Path(member.name).name
                if Path(name).suffix.lower() in AUDIO_SUFFIXES:
                    names.add(name)
    cache_dir.mkdir(parents=True, exist_ok=True)
    cache.write_text("\n".join(sorted(names)), encoding="utf-8")
    return names


def iter_ogg_members(shard: Path, wanted: set[str] | None = None):
    """Yield (basename, extracted_path) for each wanted audio member of a shard.

    Members not in `wanted` are skipped without extracting them.
    """
    with tarfile.open(shard, "r:gz") as tar:
        for member in tar:
            if not member.isfile():
                continue
            name = Path(member.name).name
            if Path(name).suffix.lower() not in AUDIO_SUFFIXES:
                continue
            if wanted is not None and name not in wanted:
                continue
            extracted = tar.extractfile(member)
            if extracted is None:
                continue
            with tempfile.NamedTemporaryFile(suffix=Path(name).suffix, delete=False) as tmp:
                tmp.write(extracted.read())
                tmp_path = Path(tmp.name)
            yield name, tmp_path


def _download_manifests(settings: Settings, cache_dir: Path) -> tuple[pd.DataFrame, pd.DataFrame]:
    from huggingface_hub import hf_hub_download

    repo = settings.hf_data_repo
    if not repo:
        raise ValueError("HF_DATA_REPO is not defined")
    manifest_path = hf_hub_download(
        repo_id=repo,
        filename="manifests/manifest_raw.parquet",
        repo_type="dataset",
        token=settings.hf_token,
    )
    splits_path = hf_hub_download(
        repo_id=repo,
        filename="manifests/splits.csv",
        repo_type="dataset",
        token=settings.hf_token,
    )
    cache_dir.mkdir(parents=True, exist_ok=True)
    return (
        pd.read_parquet(manifest_path),
        pd.read_csv(splits_path),
    )


def prepare_recordings(settings: Settings, species: SpeciesConfig, cache_dir: Path) -> pd.DataFrame:
    """Manifest + splits joined, restricted to album species."""
    manifest, splits = _download_manifests(settings, cache_dir)
    album = set(species.effective_codes)
    df = manifest.merge(splits[["recording_id", "split"]], on="recording_id", how="inner")
    return df[df["ebird_code"].isin(album)].copy()


def run_windows_birds(
    settings: Settings,
    species: SpeciesConfig,
    raw_dir: Path,
    compact_dir: Path,
    max_gb: float = 2.4,
    smoke: bool = False,
    force: bool = False,
) -> dict:
    """Cut bird windows to FLAC and upload to trino-data/birds/."""
    out_dir = compact_dir / ("birds_smoke" if smoke else "birds")
    audio_dir = out_dir / "audio"
    parquet_path = out_dir / "windows.parquet"

    data_repo = settings.hf_data_repo
    already = False
    if data_repo and not smoke:
        api = store.api_for(settings)
        parquet_remote = store.file_exists(data_repo, "birds/windows.parquet", "dataset", settings)
        audio_remote = 0
        if parquet_remote:
            try:
                audio_remote = sum(
                    1
                    for item in api.list_repo_tree(
                        data_repo,
                        path_in_repo="birds/audio",
                        repo_type="dataset",
                        recursive=True,
                    )
                    if isinstance(item, RepoFile)
                )
            except Exception:
                audio_remote = 0
        already = parquet_remote and audio_remote > 0
    if already and not force:
        print(f"birds/ already exists in {data_repo}; nothing to do.")
        print("(use --force to rebuild)")
        return {"skipped": True}

    recordings = prepare_recordings(settings, species, raw_dir / "manifests")
    if smoke:
        recordings = recordings.head(SMOKE_MAX_RECORDINGS)
    # Match tar members by basename; recording_id may carry a path prefix.
    rec_by_file = {Path(r).name: r for r in recordings["recording_id"]}
    needed = set(rec_by_file)
    meta_by_file = {Path(row["recording_id"]).name: row for _, row in recordings.iterrows()}
    stem_to_label = {
        Path(r).stem: code
        for r, code in zip(recordings["recording_id"], recordings["ebird_code"], strict=True)
    }
    print(f"Recordings to process: {len(needed)} (smoke={smoke})")

    # HF allows max 10k files per directory: audio is stored per species.
    # Migrate flat FLAC files from earlier runs into label subdirectories.
    audio_dir.mkdir(parents=True, exist_ok=True)
    for flat in audio_dir.glob("*.flac"):
        rec_stem = flat.stem.rsplit("_w", 1)[0]
        label = stem_to_label.get(rec_stem)
        if label:
            dest_dir = audio_dir / label
            dest_dir.mkdir(exist_ok=True)
            flat.rename(dest_dir / flat.name)

    # Estimate and allocate per-species caps before writing anything.
    est_counts = estimate_windows(recordings)
    budget_windows = int(max_gb * 1e9 / EST_BYTES_PER_WINDOW)
    caps = allocate_caps(est_counts, budget_windows)
    est_total = sum(est_counts.values())
    print(
        f"Estimated windows: {est_total} (~{est_total * EST_BYTES_PER_WINDOW / 1e9:.2f} GB); "
        f"budget {max_gb} GB -> caps allocated for {sum(caps.values())} windows"
    )

    audio_dir.mkdir(parents=True, exist_ok=True)
    from trino_ml.config import load_configs
    from trino_ml.data import birdset

    revision = load_configs().sources.birdset.revision or ""
    shards = shard_paths(raw_dir)
    expected = birdset.NES_TRAIN_SHARDS
    if smoke:
        if not shards:
            print("Audio shards not found; downloading BirdSet NES smoke (~1 GB)...")
            birdset.fetch_birdset(raw_dir, revision, smoke=True)
            shards = shard_paths(raw_dir)
        shards = shards[:1]
    elif len(shards) < expected:
        # Missing shards: hf_hub_download skips the ones already present.
        print(
            f"Found {len(shards)}/{expected} audio shards; "
            "downloading the missing ones (~16 GB total)..."
        )
        birdset.fetch_birdset(raw_dir, revision, smoke=False)
        shards = shard_paths(raw_dir)
    if len(shards) < (1 if smoke else expected):
        raise FileNotFoundError(
            f"Expected {expected} train shards under {raw_dir}/birdset/NES, "
            f"found {len(shards)}; run 'trino-ml data fetch-birdset' first."
        )

    # Resume support: FLAC files and a JSONL sidecar survive interruptions.
    audio_dir.mkdir(parents=True, exist_ok=True)
    rows_path = out_dir / "windows_rows.jsonl"
    prior_rows: dict[str, dict] = {}
    if rows_path.exists():
        for line in rows_path.read_text(encoding="utf-8").splitlines():
            if line.strip():
                row = json.loads(line)
                prior_rows[row["window_id"]] = row
    done_stems = {f.stem.rsplit("_w", 1)[0] for f in audio_dir.rglob("*.flac")}
    done_names = {n for n in needed if Path(n).stem in done_stems}
    todo = needed - done_names if not smoke else needed
    if (done_stems or prior_rows) and not smoke:
        print(
            f"Resuming: {len(done_names)} recordings done, "
            f"{len(prior_rows)} windows already recorded"
        )

    # Safety protocol: verify every needed id exists BEFORE processing, using
    # cached shard listings (fast after the first scan). Fail in seconds.
    listings: dict[Path, set[str]] = {}
    for shard in shards:
        listings[shard] = member_names(shard, out_dir / "shardlists")
    all_members = set().union(*listings.values()) if listings else set()
    missing_upfront = needed - all_members
    if missing_upfront and not smoke:
        raise RuntimeError(
            f"{len(missing_upfront)} recording_ids not found in the shards "
            f"(e.g. {sorted(missing_upfront)[:5]}); check the BirdSet download."
        )
    shard_todos = {s: todo & names for s, names in listings.items()}

    rows: list[dict] = []
    seen: set[str] = set(done_names)  # done recordings are known to exist
    processed = 0
    skipped_audio = 0
    rows_file = rows_path.open("a", encoding="utf-8") if not smoke else None
    pending_shards = [s for s in shards if shard_todos.get(s)]
    for shard_i, shard in enumerate(pending_shards, 1):
        print(f"Shard {shard_i}/{len(pending_shards)}: {shard.name}")
        for name, tmp_path in iter_ogg_members(shard, wanted=shard_todos[shard]):
            seen.add(name)
            try:
                audio, sr = sf.read(str(tmp_path), dtype="float32", always_2d=False)
            except Exception:
                skipped_audio += 1
                tmp_path.unlink(missing_ok=True)
                continue
            tmp_path.unlink(missing_ok=True)
            if sr != SAMPLE_RATE:
                skipped_audio += 1
                continue
            if audio.ndim > 1:
                audio = audio.mean(axis=1)
            duration = len(audio) / sr
            meta = meta_by_file[name]
            events = meta["detected_events"]
            events = events if isinstance(events, list) else []
            n_samples = int(WINDOW_S * sr)
            secondary = meta.get("ebird_codes_secondary")
            secondary = [str(c) for c in secondary] if isinstance(secondary, list) else None
            dest_dir = audio_dir / meta["ebird_code"]
            dest_dir.mkdir(parents=True, exist_ok=True)
            for win in candidate_windows(audio, sr, events, duration):
                window_id = f"{Path(name).stem}_w{int(round(win['start_s'] * 1000)):07d}"
                segment = audio[int(win["start_s"] * sr) : int(win["start_s"] * sr) + n_samples]
                sf.write(
                    str(dest_dir / f"{window_id}.flac"),
                    segment,
                    sr,
                    format="FLAC",
                    subtype="PCM_16",
                )
                row = {
                    "window_id": window_id,
                    "recording_id": rec_by_file[name],
                    "ebird_code": meta["ebird_code"],
                    "split": meta["split"],
                    "start_s": win["start_s"],
                    "rms": win["rms"],
                    "ebird_codes_secondary": secondary,
                }
                rows.append(row)
                if rows_file is not None:
                    rows_file.write(json.dumps(row) + "\n")
            processed += 1
            if processed % 500 == 0:
                print(f"  progress: {processed} recordings, {len(rows)} windows")
            if smoke and processed >= SMOKE_MAX_RECORDINGS:
                break
        if smoke and processed >= SMOKE_MAX_RECORDINGS:
            break
    if rows_file is not None:
        rows_file.close()
    if skipped_audio:
        print(f"Skipped {skipped_audio} files (unreadable or not 32 kHz)")

    missing = needed - seen
    if missing and not smoke:
        raise RuntimeError(
            f"{len(missing)} recording_ids not found in the shards "
            f"(e.g. {sorted(missing)[:5]}); check the BirdSet download."
        )

    all_rows = {**prior_rows, **{r["window_id"]: r for r in rows}}
    df = pd.DataFrame(list(all_rows.values()))
    if df.empty:
        raise RuntimeError("No windows were produced; check the audio files.")

    # Per-species caps: keep the highest-RMS windows, delete the rest.
    deleted = 0
    for code, group in df.groupby("ebird_code"):
        cap = caps.get(code, MAX_WINDOWS_PER_RECORDING * 2)
        if len(group) <= cap:
            continue
        keep = group.nlargest(cap, "rms")["window_id"]
        drop = group[~group["window_id"].isin(keep)]
        for window_id in drop["window_id"]:
            (audio_dir / group["ebird_code"].iloc[0] / f"{window_id}.flac").unlink(missing_ok=True)
        deleted += len(drop)
        df = df[~df["window_id"].isin(drop["window_id"])]
    if deleted:
        print(f"Removed {deleted} windows over the per-species caps")

    # Safety net: if the real size still exceeds the budget, drop the
    # lowest-RMS windows proportionally per species until it fits.
    max_bytes = max_gb * 1e9

    def _audio_bytes() -> int:
        return sum(f.stat().st_size for f in audio_dir.rglob("*.flac"))

    while _audio_bytes() > max_bytes:
        excess_frac = (_audio_bytes() - max_bytes) / max_bytes
        drop_ids = []
        for _, group in df.groupby("ebird_code"):
            n_drop = max(1, int(math.ceil(len(group) * excess_frac)))
            drop_ids.extend(group.nsmallest(n_drop, "rms")["window_id"].tolist())
        if not drop_ids:
            break
        drop_set = set(drop_ids)
        label_by_id = df.set_index("window_id")["ebird_code"]
        for window_id in drop_ids:
            (audio_dir / label_by_id[window_id] / f"{window_id}.flac").unlink(missing_ok=True)
        df = df[~df["window_id"].isin(drop_set)]
        print(f"Budget trim: removed {len(drop_ids)} windows, {_audio_bytes() / 1e9:.2f} GB")

    # Write windows.parquet and report.
    out = df[
        [
            "window_id",
            "recording_id",
            "split",
            "ebird_code",
            "start_s",
            "rms",
            "ebird_codes_secondary",
        ]
    ].copy()
    out = out.rename(columns={"ebird_code": "label"})
    out = out.sort_values(["label", "window_id"]).reset_index(drop=True)

    # Delete FLAC files whose windows were dropped by the caps.
    kept_ids = set(out["window_id"])
    for f in audio_dir.rglob("*.flac"):
        if f.stem not in kept_ids:
            f.unlink()
    out.to_parquet(parquet_path, index=False)

    total_bytes = sum(f.stat().st_size for f in audio_dir.rglob("*.flac"))

    print(f"Windows written: {len(out)} across {out['label'].nunique()} species")
    print(f"Audio size: {total_bytes / 1e9:.2f} GB (budget {max_gb} GB)")
    if total_bytes > max_gb * 1e9:
        raise RuntimeError(f"Final size {total_bytes / 1e9:.2f} GB exceeds budget {max_gb} GB")
    table = out.groupby(["label", "split"]).size().unstack(fill_value=0)
    print(table.to_string())

    if smoke:
        print("Smoke run: files kept local, nothing uploaded.")
        return {"smoke": True, "windows": len(out), "bytes": total_bytes}

    if data_repo:
        store.upload_file(
            parquet_path,
            data_repo,
            "birds/windows.parquet",
            "dataset",
            settings,
            commit_message="data: add birds windows.parquet",
        )
        print(f"Uploaded: {data_repo}/birds/windows.parquet")
        api = store.api_for(settings)
        # Prune remote files that are no longer in windows.parquet (e.g. after
        # a --force rebuild with different caps); upload_folder never deletes.
        try:
            remote_files = [
                item.path
                for item in api.list_repo_tree(
                    data_repo,
                    path_in_repo="birds/audio",
                    repo_type="dataset",
                    recursive=True,
                )
                if isinstance(item, RepoFile)
            ]
            expected = {
                f"birds/audio/{label}/{wid}.flac"
                for label, wid in zip(out["label"], out["window_id"], strict=True)
            }
            stale = [p for p in remote_files if p not in expected]
            for i in range(0, len(stale), 2000):
                api.delete_files(
                    data_repo,
                    stale[i : i + 2000],
                    repo_type="dataset",
                    commit_message="data: remove stale bird audio windows",
                )
            if stale:
                print(f"Removed {len(stale)} stale remote files under birds/audio/")
        except Exception as e:
            print(f"Warning: could not prune remote audio ({e})")
        api.upload_folder(
            folder_path=str(audio_dir),
            path_in_repo="birds/audio",
            repo_id=data_repo,
            repo_type="dataset",
            commit_message="data: add birds audio windows",
        )
        print(f"Uploaded audio folder to {data_repo}/birds/audio/")
    return {"windows": len(out), "bytes": total_bytes}
