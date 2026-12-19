"""ONNX export of a finished torch run for the app (T1.9, R3/R5).

Exports best.pt (last.pt fallback) to model.onnx with the log-mel front-end
inside the graph (float32, opset 18, static [1, window_samples] input),
verifies PyTorch vs ONNX Runtime parity on the golden clips (<=1e-4),
builds model_meta.json, collects the T1.8 eval artifacts and 100 focal
test clips (plus their 48 kHz variants) under golden/, packs everything
into bundle.zip and uploads it to trino-runs/exports/{run_id}/.

Only torch runs (cnn/effnet) can be exported; the baseline is a scikit-learn
pipeline and has no ONNX graph.
"""

from __future__ import annotations

import json
import shutil
import zipfile
from datetime import UTC, datetime
from pathlib import Path

import numpy as np
import torch

from trino_ml import store
from trino_ml.config import Configs, build_labels
from trino_ml.data.dataset import WindowDataset, read_window
from trino_ml.data.lock import sha256_file
from trino_ml.settings import Settings
from trino_ml.train.baseline import ensure_data, git_commit
from trino_ml.train.evaluate import _load_calibration
from trino_ml.train.trainer import _download_remote

# Opset 18 is pinned (R5): it supports the reflect-mode Pad used by the
# front-end and is new enough for every op in the CNN/EfficientNet graphs.
ONNX_OPSET = 18
GOLDEN_N = 100
GOLDEN_SR_48K = 48000
MAX_PARITY_DIFF = 1e-4
LICENSE_TEXT = "PolyForm Noncommercial 1.0.0 (non-commercial use only)"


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
        "export only supports torch runs (cnn/effnet), not the baseline"
    )


def _select_golden_indices(dataset: WindowDataset, n: int) -> list[int]:
    """Deterministic golden set: round-robin across species so every class
    is represented before any class gets a second clip."""
    by_label: dict[int, list[int]] = {}
    for i, ref in enumerate(dataset.catalog):
        by_label.setdefault(ref.label_idx, []).append(i)
    selected: list[int] = []
    order = sorted(by_label)
    while len(selected) < n:
        progressed = False
        for cls in order:
            if by_label[cls] and len(selected) < n:
                selected.append(by_label[cls].pop(0))
                progressed = True
        if not progressed:
            break
    return selected


def _export_onnx(model: torch.nn.Module, example: torch.Tensor, path: Path) -> int:
    """Trace the model to ONNX and return the opset actually stored."""
    import onnx

    torch.onnx.export(
        model,
        example,
        path,
        input_names=["waveform"],
        output_names=["logits"],
        opset_version=ONNX_OPSET,
        do_constant_folding=True,
    )
    # Inline the weights: a sidecar .data file would not load reliably from
    # Android assets (same fix as the T1.2 spike).
    onnx.save_model(onnx.load(path), path, save_as_external_data=False)
    sidecar = path.with_suffix(path.suffix + ".data")
    if sidecar.exists():
        sidecar.unlink()
    model_proto = onnx.load(path)
    return int(model_proto.opset_import[0].version)


def _dataset_revision(data_dir: Path, configs: Configs) -> dict:
    lock_path = data_dir / "dataset_lock.json"
    if lock_path.exists():
        lock = json.loads(lock_path.read_text(encoding="utf-8"))
        return {
            "repo_commit": lock.get("repo_commit"),
            "birdset_revision": lock.get("birdset_revision"),
        }
    return {
        "repo_commit": None,
        "birdset_revision": configs.sources.birdset.revision,
    }


