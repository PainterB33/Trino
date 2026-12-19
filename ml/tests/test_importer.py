"""import-run tests (T1.10): bundle validation and repo installation."""

import hashlib
import json
import zipfile
from pathlib import Path

import pytest

from trino_ml.config import build_labels, load_configs
from trino_ml.importer import import_run

ONNX_BYTES = b"\x08\x01fake-onnx-weights" * 100
PNG_BYTES = b"\x89PNG\r\n\x1a\n" + b"\x00" * 64


def _meta(labels: list[str], onnx: bytes) -> dict:
    audio = load_configs().audio
    return {
        "schema_version": 1,
        "model_version": "exp-04",
        "created_utc": "2026-12-19T00:00:00+00:00",
        "git_commit": "abc123",
        "dataset_revision": {"repo_commit": "x", "birdset_revision": "y"},
        "model_kind": "effnet",
        "checkpoint": "best.pt",
        "labels": labels,
        "audio": {
            "sample_rate": audio.sample_rate,
            "window_seconds": audio.window_seconds,
            "window_samples": audio.window_samples,
            "hop_seconds": audio.live_hop_seconds,
        },
        "frontend": {"n_fft": 1024, "hop_length": 320, "n_mels": 128},
        "calibration": {"temperature": 0.75, "threshold_tau": 0.45},
        "metrics_summary": {"top1": 0.8, "top3": 0.9, "f1_macro": 0.79},
        "onnx": {
            "opset": 18,
            "input_name": "waveform",
            "output_name": "logits",
            "input_shape": [1, audio.window_samples],
            "output_shape": [1, len(labels)],
            "size_bytes": len(onnx),
            "sha256": hashlib.sha256(onnx).hexdigest(),
        },
        "license": "PolyForm Noncommercial 1.0.0",
    }


def _golden(labels: list[str], n: int = 2) -> dict:
    return {
        "schema_version": 1,
        "run_id": "exp-04",
        "sample_rate": 32000,
        "window_samples": 160000,
        "sample_rate_48k": 48000,
        "window_samples_48k": 240000,
        "labels": labels,
        "clips": [
            {
                "id": f"g{i:04d}",
                "file": f"g{i:04d}.flac",
                "file_48k": f"g{i:04d}_48k.flac",
                "label": labels[i % (len(labels) - 1)],
                "label_idx": i % (len(labels) - 1),
                "logits": [0.01 * j for j in range(len(labels))],
                "top1_idx": 0,
                "top1_label": labels[0],
                "logits_48k": [0.01 * j for j in range(len(labels))],
                "top1_idx_48k": 0,
                "top1_label_48k": labels[0],
            }
            for i in range(n)
        ],
    }


def _write_bundle(path: Path, labels: list[str], *, tamper: str | None = None) -> None:
    meta = _meta(labels, ONNX_BYTES)
    golden = _golden(labels)
    entries = {
        "model.onnx": ONNX_BYTES,
        "model_meta.json": json.dumps(meta).encode(),
        "metrics.json": json.dumps({"run_id": "exp-04", "focal_test": {"top1": 0.8}}).encode(),
        "confusion_matrix.png": PNG_BYTES,
        "golden/golden_expected.json": json.dumps(golden).encode(),
    }
    for clip in golden["clips"]:
        entries[f"golden/{clip['file']}"] = b"flac32"
        entries[f"golden/{clip['file_48k']}"] = b"flac48"
    if tamper == "labels":
        meta["labels"] = ["wrong_code", "no_bird"]
        entries["model_meta.json"] = json.dumps(meta).encode()
    elif tamper == "sha":
        meta["onnx"]["sha256"] = "0" * 64
        entries["model_meta.json"] = json.dumps(meta).encode()
    elif tamper == "missing":
        del entries["confusion_matrix.png"]
    with zipfile.ZipFile(path, "w") as zf:
        for name, data in entries.items():
            zf.writestr(name, data)


@pytest.fixture()
def bundle(tmp_path: Path) -> Path:
    path = tmp_path / "bundle.zip"
    _write_bundle(path, build_labels(load_configs().species))
    return path


def test_import_run_happy_path(bundle: Path, tmp_path: Path) -> None:
    repo = tmp_path / "repo"
    out = import_run(bundle, repo)
    assert out["run_id"] == "exp-04"
    assert out["golden_clips"] == 2
    assert out["needs_git_add_f"] == []

    model_dir = repo / "app" / "app" / "src" / "main" / "assets" / "model"
    assert (model_dir / "model.onnx").read_bytes() == ONNX_BYTES
    meta = json.loads((model_dir / "model_meta.json").read_text())
    assert meta["model_version"] == "exp-04"

    for dest in (
        repo / "ml" / "results" / "exp-04" / "metrics.json",
        repo / "site" / "data" / "metrics.json",
    ):
        assert json.loads(dest.read_text())["run_id"] == "exp-04"
    assert (repo / "docs" / "evidence" / "golden_expected.json").exists()

    golden = repo / "golden"
    names = {p.name for p in golden.iterdir()}
    assert "g0000.flac" in names and "g0000_48k.flac" in names
    assert "g0001.flac" in names and "g0001_48k.flac" in names
    assert "golden_expected.json" in names  # travels with the clips for adb push


def test_import_run_rejects_wrong_labels(tmp_path: Path) -> None:
    labels = build_labels(load_configs().species)
    bundle = tmp_path / "bad.zip"
    _write_bundle(bundle, labels, tamper="labels")
    with pytest.raises(ValueError, match="species.yaml"):
        import_run(bundle, tmp_path / "repo")


def test_import_run_rejects_hash_mismatch(tmp_path: Path) -> None:
    labels = build_labels(load_configs().species)
    bundle = tmp_path / "bad.zip"
    _write_bundle(bundle, labels, tamper="sha")
    with pytest.raises(ValueError, match="sha256"):
        import_run(bundle, tmp_path / "repo")


def test_import_run_rejects_missing_entry(tmp_path: Path) -> None:
    labels = build_labels(load_configs().species)
    bundle = tmp_path / "bad.zip"
    _write_bundle(bundle, labels, tamper="missing")
    with pytest.raises(ValueError, match="confusion_matrix.png"):
        import_run(bundle, tmp_path / "repo")


def test_import_run_rejects_non_zip(tmp_path: Path) -> None:
    bad = tmp_path / "bad.zip"
    bad.write_bytes(b"not a zip")
    with pytest.raises(ValueError, match="not a zip"):
        import_run(bad, tmp_path / "repo")
