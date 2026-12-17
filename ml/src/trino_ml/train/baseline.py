"""Baseline model (T1.4, R5): per-band log-mel statistics + balanced
logistic regression.

Each window goes through the real LogMelFrontend; per mel band we keep
mean, std and the 10/50/90 percentiles over time -> 5 * n_mels features.
LogisticRegression with class_weight="balanced" is fitted once per C in
C_GRID; the best C is picked by validation F1 macro only (the test split
is never touched). Results are written to runs/{run_id}/ with full
provenance and uploaded to trino-runs.
"""

from __future__ import annotations

import csv
import json
import subprocess
import sys
import time
from pathlib import Path

import joblib
import numpy as np
import torch
import yaml
from sklearn.linear_model import LogisticRegression
from torch.utils.data import DataLoader

from trino_ml import store
from trino_ml.config import AudioConfig, Configs, SpeciesConfig, build_labels
from trino_ml.data.dataset import WindowDataset
from trino_ml.features.frontend import LogMelFrontend
from trino_ml.settings import Settings
from trino_ml.train.metrics import classification_metrics

FEATURE_NAME = "band_stats_v1"
BAND_STATS = ("mean", "std", "p10", "p50", "p90")
C_GRID = (0.01, 0.1, 1.0, 10.0)
MAX_ITER = 1000
BATCH_SIZE = 128
SMOKE_WINDOWS = 512


def band_stats(logmel: torch.Tensor) -> np.ndarray:
    """Per-band statistics over time.

    Input [batch, 1, n_mels, n_frames] -> [batch, n_mels * 5] where each
    band's 5 consecutive values are mean, std, p10, p50, p90 (ddof=0).
    """
    x = logmel.squeeze(1).float().cpu().numpy()  # [B, M, T]
    mean = x.mean(axis=2)
    std = x.std(axis=2)
    p10, p50, p90 = np.percentile(x, [10, 50, 90], axis=2)
    feats = np.stack([mean, std, p10, p50, p90], axis=2)  # [B, M, 5]
    return feats.reshape(len(x), -1).astype(np.float32)


def n_features(audio: AudioConfig) -> int:
    return audio.n_mels * len(BAND_STATS)


def _make_dataset(
    data_dir: Path,
    species: SpeciesConfig,
    audio: AudioConfig,
    train_cfg,
    split: str,
    purpose: str,
) -> WindowDataset:
    return WindowDataset(
        data_dir,
        labels=build_labels(species),
        split=split,
        purpose=purpose,
        include_negatives=train_cfg.dataset.include_negatives,
        synthetic_prob=train_cfg.dataset.synthetic_prob,
        seed=audio.seed,
        sample_rate=audio.sample_rate,
        window_samples=audio.window_samples,
    )


def extract_features(
    dataset: WindowDataset,
    frontend: LogMelFrontend,
    device: torch.device,
    batch_size: int = BATCH_SIZE,
    max_windows: int | None = None,
    num_workers: int = 0,
    tag: str = "features",
) -> tuple[np.ndarray, np.ndarray]:
    """Run every window through the frontend once and return (X, y)."""
    loader = DataLoader(dataset, batch_size=batch_size, shuffle=False, num_workers=num_workers)
    feats: list[np.ndarray] = []
    labels: list[np.ndarray] = []
    seen = 0
    total = len(dataset)
    with torch.no_grad():
        for waveform, targets in loader:
            if max_windows is not None:
                remaining = max_windows - seen
                if remaining <= 0:
                    break
                waveform = waveform[:remaining]
                targets = targets[:remaining]
            mel = frontend(waveform.to(device))
            feats.append(band_stats(mel))
            labels.append(targets.numpy())
            seen += len(targets)
            if seen % 2000 < batch_size:
                print(f"  {tag}: {seen}/{total} windows", flush=True)
    return np.concatenate(feats), np.concatenate(labels)


def _git_commit(repo_root: Path) -> str:
    try:
        return subprocess.run(
            ["git", "rev-parse", "HEAD"],
            cwd=repo_root,
            capture_output=True,
            text=True,
            check=True,
        ).stdout.strip()
    except Exception:  # noqa: BLE001 - provenance is best-effort
        return "unknown"


def _env_txt() -> str:
    try:
        return subprocess.run(
            [sys.executable, "-m", "pip", "freeze"],
            capture_output=True,
            text=True,
            check=True,
        ).stdout
    except Exception:  # noqa: BLE001
        return "pip freeze failed"


def _ensure_data(settings: Settings, data_dir: Path) -> None:
    if (data_dir / "birds" / "windows.parquet").exists():
        return
    from trino_ml.data import lock

    report = lock.run_pull(settings, data_dir)
    if not report["ok"]:
        raise RuntimeError(f"data pull failed verification: {report}")


