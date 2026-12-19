"""Calibration and rejection threshold for a finished run (T1.7, R5).

Re-runs the validation split through the run's best checkpoint and computes:

- temperature T by NLL scaling on the validation logits (birds + negatives
  + a fixed synthetic set — the same distribution the threshold is tuned on);
- the acceptance threshold tau: the smallest value keeping the false
  acceptance rate on validation negatives (ESC-50 fold 4, MUSAN val and
  synthetics) at or below MAX_FALSE_ACCEPT, tie-broken by bird coverage;
- ECE and a risk-coverage curve on validation.

Only validation data is ever read: the test split stays untouched until
the one-shot T1.8 evaluation (RN-09). The result is written to
runs/{run_id}/calibration.json and uploaded to trino-runs.
"""

from __future__ import annotations

import json
import time
from datetime import UTC, datetime
from pathlib import Path

import numpy as np
import pandas as pd
import torch
from torch.utils.data import DataLoader, Dataset

from trino_ml import store
from trino_ml.config import NO_BIRD_LABEL, Configs, build_labels
from trino_ml.data.dataset import (
    SYNTHETIC_KINDS,
    WindowDataset,
    negative_audio_rel,
    read_window,
    synthetic_waveform,
)
from trino_ml.models import build_model
from trino_ml.settings import Settings
from trino_ml.train.baseline import ensure_data, git_commit
from trino_ml.train.trainer import _download_remote

MAX_FALSE_ACCEPT = 0.05
ECE_BINS = 15
SYNTHETIC_PER_KIND = 64
RISK_COVERAGE_POINTS = 21
COLLECT_BATCH_SIZE = 256
TEMPERATURE_BOUNDS = (0.05, 20.0)


def temperature_scaled_probs(logits: np.ndarray, temperature: float) -> np.ndarray:
    """softmax(logits / T) row-wise, float64."""
    z = np.asarray(logits, dtype=np.float64) / temperature
    z = z - z.max(axis=1, keepdims=True)
    exp = np.exp(z)
    return exp / exp.sum(axis=1, keepdims=True)


def fit_temperature(logits: np.ndarray, labels: np.ndarray) -> float:
    """Temperature T minimizing the NLL of the validation logits (R5)."""
    from scipy.optimize import minimize_scalar

    x = np.asarray(logits, dtype=np.float64)
    y = np.asarray(labels, dtype=np.int64)

    def nll(log_t: float) -> float:
        t = float(np.exp(log_t))
        z = x / t
        z = z - z.max(axis=1, keepdims=True)
        logp = z - np.log(np.exp(z).sum(axis=1, keepdims=True))
        return float(-logp[np.arange(len(y)), y].mean())

    res = minimize_scalar(
        nll,
        bounds=(np.log(TEMPERATURE_BOUNDS[0]), np.log(TEMPERATURE_BOUNDS[1])),
        method="bounded",
    )
    return float(np.exp(res.x))


def accept_scores(probs: np.ndarray, no_bird_idx: int) -> np.ndarray:
    """Per-window acceptance score under the R5 policy.

    The score is the max probability over the N species when the argmax
    over all N+1 classes is a species, else -inf (never accepted).
    """
    probs = np.asarray(probs, dtype=np.float64)
    species = np.delete(probs, no_bird_idx, axis=1)
    argmax = probs.argmax(axis=1)
    scores = species.max(axis=1)
    scores = np.where(argmax == no_bird_idx, -np.inf, scores)
    return scores


def choose_tau(
    neg_val_scores: np.ndarray,
    bird_val_scores: np.ndarray,
    *,
    max_false_accept: float = MAX_FALSE_ACCEPT,
) -> dict:
    """Smallest tau with validation false acceptance <= max_false_accept.

    Only validation scores are accepted — this function has no way to see
    test data (RN-09). Scores are the accept_scores() values: a negative is
    falsely accepted iff its score >= tau. The optimum is the step just
    above the (allowed+1)-th largest negative score, which also maximizes
    bird coverage because coverage is non-increasing in tau.
    """
    neg = np.sort(np.asarray(neg_val_scores, dtype=np.float64))
    bird = np.asarray(bird_val_scores, dtype=np.float64)
    n = int(neg.size)
    allowed = int(np.floor(max_false_accept * n + 1e-9))
    if n == 0:
        raise ValueError("choose_tau needs at least one validation negative")
    if allowed >= n:
        tau = 0.0
    else:
        boundary = float(neg[n - allowed - 1])
        tau = float(np.nextafter(boundary, np.inf))
        if tau < 0.0:
            tau = 0.0
    fa = float(np.mean(neg >= tau))
    cov = float(np.mean(bird >= tau)) if bird.size else 0.0
    return {
        "tau": tau,
        "false_acceptance": fa,
        "coverage": cov,
        "n_neg": n,
        "n_bird": int(bird.size),
    }


