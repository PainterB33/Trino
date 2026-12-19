"""Resumable training loop for the CNN and EfficientNet models (T1.5, R5).

Recipe: AdamW, cosine schedule with warmup, label smoothing 0.1, batch 64,
early stopping on validation F1 macro. Waveform augmentations run on GPU
per batch; SpecAugment runs on the log-mel between frontend and head.

Every epoch appends to log.csv and uploads last.pt (plus best.pt when
validation improves) to trino-runs/runs/{run_id}/. Re-running with the
same run-id downloads last.pt and continues where it stopped;
--max-minutes saves and exits cleanly before Colab cuts the session.
"""

from __future__ import annotations

import csv
import json
import math
import shutil
import time
from pathlib import Path

import numpy as np
import pandas as pd
import soundfile as sf
import torch
import yaml
from torch import nn
from torch.utils.data import DataLoader

from trino_ml import store
from trino_ml.config import Configs, build_labels
from trino_ml.data.dataset import BalancedEpochSampler, WindowDataset
from trino_ml.data.negatives import resample_to_32k
from trino_ml.models import build_model
from trino_ml.settings import Settings
from trino_ml.train.augment import augment_waveform_batch, spec_augment
from trino_ml.train.baseline import ensure_data, env_txt, git_commit
from trino_ml.train.metrics import classification_metrics

EPOCHS = 25
PATIENCE = 5
BATCH_SIZE = 64
LR_CNN = 1e-3
LR_EFFNET = 3e-4
WEIGHT_DECAY = 1e-2
LABEL_SMOOTHING = 0.1
WARMUP_FRACTION = 0.02
GRAD_CLIP = 1.0

SMOKE_EPOCHS = 2
SMOKE_BATCHES_PER_EPOCH = 8
SMOKE_VAL_BATCHES = 4

NOISE_POOL_WINDOWS = 256
TIME_CHECK_EVERY_BATCHES = 25

LR_BY_KIND = {"cnn": LR_CNN, "effnet": LR_EFFNET}


def load_noise_pool(
    data_dir: Path,
    sample_rate: int,
    window_samples: int,
    seed: int,
    max_windows: int = NOISE_POOL_WINDOWS,
) -> torch.Tensor:
    """Deterministic pool of ESC-50 train windows for additive-noise
    augmentation (R4/R5). Returns float32 [n, window_samples]."""
    pq = data_dir / "negatives" / "windows.parquet"
    if not pq.exists():
        raise FileNotFoundError(f"{pq} not found; run 'trino-ml data pull' first.")
    df = pd.read_parquet(pq)
    df = df[(df["split"] == "train") & (df["source"] == "esc50")]
    if df.empty:
        raise ValueError("no ESC-50 train windows for the noise pool")
    df = df.sort_values("window_id").reset_index(drop=True)
    rng = np.random.default_rng(seed)
    take = min(max_windows, len(df))
    picks = rng.choice(len(df), size=take, replace=False)
    pool = np.empty((take, window_samples), dtype=np.float32)
    for i, idx in enumerate(picks):
        row = df.iloc[int(idx)]
        wid = str(row["window_id"])
        path = data_dir / "negatives" / "audio" / "esc50" / f"{wid}.flac"
        audio, sr = sf.read(str(path), dtype="float32", always_2d=False)
        if audio.ndim > 1:
            audio = audio.mean(axis=1)
        if sr != sample_rate:
            audio = resample_to_32k(audio.astype(np.float32), sr)
        audio = audio.astype(np.float32)
        if len(audio) < window_samples:
            padded = np.zeros(window_samples, dtype=np.float32)
            padded[: len(audio)] = audio
            audio = padded
        else:
            audio = audio[:window_samples]
        pool[i] = audio
    return torch.from_numpy(pool)


