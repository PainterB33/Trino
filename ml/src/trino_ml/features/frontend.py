"""Log-mel front-end (reference R5).

The front-end is part of the model: the STFT is computed with fixed Conv1d
kernels holding the DFT coefficients (periodic Hann window, reflect padding,
stride = hop_length), followed by a fixed HTK mel filterbank, log10 and
per-window standardization. Every weight is derived from the audio config, so
training, evaluation and ONNX export share exactly the same computation.
"""

from __future__ import annotations

import numpy as np
import torch
import torch.nn.functional as F
from torch import nn

from trino_ml.config import AudioConfig

NORM_EPS = 1e-5


def _hz_to_mel(freqs: np.ndarray) -> np.ndarray:
    return 2595.0 * np.log10(1.0 + freqs / 700.0)


def _mel_to_hz(mels: np.ndarray) -> np.ndarray:
    return 700.0 * (10.0 ** (mels / 2595.0) - 1.0)


def mel_filterbank(
    sample_rate: int, n_fft: int, n_mels: int, fmin: float, fmax: float
) -> np.ndarray:
    """HTK triangular mel filterbank with shape [n_mels, n_fft // 2 + 1]."""
    n_freqs = n_fft // 2 + 1
    fft_freqs = np.linspace(0.0, sample_rate / 2.0, n_freqs)
    mel_points = np.linspace(_hz_to_mel(np.asarray(fmin)), _hz_to_mel(np.asarray(fmax)), n_mels + 2)
    hz_points = _mel_to_hz(mel_points)
    fbanks = np.zeros((n_mels, n_freqs), dtype=np.float32)
    for i in range(n_mels):
        left, center, right = hz_points[i], hz_points[i + 1], hz_points[i + 2]
        up = (fft_freqs - left) / max(center - left, 1e-10)
        down = (right - fft_freqs) / max(right - center, 1e-10)
        fbanks[i] = np.maximum(0.0, np.minimum(up, down))
    return fbanks


class LogMelFrontend(nn.Module):
    """Fixed log-mel front-end.

    Input: waveform [batch, samples] at `sample_rate` Hz.
    Output: standardized log-mel [batch, 1, n_mels, n_frames].
    """

    def __init__(self, audio: AudioConfig) -> None:
        super().__init__()
        self.sample_rate = audio.sample_rate
        self.n_fft = audio.n_fft
        self.hop_length = audio.hop_length
        self.n_mels = audio.n_mels
        self.fmin_hz = audio.fmin_hz
        self.fmax_hz = audio.fmax_hz
        self.log_floor = audio.log_floor
        self.normalize = audio.normalize_per_window
        self.pad = self.n_fft // 2

        n_freqs = self.n_fft // 2 + 1
        window = torch.hann_window(self.n_fft, periodic=True)
        freqs = torch.arange(n_freqs, dtype=torch.float32)
        times = torch.arange(self.n_fft, dtype=torch.float32)
        angles = 2.0 * torch.pi * freqs[:, None] * times[None, :] / self.n_fft
        dft_real = (torch.cos(angles) * window).view(n_freqs, 1, self.n_fft)
        dft_imag = (-torch.sin(angles) * window).view(n_freqs, 1, self.n_fft)
        fbanks = torch.from_numpy(
            mel_filterbank(self.sample_rate, self.n_fft, self.n_mels, self.fmin_hz, self.fmax_hz)
        )
        self.register_buffer("dft_real", dft_real, persistent=False)
        self.register_buffer("dft_imag", dft_imag, persistent=False)
        self.register_buffer("mel_fb", fbanks, persistent=False)

    def forward(self, waveform: torch.Tensor) -> torch.Tensor:
        spec = waveform.unsqueeze(1)
        spec = F.pad(spec, (self.pad, self.pad), mode="reflect")
        real = F.conv1d(spec, self.dft_real, stride=self.hop_length)
        imag = F.conv1d(spec, self.dft_imag, stride=self.hop_length)
        power = real.square() + imag.square()
        mel = torch.matmul(self.mel_fb, power)
        logmel = torch.log10(torch.clamp(mel, min=self.log_floor)).unsqueeze(1)
        if self.normalize:
            mean = logmel.mean(dim=(2, 3), keepdim=True)
            std = logmel.std(dim=(2, 3), keepdim=True, unbiased=False)
            logmel = (logmel - mean) / (std + NORM_EPS)
        return logmel