def expected_calibration_error(
    probs: np.ndarray, labels: np.ndarray, n_bins: int = ECE_BINS
) -> float:
    """ECE over equal-width confidence bins (confidence = max prob)."""
    probs = np.asarray(probs, dtype=np.float64)
    labels = np.asarray(labels, dtype=np.int64)
    conf = probs.max(axis=1)
    correct = (probs.argmax(axis=1) == labels).astype(np.float64)
    edges = np.linspace(0.0, 1.0, n_bins + 1)
    ece = 0.0
    for i in range(n_bins):
        if i == n_bins - 1:
            mask = (conf >= edges[i]) & (conf <= edges[i + 1])
        else:
            mask = (conf >= edges[i]) & (conf < edges[i + 1])
        if not mask.any():
            continue
        ece += float(mask.mean()) * abs(float(correct[mask].mean()) - float(conf[mask].mean()))
    return ece


def risk_coverage_curve(
    scores: np.ndarray, correct: np.ndarray, n_points: int = RISK_COVERAGE_POINTS
) -> list[dict]:
    """Risk vs coverage ranking windows by accept score (descending)."""
    scores = np.asarray(scores, dtype=np.float64)
    correct = np.asarray(correct, dtype=np.float64)
    order = np.argsort(-scores, kind="stable")
    s = scores[order]
    c = correct[order]
    n = int(s.size)
    out = []
    for i in range(1, n_points + 1):
        target = i / n_points
        k = int(np.ceil(target * n))
        k = min(max(k, 1), n)
        out.append(
            {
                "coverage": round(k / n, 4),
                "risk": round(1.0 - float(c[:k].mean()), 4),
            }
        )
    return out


class PathDataset(Dataset):
    """FLAC windows addressed by explicit paths (negative groups)."""

    def __init__(
        self,
        items: list[tuple[Path, int]],
        sample_rate: int,
        window_samples: int,
    ) -> None:
        self.items = items
        self.sample_rate = sample_rate
        self.window_samples = window_samples

    def __len__(self) -> int:
        return len(self.items)

    def __getitem__(self, index: int):
        path, label = self.items[index]
        audio = read_window(path, self.sample_rate, self.window_samples)
        return torch.from_numpy(audio), label


class SyntheticDataset(Dataset):
    """Deterministic synthetic negatives generated on the fly (R4)."""

    def __init__(
        self,
        per_kind: int,
        seed: int,
        sample_rate: int,
        window_samples: int,
        no_bird_idx: int,
    ) -> None:
        self.per_kind = per_kind
        self.seed = seed
        self.sample_rate = sample_rate
        self.window_samples = window_samples
        self.no_bird_idx = no_bird_idx

    def __len__(self) -> int:
        return self.per_kind * len(SYNTHETIC_KINDS)

    def __getitem__(self, index: int):
        kind = SYNTHETIC_KINDS[index % len(SYNTHETIC_KINDS)]
        audio = synthetic_waveform(
            kind, self.window_samples, self.seed + index, sample_rate=self.sample_rate
        )
        return torch.from_numpy(audio), self.no_bird_idx


def negative_items(
    data_dir: Path, split: str, no_bird_idx: int
) -> dict[str, list[tuple[Path, int]]]:
    """Negative windows of one split grouped for per-source stats."""
    pq = data_dir / "negatives" / "windows.parquet"
    if not pq.exists():
        raise FileNotFoundError(f"{pq} not found; run 'trino-ml data pull' first.")
    df = pd.read_parquet(pq)
    df = df[df["split"] == split]
    if df.empty:
        raise ValueError(f"no {split} negatives found in negatives/windows.parquet")
    groups: dict[str, list[tuple[Path, int]]] = {}
    for row in df.sort_values("window_id").itertuples(index=False):
        source = str(row.source)
        group = "esc50" if source == "esc50" else str(row.category)
        rel = negative_audio_rel(source, str(row.category), str(row.window_id))
        groups.setdefault(group, []).append((data_dir / "negatives" / rel, no_bird_idx))
    return groups