def _build_meta(
    *,
    run_id: str,
    kind: str,
    checkpoint: str,
    configs: Configs,
    labels: list[str],
    n_classes: int,
    calibration: dict,
    eval_payload: dict,
    dataset_revision: dict,
    onnx_path: Path,
    opset: int,
) -> dict:
    audio = configs.audio
    eval_metrics = eval_payload.get("focal_test", {})
    return {
        "schema_version": 1,
        "model_version": run_id,
        "created_utc": datetime.now(UTC).isoformat(timespec="seconds"),
        "git_commit": git_commit(Path(__file__).resolve().parents[4]),
        "dataset_revision": dataset_revision,
        "model_kind": kind,
        "checkpoint": checkpoint,
        "labels": labels,
        "audio": {
            "sample_rate": audio.sample_rate,
            "window_seconds": audio.window_seconds,
            "window_samples": audio.window_samples,
            "hop_seconds": audio.live_hop_seconds,
        },
        "frontend": {
            "n_fft": audio.n_fft,
            "hop_length": audio.hop_length,
            "n_mels": audio.n_mels,
            "fmin_hz": audio.fmin_hz,
            "fmax_hz": audio.fmax_hz,
        },
        "calibration": {
            "temperature": float(calibration["temperature"]),
            "threshold_tau": float(calibration["tau"]),
            "acceptance_policy": calibration.get("acceptance_policy"),
            "max_false_acceptance": calibration.get("max_false_acceptance"),
            "ece": calibration.get("validation", {}).get("ece"),
        },
        "metrics_summary": {
            "top1": eval_metrics.get("top1"),
            "top3": eval_metrics.get("top3"),
            "f1_macro": eval_metrics.get("f1_macro"),
        },
        "onnx": {
            "opset": opset,
            "input_name": "waveform",
            "output_name": "logits",
            "input_shape": [1, audio.window_samples],
            "output_shape": [1, n_classes],
            "size_bytes": onnx_path.stat().st_size,
            "sha256": sha256_file(onnx_path),
        },
        "license": LICENSE_TEXT,
    }


def _write_golden(
    *,
    model: torch.nn.Module,
    session,
    dataset: WindowDataset,
    golden_dir: Path,
    audio,
    labels: list[str],
    indices: list[int],
    run_id: str,
    device: torch.device,
) -> dict:
    """Write the golden clips (32 kHz + 48 kHz variants) and
    golden_expected.json with ONNX Runtime logits and top-1."""
    from fractions import Fraction

    import soundfile as sf
    from scipy.signal import resample_poly

    ratio = Fraction(GOLDEN_SR_48K, audio.sample_rate)
    up, down = ratio.numerator, ratio.denominator
    sr48 = GOLDEN_SR_48K
    samples48 = audio.window_samples * sr48 // audio.sample_rate
    if samples48 * audio.sample_rate != audio.window_samples * sr48:
        raise ValueError(
            f"golden 48 kHz variant needs an integer length: "
            f"{audio.window_samples} samples at {audio.sample_rate} Hz -> "
            f"{samples48} at {sr48} Hz"
        )
    clips = []
    max_diff = 0.0
    model.eval()
    with torch.no_grad():
        for n, index in enumerate(indices):
            ref = dataset.catalog[index]
            audio32 = read_window(ref.path, audio.sample_rate, audio.window_samples)
            clip_id = f"g{n:04d}"
            flac32 = golden_dir / f"{clip_id}.flac"
            flac48 = golden_dir / f"{clip_id}_48k.flac"
            sf.write(str(flac32), audio32, audio.sample_rate, format="FLAC", subtype="PCM_16")
            # Expected logits must match what the app reads back: the FLAC
            # stores PCM_16, so use the quantized signal, not the float32 source.
            stored32, _ = sf.read(str(flac32), dtype="float32")

            waveform = torch.from_numpy(stored32).unsqueeze(0).to(device)
            torch_logits = model(waveform)[0].float().cpu().numpy()
            ort_logits = np.asarray(
                session.run(None, {"waveform": stored32.reshape(1, -1)})[0][0],
                dtype=np.float32,
            )
            diff = float(np.abs(ort_logits - torch_logits).max())
            max_diff = max(max_diff, diff)

            audio48 = resample_poly(stored32, up, down).astype(np.float32)
            sf.write(str(flac48), audio48, sr48, format="FLAC", subtype="PCM_16")
            stored48, _ = sf.read(str(flac48), dtype="float32")
            back32 = resample_poly(stored48, down, up).astype(np.float32)
            if len(back32) < audio.window_samples:
                back32 = np.pad(back32, (0, audio.window_samples - len(back32)))
            back32 = back32[: audio.window_samples]
            logits48 = np.asarray(
                session.run(None, {"waveform": back32.reshape(1, -1)})[0][0],
                dtype=np.float32,
            )

            clips.append(
                {
                    "id": clip_id,
                    "file": flac32.name,
                    "file_48k": flac48.name,
                    "label": labels[ref.label_idx],
                    "label_idx": int(ref.label_idx),
                    "logits": ort_logits.tolist(),
                    "top1_idx": int(ort_logits.argmax()),
                    "top1_label": labels[int(ort_logits.argmax())],
                    "logits_48k": logits48.tolist(),
                    "top1_idx_48k": int(logits48.argmax()),
                    "top1_label_48k": labels[int(logits48.argmax())],
                }
            )
            if (n + 1) % 20 == 0:
                print(f"  golden: {n + 1}/{len(indices)} clips", flush=True)

    payload = {
        "schema_version": 1,
        "run_id": run_id,
        "sample_rate": audio.sample_rate,
        "window_samples": audio.window_samples,
        "sample_rate_48k": sr48,
        "window_samples_48k": samples48,
        "labels": labels,
        "clips": clips,
    }
    (golden_dir / "golden_expected.json").write_text(
        json.dumps(payload, indent=2) + "\n", encoding="utf-8"
    )
    return {"clips": clips, "max_parity_diff": max_diff}


