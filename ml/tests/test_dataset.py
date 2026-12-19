"""WindowDataset and BalancedEpochSampler tests on a fake compact dataset."""

from pathlib import Path

import numpy as np
import pandas as pd
import pytest
import soundfile as sf

pytest.importorskip("torch")

import torch  # noqa: E402

from trino_ml.data.dataset import (  # noqa: E402
    SYNTHETIC_KINDS,
    BalancedEpochSampler,
    WindowDataset,
    synthetic_waveform,
)

SR = 32000
N = 160000
LABELS = ["aaaaa", "bbbbb", "no_bird"]


def _write_flac(path: Path, seed: int) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    rng = np.random.default_rng(seed)
    audio = (rng.standard_normal(N) * 0.05).astype(np.float32)
    sf.write(str(path), audio, SR, format="FLAC", subtype="PCM_16")


@pytest.fixture()
def data_dir(tmp_path: Path) -> Path:
    root = tmp_path / "data"
    (root / "birds").mkdir(parents=True)
    (root / "negatives").mkdir(parents=True)
    # birds: aaaaa rec1 has 3 train windows + rec2 1; bbbbb rec3 2 train.
    bird_rows = [
        ("bw1", "brec1", "train", "aaaaa"),
        ("bw2", "brec1", "train", "aaaaa"),
        ("bw3", "brec1", "train", "aaaaa"),
        ("bw4", "brec2", "train", "aaaaa"),
        ("bw5", "brec3", "train", "bbbbb"),
        ("bw6", "brec3", "train", "bbbbb"),
        ("bw7", "brec1", "val", "aaaaa"),
        ("bw8", "brec3", "val", "bbbbb"),
        ("bw9", "brec1", "test", "aaaaa"),
    ]
    birds = pd.DataFrame(
        bird_rows,
        columns=["window_id", "recording_id", "split", "label"],
    ).assign(start_s=0.0, rms=0.05, ebird_codes_secondary="")
    birds[
        ["window_id", "recording_id", "split", "label", "start_s", "rms", "ebird_codes_secondary"]
    ].to_parquet(root / "birds" / "windows.parquet")

    neg_rows = [
        ("esc50_e1", "car horn", "train", "esc50", "e1.wav"),
        ("esc50_e2", "rain", "train", "esc50", "e2.wav"),
        ("esc50_e3", "cry", "train", "esc50", "e3.wav"),
        ("esc50_e4", "snore", "val", "esc50", "e4.wav"),
        ("musan_music_m1", "musan_music", "train", "musan", "music/a.wav"),
        ("musan_music_m2", "musan_music", "train", "musan", "music/b.wav"),
    ]
    negatives = pd.DataFrame(
        neg_rows,
        columns=["window_id", "category", "split", "source", "source_file"],
    ).assign(label="no_bird", start_s=0.0, rms=0.05)
    negatives.to_parquet(root / "negatives" / "windows.parquet")

    seed = 0
    for _, row in birds.iterrows():
        _write_flac(root / "birds" / "audio" / row["label"] / f"{row['window_id']}.flac", seed)
        seed += 1
    for _, row in negatives.iterrows():
        if row["source"] == "esc50":
            rel = f"esc50/{row['window_id']}.flac"
        else:
            rel = f"musan/{row['category'].removeprefix('musan_')}/{row['window_id']}.flac"
        _write_flac(root / "negatives" / "audio" / rel, seed)
        seed += 1
    return root


def make_dataset(data_dir: Path, **kwargs) -> WindowDataset:
    params = dict(
        labels=LABELS,
        split="train",
        purpose="train",
        include_negatives=True,
        seed=42,
        sample_rate=SR,
        window_samples=N,
    )
    params.update(kwargs)
    return WindowDataset(data_dir, **params)


def test_getitem_shape_and_label(data_dir: Path) -> None:
    ds = make_dataset(data_dir)
    assert len(ds) == 11  # 6 bird + 5 negative train windows
    wave, label = ds[0]
    assert wave.shape == (N,)
    assert wave.dtype == torch.float32
    assert 0 <= label < len(LABELS)
    # A real window reads back exactly what was written (PCM_16 quantized).
    first = ds.catalog[0]
    import soundfile as sf

    audio, _ = sf.read(str(first.path), dtype="float32")
    assert np.allclose(wave.numpy(), audio[:N], atol=1e-3)