def _collect_logits(
    model: torch.nn.Module,
    dataset: Dataset,
    device: torch.device,
    num_workers: int = 0,
    batch_size: int = COLLECT_BATCH_SIZE,
) -> tuple[np.ndarray, np.ndarray]:
    """Run a dataset through the model and return (logits, labels)."""
    loader = DataLoader(dataset, batch_size=batch_size, shuffle=False, num_workers=num_workers)
    outs: list[np.ndarray] = []
    ys: list[np.ndarray] = []
    model.eval()
    with torch.no_grad():
        for waveform, targets in loader:
            waveform = waveform.to(device)
            # Front-end stays fp32 (spectral power overflows fp16); only the
            # head runs under AMP — same rule as training/eval (T1.5 fix).
            mel = model.frontend(waveform)
            with torch.autocast(device_type=device.type, enabled=device.type == "cuda"):
                logits = model.forward_mel(mel)
            outs.append(logits.float().cpu().numpy())
            ys.append(targets.numpy())
    return np.concatenate(outs), np.concatenate(ys)


def _load_run_checkpoint(
    settings: Settings, repo_id: str | None, run_dir: Path, run_id: str
) -> tuple[dict, str]:
    """Best available checkpoint for the run: best.pt, then last.pt."""
    for name in ("best.pt", "last.pt"):
        path = run_dir / name
        if not path.exists() and repo_id and settings.hf_runs_repo_type:
            _download_remote(settings, repo_id, f"runs/{run_id}/{name}", path)
        if path.exists():
            return torch.load(path, map_location="cpu", weights_only=False), name
    raise FileNotFoundError(
        f"runs/{run_id}/ has no best.pt or last.pt locally or in {repo_id}; "
        "calibrate only supports torch runs (cnn/effnet), not the baseline"
    )