def _make_dataset(configs: Configs, data_dir: Path, split: str, purpose: str) -> WindowDataset:
    return WindowDataset(
        data_dir,
        labels=build_labels(configs.species),
        split=split,
        purpose=purpose,
        include_negatives=configs.train.dataset.include_negatives,
        synthetic_prob=configs.train.dataset.synthetic_prob,
        seed=configs.audio.seed,
        sample_rate=configs.audio.sample_rate,
        window_samples=configs.audio.window_samples,
    )


def _lr_lambda(base_lr: float, warmup_steps: int, total_steps: int):
    def fn(step: int) -> float:
        if step < warmup_steps:
            return (step + 1) / warmup_steps
        progress = (step - warmup_steps) / max(1, total_steps - warmup_steps)
        return 0.5 * (1.0 + math.cos(math.pi * min(1.0, progress)))

    return fn


def _save_checkpoint(
    path: Path,
    *,
    kind: str,
    epoch: int,
    model: nn.Module,
    optimizer: torch.optim.Optimizer,
    scheduler,
    best_f1: float,
    best_metrics: dict | None,
    n_classes: int,
    labels: list[str],
    history: list[dict],
) -> None:
    torch.save(
        {
            "kind": kind,
            "epoch": epoch,
            "model_state": model.state_dict(),
            "optimizer_state": optimizer.state_dict(),
            "scheduler_state": scheduler.state_dict() if scheduler else None,
            "best_f1": best_f1,
            "best_metrics": best_metrics,
            "n_classes": n_classes,
            "labels": labels,
            "history": history,
        },
        path,
    )


def _save_best(
    path: Path,
    *,
    kind: str,
    epoch: int,
    model: nn.Module,
    best_metrics: dict,
    n_classes: int,
    labels: list[str],
) -> None:
    torch.save(
        {
            "kind": kind,
            "epoch": epoch,
            "model_state": model.state_dict(),
            "n_classes": n_classes,
            "labels": labels,
            "val_metrics": best_metrics,
        },
        path,
    )


def _download_remote(settings: Settings, repo_id: str, path_in_repo: str, dest: Path) -> bool:
    """Fetch path_in_repo from trino-runs into dest."""
    from huggingface_hub import hf_hub_download

    try:
        got = hf_hub_download(
            repo_id=repo_id,
            filename=path_in_repo,
            repo_type=settings.hf_runs_repo_type,
            token=settings.hf_token,
        )
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(Path(got).read_bytes())
        return True
    except Exception:  # noqa: BLE001 - resume is best-effort
        return False


def _evaluate(
    model: nn.Module,
    loader: DataLoader,
    device: torch.device,
    max_batches: int | None,
) -> tuple[np.ndarray, np.ndarray]:
    model.eval()
    probs_all, y_all = [], []
    with torch.no_grad():
        for i, (waveform, targets) in enumerate(loader):
            if max_batches is not None and i >= max_batches:
                break
            waveform = waveform.to(device)
            # The front-end stays in fp32: spectral power exceeds fp16 range
            # and would produce inf -> NaN. Only the head runs under AMP.
            mel = model.frontend(waveform)
            with torch.autocast(device_type=device.type, enabled=device.type == "cuda"):
                logits = model.forward_mel(mel)
            probs = torch.softmax(logits.float(), dim=1).cpu().numpy()
            probs_all.append(probs)
            y_all.append(targets.numpy())
    model.train()
    return np.concatenate(probs_all), np.concatenate(y_all)


def _upload_or_warn(
    settings: Settings,
    repo_id: str,
    files: list[tuple[Path, str]],
    commit_message: str,
) -> bool:
    """Batch-upload run artifacts; a failed upload must not kill training."""
    try:
        store.upload_files(files, repo_id, settings.hf_runs_repo_type, settings, commit_message)
    except Exception as exc:
        print(
            f"warning: upload to {repo_id} failed ({exc}); continuing with local checkpoints",
            flush=True,
        )
        return False
    return True


