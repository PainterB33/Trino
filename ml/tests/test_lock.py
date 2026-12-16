"""Tests for lock.py: tree summary, local verification against the lock.
Fake data only; no network required."""

import json
from pathlib import Path
from types import SimpleNamespace

import pandas as pd

from trino_ml.data import lock


def _entry(path: str, size: int):
    return SimpleNamespace(path=path, size=size)


def test_summarize_entries_groups_by_folder():
    entries = [
        _entry("birds/audio/a.flac", 100),
        _entry("birds/audio/b.flac", 200),
        _entry("birds/windows.parquet", 50),
        _entry("negatives/windows.parquet", 30),
        _entry("manifests/splits.csv", 10),
        _entry("dataset_lock.json", 5),
    ]
    summary = lock.summarize_entries(entries)
    assert summary["birds"] == {"files": 3, "bytes": 350}
    assert summary["negatives"] == {"files": 1, "bytes": 30}
    assert summary["manifests"] == {"files": 1, "bytes": 10}
    assert summary["_root"] == {"files": 1, "bytes": 5}


def _fake_pull(tmp_path: Path) -> tuple[Path, dict]:
    """Build a minimal local pull + matching lock payload."""
    data = tmp_path / "data"
    for folder in lock.DATA_FOLDERS:
        (data / folder / "audio").mkdir(parents=True, exist_ok=True)
    (data / "birds" / "audio" / "w1.flac").write_bytes(b"x" * 100)
    (data / "birds" / "audio" / "w2.flac").write_bytes(b"x" * 100)
    (data / "negatives" / "audio" / "n1.flac").write_bytes(b"x" * 50)
    (data / "field" / "audio" / "s1.flac").write_bytes(b"x" * 50)
    pd.DataFrame({"a": [1, 2]}).to_parquet(data / "birds" / "windows.parquet")
    pd.DataFrame({"a": [1]}).to_parquet(data / "negatives" / "windows.parquet")
    pd.DataFrame({"a": [1]}).to_parquet(data / "field" / "segments.parquet")
    (data / "manifests" / "splits.csv").write_text("a,b\n1,2\n")
    (data / "manifests" / "species_counts.csv").write_text("a,b\n1,2\n")

    folders = {}
    for name in lock.DATA_FOLDERS:
        files = [f for f in (data / name).rglob("*") if f.is_file()]
        info = {
            "files": len(files),
            "bytes": sum(f.stat().st_size for f in files),
        }
        if name in lock.PARQUET_COUNTS:
            info["rows"] = len(pd.read_parquet(data / lock.PARQUET_COUNTS[name]))
        folders[name] = info
    manifests_sha = {
        f"manifests/{name}": lock.sha256_file(data / "manifests" / name)
        for name in ("splits.csv", "species_counts.csv")
    }
    payload = {
        "folders": folders,
        "manifests_sha256": manifests_sha,
        "total_bytes": 0,
        "repo": "u/repo",
        "repo_commit": "abc",
        "created_utc": "2026-01-01T00:00:00+00:00",
        "birdset_revision": "rev",
    }
    return data, payload


def test_verify_local_ok(tmp_path: Path):
    data, payload = _fake_pull(tmp_path)
    report = lock.verify_local(data, payload)
    assert report["ok"], report["mismatches"]


def test_verify_local_detects_missing_file(tmp_path: Path):
    data, payload = _fake_pull(tmp_path)
    (data / "birds" / "audio" / "w2.flac").unlink()
    report = lock.verify_local(data, payload)
    assert not report["ok"]
    assert any("birds.files" in m or "birds.bytes" in m for m in report["mismatches"])


def test_verify_local_detects_manifest_tampering(tmp_path: Path):
    data, payload = _fake_pull(tmp_path)
    (data / "manifests" / "splits.csv").write_text("tampered\n")
    report = lock.verify_local(data, payload)
    assert not report["ok"]
    assert any("splits.csv" in m for m in report["mismatches"])


def test_verify_local_detects_parquet_row_drift(tmp_path: Path):
    data, payload = _fake_pull(tmp_path)
    pd.DataFrame({"a": [1, 2, 3]}).to_parquet(data / "birds" / "windows.parquet")
    report = lock.verify_local(data, payload)
    assert not report["ok"]
    assert any("birds.rows" in m for m in report["mismatches"])


def test_lock_payload_roundtrip(tmp_path: Path):
    _, payload = _fake_pull(tmp_path)
    path = tmp_path / "dataset_lock.json"
    path.write_text(json.dumps(payload))
    assert json.loads(path.read_text())["repo"] == "u/repo"


def test_sha256_file_stable(tmp_path: Path):
    f = tmp_path / "f.bin"
    f.write_bytes(b"hello")
    assert lock.sha256_file(f) == lock.sha256_file(f)
    assert len(lock.sha256_file(f)) == 64


def test_budget_guard():
    # The >3 GB guard lives in collect_lock; verify the constant matches the
    # guide's dataset budget.
    assert lock.MAX_TOTAL_BYTES == 3_000_000_000
