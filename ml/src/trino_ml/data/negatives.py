"""Negative-class windows (R4): ESC-50 non-bird classes + MUSAN music/speech.

ESC-50 (GitHub, pinned revision): 5 s clips at 44.1 kHz. Bird-related classes
(chirping_birds, rooster, hen, crow) are excluded so they cannot leak into the
no_bird class. Folds map to splits: 1-3 train, 4 val, 5 test.

MUSAN (OpenSLR SLR17, plan B): the HF mirror FluidInference/musan ships no
audio under music/ or speech/, so we stream musan.tar.gz and only read members
under those two folders (noise/ is skipped). Each source FILE is assigned to a
split with a seeded hash (65% train / 10% val / 25% test); every 5 s window of
a file inherits its split, so no file leaks across splits. ~300 windows per
category, files shorter than 5 s (>= 1 s) are zero-padded.

Synthetic noise/silence are NOT stored: they are generated from the fixed seed
at training time. Budget: negatives <= 0.3 GB in trino-data/negatives/.
"""

import hashlib
import io
import json
import math
import tarfile
import urllib.request
from pathlib import Path, PurePosixPath

import numpy as np
import pandas as pd
import soundfile as sf
from huggingface_hub.hf_api import RepoFile
from scipy.signal import resample_poly

from trino_ml import store
from trino_ml.config import NO_BIRD_LABEL
from trino_ml.data.windows import SAMPLE_RATE, WINDOW_S, rms
from trino_ml.settings import Settings

ESC50_BIRD_CLASSES = frozenset({"chirping_birds", "rooster", "hen", "crow"})
ESC50_FOLD_SPLITS = {1: "train", 2: "train", 3: "train", 4: "val", 5: "test"}
ESC50_CREDIT = {
    "origin": "ESC-50",
    "author": "Karol Piczak",
    "license": "CC BY-NC 3.0",
}
MUSAN_CREDIT = {
    "origin": "MUSAN (OpenSLR SLR17)",
    "author": "MUSAN corpus",
    "license": "CC BY 4.0",
}
MUSAN_FOLDERS = ("music", "speech")
MUSAN_TARGET_PER_CATEGORY = 300
MUSAN_TRAIN_FRAC = 0.65
MUSAN_VAL_FRAC = 0.10  # remainder -> test
MUSAN_MAX_WINDOWS_PER_FILE = 4
MUSAN_MIN_FILE_S = 1.0
SMOKE_MAX_FILES = 40
EST_BYTES_PER_WINDOW = 180_000
CHUNK = 1 << 20