def test_test_split_guard(data_dir: Path) -> None:
    with pytest.raises(ValueError, match="purpose='final'"):
        make_dataset(data_dir, split="test", purpose="train")
    with pytest.raises(ValueError, match="purpose='final'"):
        make_dataset(data_dir, split="test", purpose="tune")
    ds = make_dataset(data_dir, split="test", purpose="final")
    assert len(ds) == 1  # only bw9 is test


def test_missing_data_dir(tmp_path: Path) -> None:
    with pytest.raises(FileNotFoundError):
        make_dataset(tmp_path / "empty")


def test_sampler_class_balance(data_dir: Path) -> None:
    ds = make_dataset(data_dir)
    sampler = BalancedEpochSampler(ds, seed=42)
    indices = list(iter(sampler))
    counts = {label: 0 for label in LABELS}
    for i in indices:
        counts[ds.labels[ds.catalog[i].label_idx]] += 1
    # sqrt-inverse-frequency quotas over 11 slots with class sizes
    # aaaaa=4, bbbbb=2, no_bird=5 -> round(11 * f^-0.5 / sum) = (3, 5, 3).
    assert counts == {"aaaaa": 3, "bbbbb": 5, "no_bird": 3}


def test_sampler_balance_power(data_dir: Path) -> None:
    ds = make_dataset(data_dir)
    sampler = BalancedEpochSampler(ds, seed=42, balance_power=1.0)
    indices = list(iter(sampler))
    counts = {label: 0 for label in LABELS}
    for i in indices:
        counts[ds.labels[ds.catalog[i].label_idx]] += 1
    # freq^-1 quotas over 11 slots with class sizes aaaaa=4, bbbbb=2,
    # no_bird=5 -> round(11 * f^-1 / sum) = (3, 6, 2).
    assert counts == {"aaaaa": 3, "bbbbb": 6, "no_bird": 2}


def test_sampler_per_recording_cap(data_dir: Path) -> None:
    ds = make_dataset(data_dir)
    sampler = BalancedEpochSampler(ds, max_per_recording=2, seed=42)
    indices = list(iter(sampler))
    # brec1 contributes at most 2 of its 3 train windows per epoch.
    brec1 = {i for i, ref in enumerate(ds.catalog) if ref.group == "brec1" and ref.label_idx == 0}
    picked = [i for i in indices if i in brec1]
    assert len(picked) <= 2


def test_sampler_reproducibility(data_dir: Path) -> None:
    ds = make_dataset(data_dir)
    s1 = BalancedEpochSampler(ds, seed=42)
    s2 = BalancedEpochSampler(ds, seed=42)
    epoch0 = list(iter(s1))
    assert epoch0 == list(iter(s2))
    s1.set_epoch(1)
    s2.set_epoch(1)
    epoch1 = list(iter(s1))
    assert epoch1 == list(iter(s2))
    assert epoch1 != epoch0


def test_synthetic_windows(data_dir: Path) -> None:
    ds = make_dataset(data_dir, synthetic_prob=1.0)
    sampler = BalancedEpochSampler(ds, seed=42, synthetic_prob=1.0)
    indices = list(iter(sampler))
    no_bird_idx = ds.labels.index("no_bird")
    synthetic = [i for i in indices if i >= ds.n_real]
    real_no_bird = [i for i in indices if i < ds.n_real and ds.catalog[i].label_idx == no_bird_idx]
    assert not real_no_bird
    assert synthetic
    # Synthetic indices map onto the generator slots and always label no_bird.
    for i in synthetic[: len(SYNTHETIC_KINDS)]:
        _, label = ds[i]
        assert label == no_bird_idx
    wave_a, _ = ds[ds.n_real]
    wave_b, _ = ds[ds.n_real]
    assert np.array_equal(wave_a.numpy(), wave_b.numpy())  # deterministic


def test_synthetic_waveform_deterministic() -> None:
    a = synthetic_waveform("pink", N, seed=7)
    b = synthetic_waveform("pink", N, seed=7)
    assert np.array_equal(a, b)
    assert a.shape == (N,) and a.dtype == np.float32
    assert np.isfinite(a).all()