def run_baseline(
    settings: Settings,
    configs: Configs,
    data_dir: Path,
    runs_root: Path,
    run_id: str,
    *,
    force: bool = False,
    smoke: bool = False,
    device: torch.device | None = None,
    num_workers: int = 0,
) -> dict:
    """Train the baseline and publish runs/{run_id}/ to trino-runs."""
    device = device or torch.device("cuda" if torch.cuda.is_available() else "cpu")
    audio = configs.audio
    labels = build_labels(configs.species)
    max_windows = SMOKE_WINDOWS if smoke else None

    _ensure_data(settings, data_dir)
    print("checking trino-runs for an existing run ...", flush=True)

    repo_id = settings.hf_runs_repo
    remote_metrics = f"runs/{run_id}/metrics.json"
    if (
        not force
        and repo_id
        and settings.hf_runs_repo_type
        and store.file_exists(repo_id, remote_metrics, settings.hf_runs_repo_type, settings)
    ):
        print(f"runs/{run_id}/metrics.json already in {repo_id}; skipping (use --force to redo)")
        return {"run_id": run_id, "skipped": True}

    run_dir = runs_root / run_id
    run_dir.mkdir(parents=True, exist_ok=True)

    frontend = LogMelFrontend(audio).to(device).eval()
    train_ds = _make_dataset(data_dir, configs.species, audio, configs.train, "train", "train")
    val_ds = _make_dataset(data_dir, configs.species, audio, configs.train, "val", "tune")
    print(f"baseline: {len(train_ds)} train / {len(val_ds)} val windows on {device}", flush=True)

    t0 = time.time()
    x_train, y_train = extract_features(
        train_ds,
        frontend,
        device,
        max_windows=max_windows,
        num_workers=num_workers,
        tag="train features",
    )
    x_val, y_val = extract_features(
        val_ds,
        frontend,
        device,
        max_windows=max_windows,
        num_workers=num_workers,
        tag="val features",
    )
    print(f"features: {x_train.shape} train, {x_val.shape} val ({time.time() - t0:.0f}s)")

    log_path = run_dir / "log.csv"
    new_log = not log_path.exists()
    log_fh = log_path.open("a", newline="", encoding="utf-8")
    writer = csv.writer(log_fh)
    if new_log:
        writer.writerow(["C", "val_top1", "val_top3", "val_f1_macro", "fit_seconds"])

    best = None
    for c in C_GRID:
        t_fit = time.time()
        print(f"fitting C={c} ...", flush=True)
        clf = LogisticRegression(
            C=c,
            class_weight="balanced",
            max_iter=MAX_ITER,
            random_state=audio.seed,
        )
        clf.fit(x_train, y_train)
        probs = clf.predict_proba(x_val)
        metrics = classification_metrics(y_val, probs)
        writer.writerow(
            [c, metrics["top1"], metrics["top3"], metrics["f1_macro"], f"{time.time() - t_fit:.1f}"]
        )
        log_fh.flush()
        print(
            f"C={c}: top1={metrics['top1']:.4f} top3={metrics['top3']:.4f} "
            f"f1={metrics['f1_macro']:.4f}"
        )
        if best is None or metrics["f1_macro"] > best[1]["f1_macro"]:
            best = (c, metrics, clf)
    log_fh.close()

    best_c, best_metrics, best_clf = best
    joblib.dump(
        {
            "kind": "baseline_logreg",
            "model": best_clf,
            "labels": labels,
            "feature": FEATURE_NAME,
            "n_mels": audio.n_mels,
            "stats": list(BAND_STATS),
            "best_C": best_c,
        },
        run_dir / "model.joblib",
    )

    (run_dir / "config.yaml").write_text(
        yaml.safe_dump(
            {
                "model": "baseline",
                "run_id": run_id,
                "smoke": smoke,
                "seed": audio.seed,
                "n_classes": len(labels),
                "labels": labels,
                "feature": {
                    "name": FEATURE_NAME,
                    "n_mels": audio.n_mels,
                    "stats": list(BAND_STATS),
                    "n_features": n_features(audio),
                },
                "baseline": {
                    "C_grid": list(C_GRID),
                    "best_C": best_c,
                    "class_weight": "balanced",
                    "max_iter": MAX_ITER,
                },
                "dataset": configs.train.dataset.model_dump(),
            },
            sort_keys=False,
        ),
        encoding="utf-8",
    )
    (run_dir / "env.txt").write_text(_env_txt(), encoding="utf-8")
    (run_dir / "git_commit.txt").write_text(
        _git_commit(Path(__file__).resolve().parents[4]) + "\n", encoding="utf-8"
    )
    metrics_payload = {
        "model": "baseline",
        "run_id": run_id,
        "split": "val",
        "smoke": smoke,
        "n_train_windows": int(len(y_train)),
        "n_val_windows": int(len(y_val)),
        "n_classes": len(labels),
        "best_C": best_c,
        "top1": best_metrics["top1"],
        "top3": best_metrics["top3"],
        "f1_macro": best_metrics["f1_macro"],
    }
    (run_dir / "metrics.json").write_text(
        json.dumps(metrics_payload, indent=2) + "\n", encoding="utf-8"
    )

    if repo_id:
        for path in sorted(run_dir.iterdir()):
            if path.is_file():
                store.upload_file(
                    path,
                    repo_id,
                    f"runs/{run_id}/{path.name}",
                    settings.hf_runs_repo_type,
                    settings,
                    commit_message=f"train: baseline {run_id}",
                )
        print(f"uploaded runs/{run_id}/ to {repo_id}")
    else:
        print(f"HF_RUNS_REPO not set; results kept in {run_dir}")

    print(
        f"baseline done: best_C={best_c} top1={best_metrics['top1']:.4f} "
        f"top3={best_metrics['top3']:.4f} f1={best_metrics['f1_macro']:.4f}"
    )
    return {"run_id": run_id, "skipped": False, "best_C": best_c, **best_metrics}
