"""Own models for Trino (T1.5, R5).

Every model wraps the shared LogMelFrontend so the exact same log-mel
computation runs in training, evaluation and ONNX export. Each model
exposes `frontend` (waveform -> log-mel) and `classifier` (log-mel ->
logits) so the training loop can apply SpecAugment between them.
"""

from trino_ml.models.cnn import BirdCNN
from trino_ml.models.effnet import EfficientNetBird


def build_model(
    kind: str,
    audio,
    n_classes: int,
    *,
    pretrained: bool = True,
    head_only_epochs: int | None = None,
):
    """Build a waveform -> logits model. `kind` is 'cnn' or 'effnet'."""
    if kind == "cnn":
        return BirdCNN(audio, n_classes)
    if kind == "effnet":
        return EfficientNetBird(
            audio, n_classes, pretrained=pretrained, head_only_epochs=head_only_epochs
        )
    raise ValueError(f"unknown model kind {kind!r} (expected 'cnn' or 'effnet')")


__all__ = ["BirdCNN", "EfficientNetBird", "build_model"]
