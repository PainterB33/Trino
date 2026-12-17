"""GPU batch augmentation tests (CPU tensors; same code path as CUDA)."""

import pytest

pytest.importorskip("torch")

import torch  # noqa: E402

from trino_ml.config import AugmentConfig  # noqa: E402
from trino_ml.train.augment import augment_waveform_batch, spec_augment  # noqa: E402

SR = 32000
N = 160000


def _cfg(**overrides) -> AugmentConfig:
    base = dict(
        time_shift=False,
        gain=False,
        additive_noise=False,
        lowpass=False,
        eq_tilt=False,
        speaker=False,
        spec_augment=False,
    )
    base.update(overrides)
    return AugmentConfig.model_validate(base)


@pytest.fixture()
def batch() -> torch.Tensor:
    g = torch.Generator().manual_seed(0)
    return torch.randn(4, N, generator=g) * 0.05


def _noise_pool() -> torch.Tensor:
    g = torch.Generator().manual_seed(1)
    return torch.randn(3, N, generator=g) * 0.05


def test_all_disabled_is_identity(batch: torch.Tensor) -> None:
    gen = torch.Generator().manual_seed(0)
    out = augment_waveform_batch(batch, _cfg(), gen, noise=_noise_pool(), sample_rate=SR)
    assert torch.equal(out, batch)


def test_all_enabled_shape_and_finite(batch: torch.Tensor) -> None:
    gen = torch.Generator().manual_seed(0)
    cfg = _cfg(
        time_shift=True,
        gain=True,
        additive_noise=True,
        lowpass=True,
        eq_tilt=True,
        speaker=True,
    )
    out = augment_waveform_batch(batch, cfg, gen, noise=_noise_pool(), sample_rate=SR)
    assert out.shape == batch.shape
    assert out.dtype == batch.dtype
    assert torch.isfinite(out).all()
    assert not torch.allclose(out, batch)


def test_additive_noise_requires_pool(batch: torch.Tensor) -> None:
    gen = torch.Generator().manual_seed(0)
    with pytest.raises(ValueError, match="noise pool"):
        augment_waveform_batch(batch, _cfg(additive_noise=True), gen, noise=None, sample_rate=SR)


def test_gain_changes_level(batch: torch.Tensor) -> None:
    gen = torch.Generator().manual_seed(0)
    out = augment_waveform_batch(batch, _cfg(gain=True), gen, sample_rate=SR)
    assert out.shape == batch.shape
    assert not torch.allclose(out, batch)
    # Output stays in a sane range (gain limited to +-6 dB).
    ratio = (out.square().mean() / batch.square().mean()).sqrt()
    assert 0.4 < ratio < 2.5


def test_time_shift_is_permutation(batch: torch.Tensor) -> None:
    gen = torch.Generator().manual_seed(0)
    out = augment_waveform_batch(batch, _cfg(time_shift=True), gen, sample_rate=SR)
    # Circular shift preserves the multiset of values per row.
    for i in range(batch.shape[0]):
        assert torch.allclose(torch.sort(out[i]).values, torch.sort(batch[i]).values, atol=1e-6)


def test_reproducibility(batch: torch.Tensor) -> None:
    cfg = _cfg(gain=True, lowpass=True, eq_tilt=True)
    a = augment_waveform_batch(batch, cfg, torch.Generator().manual_seed(3), sample_rate=SR)
    b = augment_waveform_batch(batch, cfg, torch.Generator().manual_seed(3), sample_rate=SR)
    assert torch.equal(a, b)


def test_spec_augment_masks_cells() -> None:
    feats = torch.ones(2, 1, 128, 501)
    gen = torch.Generator().manual_seed(0)
    out = spec_augment(feats, gen)
    assert out.shape == feats.shape
    assert out.min().item() == 0.0
    assert (out == 0).sum() > 0
    assert set(out.unique().tolist()) <= {0.0, 1.0}
