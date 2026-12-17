"""GPU batch augmentations for training (R5, T1.3).

Applied per batch on the waveform tensor [batch, samples] before the
front-end, plus SpecAugment on the log-mel after it. Every augmentation is
toggled from configs/train.yaml; the numeric ranges below are starting
points that T1.6 tunes one experiment at a time.

All randomness comes from a caller-provided torch.Generator (CPU); the
parameters are generated on CPU and moved to the batch device, so the same
code runs on CPU tests and CUDA training.
"""

import torch

from trino_ml.config import AugmentConfig

GAIN_DB_RANGE = 6.0
TIME_SHIFT_MAX_S = 2.0
NOISE_SNR_DB_RANGE = (10.0, 30.0)
LOWPASS_CUTOFF_HZ_RANGE = (6000.0, 16000.0)
EQ_TILT_RANGE = 1.5
SPEAKER_BAND_HZ = (200.0, 8000.0)
REVERB_TAPS = 4
REVERB_DELAY_S_RANGE = (0.003, 0.04)

SPEC_FREQ_MASKS = 2
SPEC_MAX_FREQ_WIDTH = 16
SPEC_TIME_MASKS = 2
SPEC_MAX_TIME_WIDTH = 64


def _rand(shape, low, high, generator, device, dtype=torch.float32):
    """Uniform floats in [low, high) generated on CPU, moved to device."""
    return (torch.rand(shape, generator=generator, dtype=dtype) * (high - low) + low).to(device)


def _randint(shape, low, high, generator, device):
    return torch.randint(low, high, shape, generator=generator).to(device)


def _roll_per_sample(x: torch.Tensor, shifts: torch.Tensor) -> torch.Tensor:
    """Circular shift of each row of x [B, L] by shifts [B] samples."""
    length = x.shape[1]
    positions = (torch.arange(length, device=x.device)[None, :] - shifts[:, None]) % length
    return x.gather(1, positions)


def _time_shift(x: torch.Tensor, generator: torch.Generator, sample_rate: int) -> torch.Tensor:
    max_shift = int(TIME_SHIFT_MAX_S * sample_rate)
    shifts = _randint((x.shape[0],), -max_shift, max_shift + 1, generator, x.device)
    return _roll_per_sample(x, shifts)


def _gain(x: torch.Tensor, generator: torch.Generator) -> torch.Tensor:
    db = _rand((x.shape[0], 1), -GAIN_DB_RANGE, GAIN_DB_RANGE, generator, x.device)
    return x * torch.pow(10.0, db / 20.0)


def _additive_noise(
    x: torch.Tensor,
    noise: torch.Tensor,
    generator: torch.Generator,
    sample_rate: int,
) -> torch.Tensor:
    if noise is None or noise.numel() == 0:
        raise ValueError("additive_noise is enabled but no noise pool was provided")
    picks = _randint((x.shape[0],), 0, noise.shape[0], generator, x.device)
    noise_batch = noise[picks]
    if noise_batch.shape[1] != x.shape[1]:
        raise ValueError(
            f"noise windows have {noise_batch.shape[1]} samples, expected {x.shape[1]}"
        )
    x_rms = x.square().mean(dim=1, keepdim=True).sqrt().clamp_min(1e-8)
    n_rms = noise_batch.square().mean(dim=1, keepdim=True).sqrt().clamp_min(1e-8)
    snr_db = _rand(
        (x.shape[0], 1), NOISE_SNR_DB_RANGE[0], NOISE_SNR_DB_RANGE[1], generator, x.device
    )
    scale = (x_rms / n_rms) * torch.pow(10.0, -snr_db / 20.0)
    return x + noise_batch * scale


