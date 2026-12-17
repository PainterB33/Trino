"""Spike export (T1.2): a tiny ONNX model with the real log-mel front-end, a
synthetic sweep input and the expected logits, to verify end-to-end on-device
inference before any real training happens."""

import json
from pathlib import Path

import numpy as np

from trino_ml.config import build_labels, load_configs

# Opset 18 is the minimum that supports the reflect-mode Pad used by the
# front-end; the dynamo exporter selects it even if a lower value is passed.
ONNX_OPSET = 18
SWEEP_SECONDS = 5.0
SWEEP_F0_HZ = 100.0
SWEEP_F1_HZ = 12000.0
SWEEP_AMPLITUDE = 0.5
FADE_SECONDS = 0.01


def repo_root() -> Path:
    return Path(__file__).resolve().parents[3]


def default_out_dir() -> Path:
    return repo_root() / "spike"


def sine_sweep(
    sample_rate: int,
    seconds: float = SWEEP_SECONDS,
    f0: float = SWEEP_F0_HZ,
    f1: float = SWEEP_F1_HZ,
    amplitude: float = SWEEP_AMPLITUDE,
) -> np.ndarray:
    """Exponential sine sweep with 10 ms fades, float32, shape [samples]."""
    t = np.arange(int(seconds * sample_rate), dtype=np.float64) / sample_rate
    ratio = f1 / f0
    phase = 2.0 * np.pi * f0 * seconds / np.log(ratio) * (ratio ** (t / seconds) - 1.0)
    fade = np.minimum(1.0, np.minimum(t / FADE_SECONDS, (seconds - t) / FADE_SECONDS))
    return (amplitude * np.sin(phase) * np.clip(fade, 0.0, 1.0)).astype(np.float32)


def run_spike_export(out_dir: Path | None = None) -> dict:
    import onnx
    import onnxruntime
    import soundfile as sf
    import torch
    from torch import nn

    from trino_ml.features.frontend import LogMelFrontend

    configs = load_configs()
    audio = configs.audio
    labels = build_labels(configs.species)

    class SpikeModel(nn.Module):
        def __init__(self) -> None:
            super().__init__()
            torch.manual_seed(0)
            self.frontend = LogMelFrontend(audio)
            self.head = nn.Linear(audio.n_mels, len(labels))

        def forward(self, waveform: torch.Tensor) -> torch.Tensor:
            feats = self.frontend(waveform)
            return self.head(feats.mean(dim=-1).squeeze(1))

    model = SpikeModel().eval()
    waveform_np = sine_sweep(audio.sample_rate)
    waveform = torch.from_numpy(waveform_np).unsqueeze(0)

    out = out_dir or default_out_dir()
    out.mkdir(parents=True, exist_ok=True)
    onnx_path = out / "spike_model.onnx"
    wav_path = out / "spike_input.wav"
    json_path = out / "spike_expected.json"

    torch.onnx.export(
        model,
        waveform,
        onnx_path,
        input_names=["waveform"],
        output_names=["logits"],
        opset_version=ONNX_OPSET,
    )
    # Inline the weights: a sidecar .data file would not load reliably from
    # Android assets.
    onnx.save_model(onnx.load(onnx_path), onnx_path, save_as_external_data=False)
    sidecar = onnx_path.with_suffix(onnx_path.suffix + ".data")
    if sidecar.exists():
        sidecar.unlink()
    sf.write(wav_path, waveform_np, audio.sample_rate, subtype="FLOAT")

    session = onnxruntime.InferenceSession(str(onnx_path), providers=["CPUExecutionProvider"])
    ort_logits = session.run(None, {"waveform": waveform.numpy()})[0][0]
    with torch.no_grad():
        torch_logits = model(waveform)[0].numpy()
    max_diff = float(np.abs(ort_logits - torch_logits).max())

    payload = {
        "schema_version": 1,
        "input": wav_path.name,
        "sample_rate": audio.sample_rate,
        "window_samples": audio.window_samples,
        "labels": labels,
        "opset": ONNX_OPSET,
        "logits": ort_logits.tolist(),
    }
    json_path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")

    return {
        "out_dir": out,
        "onnx_path": onnx_path,
        "wav_path": wav_path,
        "json_path": json_path,
        "n_labels": len(labels),
        "max_diff_ort_vs_torch": max_diff,
        "onnx_bytes": onnx_path.stat().st_size,
    }
