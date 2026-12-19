"""CNN / EfficientNet model and resumable training tests (T1.5).

Uses a fake compact dataset like test_baseline.py: two album species plus
no_bird, short windows so the frontend stays fast on CPU.
"""

import json
from pathlib import Path

import numpy as np
import pandas as pd
import pytest
import soundfile as sf
import torch
import yaml

pytest.importorskip("torch")
pytest.importorskip("timm")

from trino_ml.config import load_configs  # noqa: E402
from trino_ml.settings import Settings  # noqa: E402
from trino_ml.train import trainer  # noqa: E402
from trino_ml.train.trainer import run_training  # noqa: E402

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


def test_cnn_output_shape_and_size(env) -> None:
    from trino_ml.models import BirdCNN, build_model

    configs, _, _, _ = env
    n_classes = len(configs.species.labels)
    model = build_model("cnn", configs.audio, n_classes)
    waveform = torch.randn(2, N)
    logits = model(waveform)
    assert logits.shape == (2, n_classes)
    assert torch.isfinite(logits).all()
    n_params = sum(p.numel() for p in model.parameters())
    assert 500_000 < n_params < 2_000_000
    # frontend -> spec-augment insertion point -> head must match forward()
    mel = model.frontend(waveform)
    assert torch.allclose(model(waveform), model.forward_mel(mel), atol=1e-5)
    assert isinstance(model, BirdCNN)


def test_effnet_output_shape_and_stages(env) -> None:
    from trino_ml.models import EfficientNetBird, build_model

    configs, _, _, _ = env
    n_classes = len(configs.species.labels)
    model = build_model("effnet", configs.audio, n_classes, pretrained=False)
    waveform = torch.randn(1, N)
    logits = model(waveform)
    assert logits.shape == (1, n_classes)
    assert torch.isfinite(logits).all()
    assert isinstance(model, EfficientNetBird)

    model.set_trainable(head_only=True)
    trainable = {n for n, p in model.backbone.named_parameters() if p.requires_grad}
    assert trainable and all(n.startswith("classifier") for n in trainable)
    model.set_trainable(head_only=False)
    assert all(p.requires_grad for p in model.backbone.parameters())


def test_effnet_head_only_epochs_configurable(env) -> None:
    from trino_ml.models import build_model

    configs, _, _, _ = env
    n_classes = len(configs.species.labels)
    model = build_model("effnet", configs.audio, n_classes, pretrained=False, head_only_epochs=4)
    assert model.head_only(0) and model.head_only(3)
    assert not model.head_only(4)
    default = build_model("effnet", configs.audio, n_classes, pretrained=False)
    assert default.head_only_epochs == 2


def test_loss_decreases_on_trivial_case(env) -> None:
    """The CNN head learns a trivially separable log-mel pattern."""
    from trino_ml.models import build_model

    configs, _, _, _ = env
    n_classes = len(configs.species.labels)
    model = build_model("cnn", configs.audio, n_classes)
    model.train()
    opt = torch.optim.AdamW(model.parameters(), lr=1e-3)
    loss_fn = torch.nn.CrossEntropyLoss()

    g = torch.Generator().manual_seed(0)
    feats = torch.randn(32, 1, 128, 64, generator=g)
    labels = torch.randint(0, n_classes, (32,), generator=g)
    # make each class trivially separable: bright stripe in its own band
    for i, label in enumerate(labels.tolist()):
        feats[i, 0, label % 128, :] += 5.0

    first = None
    for _step in range(60):
        logits = model.forward_mel(feats)
        loss = loss_fn(logits, labels)
        if first is None:
            first = loss.item()
        opt.zero_grad()
        loss.backward()
        opt.step()
    assert loss.item() < first * 0.5


def test_run_training_cnn_smoke(env) -> None:
    configs, settings, data_dir, runs_root = env
    summary = run_training(
        settings,
        configs,
        data_dir,
        runs_root,
        "cnn-test",
        "cnn",
        smoke=True,
        pretrained=False,
        device=torch.device("cpu"),
        num_workers=0,
    )
    assert summary["skipped"] is False
    run_dir = runs_root / "cnn-test"
    for name in ("config.yaml", "env.txt", "git_commit.txt", "log.csv", "metrics.json", "best.pt"):
        assert (run_dir / name).exists(), name

    metrics = json.loads((run_dir / "metrics.json").read_text())
    assert metrics["model"] == "cnn"
    assert metrics["split"] == "val"
    assert metrics["n_classes"] == len(configs.species.labels)
    assert metrics["epochs_done"] == trainer.SMOKE_EPOCHS
    for key in ("top1", "top3", "f1_macro"):
        assert 0.0 <= metrics[key] <= 1.0

    lines = (run_dir / "log.csv").read_text().strip().splitlines()
    assert len(lines) == 1 + trainer.SMOKE_EPOCHS

    cfg = yaml.safe_load((run_dir / "config.yaml").read_text())
    assert cfg["model"] == "cnn" and cfg["n_classes"] == metrics["n_classes"]