def _spectral_mask(
    x: torch.Tensor,
    lowpass: bool,
    eq_tilt: bool,
    speaker_band: bool,
    generator: torch.Generator,
    sample_rate: int,
) -> torch.Tensor:
    """One rfft pass applying the enabled spectral masks (low-pass, EQ tilt,
    speaker band-limit)."""
    spec = torch.fft.rfft(x, dim=1)
    freqs = torch.fft.rfftfreq(x.shape[1], 1.0 / sample_rate, device=x.device)
    mask = torch.ones(x.shape[0], freqs.shape[0], device=x.device)
    if lowpass:
        cutoff = _rand(
            (x.shape[0], 1),
            LOWPASS_CUTOFF_HZ_RANGE[0],
            LOWPASS_CUTOFF_HZ_RANGE[1],
            generator,
            x.device,
        )
        mask = mask * (freqs[None, :] <= cutoff)
    if eq_tilt:
        alpha = _rand((x.shape[0], 1), -EQ_TILT_RANGE, EQ_TILT_RANGE, generator, x.device)
        tilt = torch.pow((freqs[None, :] / 1000.0).clamp_min(0.02), alpha)
        mask = mask * tilt
    if speaker_band:
        mask = mask * (
            (freqs[None, :] >= SPEAKER_BAND_HZ[0]) & (freqs[None, :] <= SPEAKER_BAND_HZ[1])
        )
    return torch.fft.irfft(spec * mask, n=x.shape[1], dim=1)


def augment_waveform_batch(
    waveforms: torch.Tensor,
    cfg: AugmentConfig,
    generator: torch.Generator,
    noise: torch.Tensor | None = None,
    sample_rate: int = 32000,
) -> torch.Tensor:
    """Apply the enabled waveform augmentations to a batch [B, samples]."""
    x = waveforms
    if cfg.time_shift:
        x = _time_shift(x, generator, sample_rate)
    if cfg.gain:
        x = _gain(x, generator)
    if cfg.additive_noise:
        x = _additive_noise(x, noise, generator, sample_rate)
    if cfg.lowpass or cfg.eq_tilt or cfg.speaker:
        x = _spectral_mask(
            x,
            lowpass=cfg.lowpass,
            eq_tilt=cfg.eq_tilt,
            speaker_band=cfg.speaker,
            generator=generator,
            sample_rate=sample_rate,
        )
    if cfg.speaker:
        x = _speaker_reverb(x, generator, sample_rate)
    return x


def _speaker_reverb(x: torch.Tensor, generator: torch.Generator, sample_rate: int) -> torch.Tensor:
    """Short synthetic reverb on an already band-limited signal."""
    batch = x.shape[0]
    base_gain = _rand((batch, 1), 0.1, 0.4, generator, x.device)
    decay = _rand((batch, 1), 0.3, 0.7, generator, x.device)
    wet = torch.zeros_like(x)
    total_gain = torch.ones(batch, 1, device=x.device)
    for tap in range(REVERB_TAPS):
        delay_s = _rand(
            (batch,),
            REVERB_DELAY_S_RANGE[0],
            REVERB_DELAY_S_RANGE[1],
            generator,
            x.device,
        )
        delays = (delay_s * sample_rate).long() + tap * int(0.001 * sample_rate)
        gain = base_gain * torch.pow(decay, tap)
        wet = wet + gain * _roll_per_sample(x, delays)
        total_gain = total_gain + gain
    return (x + wet) / total_gain


def spec_augment(
    features: torch.Tensor,
    generator: torch.Generator,
    n_freq_masks: int = SPEC_FREQ_MASKS,
    max_freq_width: int = SPEC_MAX_FREQ_WIDTH,
    n_time_masks: int = SPEC_TIME_MASKS,
    max_time_width: int = SPEC_MAX_TIME_WIDTH,
) -> torch.Tensor:
    """SpecAugment on log-mel features [B, 1, n_mels, n_frames]; masked cells
    are set to 0, the mean of the per-window standardized input."""
    batch, _, n_mels, n_frames = features.shape
    keep = torch.ones(batch, n_mels, n_frames, dtype=torch.bool, device=features.device)
    rows = torch.arange(n_mels, device=features.device)[None, :, None]
    cols = torch.arange(n_frames, device=features.device)[None, None, :]
    for _ in range(n_freq_masks):
        width = _randint((batch, 1, 1), 0, max_freq_width + 1, generator, features.device)
        start = _randint((batch, 1, 1), 0, n_mels, generator, features.device)
        keep &= ~((rows >= start) & (rows < start + width))
    for _ in range(n_time_masks):
        width = _randint((batch, 1, 1), 0, max_time_width + 1, generator, features.device)
        start = _randint((batch, 1, 1), 0, n_frames, generator, features.device)
        keep &= ~((cols >= start) & (cols < start + width))
    return features * keep.unsqueeze(1).to(features.dtype)
