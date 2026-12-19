"""Calibration tests (T1.7): temperature, tau selection, ECE and the
end-to-end run_calibrate on a fake compact dataset."""

import inspect
import json
from pathlib import Path

import numpy as np
import pandas as pd
import pytest
import soundfile as sf
import torch

pytest.importorskip("torch")

from trino_ml.config import NO_BIRD_LABEL, build_labels, load_configs  # noqa: E402
from trino_ml.settings import Settings  # noqa: E402
from trino_ml.train import calibrate  # noqa: E402
from trino_ml.train.calibrate import (  # noqa: E402
    accept_scores,
    choose_tau,
    expected_calibration_error,
    fit_temperature,
    risk_coverage_curve,
    run_calibrate,
    temperature_scaled_probs,
)
from trino_ml.train.trainer import run_training  # noqa: E402

SR = 32000
N = 16000


def test_choose_tau_signature_only_accepts_validation() -> None:
    """The tau selector cannot receive test data (RN-09 guard, T1.7)."""
    params = set(inspect.signature(choose_tau).parameters)
    assert params == {"neg_val_scores", "bird_val_scores", "max_false_accept"}
    assert not any("test" in p for p in params)
    with pytest.raises(TypeError):
        choose_tau(
            neg_val_scores=np.array([0.9]),
            bird_val_scores=np.array([0.9]),
            test_scores=np.array([0.1]),
        )


def test_choose_tau_smallest_threshold_with_fa_limit() -> None:
    # 100 negatives: 90 confident-reject (0.1), 6 mid (0.9), 4 high (0.95).
    # allowed = floor(0.05 * 100) = 5 -> tau must sit above the 0.9 plateau.
    neg = np.array([0.1] * 90 + [0.9] * 6 + [0.95] * 4)
    bird = np.array([0.5] * 50 + [0.95] * 50)
    out = choose_tau(neg, bird)
    assert out["false_acceptance"] <= 0.05
    assert out["tau"] > 0.9
    assert out["tau"] <= 0.95
    # smallest feasible tau -> only the four 0.95 negatives are accepted
    assert out["false_acceptance"] == pytest.approx(0.04)
    # coverage counts bird scores >= tau: the fifty 0.95 birds
    assert out["coverage"] == pytest.approx(0.5)


def test_choose_tau_all_rejected_negatives() -> None:
    neg = np.full(20, -np.inf)  # argmax was always no_bird
    bird = np.linspace(0.0, 1.0, 20)
    out = choose_tau(neg, bird)
    assert out["tau"] == 0.0
    assert out["false_acceptance"] == 0.0
    assert out["coverage"] == pytest.approx(1.0)


def test_choose_tau_needs_negatives() -> None:
    with pytest.raises(ValueError, match="at least one"):
        choose_tau(np.array([]), np.array([0.5]))


def test_fit_temperature_recovers_scale() -> None:
    rng = np.random.default_rng(0)
    n_classes = 8
    logits = rng.normal(0, 1, size=(400, n_classes))
    labels = rng.integers(0, n_classes, size=400)
    t = fit_temperature(logits, labels)
    assert calibrate.TEMPERATURE_BOUNDS[0] <= t <= calibrate.TEMPERATURE_BOUNDS[1]

    def nll(temp: float) -> float:
        p = temperature_scaled_probs(logits, temp)
        return float(-np.log(p[np.arange(len(labels)), labels] + 1e-12).mean())

    # the fitted T must not be worse than T=1 on the same logits
    assert nll(t) <= nll(1.0) + 1e-6


def test_temperature_scaled_probs_rows_sum_to_one() -> None:
    logits = np.array([[2.0, -1.0, 0.5], [0.0, 0.0, 0.0]])
    probs = temperature_scaled_probs(logits, 1.7)
    assert probs.shape == logits.shape
    assert np.allclose(probs.sum(axis=1), 1.0)


def test_accept_scores_policy() -> None:
    # 3 classes, no_bird index 2. Row 0: species argmax -> max species prob.
    # Row 1: no_bird argmax -> -inf (never accepted). Row 2: species argmax.
    probs = np.array(
        [
            [0.7, 0.2, 0.1],
            [0.2, 0.3, 0.5],
            [0.1, 0.6, 0.3],
        ]
    )
    scores = accept_scores(probs, no_bird_idx=2)
    assert scores[0] == pytest.approx(0.7)
    assert scores[1] == -np.inf
    assert scores[2] == pytest.approx(0.6)