def test_run_training_resumes_from_last_pt(env) -> None:
    configs, settings, data_dir, runs_root = env
    run_id = "cnn-resume"

    # first call stops cleanly on --max-minutes before finishing: last.pt
    # is saved but metrics.json is not
    stopped = run_training(
        settings,
        configs,
        data_dir,
        runs_root,
        run_id,
        "cnn",
        max_epochs=3,
        patience=10,
        max_minutes=0.0,
        pretrained=False,
        device=torch.device("cpu"),
        num_workers=0,
    )
    assert stopped["stopped"] == "max_minutes"
    run_dir = runs_root / run_id
    assert (run_dir / "last.pt").exists()
    assert not (run_dir / "metrics.json").exists()

    # second call resumes and finishes the remaining epochs
    done = run_training(
        settings,
        configs,
        data_dir,
        runs_root,
        run_id,
        "cnn",
        max_epochs=3,
        patience=10,
        pretrained=False,
        device=torch.device("cpu"),
        num_workers=0,
    )
    assert done["skipped"] is False
    metrics = json.loads((run_dir / "metrics.json").read_text())
    assert metrics["epochs_done"] == 3
    lines = (run_dir / "log.csv").read_text().strip().splitlines()
    # header + 3 epochs total across both calls (no duplicated rows)
    assert len(lines) == 1 + 3


def test_run_training_discards_nan_checkpoint(env, capsys) -> None:
    configs, settings, data_dir, runs_root = env
    run_id = "cnn-nan"
    run_dir = runs_root / run_id

    stopped = run_training(
        settings,
        configs,
        data_dir,
        runs_root,
        run_id,
        "cnn",
        max_epochs=3,
        patience=10,
        max_minutes=0.0,
        pretrained=False,
        device=torch.device("cpu"),
        num_workers=0,
    )
    assert stopped["stopped"] == "max_minutes"

    ckpt_path = run_dir / "last.pt"
    ckpt = torch.load(ckpt_path, map_location="cpu", weights_only=False)
    for tensor in ckpt["model_state"].values():
        if tensor.is_floating_point():
            tensor.fill_(float("nan"))
            break
    torch.save(ckpt, ckpt_path)

    done = run_training(
        settings,
        configs,
        data_dir,
        runs_root,
        run_id,
        "cnn",
        max_epochs=2,
        patience=10,
        pretrained=False,
        device=torch.device("cpu"),
        num_workers=0,
    )
    assert "non-finite weights" in capsys.readouterr().out
    assert done["skipped"] is False
    metrics = json.loads((run_dir / "metrics.json").read_text())
    # NaN checkpoint discarded: all 2 epochs ran from scratch, not resumed
    assert metrics["epochs_done"] == 2
    lines = (run_dir / "log.csv").read_text().strip().splitlines()
    assert len(lines) == 1 + 1 + 2


def test_run_training_aborts_on_nonfinite_loss(env, monkeypatch) -> None:
    configs, settings, data_dir, runs_root = env
    run_id = "cnn-nanloss"

    class _NanLoss(torch.nn.Module):
        def forward(self, logits, targets):
            return torch.full((), float("nan"), device=logits.device)

    monkeypatch.setattr(torch.nn, "CrossEntropyLoss", lambda **kw: _NanLoss())
    with pytest.raises(RuntimeError, match="non-finite loss"):
        run_training(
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
    # aborted before any checkpoint was written
    assert not (runs_root / run_id / "last.pt").exists()
    assert not (runs_root / run_id / "metrics.json").exists()


def test_download_remote_creates_parent_dirs(tmp_path: Path, monkeypatch) -> None:
    """Regression (T1.9): eval artifacts live under runs/{id}/eval/, which may
    not exist locally yet; _download_remote must create the parent dirs
    instead of failing silently inside its except."""
    import huggingface_hub

    cached = tmp_path / "cached.bin"
    cached.write_bytes(b"payload")
    monkeypatch.setattr(huggingface_hub, "hf_hub_download", lambda **kw: str(cached))

    settings = Settings(hf_token=None, hf_data_repo=None, hf_runs_repo=None)
    dest = tmp_path / "runs" / "exp-04" / "eval" / "metrics.json"
    assert trainer._download_remote(settings, "repo", "runs/exp-04/eval/metrics.json", dest)
    assert dest.read_bytes() == b"payload"