def resample_to_32k(audio: np.ndarray, sr: int) -> np.ndarray:
    """Resample mono float audio to SAMPLE_RATE (32 kHz)."""
    if sr == SAMPLE_RATE:
        return audio
    g = math.gcd(sr, SAMPLE_RATE)
    return resample_poly(audio, SAMPLE_RATE // g, sr // g).astype(np.float32)


def window_segments(
    audio: np.ndarray, sr: int, max_windows: int = MUSAN_MAX_WINDOWS_PER_FILE
) -> list[dict]:
    """5 s windows of a clip resampled to 32 kHz.

    Files shorter than 5 s (but >= MUSAN_MIN_FILE_S) yield one zero-padded
    window. Longer files yield up to `max_windows` evenly spaced windows.
    """
    n = int(WINDOW_S * sr)
    duration = len(audio) / sr
    if duration < MUSAN_MIN_FILE_S:
        return []
    if duration < WINDOW_S:
        padded = np.zeros(n, dtype=np.float32)
        padded[: len(audio)] = audio
        return [{"start_s": 0.0, "segment": padded, "rms": rms(padded)}]
    n_win = max(min(int(duration // WINDOW_S), max_windows), 1)
    max_start = duration - WINDOW_S
    starts = [max_start / 2] if n_win == 1 else np.linspace(0.0, max_start, n_win)
    rows = []
    for start in starts:
        i = int(round(start * sr))
        segment = audio[i : i + n]
        if len(segment) < n:
            padded = np.zeros(n, dtype=np.float32)
            padded[: len(segment)] = segment
            segment = padded
        rows.append({"start_s": round(float(start), 3), "segment": segment, "rms": rms(segment)})
    return rows


def load_audio_32k(path: Path) -> tuple[np.ndarray, int] | None:
    """Read an audio file, mix to mono and resample to 32 kHz."""
    try:
        audio, sr = sf.read(str(path), dtype="float32", always_2d=False)
    except Exception:
        return None
    if audio.ndim > 1:
        audio = audio.mean(axis=1)
    return resample_to_32k(audio.astype(np.float32), sr), SAMPLE_RATE


def musan_split_for_path(rel_path: str, seed: int) -> str:
    """Deterministic per-file split: seeded hash of the archive path."""
    digest = hashlib.sha256(f"{seed}:{rel_path}".encode()).hexdigest()
    u = int(digest[:16], 16) / 2**64
    if u < MUSAN_TRAIN_FRAC:
        return "train"
    if u < MUSAN_TRAIN_FRAC + MUSAN_VAL_FRAC:
        return "val"
    return "test"


def musan_author(rel_parts: list[str]) -> str:
    """Author/source tag from the MUSAN path, e.g. music/fma/x.wav -> fma."""
    return rel_parts[1] if len(rel_parts) > 2 else "unknown"


def esc50_kept_rows(meta: pd.DataFrame) -> pd.DataFrame:
    """ESC-50 metadata rows without bird classes, with split from the fold."""
    categories = set(meta["category"].astype(str))
    missing = ESC50_BIRD_CLASSES - categories
    if missing:
        raise RuntimeError(f"ESC-50 metadata lacks expected bird classes: {sorted(missing)}")
    df = meta[~meta["category"].astype(str).isin(ESC50_BIRD_CLASSES)].copy()
    df["split"] = df["fold"].astype(int).map(ESC50_FOLD_SPLITS)
    if df["split"].isna().any():
        raise RuntimeError("ESC-50 metadata has folds outside 1-5")
    return df


def _sanitize_stem(text: str) -> str:
    return "".join(c if c.isalnum() or c in "-_." else "_" for c in text)


class _RowWriter:
    """Appends window rows to a JSONL sidecar and tracks done source files."""

    def __init__(
        self,
        out_dir: Path,
        rows_name: str = "windows_rows.jsonl",
        done_name: str = "done_sources.txt",
    ):
        out_dir.mkdir(parents=True, exist_ok=True)
        self.rows_path = out_dir / rows_name
        self.done_path = out_dir / done_name
        self.fh = self.rows_path.open("a", encoding="utf-8")
        self.done: set[str] = set()
        if self.done_path.exists():
            self.done = set(self.done_path.read_text(encoding="utf-8").split())
        self.done_fh = self.done_path.open("a", encoding="utf-8")
        self.prior_rows: dict[str, dict] = {}
        if self.rows_path.exists():
            for line in self.rows_path.read_text(encoding="utf-8").splitlines():
                if line.strip():
                    row = json.loads(line)
                    key = row.get("window_id") or row.get("segment_id")
                    if key is not None:
                        self.prior_rows[key] = row

    def write_row(self, row: dict) -> None:
        self.fh.write(json.dumps(row) + "\n")

    def mark_done(self, source_key: str) -> None:
        self.fh.flush()
        self.done.add(source_key)
        self.done_fh.write(source_key + "\n")
        self.done_fh.flush()

    def close(self) -> None:
        self.fh.close()
        self.done_fh.close()


def _existing_window_ids(audio_root: Path) -> set[str]:
    return {f.stem for f in audio_root.rglob("*.flac")}


def process_esc50(
    esc50_dir: Path,
    out_dir: Path,
    smoke: bool = False,
    writer: _RowWriter | None = None,
) -> int:
    """Cut ESC-50 windows into out_dir/audio/esc50/. Returns files written."""
    meta_path = esc50_dir / "meta" / "esc50.csv"
    audio_root = esc50_dir / "audio"
    meta = pd.read_csv(meta_path)
    kept = esc50_kept_rows(meta)
    if smoke:
        kept = kept.head(SMOKE_MAX_FILES)
    dest_dir = out_dir / "audio" / "esc50"
    dest_dir.mkdir(parents=True, exist_ok=True)
    own_writer = writer is None
    writer = writer or _RowWriter(out_dir)
    existing = _existing_window_ids(out_dir / "audio")
    written = 0
    total = len(kept)
    for pos, (_, row) in enumerate(kept.iterrows(), 1):
        if pos % 200 == 0:
            print(f"  esc50 progress: {pos}/{total} files", flush=True)
        filename = str(row["filename"])
        source_key = f"esc50:{filename}"
        if source_key in writer.done:
            continue
        wav_path = audio_root / filename
        loaded = load_audio_32k(wav_path)
        if loaded is None:
            writer.mark_done(source_key)
            continue
        audio, sr = loaded
        stem = _sanitize_stem(Path(filename).stem)
        window_id = f"esc50_{stem}"
        if window_id in existing:
            writer.mark_done(source_key)
            continue
        windows = window_segments(audio, sr, max_windows=1)
        if not windows:
            writer.mark_done(source_key)
            continue
        win = windows[0]
        sf.write(
            str(dest_dir / f"{window_id}.flac"),
            win["segment"],
            sr,
            format="FLAC",
            subtype="PCM_16",
        )
        writer.write_row(
            {
                "window_id": window_id,
                "category": str(row["category"]),
                "split": row["split"],
                "label": NO_BIRD_LABEL,
                "start_s": win["start_s"],
                "rms": win["rms"],
                "source": "esc50",
                "source_file": filename,
            }
        )
        writer.mark_done(source_key)
        written += 1
        if smoke and written >= SMOKE_MAX_FILES:
            break
    if own_writer:
        writer.close()
    return written


def _musan_member_info(name: str) -> tuple[str, list[str]] | None:
    """Return (category, rel_parts) for wanted audio members, else None."""
    parts = PurePosixPath(name).parts
    if name.endswith("/") or Path(name).suffix.lower() != ".wav":
        return None
    for i, part in enumerate(parts):
        if part in MUSAN_FOLDERS and i + 1 < len(parts):
            return part, list(parts[i:])
    return None


def process_musan(
    tar_path: Path,
    out_dir: Path,
    seed: int,
    smoke: bool = False,
    writer: _RowWriter | None = None,
) -> int:
    """Stream musan.tar.gz and cut music/speech windows. Returns files read."""
    own_writer = writer is None
    writer = writer or _RowWriter(out_dir)
    existing = _existing_window_ids(out_dir / "audio")
    processed = 0
    members_seen = 0
    with tarfile.open(tar_path, "r|gz") as tar:
        for member in tar:
            members_seen += 1
            if members_seen % 2000 == 0:
                print(
                    f"  musan scan: {members_seen} members, "
                    f"{processed} files kept, at {member.name[-60:]}",
                    flush=True,
                )
            if not member.isfile():
                continue
            info = _musan_member_info(member.name)
            if info is None:
                continue
            category, rel_parts = info
            rel_path = "/".join(rel_parts)
            source_key = f"musan:{rel_path}"
            if source_key in writer.done:
                continue
            if smoke and processed >= SMOKE_MAX_FILES:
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
            split = musan_split_for_path(rel_path, seed)
            author = musan_author(rel_parts)
            stem = _sanitize_stem(PurePosixPath(rel_path).stem)
            path_hash = hashlib.sha256(f"{seed}:{rel_path}".encode()).hexdigest()[:8]
            dest_dir = out_dir / "audio" / "musan" / category
            dest_dir.mkdir(parents=True, exist_ok=True)
            for idx, win in enumerate(window_segments(audio, SAMPLE_RATE)):
                window_id = f"musan_{category}_{path_hash}_{idx:02d}_{stem[-40:]}"
                if window_id in existing:
                    continue
                sf.write(
                    str(dest_dir / f"{window_id}.flac"),
                    win["segment"],
                    SAMPLE_RATE,
                    format="FLAC",
                    subtype="PCM_16",
                )
                writer.write_row(
                    {
                        "window_id": window_id,
                        "category": f"musan_{category}",
                        "split": split,
                        "label": NO_BIRD_LABEL,
                        "start_s": win["start_s"],
                        "rms": win["rms"],
                        "source": "musan",
                        "source_file": rel_path,
                        "musan_author": author,
                    }
                )
            writer.mark_done(source_key)
            processed += 1
            if processed % 50 == 0:
                print(f"  musan progress: {processed} files")
    if own_writer:
        writer.close()
    return processed


def fetch_esc50(raw_dir: Path, revision: str) -> Path:
    """Download and extract the ESC-50 tarball at the pinned revision."""
    if not revision:
        raise ValueError("esc50.revision is not pinned in sources.yaml")
    dest = raw_dir / "esc50"
    repo_dir = dest / "repo"
    if (repo_dir / "meta" / "esc50.csv").exists():
        return repo_dir
    dest.mkdir(parents=True, exist_ok=True)
    tarball = dest / f"ESC-50-{revision[:12]}.tar.gz"
    if not tarball.exists():
        url = f"https://codeload.github.com/karolpiczak/ESC-50/tar.gz/{revision}"
        print(f"Downloading ESC-50 ({url}) ...")
        _download(url, tarball)
    print("Extracting ESC-50 ...")
    with tarfile.open(tarball, "r:gz") as tar:
        try:
            tar.extractall(dest, filter="data")
        except TypeError:  # Python < 3.12 has no extraction filter
            tar.extractall(dest)
    extracted = next(p for p in dest.iterdir() if p.is_dir() and p.name != "repo")
    extracted.rename(repo_dir)
    return repo_dir


PROGRESS_EVERY_BYTES = 250 * 1 << 20  # print every ~250 MB downloaded


def _copy_with_progress(resp, out, label: str, start_bytes: int = 0) -> None:
    """Copy resp -> out printing downloaded size every ~250 MB."""
    done = start_bytes
    next_report = done + PROGRESS_EVERY_BYTES
    while True:
        chunk = resp.read(CHUNK)
        if not chunk:
            break
        out.write(chunk)
        done += len(chunk)
        if done >= next_report:
            print(f"  {label}: {done / 1e9:.2f} GB downloaded", flush=True)
            next_report = done + PROGRESS_EVERY_BYTES


def fetch_musan(raw_dir: Path, url: str) -> Path:
    """Download musan.tar.gz with resume support (.part + Range)."""
    dest = raw_dir / "musan"
    dest.mkdir(parents=True, exist_ok=True)
    tarball = dest / "musan.tar.gz"
    if tarball.exists():
        return tarball
    part = dest / "musan.tar.gz.part"
    have = part.stat().st_size if part.exists() else 0
    headers = {"User-Agent": "trino-ml"}
    if have:
        headers["Range"] = f"bytes={have}-"
    print(f"Downloading MUSAN ({url}) ... resuming at {have / 1e9:.2f} GB")
    req = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(req) as resp:
        if have and resp.status != 206:  # server ignored Range: restart clean
            part.unlink(missing_ok=True)
            resp.close()
            return fetch_musan(raw_dir, url)
        mode = "ab" if have else "wb"
        with part.open(mode) as out:
            _copy_with_progress(resp, out, "MUSAN", start_bytes=have)
    part.rename(tarball)
    print(f"MUSAN download complete: {tarball}")
    return tarball


def _download(url: str, dest: Path) -> None:
    part = dest.with_suffix(dest.suffix + ".part")
    req = urllib.request.Request(url, headers={"User-Agent": "trino-ml"})
    with urllib.request.urlopen(req) as resp, part.open("wb") as out:
        _copy_with_progress(resp, out, dest.name)
    part.rename(dest)


def _all_rows(out_dir: Path) -> pd.DataFrame:
    rows_path = out_dir / "windows_rows.jsonl"
    rows = []
    if rows_path.exists():
        for line in rows_path.read_text(encoding="utf-8").splitlines():
            if line.strip():
                rows.append(json.loads(line))
    if not rows:
        raise RuntimeError("No negative windows were produced; check the sources.")
    df = pd.DataFrame(rows)
    return df.drop_duplicates("window_id").reset_index(drop=True)


def _flac_rel(row: pd.Series) -> str:
    """Audio path relative to out_dir/audio for a windows.parquet row."""
    if row["source"] == "esc50":
        return f"esc50/{row['window_id']}.flac"
    return f"musan/{row['category'].removeprefix('musan_')}/{row['window_id']}.flac"


def _rel_map(df: pd.DataFrame) -> dict[str, str]:
    return {row["window_id"]: _flac_rel(row) for _, row in df.iterrows()}


def _trim_to_budget(df: pd.DataFrame, out_dir: Path, max_bytes: int) -> pd.DataFrame:
    """Drop lowest-RMS windows proportionally per category until under budget."""
    audio_root = out_dir / "audio"

    def total() -> int:
        return sum(f.stat().st_size for f in audio_root.rglob("*.flac"))

    while total() > max_bytes:
        excess_frac = (total() - max_bytes) / max_bytes
        drop_ids = []
        for _, group in df.groupby("category"):
            n_drop = max(1, int(math.ceil(len(group) * excess_frac)))
            drop_ids.extend(group.nsmallest(n_drop, "rms")["window_id"].tolist())
        if not drop_ids:
            break
        drop_set = set(drop_ids)
        rel = _rel_map(df)
        for window_id in drop_ids:
            (audio_root / rel[window_id]).unlink(missing_ok=True)
        df = df[~df["window_id"].isin(drop_set)]
        print(f"Budget trim: removed {len(drop_ids)} windows, {total() / 1e9:.2f} GB")
    return df


def _cap_musan_categories(df: pd.DataFrame, out_dir: Path) -> pd.DataFrame:
    """Keep at most ~MUSAN_TARGET_PER_CATEGORY musan windows per category."""
    audio_root = out_dir / "audio"
    rel = _rel_map(df)
    for category in ("musan_music", "musan_speech"):
        group = df[df["category"] == category]
        if len(group) <= MUSAN_TARGET_PER_CATEGORY:
            continue
        keep = group.nlargest(MUSAN_TARGET_PER_CATEGORY, "rms")["window_id"]
        drop = group[~group["window_id"].isin(keep)]
        for window_id in drop["window_id"]:
            (audio_root / rel[window_id]).unlink(missing_ok=True)
        df = df[~df["window_id"].isin(drop["window_id"])]
        print(f"MUSAN cap: kept {len(keep)} of {len(group)} {category} windows")
    return df


def _write_outputs(df: pd.DataFrame, out_dir: Path) -> tuple[pd.DataFrame, pd.DataFrame]:
    """Write windows.parquet + credits.csv; return (df, credits)."""
    kept_ids = set(df["window_id"])
    # Remove FLACs whose rows were dropped by caps/budget.
    for f in (out_dir / "audio").rglob("*.flac"):
        if f.stem not in kept_ids:
            f.unlink()

    out = df[
        [
            "window_id",
            "category",
            "split",
            "label",
            "start_s",
            "rms",
            "source",
            "source_file",
        ]
    ].copy()
    out = out.sort_values(["source", "category", "window_id"]).reset_index(drop=True)
    out.to_parquet(out_dir / "windows.parquet", index=False)

    credits_rows = []
    seen_files = set()
    for _, row in df.iterrows():
        key = (row["source"], row["source_file"])
        if key in seen_files:
            continue
        seen_files.add(key)
        if row["source"] == "esc50":
            credit = ESC50_CREDIT
        else:
            credit = {**MUSAN_CREDIT, "author": row.get("musan_author", "MUSAN corpus")}
        credits_rows.append(
            {
                "file": row["source_file"],
                "origin": credit["origin"],
                "author": credit["author"],
                "license": credit["license"],
            }
        )
    credits = pd.DataFrame(credits_rows).sort_values(["origin", "file"]).reset_index(drop=True)
    credits.to_csv(out_dir / "credits.csv", index=False)
    return out, credits


def list_negatives() -> None:
    """Dry-run: report what `data negatives` would download and produce."""
    from trino_ml.config import load_configs

    configs = load_configs().sources
    print("== ESC-50 ==")
    print(f"  repo: {configs.esc50.repo} @ {configs.esc50.revision}")
    print("  ~2000 wav (5 s, 44.1 kHz); bird classes excluded -> ~1840 windows")
    print("  splits: folds 1-3 train / 4 val / 5 test")
    print("== MUSAN ==")
    musan = configs.musan
    url = getattr(musan, "openslr_url", None)
    if url:
        try:
            req = urllib.request.Request(url, method="HEAD")
            size = int(urllib.request.urlopen(req).headers.get("Content-Length", 0))
            print(f"  archive: {url} ({size / 1e9:.2f} GB, streamed; noise/ skipped)")
        except Exception as e:
            print(f"  archive: {url} (size check failed: {e})")
    print(f"  folders: {', '.join(musan.folders)}; ~{MUSAN_TARGET_PER_CATEGORY} windows/category")
    print("  split per file (seeded hash): 65% train / 10% val / 25% test")
    print("== Output ==")
    print("  trino-data/negatives/: windows.parquet + audio/ + credits.csv")
    print("  budget: <= 0.3 GB; synthetic noise/silence generated at train time")


def run_negatives(
    settings: Settings,
    raw_dir: Path,
    compact_dir: Path,
    max_gb: float = 0.3,
    smoke: bool = False,
    force: bool = False,
    list_only: bool = False,
) -> dict:
    """Build negative windows and upload to trino-data/negatives/."""
    if list_only:
        list_negatives()
        return {"list_only": True}

    from trino_ml.config import load_configs

    configs = load_configs()
    out_dir = compact_dir / ("negatives_smoke" if smoke else "negatives")
    out_dir.mkdir(parents=True, exist_ok=True)

    data_repo = settings.hf_data_repo
    done_remote = False
    parquet_remote = (
        data_repo
        and not smoke
        and not force
        and store.file_exists(data_repo, "negatives/windows.parquet", "dataset", settings)
    )
    if parquet_remote:
        try:
            n_remote = sum(
                1
                for item in store.api_for(settings).list_repo_tree(
                    data_repo,
                    path_in_repo="negatives/audio",
                    repo_type="dataset",
                    recursive=True,
                )
                if isinstance(item, RepoFile)
            )
            from huggingface_hub import hf_hub_download

            pq = hf_hub_download(
                repo_id=data_repo,
                filename="negatives/windows.parquet",
                repo_type="dataset",
                token=settings.hf_token,
            )
            expected = len(pd.read_parquet(pq))
            done_remote = n_remote == expected and expected > 0
            if not done_remote:
                print(
                    f"negatives/ is incomplete on HF ({n_remote} audio files "
                    f"vs {expected} windows); rebuilding."
                )
        except Exception:
            done_remote = False
    if done_remote:
        print(f"negatives/ already exists in {data_repo}; nothing to do.")
        print("(use --force to rebuild)")
        return {"skipped": True}

    seed = configs.audio.seed
    writer = _RowWriter(out_dir)
    try:
        # --- ESC-50 ---
        esc50_dir = fetch_esc50(raw_dir, configs.sources.esc50.revision or "")
        n_esc = process_esc50(esc50_dir, out_dir, smoke=smoke, writer=writer)
        print(f"ESC-50: {n_esc} files -> windows written")

        # --- MUSAN (plan B: OpenSLR archive, streamed) ---
        musan_cfg = configs.sources.musan
        url = getattr(musan_cfg, "openslr_url", None)
        if not url:
            raise RuntimeError("sources.yaml musan.openslr_url is not configured")
        tarball = fetch_musan(raw_dir, url)
        n_musan = process_musan(tarball, out_dir, seed, smoke=smoke, writer=writer)
        print(f"MUSAN: {n_musan} files read -> windows written")
    finally:
        writer.close()

    df = _all_rows(out_dir)
    print(f"Candidate windows: {len(df)}")
    print(df.groupby(["source", "category", "split"]).size().to_string())

    df = _cap_musan_categories(df, out_dir)
    df = _trim_to_budget(df, out_dir, int(max_gb * 1e9))

    out, credits = _write_outputs(df, out_dir)
    total_bytes = sum(f.stat().st_size for f in (out_dir / "audio").rglob("*.flac"))
    print(f"Windows written: {len(out)}")
    print(f"Audio size: {total_bytes / 1e9:.2f} GB (budget {max_gb} GB)")
    if total_bytes > max_gb * 1e9:
        raise RuntimeError(f"Final size {total_bytes / 1e9:.2f} GB exceeds budget {max_gb} GB")
    print(out.groupby(["source", "split"]).size().to_string())
    print(f"Credits rows: {len(credits)}")

    if smoke:
        print("Smoke run: files kept local, nothing uploaded.")
        return {"smoke": True, "windows": len(out), "bytes": total_bytes}

    if data_repo:
        store.upload_file(
            out_dir / "windows.parquet",
            data_repo,
            "negatives/windows.parquet",
            "dataset",
            settings,
            commit_message="data: add negatives windows.parquet",
        )
        store.upload_file(
            out_dir / "credits.csv",
            data_repo,
            "negatives/credits.csv",
            "dataset",
            settings,
            commit_message="data: add negatives credits.csv",
        )
        api = store.api_for(settings)
        # Prune remote files no longer in windows.parquet (same as birds/).
        try:
            remote_files = [
                item.path
                for item in api.list_repo_tree(
                    data_repo,
                    path_in_repo="negatives/audio",
                    repo_type="dataset",
                    recursive=True,
                )
                if isinstance(item, RepoFile)
            ]
            rel_by_id = {}
            for _, row in out.iterrows():
                if row["source"] == "esc50":
                    rel = f"esc50/{row['window_id']}.flac"
                else:
                    rel = f"musan/{row['category'].removeprefix('musan_')}/{row['window_id']}.flac"
                rel_by_id[row["window_id"]] = f"negatives/audio/{rel}"
            expected = set(rel_by_id.values())
            stale = [p for p in remote_files if p not in expected]
            for i in range(0, len(stale), 2000):
                api.delete_files(
                    data_repo,
                    stale[i : i + 2000],
                    repo_type="dataset",
                    commit_message="data: remove stale negative audio windows",
                )
            if stale:
                print(f"Removed {len(stale)} stale remote files under negatives/audio/")
        except Exception as e:
            print(f"Warning: could not prune remote audio ({e})")
        api.upload_folder(
            folder_path=str(out_dir / "audio"),
            path_in_repo="negatives/audio",
            repo_id=data_repo,
            repo_type="dataset",
            commit_message="data: add negatives audio windows",
        )
        print(f"Uploaded audio folder to {data_repo}/negatives/audio/")
    return {"windows": len(out), "bytes": total_bytes}