def run_export(
    settings: Settings,
    configs: Configs,
    data_dir: Path,
    runs_root: Path,
    run_id: str,
    *,
    force: bool = False,
    golden_n: int = GOLDEN_N,
    device: torch.device | None = None,
) -> dict:
    """Export runs/{run_id}/best.pt to ONNX and pack bundle.zip (T1.9)."""
    import onnxruntime

    device = device or torch.device("cpu")
    audio = configs.audio
    labels = build_labels(configs.species)
    n_classes = len(labels)

    ensure_data(settings, data_dir)
    repo_id = settings.hf_runs_repo
    run_dir = runs_root / run_id
    run_dir.mkdir(parents=True, exist_ok=True)
    export_dir = run_dir / "export"
    bundle_path = export_dir / "bundle.zip"
    remote_bundle = f"exports/{run_id}/bundle.zip"

    bundle_done = bundle_path.exists() or (
        not force
        and repo_id
        and settings.hf_runs_repo_type
        and store.file_exists(repo_id, remote_bundle, settings.hf_runs_repo_type, settings)
    )
    if bundle_done and not force:
        print(f"exports/{run_id}/bundle.zip already exists; skipping (use --force to redo)")
        return {"run_id": run_id, "skipped": True}
    export_dir.mkdir(parents=True, exist_ok=True)

    ckpt, ckpt_name = _load_run_checkpoint(settings, repo_id, run_dir, run_id)
    kind = ckpt.get("kind")
    if kind not in ("cnn", "effnet"):
        raise ValueError(
            f"runs/{run_id}/{ckpt_name} has kind={kind!r}; export only supports "
            "torch runs (cnn/effnet), not the baseline"
        )
    ckpt_labels = ckpt.get("labels")
    if ckpt_labels is not None and list(ckpt_labels) != labels:
        raise ValueError(
            f"runs/{run_id}/{ckpt_name} labels do not match configs/species.yaml; "
            "the exported model would not line up with the app labels"
        )
    print(f"exporting {kind} run_id={run_id} from {ckpt_name} on {device}", flush=True)

    from trino_ml.models import build_model

    model = build_model(kind, audio, n_classes, pretrained=False).to(device)
    model.load_state_dict(ckpt["model_state"])
    model.eval()

    calibration = _load_calibration(settings, repo_id, run_dir, run_id)
    if calibration is None:
        raise RuntimeError(
            f"runs/{run_id}/calibration.json not found; run 'trino-ml calibrate "
            f"--run-id {run_id}' before export (model_meta needs T and tau)"
        )

    eval_dir = run_dir / "eval"
    eval_dir.mkdir(parents=True, exist_ok=True)
    metrics_path = eval_dir / "metrics.json"
    cm_path = eval_dir / "confusion_matrix.png"
    for path, remote in (
        (metrics_path, f"runs/{run_id}/eval/metrics.json"),
        (cm_path, f"runs/{run_id}/eval/confusion_matrix.png"),
    ):
        if not path.exists() and repo_id and settings.hf_runs_repo_type:
            _download_remote(settings, repo_id, remote, path)
    if not metrics_path.exists():
        raise RuntimeError(
            f"runs/{run_id}/eval/metrics.json not found; run 'trino-ml evaluate "
            f"--run-id {run_id} --final' before export"
        )
    eval_payload = json.loads(metrics_path.read_text(encoding="utf-8"))

    onnx_path = export_dir / "model.onnx"
    generator = torch.Generator().manual_seed(audio.seed)
    example = torch.randn(1, audio.window_samples, generator=generator).to(device)
    opset = _export_onnx(model, example, onnx_path)
    onnx_bytes = onnx_path.stat().st_size
    max_bytes = int(audio.max_model_mb * 1_000_000)
    if onnx_bytes > max_bytes:
        raise RuntimeError(
            f"model.onnx is {onnx_bytes / 1e6:.1f} MB, over the "
            f"{audio.max_model_mb:.0f} MB budget (RNF-008)"
        )
    print(f"  model.onnx: {onnx_bytes / 1e6:.1f} MB, opset {opset}", flush=True)

    session = onnxruntime.InferenceSession(str(onnx_path), providers=["CPUExecutionProvider"])

    golden_ds = WindowDataset(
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
    indices = _select_golden_indices(golden_ds, min(golden_n, len(golden_ds)))
    print(f"  golden: {len(indices)} focal test clips", flush=True)
    golden_dir = export_dir / "golden"
    golden_dir.mkdir(parents=True, exist_ok=True)
    golden = _write_golden(
        model=model,
        session=session,
        dataset=golden_ds,
        golden_dir=golden_dir,
        audio=audio,
        labels=labels,
        indices=indices,
        run_id=run_id,
        device=device,
    )
    max_diff = golden["max_parity_diff"]
    print(f"  parity torch vs onnxruntime: max |diff| = {max_diff:.2e}", flush=True)
    if max_diff > MAX_PARITY_DIFF:
        raise RuntimeError(
            f"PyTorch vs ONNX Runtime max logit diff {max_diff:.2e} exceeds "
            f"{MAX_PARITY_DIFF:.0e} (RNF-006); bundle not created"
        )

    meta = _build_meta(
        run_id=run_id,
        kind=kind,
        checkpoint=ckpt_name,
        configs=configs,
        labels=labels,
        n_classes=n_classes,
        calibration=calibration,
        eval_payload=eval_payload,
        dataset_revision=_dataset_revision(data_dir, configs),
        onnx_path=onnx_path,
        opset=opset,
    )
    (export_dir / "model_meta.json").write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")
    shutil.copyfile(metrics_path, export_dir / "metrics.json")
    if cm_path.exists():
        shutil.copyfile(cm_path, export_dir / "confusion_matrix.png")

    with zipfile.ZipFile(bundle_path, "w", zipfile.ZIP_DEFLATED) as zf:
        zf.write(onnx_path, "model.onnx")
        zf.write(export_dir / "model_meta.json", "model_meta.json")
        zf.write(export_dir / "metrics.json", "metrics.json")
        if (export_dir / "confusion_matrix.png").exists():
            zf.write(export_dir / "confusion_matrix.png", "confusion_matrix.png")
        for clip in golden["clips"]:
            for key in ("file", "file_48k"):
                zf.write(golden_dir / clip[key], f"golden/{clip[key]}")
        zf.write(golden_dir / "golden_expected.json", "golden/golden_expected.json")
    bundle_bytes = bundle_path.stat().st_size
    print(f"  bundle.zip: {bundle_bytes / 1e6:.1f} MB", flush=True)

    if repo_id:
        store.upload_file(
            bundle_path,
            repo_id,
            remote_bundle,
            settings.hf_runs_repo_type,
            settings,
            commit_message=f"export: {run_id} bundle",
        )
        print(f"uploaded {remote_bundle} to {repo_id}", flush=True)
    else:
        print(f"HF_RUNS_REPO not set; bundle kept in {bundle_path}", flush=True)

    return {
        "run_id": run_id,
        "skipped": False,
        "model": kind,
        "onnx_mb": onnx_bytes / 1e6,
        "max_parity_diff": max_diff,
        "bundle_mb": bundle_bytes / 1e6,
        "bundle_path": bundle_path,
        "golden_clips": len(golden["clips"]),
    }
