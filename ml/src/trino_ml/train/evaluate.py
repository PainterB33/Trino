"""One-shot test-set evaluation for a finished run (T1.8, R5).

Runs the held-out splits exactly once per run-id:

- focal test windows, per window and per recording (mean probabilities);
- field soundscape segments (top-3 hit rate, recall@3 per species);
- rejection on the test negatives (ESC-50 fold 5, MUSAN test, fixed
  synthetics) plus bird coverage under the calibrated policy.

Artifacts go to runs/{run_id}/eval/ and are uploaded to trino-runs:
metrics.json, confusion_matrix.png, per_species.csv, field.csv, report.md.

The test split is guarded twice: WindowDataset only opens it with
purpose="final", and this command refuses to re-run --final once
eval/metrics.json exists unless --allow-rerun is passed (RN-09).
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
    WindowDataset,
    read_window,
)
from trino_ml.data.field import FIELD_EVALUABLE_MIN
from trino_ml.settings import Settings
from trino_ml.train.baseline import band_stats, ensure_data, git_commit
from trino_ml.train.calibrate import (
    SYNTHETIC_PER_KIND,
    PathDataset,
    SyntheticDataset,
    accept_scores,
    choose_tau,
    expected_calibration_error,
    fit_temperature,
    negative_items,
    temperature_scaled_probs,
)
from trino_ml.train.metrics import classification_metrics
from trino_ml.train.trainer import _download_remote

EVAL_BATCH_SIZE = 256
SYNTHETIC_TEST_SEED_OFFSET = 2_000_003
RNF004_MAX_FALSE_ACCEPT = 0.10


def _collect(
    predict,
    dataset: Dataset,
    device: torch.device,
    num_workers: int = 0,
    batch_size: int = EVAL_BATCH_SIZE,
    tag: str = "eval",
) -> tuple[np.ndarray, np.ndarray]:
    """Run a dataset through predict() -> (logits, targets) as numpy."""
    loader = DataLoader(dataset, batch_size=batch_size, shuffle=False, num_workers=num_workers)
    outs: list[np.ndarray] = []
    ys: list[np.ndarray] = []
    seen = 0
    total = len(dataset)
    with torch.no_grad():
        for waveform, targets in loader:
            logits = predict(waveform.to(device))
            outs.append(np.asarray(logits, dtype=np.float32))
            ys.append(np.asarray(targets))
            seen += len(targets)
            if seen % 2000 < batch_size:
                print(f"  {tag}: {seen}/{total}", flush=True)
    return np.concatenate(outs), np.concatenate(ys)


def _build_predictor(
    settings: Settings,
    configs: Configs,
    run_dir: Path,
    run_id: str,
    repo_id: str | None,
    device: torch.device,
):
    """Return (kind, artifact_name, predict) for a finished run.

    Torch runs (cnn/effnet) load best.pt with last.pt as fallback; the
    baseline loads model.joblib. predict() takes a waveform tensor already
    on `device` and returns logits as a float numpy array [batch, N+1].
    """
    from trino_ml.models import build_model

    audio = configs.audio
    labels = build_labels(configs.species)
    n_classes = len(labels)

    ckpt = None
    ckpt_name = None
    for name in ("best.pt", "last.pt"):
        path = run_dir / name
        if not path.exists() and repo_id and settings.hf_runs_repo_type:
            _download_remote(settings, repo_id, f"runs/{run_id}/{name}", path)
        if path.exists():
            ckpt = torch.load(path, map_location="cpu", weights_only=False)
            ckpt_name = name
            break

    if ckpt is not None:
        kind = ckpt.get("kind")
        if kind not in ("cnn", "effnet"):
            raise ValueError(f"runs/{run_id}/{ckpt_name} has kind={kind!r}; expected cnn|effnet")
        ckpt_labels = ckpt.get("labels")
        if ckpt_labels is not None and list(ckpt_labels) != labels:
            raise ValueError(
                f"runs/{run_id}/{ckpt_name} labels do not match configs/species.yaml; "
                "the dataset labels would not line up with the model outputs"
            )
        model = build_model(kind, audio, n_classes, pretrained=False).to(device)
        model.load_state_dict(ckpt["model_state"])
        model.eval()

        def predict(waveform: torch.Tensor) -> np.ndarray:
            mel = model.frontend(waveform)
            with torch.autocast(device_type=device.type, enabled=device.type == "cuda"):
                logits = model.forward_mel(mel)
            return logits.float().cpu().numpy()

        return kind, ckpt_name, predict

    joblib_path = run_dir / "model.joblib"
    if not joblib_path.exists() and repo_id and settings.hf_runs_repo_type:
        _download_remote(settings, repo_id, f"runs/{run_id}/model.joblib", joblib_path)
    if not joblib_path.exists():
        raise FileNotFoundError(
            f"runs/{run_id}/ has no best.pt, last.pt or model.joblib locally or in "
            f"{repo_id}; nothing to evaluate"
        )

    import joblib

    from trino_ml.features.frontend import LogMelFrontend

    bundle = joblib.load(joblib_path)
    if bundle.get("kind") != "baseline_logreg":
        raise ValueError(f"runs/{run_id}/model.joblib has kind={bundle.get('kind')!r}")
    bundle_labels = bundle.get("labels")
    if bundle_labels is not None and list(bundle_labels) != labels:
        raise ValueError(f"runs/{run_id}/model.joblib labels do not match configs/species.yaml")
    frontend = LogMelFrontend(audio).to(device).eval()
    clf = bundle["model"]
    classes = [int(c) for c in clf.classes_]

    def predict(waveform: torch.Tensor) -> np.ndarray:
        mel = frontend(waveform)
        feats = band_stats(mel)
        proba = clf.predict_proba(feats)
        full = np.full((proba.shape[0], n_classes), 1e-12, dtype=np.float64)
        for j, class_idx in enumerate(classes):
            full[:, class_idx] = proba[:, j]
        return np.log(full).astype(np.float32)

    return "baseline", "model.joblib", predict


def _load_calibration(
    settings: Settings, repo_id: str | None, run_dir: Path, run_id: str
) -> dict | None:
    """calibration.json from the run dir or trino-runs, if it exists."""
    path = run_dir / "calibration.json"
    if not path.exists() and repo_id and settings.hf_runs_repo_type:
        _download_remote(settings, repo_id, f"runs/{run_id}/calibration.json", path)
    if not path.exists():
        return None
    return json.loads(path.read_text(encoding="utf-8"))


def _fit_calibration_on_val(
    predict,
    configs: Configs,
    data_dir: Path,
    device: torch.device,
    no_bird_idx: int,
    num_workers: int,
    synthetic_per_kind: int,
) -> dict:
    """Fit T and tau on validation when the run has no calibration.json.

    Same recipe as `trino-ml calibrate` (birds val + ESC-50 fold 4 +
    MUSAN val + the fixed synthetic set, seed audio.seed + 1_000_003), so
    the policy is always derived from validation only (RN-02, RN-09).
    """
    audio = configs.audio
    labels = build_labels(configs.species)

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
    bird_logits, bird_y = _collect(predict, bird_ds, device, num_workers, tag="val birds")

    neg_logits_parts, neg_y_parts = [], []
    for group, items in sorted(negative_items(data_dir, "val", no_bird_idx).items()):
        logits, ys = _collect(
            predict,
            PathDataset(items, audio.sample_rate, audio.window_samples),
            device,
            num_workers,
            tag=f"val negatives [{group}]",
        )
        neg_logits_parts.append(logits)
        neg_y_parts.append(ys)
    neg_logits = np.concatenate(neg_logits_parts)
    neg_y = np.concatenate(neg_y_parts)

    synth_ds = SyntheticDataset(
        synthetic_per_kind,
        audio.seed + 1_000_003,
        audio.sample_rate,
        audio.window_samples,
        no_bird_idx,
    )
    synth_logits, synth_y = _collect(predict, synth_ds, device, num_workers, tag="val synthetics")

    all_logits = np.concatenate([bird_logits, neg_logits, synth_logits])
    all_labels = np.concatenate([bird_y, neg_y, synth_y])
    temperature = fit_temperature(all_logits, all_labels)

    bird_probs = temperature_scaled_probs(bird_logits, temperature)
    neg_probs = temperature_scaled_probs(neg_logits, temperature)
    synth_probs = temperature_scaled_probs(synth_logits, temperature)
    neg_all_probs = np.concatenate([neg_probs, synth_probs])

    bird_scores = accept_scores(bird_probs, no_bird_idx)
    neg_scores = accept_scores(neg_all_probs, no_bird_idx)
    tau_info = choose_tau(neg_scores, bird_scores)
    ece = expected_calibration_error(np.concatenate([bird_probs, neg_all_probs]), all_labels)
    return {
        "source": "fitted_on_validation",
        "temperature": temperature,
        "tau": tau_info["tau"],
        "ece": ece,
        "val_false_acceptance": tau_info["false_acceptance"],
        "val_coverage": tau_info["coverage"],
    }


class _FieldDataset(Dataset):
    """Field soundscape segments with multi-hot album-species labels (R4).

    __getitem__ returns (waveform, multi-hot float32 [N]) where N counts
    only the species columns (no_bird never appears in field data).
    """

    def __init__(
        self,
        data_dir: Path,
        label_to_idx: dict[str, int],
        no_bird_idx: int,
        sample_rate: int,
        window_samples: int,
    ) -> None:
        pq = data_dir / "field" / "segments.parquet"
        if not pq.exists():
            raise FileNotFoundError(f"{pq} not found; run 'trino-ml data pull' first.")
        df = pd.read_parquet(pq)
        self.data_dir = data_dir
        self.segment_ids = df["segment_id"].astype(str).tolist()
        self.label_lists = [[str(c) for c in codes] for codes in df["labels"]]
        self.label_to_idx = label_to_idx
        self.n_out = no_bird_idx
        self.sample_rate = sample_rate
        self.window_samples = window_samples

    def __len__(self) -> int:
        return len(self.segment_ids)

    def __getitem__(self, index: int):
        segment_id = self.segment_ids[index]
        audio = read_window(
            self.data_dir / "field" / "audio" / f"{segment_id}.flac",
            self.sample_rate,
            self.window_samples,
        )
        vec = np.zeros(self.n_out, dtype=np.float32)
        for code in self.label_lists[index]:
            idx = self.label_to_idx.get(code)
            if idx is not None and idx < self.n_out:
                vec[idx] = 1.0
        return torch.from_numpy(audio), torch.from_numpy(vec)


def _softmax(logits: np.ndarray) -> np.ndarray:
    z = logits.astype(np.float64)
    z = z - z.max(axis=1, keepdims=True)
    exp = np.exp(z)
    return exp / exp.sum(axis=1, keepdims=True)


def _top3_indices(probs: np.ndarray, k: int = 3) -> np.ndarray:
    k = min(k, probs.shape[1])
    return np.argpartition(-probs, k - 1, axis=1)[:, :k]


def _recording_metrics(species_probs: np.ndarray, rec_ids: list[str], y_true: np.ndarray) -> dict:
    """Metrics with probabilities averaged per recording (R5)."""
    groups: dict[str, list[int]] = {}
    for i, rec_id in enumerate(rec_ids):
        groups.setdefault(rec_id, []).append(i)
    rec_probs = np.stack([species_probs[idx].mean(axis=0) for idx in groups.values()])
    rec_y = np.array([y_true[idx[0]] for idx in groups.values()])
    for idx in groups.values():
        if not np.all(y_true[idx] == y_true[idx[0]]):
            raise ValueError("windows of one recording carry different labels")
    return {
        "n_recordings": len(groups),
        **classification_metrics(rec_y, rec_probs),
    }


def _per_species_rows(
    y_true: np.ndarray,
    y_pred: np.ndarray,
    top3: np.ndarray,
    rec_ids: list[str],
    species_labels: list[str],
) -> list[dict]:
    """Per-species window-level stats for per_species.csv (R5)."""
    in_top3 = np.zeros((len(y_true), len(species_labels)), dtype=bool)
    for i, row in enumerate(top3):
        in_top3[i, row] = True
    rec_sets = {code: set() for code in species_labels}
    for i, rec_id in enumerate(rec_ids):
        rec_sets[species_labels[y_true[i]]].add(rec_id)
    rows = []
    for cls, code in enumerate(species_labels):
        mask = y_true == cls
        support = int(mask.sum())
        pred_count = int((y_pred == cls).sum())
        tp = int((mask & (y_pred == cls)).sum())
        precision = tp / pred_count if pred_count else 0.0
        recall = tp / support if support else 0.0
        f1 = 2 * precision * recall / (precision + recall) if precision + recall else 0.0
        top3_rate = float((in_top3[mask, cls]).mean()) if support else 0.0
        rows.append(
            {
                "ebird_code": code,
                "n_windows": support,
                "n_recordings": len(rec_sets[code]),
                "recall": recall,
                "top3": top3_rate,
                "precision": precision,
                "f1": f1,
            }
        )
    return rows


def _confusion_matrix(y_true: np.ndarray, y_pred: np.ndarray, n: int) -> np.ndarray:
    cm = np.zeros((n, n), dtype=np.int64)
    np.add.at(cm, (y_true, y_pred), 1)
    return cm


def _save_confusion_png(cm: np.ndarray, labels: list[str], path: Path, title: str) -> None:
    """Species x species confusion heatmap (window level, R5)."""
    import matplotlib

    matplotlib.use("Agg")
    import matplotlib.pyplot as plt

    n = cm.shape[0]
    fig, ax = plt.subplots(figsize=(max(9.0, n * 0.24), max(9.0, n * 0.2)))
    im = ax.imshow(cm, cmap="Blues", interpolation="nearest")
    ax.set_xticks(range(n), labels, rotation=90, fontsize=5)
    ax.set_yticks(range(n), labels, fontsize=5)
    ax.set_xlabel("predicted")
    ax.set_ylabel("true")
    ax.set_title(title)
    fig.colorbar(im, ax=ax, fraction=0.046)
    fig.tight_layout()
    fig.savefig(path, dpi=130)
    plt.close(fig)


def _field_table(
    multi_hot: np.ndarray, top3: np.ndarray, species_labels: list[str]
) -> tuple[list[dict], float]:
    """Field metrics: segment top-3 accuracy and recall@3 per species."""
    in_top3 = np.zeros_like(multi_hot, dtype=bool)
    for i, row in enumerate(top3):
        in_top3[i, row] = True
    truth = multi_hot > 0
    segment_hit = (in_top3 & truth).any(axis=1)
    accuracy = float(segment_hit.mean())
    support = truth.sum(axis=0)
    hits = (in_top3 & truth).sum(axis=0)
    rows = []
    for cls, code in enumerate(species_labels):
        n_pos = int(support[cls])
        recall = float(hits[cls] / n_pos) if n_pos else None
        rows.append(
            {
                "ebird_code": code,
                "positive_segments": n_pos,
                "top3_hits": int(hits[cls]),
                "recall_at_3": recall,
                "evaluable": n_pos >= FIELD_EVALUABLE_MIN,
            }
        )
    return rows, accuracy


def _write_report_md(path: Path, payload: dict) -> None:
    """Human-readable summary next to metrics.json (R5)."""
    focal = payload["focal_test"]
    rec = payload["recordings"]
    field = payload["field"]
    rej = payload["rejection"]
    cal = payload["calibration"]
    lines = [
        f"# Evaluation report · {payload['run_id']}",
        "",
        f"- model: `{payload['model']}` ({payload['checkpoint']})",
        f"- created: {payload['created_utc']} · git `{payload['git_commit'][:12]}`",
        f"- calibration: {cal['source']}, T={cal['temperature']:.4f}, tau={cal['tau']:.6f}",
        "",
        "## Focal test split (species-only metrics, no threshold)",
        "",
        "| unit | n | top-1 | top-3 | F1 macro |",
        "| --- | --- | --- | --- | --- |",
        f"| windows | {focal['n_windows']} | {focal['top1']:.4f} | "
        f"{focal['top3']:.4f} | {focal['f1_macro']:.4f} |",
        f"| recordings | {rec['n_recordings']} | {rec['top1']:.4f} | "
        f"{rec['top3']:.4f} | {rec['f1_macro']:.4f} |",
        "",
        f"no_bird argmax on bird windows: {focal['no_bird_argmax_rate']:.4f}",
        "",
        "## Field soundscapes (no threshold)",
        "",
        f"- segments: {field['n_segments']}",
        f"- top-3 segment accuracy: {field['top3_accuracy']:.4f}",
        f"- species evaluable (>= {FIELD_EVALUABLE_MIN} positives): {field['evaluable_species']}",
        "",
        "## Rejection (test negatives, calibrated policy)",
        "",
        "| group | n | false acceptance |",
        "| --- | --- | --- |",
    ]
    for group, stats in rej["by_group"].items():
        lines.append(f"| {group} | {stats['n']} | {stats['false_acceptance']:.4f} |")
    lines += [
        f"| **overall** | {rej['n_negatives']} | {rej['false_acceptance']:.4f} |",
        "",
        f"- bird coverage on focal test: {rej['bird_coverage']:.4f}",
        f"- RNF-004 limit (<= {RNF004_MAX_FALSE_ACCEPT:.0%} non-birds accepted): "
        f"{'PASS' if rej['false_acceptance'] <= RNF004_MAX_FALSE_ACCEPT else 'FAIL'}",
        "",
        "Per-species window metrics: `per_species.csv`. Per-species field recall@3: `field.csv`.",
        "",
    ]
    path.write_text("\n".join(lines), encoding="utf-8")


def run_evaluate(
    settings: Settings,
    configs: Configs,
    data_dir: Path,
    runs_root: Path,
    run_id: str,
    *,
    final: bool = False,
    allow_rerun: bool = False,
    synthetic_per_kind: int = SYNTHETIC_PER_KIND,
    device: torch.device | None = None,
    num_workers: int = 0,
) -> dict:
    """One-shot test/field/rejection evaluation; writes runs/{run_id}/eval/."""
    if not final:
        raise ValueError(
            "evaluate only runs the held-out splits with final=True (--final); "
            "the test split is measured once per run (RN-09)"
        )
    device = device or torch.device("cuda" if torch.cuda.is_available() else "cpu")
    audio = configs.audio
    labels = build_labels(configs.species)
    species_labels = labels[:-1]
    label_to_idx = {label: i for i, label in enumerate(labels)}
    n_classes = len(labels)
    no_bird_idx = label_to_idx[NO_BIRD_LABEL]

    ensure_data(settings, data_dir)
    repo_id = settings.hf_runs_repo
    run_dir = runs_root / run_id
    run_dir.mkdir(parents=True, exist_ok=True)
    eval_dir = run_dir / "eval"

    remote_eval = f"runs/{run_id}/eval/metrics.json"
    eval_done = (eval_dir / "metrics.json").exists() or (
        repo_id
        and settings.hf_runs_repo_type
        and store.file_exists(repo_id, remote_eval, settings.hf_runs_repo_type, settings)
    )
    if eval_done and not allow_rerun:
        print(
            f"runs/{run_id}/eval/ already exists; refusing to re-run --final "
            "(the test split is measured once per run, RN-09). "
            "Use --allow-rerun only if the first evaluation was invalid.",
            flush=True,
        )
        return {"run_id": run_id, "skipped": True, "reason": "eval_exists"}
    eval_dir.mkdir(parents=True, exist_ok=True)

    kind, artifact, predict = _build_predictor(settings, configs, run_dir, run_id, repo_id, device)
    print(f"evaluating {kind} run_id={run_id} from {artifact} on {device}", flush=True)

    cal = _load_calibration(settings, repo_id, run_dir, run_id)
    if cal is None:
        print("no calibration.json; fitting T and tau on validation ...", flush=True)
        fitted = _fit_calibration_on_val(
            predict, configs, data_dir, device, no_bird_idx, num_workers, synthetic_per_kind
        )
        temperature = float(fitted["temperature"])
        tau = float(fitted["tau"])
        cal_info = {"source": fitted["source"], "ece": fitted["ece"]}
    else:
        temperature = float(cal["temperature"])
        tau = float(cal["tau"])
        cal_info = {
            "source": "calibration.json",
            "ece": cal.get("validation", {}).get("ece"),
        }
    print(f"  calibration: T={temperature:.4f} tau={tau:.6f} ({cal_info['source']})", flush=True)

    t0 = time.time()

    # --- focal test windows (birds only, purpose='final') ---
    bird_ds = WindowDataset(
        data_dir,
        labels=labels,
        split="test",
        purpose="final",
        include_negatives=False,
        synthetic_prob=configs.train.dataset.synthetic_prob,
        seed=audio.seed,
        sample_rate=audio.sample_rate,
        window_samples=audio.window_samples,
    )
    rec_ids = [str(ref.group) for ref in bird_ds.catalog]
    bird_logits, bird_y = _collect(predict, bird_ds, device, num_workers, tag="test birds")
    print(f"  birds test: {len(bird_y)} windows", flush=True)

    bird_probs = _softmax(bird_logits)
    species_probs = bird_probs[:, :no_bird_idx]
    y_bird = bird_y.astype(np.int64)
    focal = {
        "n_windows": int(len(y_bird)),
        "no_bird_argmax_rate": float(np.mean(bird_probs.argmax(axis=1) == no_bird_idx)),
        **classification_metrics(y_bird, species_probs),
    }
    rec_metrics = _recording_metrics(species_probs, rec_ids, y_bird)

    y_pred = species_probs.argmax(axis=1)
    top3 = _top3_indices(species_probs)
    species_rows = _per_species_rows(y_bird, y_pred, top3, rec_ids, species_labels)
    cm = _confusion_matrix(y_bird, y_pred, no_bird_idx)
    _save_confusion_png(
        cm,
        species_labels,
        eval_dir / "confusion_matrix.png",
        f"{run_id} ({kind}) — focal test, window level",
    )
    pd.DataFrame(species_rows).to_csv(eval_dir / "per_species.csv", index=False)

    # --- field soundscapes ---
    field_ds = _FieldDataset(
        data_dir,
        label_to_idx,
        no_bird_idx,
        audio.sample_rate,
        audio.window_samples,
    )
    field_logits, field_multi = _collect(predict, field_ds, device, num_workers, tag="field")
    print(f"  field: {len(field_ds)} segments", flush=True)
    field_probs = _softmax(field_logits)[:, :no_bird_idx]
    field_rows, field_acc = _field_table(field_multi, _top3_indices(field_probs), species_labels)
    pd.DataFrame(field_rows).to_csv(eval_dir / "field.csv", index=False)
    n_evaluable = sum(1 for r in field_rows if r["evaluable"])

    # --- rejection on test negatives ---
    neg_parts: list[np.ndarray] = []
    neg_group_names: list[str] = []
    for group, items in sorted(negative_items(data_dir, "test", no_bird_idx).items()):
        logits, _ = _collect(
            predict,
            PathDataset(items, audio.sample_rate, audio.window_samples),
            device,
            num_workers,
            tag=f"test negatives [{group}]",
        )
        neg_parts.append(logits)
        neg_group_names.extend([group] * len(items))
        print(f"  negatives test [{group}]: {len(items)} windows", flush=True)
    synth_ds = SyntheticDataset(
        synthetic_per_kind,
        audio.seed + SYNTHETIC_TEST_SEED_OFFSET,
        audio.sample_rate,
        audio.window_samples,
        no_bird_idx,
    )
    synth_logits, _ = _collect(predict, synth_ds, device, num_workers, tag="test synthetics")
    neg_parts.append(synth_logits)
    neg_group_names.extend(["synthetic"] * len(synth_ds))
    print(f"  negatives test [synthetic]: {len(synth_ds)} windows", flush=True)

    neg_logits = np.concatenate(neg_parts)
    neg_groups_arr = np.asarray(neg_group_names)
    neg_probs_t = temperature_scaled_probs(neg_logits, temperature)
    neg_scores = accept_scores(neg_probs_t, no_bird_idx)
    bird_probs_t = temperature_scaled_probs(bird_logits, temperature)
    bird_scores = accept_scores(bird_probs_t, no_bird_idx)

    by_group = {}
    for group in sorted(set(neg_group_names)):
        scores = neg_scores[neg_groups_arr == group]
        by_group[group] = {
            "n": int(len(scores)),
            "false_acceptance": float(np.mean(scores >= tau)),
        }
    fa_overall = float(np.mean(neg_scores >= tau))
    coverage = float(np.mean(bird_scores >= tau))

    payload = {
        "run_id": run_id,
        "model": kind,
        "checkpoint": artifact,
        "created_utc": datetime.now(UTC).isoformat(timespec="seconds"),
        "git_commit": git_commit(Path(__file__).resolve().parents[4]),
        "n_classes": n_classes,
        "labels": labels,
        "no_bird_index": no_bird_idx,
        "calibration": {
            "source": cal_info["source"],
            "temperature": temperature,
            "tau": tau,
            "ece": cal_info["ece"],
        },
        "focal_test": focal,
        "recordings": rec_metrics,
        "field": {
            "n_segments": int(len(field_ds)),
            "top3_accuracy": field_acc,
            "evaluable_species": n_evaluable,
            "evaluable_min_segments": FIELD_EVALUABLE_MIN,
        },
        "rejection": {
            "n_negatives": int(len(neg_scores)),
            "false_acceptance": fa_overall,
            "by_group": by_group,
            "bird_coverage": coverage,
            "rnf004_max_false_acceptance": RNF004_MAX_FALSE_ACCEPT,
        },
        "artifacts": [
            "metrics.json",
            "confusion_matrix.png",
            "per_species.csv",
            "field.csv",
            "report.md",
        ],
    }
    (eval_dir / "metrics.json").write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    _write_report_md(eval_dir / "report.md", payload)

    if repo_id:
        store.upload_files(
            [(eval_dir / name, f"runs/{run_id}/eval/{name}") for name in payload["artifacts"]],
            repo_id,
            settings.hf_runs_repo_type,
            settings,
            commit_message=f"evaluate: {run_id}",
        )
        print(f"uploaded runs/{run_id}/eval/ to {repo_id}", flush=True)
    else:
        print(f"HF_RUNS_REPO not set; eval kept in {eval_dir}", flush=True)

    print(
        f"evaluate done: run_id={run_id} focal top1={focal['top1']:.4f} "
        f"top3={focal['top3']:.4f} f1={focal['f1_macro']:.4f} "
        f"field_top3={field_acc:.4f} fa={fa_overall:.4f} "
        f"coverage={coverage:.4f} ({time.time() - t0:.0f}s)",
        flush=True,
    )
    return {
        "run_id": run_id,
        "skipped": False,
        "model": kind,
        "top1": focal["top1"],
        "top3": focal["top3"],
        "f1_macro": focal["f1_macro"],
        "field_top3": field_acc,
        "false_acceptance": fa_overall,
        "bird_coverage": coverage,
    }
