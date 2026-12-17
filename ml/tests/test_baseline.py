"""Baseline training tests on a fake compact dataset (T1.4)."""

import json
from pathlib import Path

import numpy as np
import pandas as pd
import pytest
import soundfile as sf
import yaml

pytest.importorskip("torch")

from trino_ml.config import load_configs  # noqa: E402
from trino_ml.settings import Settings  # noqa: E402
from trino_ml.train import baseline  # noqa: E402
from trino_ml.train.baseline import band_stats, run_baseline  # noqa: E402

SR = 32000
N = 16000  # short windows keep the test fast; the frontend handles any length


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

    root = tmp_path / "data"
    (root / "birds").mkdir(parents=True)
    (root / "negatives").mkdir(parents=True)

    bird_rows = []
    seed = 0
    for split, per_rec in (("train", 3), ("val", 2)):
        for code in codes:
            for w in range(per_rec):
                wid = f"{code}_{split}_{w}"
                rec = f"{code}_rec{split}"
                bird_rows.append((wid, rec, split, code))
                _write_flac(root / "birds" / "audio" / code / f"{wid}.flac", seed)
                seed += 1
    birds = pd.DataFrame(bird_rows, columns=["window_id", "recording_id", "split", "label"])
    birds.assign(start_s=0.0, rms=0.05, ebird_codes_secondary="")[
        ["window_id", "recording_id", "split", "label", "start_s", "rms", "ebird_codes_secondary"]
    ].to_parquet(root / "birds" / "windows.parquet")

    neg_rows = []
    for split in ("train", "val"):
        for w in range(3):
            wid = f"esc50_neg_{split}_{w}"
            neg_rows.append((wid, "rain", split, "esc50", f"n{w}.wav"))
            _write_flac(root / "negatives" / "audio" / "esc50" / f"{wid}.flac", seed)
            seed += 1
    negatives = pd.DataFrame(
        neg_rows, columns=["window_id", "category", "split", "source", "source_file"]
    ).assign(label="no_bird", start_s=0.0, rms=0.05)
    negatives.to_parquet(root / "negatives" / "windows.parquet")

    settings = Settings(hf_token=None, hf_data_repo=None, hf_runs_repo=None)
    return configs, settings, root, tmp_path / "runs"


def test_band_stats_shape() -> None:
    import torch

    logmel = torch.randn(2, 1, 128, 501)
    feats = band_stats(logmel)
    assert feats.shape == (2, 128 * len(baseline.BAND_STATS))
    assert np.isfinite(feats).all()


def test_run_baseline_end_to_end(env) -> None:
    configs, settings, data_dir, runs_root = env
    summary = run_baseline(
        configs=configs,
        settings=settings,
        data_dir=data_dir,
        runs_root=runs_root,
        run_id="baseline-test",
        device=None,
    )
    assert summary["skipped"] is False
    assert summary["best_C"] in baseline.C_GRID

    run_dir = runs_root / "baseline-test"
    for name in (
        "config.yaml",
        "env.txt",
        "git_commit.txt",
        "log.csv",
        "metrics.json",
        "model.joblib",
    ):
        assert (run_dir / name).exists(), name

    metrics = json.loads((run_dir / "metrics.json").read_text())
    assert metrics["model"] == "baseline"
    assert metrics["split"] == "val"
    assert metrics["n_train_windows"] == 9  # 6 birds + 3 negatives
    assert metrics["n_val_windows"] == 7  # 4 birds + 3 negatives
    for key in ("top1", "top3", "f1_macro"):
        assert 0.0 <= metrics[key] <= 1.0

    lines = (run_dir / "log.csv").read_text().strip().splitlines()
    assert len(lines) == 1 + len(baseline.C_GRID)

    import joblib

    bundle = joblib.load(run_dir / "model.joblib")
    assert bundle["kind"] == "baseline_logreg"
    assert bundle["feature"] == baseline.FEATURE_NAME

    cfg = yaml.safe_load((run_dir / "config.yaml").read_text())
    assert cfg["model"] == "baseline" and cfg["n_classes"] == len(bundle["labels"])


def test_run_baseline_skips_when_remote_metrics_exist(env, monkeypatch) -> None:
    configs, settings, data_dir, runs_root = env
    settings = Settings(hf_token="x", hf_data_repo=None, hf_runs_repo="u/trino-runs")
    monkeypatch.setattr(baseline.store, "file_exists", lambda *a, **k: True)
    summary = run_baseline(
        configs=configs,
        settings=settings,
        data_dir=data_dir,
        runs_root=runs_root,
        run_id="baseline-test",
    )
    assert summary["skipped"] is True
    assert not (runs_root / "baseline-test").exists()