def run_training(
    settings: Settings,
    configs: Configs,
    data_dir: Path,
    runs_root: Path,
    run_id: str,
    model_kind: str,
    *,
    max_minutes: float | None = None,
    smoke: bool = False,
    force: bool = False,
    max_epochs: int | None = None,
    patience: int | None = None,
    batch_size: int = BATCH_SIZE,
    max_batches_per_epoch: int | None = None,
    val_max_batches: int | None = None,
    pretrained: bool = True,
    lr: float | None = None,
    head_only_epochs: int | None = None,
    experiment: str | None = None,
    device: torch.device | None = None,
    num_workers: int = 0,
) -> dict:
    """Train cnn|effnet and publish runs/{run_id}/ to trino-runs (R5)."""
    if model_kind not in LR_BY_KIND:
        raise ValueError(f"unknown model kind {model_kind!r}")
    device = device or torch.device("cuda" if torch.cuda.is_available() else "cpu")
    audio_cfg = configs.audio
    labels = build_labels(configs.species)
    n_classes = len(labels)
    epochs_total = SMOKE_EPOCHS if smoke else (max_epochs or EPOCHS)
    patience = PATIENCE if patience is None else patience
    base_lr = LR_BY_KIND[model_kind] if lr is None else lr
    batches_cap = SMOKE_BATCHES_PER_EPOCH if smoke else max_batches_per_epoch
    val_cap = SMOKE_VAL_BATCHES if smoke else val_max_batches

    ensure_data(settings, data_dir)
    print(
        f"training {model_kind} run_id={run_id} on {device} "
        f"(epochs={epochs_total}, batch={batch_size}, smoke={smoke})",
        flush=True,
    )

    repo_id = settings.hf_runs_repo
    remote_metrics = f"runs/{run_id}/metrics.json"
    run_dir = runs_root / run_id
    run_dir.mkdir(parents=True, exist_ok=True)
    metrics_done = (run_dir / "metrics.json").exists() or (
        not force
        and repo_id
        and settings.hf_runs_repo_type
        and store.file_exists(repo_id, remote_metrics, settings.hf_runs_repo_type, settings)
    )
    if metrics_done and not force:
        print(f"runs/{run_id}/metrics.json already exists; skipping (use --force to redo)")
        return {"run_id": run_id, "skipped": True}
    if force and run_dir.exists():
        shutil.rmtree(run_dir)
        run_dir.mkdir(parents=True, exist_ok=True)

    # --- resume from last.pt (local copy first, then trino-runs) ---
    ckpt_path = run_dir / "last.pt"
    start_epoch = 0
    best_f1 = -1.0
    best_metrics: dict | None = None
    history: list[dict] = []
    ckpt = None
    can_resume = not force and (
        ckpt_path.exists()
        or (
            repo_id
            and settings.hf_runs_repo_type
            and store.file_exists(
                repo_id, f"runs/{run_id}/last.pt", settings.hf_runs_repo_type, settings
            )
        )
    )
    if can_resume:
        if not ckpt_path.exists():
            _download_remote(settings, repo_id, f"runs/{run_id}/last.pt", ckpt_path)
        if ckpt_path.exists():
            ckpt = torch.load(ckpt_path, map_location="cpu", weights_only=False)
            if ckpt.get("kind") != model_kind:
                raise ValueError(
                    f"runs/{run_id}/last.pt belongs to model {ckpt.get('kind')!r}, "
                    f"not {model_kind!r}; use a different --run-id"
                )
            start_epoch = int(ckpt["epoch"]) + 1
            best_f1 = float(ckpt.get("best_f1", -1.0))
            best_metrics = ckpt.get("best_metrics")
            history = list(ckpt.get("history", []))
            finite = all(
                torch.isfinite(t).all().item()
                for t in ckpt["model_state"].values()
                if t.is_floating_point()
            )
            if not finite:
                print(
                    f"warning: runs/{run_id}/last.pt has non-finite weights; "
                    "discarding it and training from scratch",
                    flush=True,
                )
                ckpt = None
                start_epoch, best_f1, best_metrics, history = 0, -1.0, None, []
            print(
                f"resuming {run_id} from epoch {start_epoch} (best_f1={best_f1:.4f})",
                flush=True,
            )

    train_ds = _make_dataset(configs, data_dir, "train", "train")
    val_ds = _make_dataset(configs, data_dir, "val", "tune")
    print(f"{len(train_ds)} train / {len(val_ds)} val windows", flush=True)

    model = build_model(
        model_kind,
        audio_cfg,
        n_classes,
        pretrained=pretrained,
        head_only_epochs=head_only_epochs,
    ).to(device)
    n_params = sum(p.numel() for p in model.parameters())
    print(f"model: {n_params / 1e6:.2f}M parameters", flush=True)

    optimizer = torch.optim.AdamW(
        (p for p in model.parameters() if p.requires_grad),
        lr=base_lr,
        weight_decay=WEIGHT_DECAY,
    )

    sampler = BalancedEpochSampler(
        train_ds,
        samples_per_epoch=configs.train.dataset.samples_per_epoch,
        max_per_recording=configs.train.dataset.max_windows_per_recording,
        seed=audio_cfg.seed,
        synthetic_prob=configs.train.dataset.synthetic_prob,
        balance_power=configs.train.dataset.balance_power,
    )
    steps_per_epoch = math.ceil(len(sampler) / batch_size)
    total_steps = steps_per_epoch * epochs_total
    warmup_steps = max(1, int(total_steps * WARMUP_FRACTION))
    scheduler = torch.optim.lr_scheduler.LambdaLR(
        optimizer, _lr_lambda(base_lr, warmup_steps, total_steps)
    )
    scaler = torch.amp.GradScaler(device.type, enabled=device.type == "cuda")
    loss_fn = nn.CrossEntropyLoss(label_smoothing=LABEL_SMOOTHING)

    train_loader = DataLoader(
        train_ds,
        batch_size=batch_size,
        sampler=sampler,
        num_workers=num_workers,
        pin_memory=device.type == "cuda",
    )
    val_loader = DataLoader(
        val_ds, batch_size=batch_size * 2, shuffle=False, num_workers=num_workers
    )

    if configs.train.augment.additive_noise:
        noise_pool = load_noise_pool(
            data_dir,
            audio_cfg.sample_rate,
            audio_cfg.window_samples,
            audio_cfg.seed,
        ).to(device)
    else:
        noise_pool = None
    aug_gen = torch.Generator().manual_seed(audio_cfg.seed)

    if ckpt is not None:
        model.load_state_dict(ckpt["model_state"])
        optimizer.load_state_dict(ckpt["optimizer_state"])
        if ckpt.get("scheduler_state"):
            scheduler.load_state_dict(ckpt["scheduler_state"])

    log_path = run_dir / "log.csv"
    new_log = not log_path.exists()
    log_fh = log_path.open("a", newline="", encoding="utf-8")
    writer = csv.writer(log_fh)
    if new_log:
        writer.writerow(
            ["epoch", "train_loss", "val_top1", "val_top3", "val_f1_macro", "lr", "seconds"]
        )
        log_fh.flush()

    t_start = time.time()
    epochs_done = start_epoch
    stopped_reason = None
    bad_epochs = 0

    for epoch in range(start_epoch, epochs_total):
        sampler.set_epoch(epoch)
        if model_kind == "effnet":
            model.set_trainable(model.head_only(epoch))
        model.train()
        epoch_t0 = time.time()
        total_loss, seen = 0.0, 0
        for step, (waveform, targets) in enumerate(train_loader):
            if batches_cap is not None and step >= batches_cap:
                break
            waveform = waveform.to(device, non_blocking=True)
            targets = targets.to(device, non_blocking=True)
            waveform = augment_waveform_batch(
                waveform,
                configs.train.augment,
                aug_gen,
                noise=noise_pool,
                sample_rate=audio_cfg.sample_rate,
            )
            optimizer.zero_grad(set_to_none=True)
            # Front-end + SpecAugment in fp32 (spectral power overflows
            # fp16); only forward_mel runs under AMP.
            mel = model.frontend(waveform)
            if configs.train.augment.spec_augment:
                mel = spec_augment(mel, aug_gen)
            with torch.autocast(device_type=device.type, enabled=device.type == "cuda"):
                logits = model.forward_mel(mel)
                loss = loss_fn(logits, targets)
            if not torch.isfinite(loss):
                print(
                    f"warning: non-finite loss at epoch {epoch} step {step}; skipping batch",
                    flush=True,
                )
                continue
            scaler.scale(loss).backward()
            scaler.unscale_(optimizer)
            nn.utils.clip_grad_norm_(model.parameters(), GRAD_CLIP)
            scaler.step(optimizer)
            scaler.update()
            scheduler.step()
            total_loss += loss.item() * len(targets)
            seen += len(targets)
            if (
                max_minutes is not None
                and step % TIME_CHECK_EVERY_BATCHES == 0
                and time.time() - t_start > max_minutes * 60
            ):
                stopped_reason = "max_minutes"
                break
        train_loss = total_loss / max(1, seen)
        if seen == 0 or not math.isfinite(train_loss):
            raise RuntimeError(
                f"epoch {epoch}: every batch produced a non-finite loss; "
                "aborting before saving a poisoned checkpoint. This usually "
                "means numerical overflow (e.g. fp16 in the front-end) or "
                "corrupt input data."
            )

        probs, y_val = _evaluate(model, val_loader, device, val_cap)
        if not np.isfinite(probs).all():
            raise RuntimeError(
                f"epoch {epoch}: validation produced non-finite "
                "probabilities; aborting before saving a poisoned checkpoint."
            )
        metrics = classification_metrics(y_val, probs)
        epoch_seconds = time.time() - epoch_t0
        writer.writerow(
            [
                epoch,
                f"{train_loss:.5f}",
                f"{metrics['top1']:.5f}",
                f"{metrics['top3']:.5f}",
                f"{metrics['f1_macro']:.5f}",
                f"{scheduler.get_last_lr()[0]:.2e}",
                f"{epoch_seconds:.1f}",
            ]
        )
        log_fh.flush()
        epochs_done = epoch + 1
        history.append({"epoch": epoch, "train_loss": train_loss, **metrics})
        print(
            f"epoch {epoch}: loss={train_loss:.4f} "
            f"val top1={metrics['top1']:.4f} top3={metrics['top3']:.4f} "
            f"f1={metrics['f1_macro']:.4f} ({epoch_seconds:.0f}s)",
            flush=True,
        )

        improved = metrics["f1_macro"] > best_f1
        if improved:
            best_f1 = metrics["f1_macro"]
            best_metrics = metrics
            bad_epochs = 0
        else:
            bad_epochs += 1

        _save_checkpoint(
            ckpt_path,
            kind=model_kind,
            epoch=epoch,
            model=model,
            optimizer=optimizer,
            scheduler=scheduler,
            best_f1=best_f1,
            best_metrics=best_metrics,
            n_classes=n_classes,
            labels=labels,
            history=history,
        )

        uploads = [ckpt_path.name, "log.csv"]
        if improved:
            _save_best(
                run_dir / "best.pt",
                kind=model_kind,
                epoch=epoch,
                model=model,
                best_metrics=best_metrics,
                n_classes=n_classes,
                labels=labels,
            )
            uploads.append("best.pt")
        log_fh.flush()
        if repo_id:
            _upload_or_warn(
                settings,
                repo_id,
                [(run_dir / name, f"runs/{run_id}/{name}") for name in uploads],
                f"train: {model_kind} {run_id} epoch {epoch}",
            )

        if stopped_reason == "max_minutes":
            break
        if bad_epochs >= patience:
            stopped_reason = "early_stop"
            break
        if max_minutes is not None and time.time() - t_start > max_minutes * 60:
            stopped_reason = "max_minutes"
            break

    log_fh.close()

    if best_metrics is None and history:
        best_metrics = max(history, key=lambda h: h["f1_macro"])

    if stopped_reason == "max_minutes":
        print(
            f"max-minutes reached after epoch {epochs_done - 1}; "
            f"last.pt uploaded, re-run the same command to resume",
            flush=True,
        )
        return {
            "run_id": run_id,
            "skipped": False,
            "stopped": "max_minutes",
            "epochs_done": epochs_done,
        }

    # --- finished: provenance + metrics.json ---
    (run_dir / "config.yaml").write_text(
        yaml.safe_dump(
            {
                "model": model_kind,
                "run_id": run_id,
                "experiment": experiment,
                "smoke": smoke,
                "seed": audio_cfg.seed,
                "n_classes": n_classes,
                "labels": labels,
                "n_parameters": n_params,
                "training": {
                    "epochs": epochs_total,
                    "batch_size": batch_size,
                    "lr": base_lr,
                    "weight_decay": WEIGHT_DECAY,
                    "label_smoothing": LABEL_SMOOTHING,
                    "warmup_fraction": WARMUP_FRACTION,
                    "patience": patience,
                    "grad_clip": GRAD_CLIP,
                    "amp": device.type == "cuda",
                    "pretrained": pretrained if model_kind == "effnet" else None,
                    "head_only_epochs": getattr(model, "head_only_epochs", None),
                    "max_batches_per_epoch": batches_cap,
                    "val_max_batches": val_cap,
                },
                "dataset": configs.train.dataset.model_dump(),
                "augment": configs.train.augment.model_dump(),
            },
            sort_keys=False,
        ),
        encoding="utf-8",
    )
    (run_dir / "env.txt").write_text(env_txt(), encoding="utf-8")
    (run_dir / "git_commit.txt").write_text(
        git_commit(Path(__file__).resolve().parents[4]) + "\n", encoding="utf-8"
    )
    metrics_payload = {
        "model": model_kind,
        "run_id": run_id,
        "experiment": experiment,
        "split": "val",
        "smoke": smoke,
        "n_train_windows": int(len(train_ds)),
        "n_val_windows": int(len(val_ds)),
        "n_classes": n_classes,
        "epochs_done": epochs_done,
        "best_epoch": (int(max(history, key=lambda h: h["f1_macro"])["epoch"]) if history else 0),
        "stopped_reason": stopped_reason or "completed",
        "top1": best_metrics["top1"],
        "top3": best_metrics["top3"],
        "f1_macro": best_metrics["f1_macro"],
    }
    (run_dir / "metrics.json").write_text(
        json.dumps(metrics_payload, indent=2) + "\n", encoding="utf-8"
    )

    if repo_id:
        if _upload_or_warn(
            settings,
            repo_id,
            [
                (run_dir / name, f"runs/{run_id}/{name}")
                for name in ("config.yaml", "env.txt", "git_commit.txt", "metrics.json")
            ],
            f"train: {model_kind} {run_id} metrics",
        ):
            print(f"uploaded runs/{run_id}/ to {repo_id}")
    else:
        print(f"HF_RUNS_REPO not set; results kept in {run_dir}")

    print(
        f"{model_kind} done: epochs={epochs_done} "
        f"top1={best_metrics['top1']:.4f} top3={best_metrics['top3']:.4f} "
        f"f1={best_metrics['f1_macro']:.4f}",
        flush=True,
    )
    return {
        "run_id": run_id,
        "skipped": False,
        "stopped": stopped_reason,
        "epochs_done": epochs_done,
        **best_metrics,
    }
