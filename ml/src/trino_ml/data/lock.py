"""Dataset lock, pull and status (T0.11, RNF-016).

`data lock` seals trino-data: per-folder file counts and bytes, row counts of
the parquet manifests, sha256 of the CSV/parquet manifests, the sha of the
trino-data repo commit and the BirdSet revision -> dataset_lock.json, uploaded
to the repo root. It fails if the dataset exceeds 3 GB.

`data pull` downloads the whole compact dataset to /content/data with
snapshot_download (resumable) and verifies it against dataset_lock.json.

`data status` compares the current remote tree against the lock.
"""

import hashlib
import json
import os
from datetime import UTC, datetime
from pathlib import Path

import pandas as pd
from huggingface_hub import hf_hub_download, snapshot_download
from huggingface_hub.hf_api import RepoFile

from trino_ml import store
from trino_ml.settings import Settings

DATA_FOLDERS = ("birds", "negatives", "field", "manifests")
MANIFEST_FILES = [
    "manifest_raw.parquet",
    "splits.csv",
    "species_counts.csv",
    "field_support.csv",
]
PARQUET_COUNTS = {
    "birds": "birds/windows.parquet",
    "negatives": "negatives/windows.parquet",
    "field": "field/segments.parquet",
}
MAX_TOTAL_BYTES = 3_000_000_000
LOCK_FILENAME = "dataset_lock.json"


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def remote_entries(repo: str, settings: Settings) -> list[RepoFile]:
    return [
        item
        for item in store.api_for(settings).list_repo_tree(
            repo, repo_type="dataset", recursive=True
        )
        if isinstance(item, RepoFile)
    ]


def summarize_entries(entries: list[RepoFile]) -> dict[str, dict[str, int]]:
    """files/bytes per top-level folder (and '_root' for loose files)."""
    summary: dict[str, dict[str, int]] = {}
    for item in entries:
        top = item.path.split("/", 1)[0] if "/" in item.path else "_root"
        bucket = summary.setdefault(top, {"files": 0, "bytes": 0})
        bucket["files"] += 1
        bucket["bytes"] += item.size or 0
    return summary


def _download(repo: str, filename: str, settings: Settings) -> Path:
    return Path(
        hf_hub_download(
            repo_id=repo,
            filename=filename,
            repo_type="dataset",
            token=settings.hf_token,
        )
    )


def _parquet_rows(repo: str, filename: str, settings: Settings) -> int | None:
    try:
        return len(pd.read_parquet(_download(repo, filename, settings)))
    except Exception:
        return None


def collect_lock(settings: Settings) -> dict:
    """Build the dataset_lock.json payload from the remote repo."""
    from trino_ml.config import load_configs

    repo = settings.hf_data_repo
    if not repo:
        raise ValueError("HF_DATA_REPO is not defined")
    entries = remote_entries(repo, settings)
    if not entries:
        raise RuntimeError(f"{repo} is empty; run the data steps first.")
    summary = summarize_entries(entries)

    folders: dict[str, dict] = {}
    for name in DATA_FOLDERS:
        bucket = summary.get(name, {"files": 0, "bytes": 0})
        if bucket["files"] == 0:
            raise RuntimeError(f"{repo}/{name}/ is missing or empty; finish F0 first.")
        info = dict(bucket)
        parquet = PARQUET_COUNTS.get(name)
        if parquet:
            rows = _parquet_rows(repo, parquet, settings)
            if rows is not None:
                info["rows"] = rows
        folders[name] = info

    manifests_sha = {}
    for name in MANIFEST_FILES:
        filename = f"manifests/{name}"
        if any(item.path == filename for item in entries):
            manifests_sha[filename] = sha256_file(_download(repo, filename, settings))
    if not manifests_sha:
        raise RuntimeError(f"{repo}/manifests/ has none of the expected files.")

    repo_commit = store.api_for(settings).dataset_info(repo).sha
    total_bytes = sum(bucket["bytes"] for bucket in summary.values())
    if total_bytes > MAX_TOTAL_BYTES:
        raise RuntimeError(
            f"Dataset is {total_bytes / 1e9:.2f} GB, over the {MAX_TOTAL_BYTES / 1e9:.0f} GB "
            "budget; reduce windows before locking."
        )
    return {
        "schema_version": 1,
        "repo": repo,
        "repo_commit": repo_commit,
        "created_utc": datetime.now(UTC).isoformat(timespec="seconds"),
        "birdset_revision": load_configs().sources.birdset.revision,
        "total_bytes": total_bytes,
        "folders": folders,
        "manifests_sha256": manifests_sha,
    }


def run_lock(settings: Settings, compact_dir: Path) -> dict:
    """Write dataset_lock.json locally and upload it to trino-data/."""
    lock = collect_lock(settings)
    local = compact_dir / LOCK_FILENAME
    compact_dir.mkdir(parents=True, exist_ok=True)
    local.write_text(json.dumps(lock, indent=2) + "\n", encoding="utf-8")
    store.upload_file(
        local,
        lock["repo"],
        LOCK_FILENAME,
        "dataset",
        settings,
        commit_message="data: add dataset_lock.json",
    )
    print(f"dataset_lock.json written and uploaded to {lock['repo']}/{LOCK_FILENAME}")
    print(
        f"Total: {lock['total_bytes'] / 1e9:.2f} GB "
        f"(commit {lock['repo_commit'][:12]}, BirdSet {str(lock['birdset_revision'])[:12]})"
    )
    for name, info in lock["folders"].items():
        rows = f", {info['rows']} rows" if "rows" in info else ""
        print(f"  {name}: {info['files']} files, {info['bytes'] / 1e9:.2f} GB{rows}")
    return lock


