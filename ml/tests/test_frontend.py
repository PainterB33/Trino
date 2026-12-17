"""Tests for the log-mel front-end (T1.1, reference R5)."""

import pytest

torch = pytest.importorskip("torch")

from trino_ml.config import load_configs  # noqa: E402
from trino_ml.features.frontend import LogMelFrontend  # noqa: E402

N_MELS = 128
N_FRAMES = 501
# Cross-implementation tolerance vs torchaudio's FFT-based STFT: float32
# accumulation differences between the conv-based DFT and torch.fft give a
# max abs diff of ~3e-4 on the standardized output; 1e-3 keeps ~3x margin.
TORCHAUDIO_ATOL = 1e-3


def _frontend() -> LogMelFrontend:
    return LogMelFrontend(load_configs().audio).eval()


def _signal(batch: int = 2, samples: int = 160000, seed: int = 1234) -> torch.Tensor:
    generator = torch.Generator().manual_seed(seed)
    return torch.randn(batch, samples, generator=generator)


def test_output_shape_and_dtype() -> None:
    out = _frontend()(_signal())
    assert out.shape == (2, 1, N_MELS, N_FRAMES)
    assert out.dtype == torch.float32


def test_deterministic() -> None:
    frontend = _frontend()
    waveform = _signal(1)
    with torch.no_grad():
        first = frontend(waveform)
        second = frontend(waveform)
    assert torch.equal(first, second)


def test_matches_torchaudio_mel_spectrogram() -> None:
    torchaudio = pytest.importorskip("torchaudio")
    audio = load_configs().audio
    waveform = _signal()

    reference = torchaudio.transforms.MelSpectrogram(
        sample_rate=audio.sample_rate,
        n_fft=audio.n_fft,
        hop_length=audio.hop_length,
        win_length=audio.n_fft,
        window_fn=torch.hann_window,
        center=True,
        pad_mode="reflect",
        power=2.0,
        mel_scale="htk",
        norm=None,
        n_mels=audio.n_mels,
        f_min=audio.fmin_hz,
        f_max=audio.fmax_hz,
    )(waveform)
    logmel = torch.log10(torch.clamp(reference, min=audio.log_floor)).unsqueeze(1)
    mean = logmel.mean(dim=(2, 3), keepdim=True)
    std = logmel.std(dim=(2, 3), keepdim=True, unbiased=False)
    expected = (logmel - mean) / (std + 1e-5)

    with torch.no_grad():
        got = _frontend()(waveform)
    assert got.shape == expected.shape
    torch.testing.assert_close(got, expected, atol=TORCHAUDIO_ATOL, rtol=TORCHAUDIO_ATOL)


def test_onnx_export_parity(tmp_path) -> None:
    pytest.importorskip("onnx")
    onnxruntime = pytest.importorskip("onnxruntime")

    torch.manual_seed(7)
    n_classes = 8

    class MiniModel(torch.nn.Module):
        def __init__(self) -> None:
            super().__init__()
            self.frontend = _frontend()
            self.head = torch.nn.Linear(self.frontend.n_mels, n_classes)

        def forward(self, waveform: torch.Tensor) -> torch.Tensor:
            feats = self.frontend(waveform)
            return self.head(feats.mean(dim=-1).squeeze(1))

    model = MiniModel().eval()
    waveform = _signal(1)
    model_path = tmp_path / "mini_model.onnx"
    torch.onnx.export(
        model,
        waveform,
        model_path,
        input_names=["waveform"],
        output_names=["logits"],
        opset_version=17,
    )

    session = onnxruntime.InferenceSession(str(model_path), providers=["CPUExecutionProvider"])
    with torch.no_grad():
        expected = model(waveform)
    got = torch.from_numpy(session.run(None, {"waveform": waveform.numpy()})[0])
    torch.testing.assert_close(got, expected, atol=1e-4, rtol=1e-4)
