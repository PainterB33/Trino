"""Tests for the ONNX spike export (T1.2)."""

import json

import pytest

pytest.importorskip("torch")
pytest.importorskip("onnxruntime")
pytest.importorskip("soundfile")

from trino_ml import spike  # noqa: E402
from trino_ml.config import load_configs  # noqa: E402


def test_sine_sweep_shape_and_range() -> None:
    audio = load_configs().audio
    wave = spike.sine_sweep(audio.sample_rate)
    assert wave.shape == (audio.window_samples,)
    assert wave.dtype.name == "float32"
    assert float(wave.max()) <= spike.SWEEP_AMPLITUDE
    assert float(wave.min()) >= -spike.SWEEP_AMPLITUDE


def test_spike_export_files(tmp_path) -> None:
    summary = spike.run_spike_export(tmp_path)

    assert summary["onnx_path"].exists()
    assert summary["wav_path"].exists()
    assert summary["json_path"].exists()

    payload = json.loads(summary["json_path"].read_text(encoding="utf-8"))
    assert payload["sample_rate"] == load_configs().audio.sample_rate
    assert payload["window_samples"] == load_configs().audio.window_samples
    assert len(payload["labels"]) == summary["n_labels"]
    assert payload["labels"][-1] == "no_bird"
    assert len(payload["logits"]) == summary["n_labels"]

    import numpy as np
    import onnxruntime
    import soundfile as sf

    wave, sr = sf.read(summary["wav_path"], dtype="float32")
    assert sr == payload["sample_rate"]
    assert wave.shape == (payload["window_samples"],)

    session = onnxruntime.InferenceSession(
        str(summary["onnx_path"]), providers=["CPUExecutionProvider"]
    )
    logits = session.run(None, {"waveform": wave.reshape(1, -1)})[0]
    assert logits.shape == (1, summary["n_labels"])
    expected = np.asarray(payload["logits"], dtype=np.float32)
    np.testing.assert_allclose(logits[0], expected, atol=1e-5)
