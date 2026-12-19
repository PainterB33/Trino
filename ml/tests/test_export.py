"""Export tests (T1.9): ONNX export, PyTorch/ONNX parity, model_meta.json,
golden clips and bundle.zip, end to end on a fake compact dataset."""

import json
import zipfile
from pathlib import Path

import numpy as np
import pandas as pd
import pytest
import soundfile as sf
import torch

pytest.importorskip("torch")
pytest.importorskip("onnx")
pytest.importorskip("onnxruntime")

from trino_ml.config import NO_BIRD_LABEL, build_labels, load_configs  # noqa: E402
from trino_ml.settings import Settings  # noqa: E402
from trino_ml.train.baseline import run_baseline  # noqa: E402
from trino_ml.train.calibrate import run_calibrate  # noqa: E402
from trino_ml.train.evaluate import run_evaluate  # noqa: E402
from trino_ml.train.export import ONNX_OPSET, run_export  # noqa: E402
from trino_ml.train.trainer import run_training  # noqa: E402

SR = 32000
N = 16000


def _write_flac(path: Path, seed: int) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    rng = np.random.default_rng(seed)
    audio = (rng.standard_normal(N) * 0.05).astype(np.float32)
    sf.write(str(path), audio, SR, format="FLAC", subtype="PCM_16")


@pytest.fixture()
def env(tmp_path: Path):
    configs = load_configs()
    codes = configs.species.effective_codes[:2]
    audio = configs.audio.model_copy(update={"window_samples": N, "window_seconds": N / SR})
    configs = configs.model_copy(update={"audio": audio})
    labels = build_labels(configs.species)

    root = tmp_path / "data"
    for sub in ("birds", "negatives", "field"):
        (root / sub).mkdir(parents=True)

    bird_rows = []
    seed = 0
    for split, per_rec in (("train", 3), ("val", 2), ("test", 4)):
        for code in codes:
            for w in range(per_rec):
                wid = f"{code}_{split}_{w}"
                rec = f"{code}_{split}_rec{w // 2}"
                bird_rows.append((wid, rec, split, code))
                _write_flac(root / "birds" / "audio" / code / f"{wid}.flac", seed)
                seed += 1
    birds = pd.DataFrame(bird_rows, columns=["window_id", "recording_id", "split", "label"])
    birds.assign(start_s=0.0, rms=0.05, ebird_codes_secondary="")[
        [
            "window_id",
            "recording_id",
            "split",
            "label",
            "start_s",
            "rms",
            "ebird_codes_secondary",
        ]
    ].to_parquet(root / "birds" / "windows.parquet")

    neg_rows = []
    for split in ("train", "val", "test"):
        for w in range(3):
            wid = f"esc50_neg_{split}_{w}"
            neg_rows.append((wid, "rain", split, "esc50", f"n{split}{w}.wav"))
            _write_flac(root / "negatives" / "audio" / "esc50" / f"{wid}.flac", seed)
            seed += 1
        for cat, sub in (("musan_music", "music"), ("musan_speech", "speech")):
            for w in range(2):
                wid = f"{cat}_{split}_{w}"
                neg_rows.append((wid, cat, split, "musan", f"m/{cat}/{w}.wav"))
                _write_flac(root / "negatives" / "audio" / "musan" / sub / f"{wid}.flac", seed)
                seed += 1
    negatives = pd.DataFrame(
        neg_rows, columns=["window_id", "category", "split", "source", "source_file"]
    ).assign(label=NO_BIRD_LABEL, start_s=0.0, rms=0.05)
    negatives.to_parquet(root / "negatives" / "windows.parquet")

    field_rows = [
        ("seg_a", "f/a.ogg", [codes[0]]),
        ("seg_b", "f/b.ogg", [codes[1]]),
    ]
    field_df = pd.DataFrame(field_rows, columns=["segment_id", "source_file", "labels"]).assign(
        start_s=0.0, end_s=5.0, rms=0.05, source="birdset_test5s"
    )
    field_df.to_parquet(root / "field" / "segments.parquet", index=False)
    for i, (sid, *_rest) in enumerate(field_rows):
        _write_flac(root / "field" / "audio" / f"{sid}.flac", seed + i)

    settings = Settings(hf_token=None, hf_data_repo=None, hf_runs_repo=None)
    return configs, settings, root, tmp_path / "runs", labels


def _prepare_run(configs, settings, data_dir, runs_root, run_id: str) -> None:
    summary = run_training(
        settings,
        configs,
        data_dir,
        runs_root,
        run_id,
        "cnn",
        smoke=True,
        pretrained=False,
        device=torch.device("cpu"),
        num_workers=0,
    )
    assert summary["skipped"] is False
    out = run_calibrate(
        settings,
        configs,
        data_dir,
        runs_root,
        run_id,
        synthetic_per_kind=1,
        device=torch.device("cpu"),
        num_workers=0,
    )
    assert out["skipped"] is False
    ev = run_evaluate(
        settings,
        configs,
        data_dir,
        runs_root,
        run_id,
        final=True,
        synthetic_per_kind=1,
        device=torch.device("cpu"),
        num_workers=0,
    )
    assert ev["skipped"] is False


