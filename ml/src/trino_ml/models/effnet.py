"""EfficientNet-B0 for Trino (T1.5, R5).

Transfer learning: timm efficientnet_b0 with ImageNet weights, 1 input
channel (the log-mel spectrogram) and an N+1 head. Training runs in two
stages: first only the head (2 epochs), then the whole model.
"""

from __future__ import annotations

import timm
import torch
from torch import nn

from trino_ml.config import AudioConfig
from trino_ml.features.frontend import LogMelFrontend

HEAD_ONLY_EPOCHS = 2


class EfficientNetBird(nn.Module):
    """waveform [B, samples] -> logits [B, n_classes]."""

    def __init__(
        self,
        audio: AudioConfig,
        n_classes: int,
        *,
        pretrained: bool = True,
        head_only_epochs: int | None = None,
    ) -> None:
        super().__init__()
        self.frontend = LogMelFrontend(audio)
        self.head_only_epochs = HEAD_ONLY_EPOCHS if head_only_epochs is None else head_only_epochs
        self.backbone = timm.create_model(
            "efficientnet_b0",
            pretrained=pretrained,
            in_chans=1,
            num_classes=n_classes,
        )
        self.n_classes = n_classes

    def forward(self, waveform: torch.Tensor) -> torch.Tensor:
        return self.forward_mel(self.frontend(waveform))

    def forward_mel(self, mel: torch.Tensor) -> torch.Tensor:
        """Log-mel [B, 1, n_mels, n_frames] -> logits [B, n_classes]."""
        return self.backbone(mel)

    def head_only(self, epochs_done: int) -> bool:
        """True while the run is still in stage 1 (head-only training)."""
        return epochs_done < self.head_only_epochs

    def set_trainable(self, head_only: bool) -> None:
        """Stage 1 freezes the backbone (head stays trainable); stage 2
        unfreezes everything."""
        head_ids = {id(p) for p in self.backbone.classifier.parameters()}
        for param in self.backbone.parameters():
            param.requires_grad_(not head_only or id(param) in head_ids)
