"""Compact CNN for Trino (T1.5, R5).

4 blocks of Conv-BN-ReLU x2 + max-pool over the log-mel spectrogram
(~1.2M parameters), global average pooling and a linear head of N+1
classes. Input is the raw 5 s waveform; the LogMelFrontend is part of
the model.
"""

from __future__ import annotations

import torch
from torch import nn

from trino_ml.config import AudioConfig
from trino_ml.features.frontend import LogMelFrontend


def _block(in_ch: int, out_ch: int) -> nn.Sequential:
    return nn.Sequential(
        nn.Conv2d(in_ch, out_ch, kernel_size=3, padding=1, bias=False),
        nn.BatchNorm2d(out_ch),
        nn.ReLU(inplace=True),
        nn.Conv2d(out_ch, out_ch, kernel_size=3, padding=1, bias=False),
        nn.BatchNorm2d(out_ch),
        nn.ReLU(inplace=True),
        nn.MaxPool2d(2),
    )


class BirdCNN(nn.Module):
    """waveform [B, samples] -> logits [B, n_classes]."""

    def __init__(self, audio: AudioConfig, n_classes: int) -> None:
        super().__init__()
        self.frontend = LogMelFrontend(audio)
        self.body = nn.Sequential(
            _block(1, 32),
            _block(32, 64),
            _block(64, 128),
            _block(128, 256),
        )
        self.classifier = nn.Sequential(
            nn.AdaptiveAvgPool2d(1),
            nn.Flatten(),
            nn.Linear(256, n_classes),
        )

    def forward(self, waveform: torch.Tensor) -> torch.Tensor:
        return self.forward_mel(self.frontend(waveform))

    def forward_mel(self, mel: torch.Tensor) -> torch.Tensor:
        """Log-mel [B, 1, n_mels, n_frames] -> logits [B, n_classes]."""
        return self.classifier(self.body(mel))