def test_run_export_end_to_end(env) -> None:
    configs, settings, data_dir, runs_root, labels = env
    run_id = "cnn-export"
    _prepare_run(configs, settings, data_dir, runs_root, run_id)

    out = run_export(
        settings,
        configs,
        data_dir,
        runs_root,
        run_id,
        golden_n=4,
        device=torch.device("cpu"),
    )
    assert out["skipped"] is False
    assert out["model"] == "cnn"
    assert out["max_parity_diff"] <= 1e-4
    assert out["golden_clips"] == 4

    export_dir = runs_root / run_id / "export"
    onnx_path = export_dir / "model.onnx"
    assert onnx_path.exists()
    assert onnx_path.stat().st_size == pytest.approx(out["onnx_mb"] * 1e6, rel=1e-3)

    meta = json.loads((export_dir / "model_meta.json").read_text())
    assert meta["schema_version"] == 1
    assert meta["model_version"] == run_id
    assert meta["model_kind"] == "cnn"
    assert meta["checkpoint"] == "best.pt"
    assert meta["labels"] == labels
    assert meta["labels"][-1] == NO_BIRD_LABEL
    assert meta["audio"]["window_samples"] == N
    assert meta["audio"]["sample_rate"] == SR
    assert meta["frontend"]["n_mels"] == configs.audio.n_mels
    assert meta["calibration"]["temperature"] > 0
    assert 0.0 <= meta["calibration"]["threshold_tau"] <= 1.0
    assert meta["metrics_summary"]["top1"] is not None
    assert meta["onnx"]["opset"] == ONNX_OPSET
    assert meta["onnx"]["input_name"] == "waveform"
    assert meta["onnx"]["output_name"] == "logits"
    assert meta["onnx"]["input_shape"] == [1, N]
    assert meta["onnx"]["output_shape"] == [1, len(labels)]
    assert meta["onnx"]["size_bytes"] == onnx_path.stat().st_size
    assert len(meta["onnx"]["sha256"]) == 64
    assert "non-commercial" in meta["license"]

    for name in ("metrics.json", "confusion_matrix.png"):
        assert (export_dir / name).exists(), name
    eval_metrics = json.loads((runs_root / run_id / "eval" / "metrics.json").read_text())
    bundle_metrics = json.loads((export_dir / "metrics.json").read_text())
    assert bundle_metrics["focal_test"]["top1"] == eval_metrics["focal_test"]["top1"]

    golden_json = export_dir / "golden" / "golden_expected.json"
    assert golden_json.exists()
    golden = json.loads(golden_json.read_text())
    assert golden["run_id"] == run_id
    assert golden["sample_rate"] == SR
    assert golden["sample_rate_48k"] == 48000
    assert len(golden["clips"]) == 4
    for clip in golden["clips"]:
        for key in ("file", "file_48k"):
            assert (export_dir / "golden" / clip[key]).exists(), clip[key]
        assert len(clip["logits"]) == len(labels)
        assert len(clip["logits_48k"]) == len(labels)
        assert clip["top1_label"] in labels
        assert clip["top1_idx"] == int(np.argmax(clip["logits"]))
        assert clip["top1_idx_48k"] == int(np.argmax(clip["logits_48k"]))

    bundle = export_dir / "bundle.zip"
    assert bundle.exists()
    with zipfile.ZipFile(bundle) as zf:
        names = set(zf.namelist())
    assert "model.onnx" in names
    assert "model_meta.json" in names
    assert "metrics.json" in names
    assert "confusion_matrix.png" in names
    assert "golden/golden_expected.json" in names
    for clip in golden["clips"]:
        assert f"golden/{clip['file']}" in names
        assert f"golden/{clip['file_48k']}" in names

    # second run skips (bundle.zip already exists locally)
    again = run_export(
        settings,
        configs,
        data_dir,
        runs_root,
        run_id,
        golden_n=4,
        device=torch.device("cpu"),
    )
    assert again["skipped"] is True


def test_export_requires_calibration(env) -> None:
    configs, settings, data_dir, runs_root, _ = env
    run_id = "cnn-no-cal"
    summary = run_training(
        settings,
        configs,
        data_dir,
        runs_root,
        run_id,
        "cnn",
        smoke=True,
        pretrained=False,
        device=torch.device("cpu"),
        num_workers=0,
    )
    assert summary["skipped"] is False
    run_evaluate(
        settings,
        configs,
        data_dir,
        runs_root,
        run_id,
        final=True,
        synthetic_per_kind=1,
        device=torch.device("cpu"),
        num_workers=0,
    )
    with pytest.raises(RuntimeError, match="calibration.json"):
        run_export(
            settings,
            configs,
            data_dir,
            runs_root,
            run_id,
            golden_n=2,
            device=torch.device("cpu"),
        )


def test_export_rejects_baseline(env) -> None:
    configs, settings, data_dir, runs_root, _ = env
    run_id = "baseline-export"
    summary = run_baseline(
        settings,
        configs,
        data_dir,
        runs_root,
        run_id,
        smoke=True,
        device=torch.device("cpu"),
        num_workers=0,
    )
    assert summary["skipped"] is False
    with pytest.raises(FileNotFoundError, match="best.pt or last.pt"):
        run_export(
            settings,
            configs,
            data_dir,
            runs_root,
            run_id,
            golden_n=2,
            device=torch.device("cpu"),
        )