def run_calibrate(
    settings: Settings,
    configs: Configs,
    data_dir: Path,
    runs_root: Path,
    run_id: str,
    *,
    force: bool = False,
    synthetic_per_kind: int = SYNTHETIC_PER_KIND,
    device: torch.device | None = None,
    num_workers: int = 0,
) -> dict:
    """Compute T and tau on validation and write calibration.json (T1.7)."""
    device = device or torch.device("cuda" if torch.cuda.is_available() else "cpu")
    audio = configs.audio
    labels = build_labels(configs.species)
    label_to_idx = {label: i for i, label in enumerate(labels)}
    n_classes = len(labels)
    no_bird_idx = label_to_idx[NO_BIRD_LABEL]

    ensure_data(settings, data_dir)
    repo_id = settings.hf_runs_repo
    run_dir = runs_root / run_id
    run_dir.mkdir(parents=True, exist_ok=True)
    cal_path = run_dir / "calibration.json"
    remote_cal = f"runs/{run_id}/calibration.json"
    cal_done = cal_path.exists() or (
        not force
        and repo_id
        and settings.hf_runs_repo_type
        and store.file_exists(repo_id, remote_cal, settings.hf_runs_repo_type, settings)
    )
    if cal_done and not force:
        print(f"runs/{run_id}/calibration.json already exists; skipping (use --force to redo)")
        return {"run_id": run_id, "skipped": True}

    ckpt, ckpt_name = _load_run_checkpoint(settings, repo_id, run_dir, run_id)
    kind = ckpt.get("kind")
    if kind not in ("cnn", "effnet"):
        raise ValueError(f"runs/{run_id}/{ckpt_name} has kind={kind!r}; expected cnn|effnet")
    ckpt_labels = ckpt.get("labels")
    if ckpt_labels is not None and list(ckpt_labels) != labels:
        raise ValueError(
            f"runs/{run_id}/{ckpt_name} labels do not match configs/species.yaml; "
            "the dataset labels would not line up with the model outputs"
        )
    print(f"calibrating {kind} run_id={run_id} from {ckpt_name} on {device}", flush=True)

    model = build_model(kind, audio, n_classes, pretrained=False).to(device)
    model.load_state_dict(ckpt["model_state"])
    model.eval()

    t0 = time.time()
    bird_ds = WindowDataset(
        data_dir,
        labels=labels,
        split="val",
        purpose="tune",
        include_negatives=False,
        synthetic_prob=configs.train.dataset.synthetic_prob,
        seed=audio.seed,
        sample_rate=audio.sample_rate,
        window_samples=audio.window_samples,
    )
    bird_logits, bird_y = _collect_logits(model, bird_ds, device, num_workers)
    print(f"  birds val: {len(bird_y)} windows", flush=True)

    neg_groups = negative_items(data_dir, "val", no_bird_idx)
    neg_logits_parts, neg_y_parts, neg_group_names = [], [], []
    for group, items in sorted(neg_groups.items()):
        logits, ys = _collect_logits(
            model,
            PathDataset(items, audio.sample_rate, audio.window_samples),
            device,
            num_workers,
        )
        neg_logits_parts.append(logits)
        neg_y_parts.append(ys)
        neg_group_names.extend([group] * len(ys))
        print(f"  negatives val [{group}]: {len(ys)} windows", flush=True)
    neg_logits = np.concatenate(neg_logits_parts)
    neg_y = np.concatenate(neg_y_parts)
    neg_group_arr = np.asarray(neg_group_names)

    synth_ds = SyntheticDataset(
        synthetic_per_kind,
        audio.seed + 1_000_003,
        audio.sample_rate,
        audio.window_samples,
        no_bird_idx,
    )
    synth_logits, synth_y = _collect_logits(model, synth_ds, device, num_workers)
    print(f"  synthetics val: {len(synth_y)} windows", flush=True)

    all_logits = np.concatenate([bird_logits, neg_logits, synth_logits])
    all_labels = np.concatenate([bird_y, neg_y, synth_y])
    temperature = fit_temperature(all_logits, all_labels)
    print(f"  temperature T={temperature:.4f} on {len(all_labels)} val windows", flush=True)

    bird_probs = temperature_scaled_probs(bird_logits, temperature)
    neg_probs = temperature_scaled_probs(neg_logits, temperature)
    synth_probs = temperature_scaled_probs(synth_logits, temperature)
    neg_all_probs = np.concatenate([neg_probs, synth_probs])
    neg_all_group = np.concatenate([neg_group_arr, np.full(len(synth_y), "synthetic")])

    bird_scores = accept_scores(bird_probs, no_bird_idx)
    neg_scores = accept_scores(neg_all_probs, no_bird_idx)
    tau_info = choose_tau(neg_scores, bird_scores)
    tau = tau_info["tau"]

    fa_by_group = {
        group: float(np.mean(scores >= tau))
        for group, scores in (
            (g, neg_scores[neg_all_group == g]) for g in sorted(set(neg_all_group.tolist()))
        )
    }
    ece = expected_calibration_error(np.concatenate([bird_probs, neg_all_probs]), all_labels)
    bird_correct = (bird_probs.argmax(axis=1) == bird_y).astype(np.float64)
    curve = risk_coverage_curve(bird_scores, bird_correct)

    payload = {
        "run_id": run_id,
        "model": kind,
        "checkpoint": ckpt_name,
        "created_utc": datetime.now(UTC).isoformat(timespec="seconds"),
        "git_commit": git_commit(Path(__file__).resolve().parents[4]),
        "n_classes": n_classes,
        "labels": labels,
        "no_bird_index": no_bird_idx,
        "temperature": temperature,
        "tau": tau,
        "max_false_acceptance": MAX_FALSE_ACCEPT,
        "acceptance_policy": (
            "accept a species iff argmax over the N+1 temperature-scaled "
            "probabilities is not no_bird and the max species probability >= tau"
        ),
        "validation": {
            "n_windows": int(len(all_labels)),
            "n_bird": int(len(bird_y)),
            "n_negative": int(len(neg_scores)),
            "negative_groups": {
                group: int((neg_all_group == group).sum()) for group in sorted(set(neg_all_group))
            },
            "ece": ece,
            "false_acceptance": tau_info["false_acceptance"],
            "false_acceptance_by_group": fa_by_group,
            "bird_coverage": tau_info["coverage"],
            "risk_coverage": curve,
        },
    }
    cal_path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")

    if repo_id:
        store.upload_file(
            cal_path,
            repo_id,
            remote_cal,
            settings.hf_runs_repo_type,
            settings,
            commit_message=f"calibrate: {run_id}",
        )
        print(f"uploaded runs/{run_id}/calibration.json to {repo_id}", flush=True)
    else:
        print(f"HF_RUNS_REPO not set; calibration.json kept in {run_dir}", flush=True)

    print(
        f"calibrate done: run_id={run_id} T={temperature:.4f} tau={tau:.6f} "
        f"ece={ece:.4f} false_accept={tau_info['false_acceptance']:.4f} "
        f"coverage={tau_info['coverage']:.4f} ({time.time() - t0:.0f}s)",
        flush=True,
    )
    return {"run_id": run_id, "skipped": False, **tau_info, "temperature": temperature, "ece": ece}