def test_expected_calibration_error_perfect_and_random() -> None:
    labels = np.array([0, 1, 0, 1])
    perfect = np.array(
        [
            [0.99, 0.01],
            [0.01, 0.99],
            [0.98, 0.02],
            [0.02, 0.98],
        ]
    )
    assert expected_calibration_error(perfect, labels) < 0.05
    # confident and always wrong -> high ECE
    all_zero = np.zeros(4, dtype=int)
    wrong = np.tile(np.array([[0.01, 0.99]]), (4, 1))
    assert expected_calibration_error(wrong, all_zero) > 0.9


def test_risk_coverage_curve_shape() -> None:
    scores = np.array([0.9, 0.8, 0.7, 0.1])
    correct = np.array([1.0, 1.0, 0.0, 1.0])
    curve = risk_coverage_curve(scores, correct, n_points=4)
    assert len(curve) == 4
    assert curve[-1]["coverage"] == pytest.approx(1.0)
    # the single mistake sits at rank 3, so risk stays 0 until coverage > 0.75
    assert curve[0]["risk"] == 0.0
    assert curve[-1]["risk"] == pytest.approx(0.25)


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
    (root / "birds").mkdir(parents=True)
    (root / "negatives").mkdir(parents=True)

    bird_rows = []
    seed = 0
    for split, per_rec in (("train", 3), ("val", 2)):
        for code in codes:
            for w in range(per_rec):
                wid = f"{code}_{split}_{w}"
                bird_rows.append((wid, f"{code}_rec{split}", split, code))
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
    for split in ("train", "val"):
        for w in range(3):
            wid = f"esc50_neg_{split}_{w}"
            neg_rows.append((wid, "rain", split, "esc50", f"n{w}.wav"))
            _write_flac(root / "negatives" / "audio" / "esc50" / f"{wid}.flac", seed)
            seed += 1
    for w in range(2):
        wid = f"musan_music_val_{w}"
        neg_rows.append((wid, "musan_music", "val", "musan", f"m/{w}.wav"))
        _write_flac(root / "negatives" / "audio" / "musan" / "music" / f"{wid}.flac", seed)
        seed += 1
    negatives = pd.DataFrame(
        neg_rows, columns=["window_id", "category", "split", "source", "source_file"]
    ).assign(label=NO_BIRD_LABEL, start_s=0.0, rms=0.05)
    negatives.to_parquet(root / "negatives" / "windows.parquet")

    settings = Settings(hf_token=None, hf_data_repo=None, hf_runs_repo=None)
    return configs, settings, root, tmp_path / "runs", no_bird_idx


def test_run_calibrate_end_to_end(env) -> None:
    configs, settings, data_dir, runs_root, no_bird_idx = env
    run_id = "cnn-cal"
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
    assert out["tau"] >= 0.0
    assert out["false_acceptance"] <= 0.05 + 1e-9

    cal_path = runs_root / run_id / "calibration.json"
    assert cal_path.exists()
    payload = json.loads(cal_path.read_text())
    assert payload["run_id"] == run_id
    assert payload["model"] == "cnn"
    assert payload["checkpoint"] == "best.pt"
    assert payload["n_classes"] == len(payload["labels"])
    assert payload["no_bird_index"] == no_bird_idx
    assert payload["temperature"] > 0
    assert 0.0 <= payload["tau"] <= 1.0
    val = payload["validation"]
    assert val["false_acceptance"] <= payload["max_false_acceptance"] + 1e-9
    assert val["n_bird"] == 4
    assert val["n_negative"] == 5 + 4  # 3 esc50 + 2 musan val + 4 synthetics
    assert set(val["negative_groups"]) == {"esc50", "musan_music", "synthetic"}
    assert 0.0 <= val["ece"] <= 1.0
    assert len(val["risk_coverage"]) == calibrate.RISK_COVERAGE_POINTS

    # second run skips; --force recomputes
    again = run_calibrate(
        settings,
        configs,
        data_dir,
        runs_root,
        run_id,
        synthetic_per_kind=1,
        device=torch.device("cpu"),
        num_workers=0,
    )
    assert again["skipped"] is True
    forced = run_calibrate(
        settings,
        configs,
        data_dir,
        runs_root,
        run_id,
        force=True,
        synthetic_per_kind=1,
        device=torch.device("cpu"),
        num_workers=0,
    )
    assert forced["skipped"] is False
