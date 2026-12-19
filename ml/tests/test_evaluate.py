"""Evaluation tests (T1.8): one-shot test/field/rejection metrics, the
--final guard and the eval_exists protection, end to end on fake data."""

import json
from pathlib import Path

import numpy as np
import pandas as pd
import pytest
import soundfile as sf
import torch

pytest.importorskip("torch")
pytest.importorskip("matplotlib")

from trino_ml.config import NO_BIRD_LABEL, build_labels, load_configs  # noqa: E402
from trino_ml.settings import Settings  # noqa: E402
from trino_ml.train.baseline import run_baseline  # noqa: E402
from trino_ml.train.evaluate import (  # noqa: E402
    _field_table,
    _recording_metrics,
    _top3_indices,
    run_evaluate,
)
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
    no_bird_idx = labels.index(NO_BIRD_LABEL)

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
        ("seg_c", "f/c.ogg", [codes[0], codes[1]]),
    ]
    field_df = pd.DataFrame(field_rows, columns=["segment_id", "source_file", "labels"]).assign(
        start_s=0.0, end_s=5.0, rms=0.05, source="birdset_test5s"
    )
    field_df.to_parquet(root / "field" / "segments.parquet", index=False)
    for i, (sid, *_rest) in enumerate(field_rows):
        _write_flac(root / "field" / "audio" / f"{sid}.flac", seed + i)

    settings = Settings(hf_token=None, hf_data_repo=None, hf_runs_repo=None)
    return configs, settings, root, tmp_path / "runs", no_bird_idx


def test_run_evaluate_requires_final(env) -> None:
    configs, settings, data_dir, runs_root, _ = env
    with pytest.raises(ValueError, match="--final"):
        run_evaluate(
            settings,
            configs,
            data_dir,
            runs_root,
            "x",
            final=False,
            device=torch.device("cpu"),
        )


def test_recording_metrics_averages_probabilities() -> None:
    # Two recordings, two windows each; perfect one-hot species probs.
    species_probs = np.array(
        [
            [0.9, 0.1],
            [0.8, 0.2],
            [0.1, 0.9],
            [0.2, 0.8],
        ]
    )
    rec_ids = ["rec_a", "rec_a", "rec_b", "rec_b"]
    y = np.array([0, 0, 1, 1])
    out = _recording_metrics(species_probs, rec_ids, y)
    assert out["n_recordings"] == 2
    assert out["top1"] == pytest.approx(1.0)
    assert out["top3"] == pytest.approx(1.0)


def test_field_table_recall_at_3() -> None:
    probs = np.array(
        [
            [0.70, 0.10, 0.10, 0.10],  # truth {0}: hit
            [0.10, 0.60, 0.20, 0.10],  # truth {1}: hit
            [0.50, 0.40, 0.06, 0.04],  # truth {2}: hit (idx 2 in top-3)
            [0.40, 0.35, 0.20, 0.05],  # truth {1,3}: hit via 1
            [0.50, 0.30, 0.15, 0.05],  # truth {3}: miss (3 outside top-3)
        ]
    )
    multi_hot = np.array(
        [
            [1, 0, 0, 0],
            [0, 1, 0, 0],
            [0, 0, 1, 0],
            [0, 1, 0, 1],
            [0, 0, 0, 1],
        ],
        dtype=np.float32,
    )
    labels = ["a", "b", "c", "d"]
    rows, accuracy = _field_table(multi_hot, _top3_indices(probs), labels)
    assert accuracy == pytest.approx(4 / 5)
    by_code = {r["ebird_code"]: r for r in rows}
    assert by_code["a"]["recall_at_3"] == pytest.approx(1.0)
    assert by_code["b"]["recall_at_3"] == pytest.approx(1.0)
    assert by_code["c"]["recall_at_3"] == pytest.approx(1.0)
    assert by_code["d"]["recall_at_3"] == pytest.approx(0.0)
    assert by_code["d"]["positive_segments"] == 2
    assert all(not r["evaluable"] for r in rows)  # support < FIELD_EVALUABLE_MIN


def _assert_eval_outputs(runs_root: Path, run_id: str, model: str) -> dict:
    eval_dir = runs_root / run_id / "eval"
    for name in (
        "metrics.json",
        "confusion_matrix.png",
        "per_species.csv",
        "field.csv",
        "report.md",
    ):
        assert (eval_dir / name).exists(), name
    payload = json.loads((eval_dir / "metrics.json").read_text())
    assert payload["run_id"] == run_id
    assert payload["model"] == model
    assert payload["focal_test"]["n_windows"] == 8  # 2 codes x 4 test windows
    assert payload["recordings"]["n_recordings"] == 4
    assert payload["field"]["n_segments"] == 3
    assert set(payload["rejection"]["by_group"]) == {
        "esc50",
        "musan_music",
        "musan_speech",
        "synthetic",
    }
    assert payload["calibration"]["source"] == "fitted_on_validation"
    return payload


def test_run_evaluate_cnn_end_to_end(env) -> None:
    configs, settings, data_dir, runs_root, _ = env
    run_id = "cnn-eval"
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

    out = run_evaluate(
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
    assert out["skipped"] is False
    payload = _assert_eval_outputs(runs_root, run_id, "cnn")
    assert payload["checkpoint"] == "best.pt"
    assert 0.0 <= payload["rejection"]["false_acceptance"] <= 1.0
    assert 0.0 <= payload["rejection"]["bird_coverage"] <= 1.0

    # second run refuses; --allow-rerun recomputes
    again = run_evaluate(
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
    assert again["skipped"] is True
    forced = run_evaluate(
        settings,
        configs,
        data_dir,
        runs_root,
        run_id,
        final=True,
        allow_rerun=True,
        synthetic_per_kind=1,
        device=torch.device("cpu"),
        num_workers=0,
    )
    assert forced["skipped"] is False


def test_run_evaluate_baseline_end_to_end(env) -> None:
    configs, settings, data_dir, runs_root, _ = env
    run_id = "baseline-eval"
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

    out = run_evaluate(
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
    assert out["skipped"] is False
    payload = _assert_eval_outputs(runs_root, run_id, "baseline")
    assert payload["checkpoint"] == "model.joblib"
    assert payload["calibration"]["source"] == "fitted_on_validation"