def local_summary(data_dir: Path) -> dict[str, dict[str, int]]:
    """files/bytes per DATA_FOLDERS folder under a local pull."""
    summary: dict[str, dict[str, int]] = {}
    for name in DATA_FOLDERS:
        folder = data_dir / name
        files = [f for f in folder.rglob("*") if f.is_file()] if folder.exists() else []
        summary[name] = {
            "files": len(files),
            "bytes": sum(f.stat().st_size for f in files),
        }
    return summary


def verify_local(data_dir: Path, lock: dict) -> dict:
    """Compare a local pull against dataset_lock.json. Returns a report."""
    local = local_summary(data_dir)
    mismatches: list[str] = []
    for name, expected in lock["folders"].items():
        got = local.get(name, {"files": 0, "bytes": 0})
        for key in ("files", "bytes"):
            if got[key] != expected[key]:
                mismatches.append(f"{name}.{key}: lock={expected[key]} local={got[key]}")
        parquet = PARQUET_COUNTS.get(name)
        if parquet and "rows" in expected:
            local_pq = data_dir / parquet
            try:
                rows = len(pd.read_parquet(local_pq))
            except Exception:
                rows = None
            if rows != expected["rows"]:
                mismatches.append(f"{name}.rows: lock={expected['rows']} local={rows}")
    for filename, expected_hash in lock["manifests_sha256"].items():
        local_file = data_dir / filename
        got_hash = sha256_file(local_file) if local_file.exists() else None
        if got_hash != expected_hash:
            mismatches.append(f"{filename}: sha256 mismatch")
    return {"ok": not mismatches, "mismatches": mismatches}


def run_pull(settings: Settings, data_dir: Path) -> dict:
    """Download trino-data to data_dir and verify it against the lock."""
    repo = settings.hf_data_repo
    if not repo:
        raise ValueError("HF_DATA_REPO is not defined")
    data_dir.mkdir(parents=True, exist_ok=True)
    mode = "hf_transfer" if os.environ.get("HF_HUB_ENABLE_HF_TRANSFER") == "1" else "standard"
    print(f"Downloading {repo} -> {data_dir} ({mode} downloader) ...")
    snapshot_download(
        repo_id=repo,
        repo_type="dataset",
        local_dir=str(data_dir),
        token=settings.hf_token,
        # 16 concurrent files stays under the Hub resolver quota
        # (~5k requests / 5 min on the free tier); higher risks HTTP 429s.
        max_workers=16,
    )
    lock_path = data_dir / LOCK_FILENAME
    if not lock_path.exists():
        raise RuntimeError(f"{lock_path} not found after download; run 'data lock' first.")
    lock = json.loads(lock_path.read_text(encoding="utf-8"))
    report = verify_local(data_dir, lock)
    total = sum(f.stat().st_size for f in data_dir.rglob("*") if f.is_file())
    print(f"Pulled {total / 1e9:.2f} GB (lock total {lock['total_bytes'] / 1e9:.2f} GB)")
    if report["ok"]:
        print("Verification: OK — counts, sizes and manifest hashes match the lock.")
    else:
        print("Verification: FAILED")
        for mismatch in report["mismatches"]:
            print(f"  - {mismatch}")
    return report


def run_status(settings: Settings) -> dict:
    """Compare the remote trino-data tree against dataset_lock.json."""
    repo = settings.hf_data_repo
    if not repo:
        raise ValueError("HF_DATA_REPO is not defined")
    lock_path = _download(repo, LOCK_FILENAME, settings)
    lock = json.loads(lock_path.read_text(encoding="utf-8"))
    remote = summarize_entries(remote_entries(repo, settings))
    print(f"Lock: commit {lock['repo_commit'][:12]}, created {lock['created_utc']}")
    print(f"BirdSet revision: {str(lock['birdset_revision'])[:12]}")
    mismatches = []
    for name in DATA_FOLDERS:
        expected = lock["folders"].get(name, {})
        got = remote.get(name, {"files": 0, "bytes": 0})
        status = "OK" if got == {k: expected.get(k) for k in ("files", "bytes")} else "DIFF"
        if status == "DIFF":
            mismatches.append(name)
        print(
            f"  {name}: {got['files']} files / {got['bytes'] / 1e9:.2f} GB "
            f"(lock: {expected.get('files')} / {expected.get('bytes', 0) / 1e9:.2f} GB) {status}"
        )
    total = sum(b["bytes"] for b in remote.values())
    print(f"Total remote: {total / 1e9:.2f} GB (lock: {lock['total_bytes'] / 1e9:.2f} GB)")
    print("Status:", "MATCHES lock" if not mismatches else f"DIFFERS in {mismatches}")
    return {"ok": not mismatches, "mismatches": mismatches}
