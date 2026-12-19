"""Run the exported model.onnx on an arbitrary audio file (PC dev tool).

Usage:
    ml/.venv/Scripts/python ml/scripts/predict_audio.py <audio> [--top-k 3]

The front-end lives inside the ONNX graph, so the input is just a
mono float32 waveform at 32 kHz. The file is resampled with
scipy.signal.resample_poly (same call as training/golden export), cut
into 5 s windows with a 1 s hop (same as the app will), and each window
gets temperature-scaled softmax probabilities plus the calibrated
accept/reject decision (argmax != no_bird and max species prob >= tau).
"""

from __future__ import annotations

import argparse
import json
import math
import sys
from pathlib import Path

import numpy as np
import onnxruntime as ort
import soundfile as sf
import yaml
from scipy.signal import resample_poly

REPO_ROOT = Path(__file__).resolve().parents[2]
MODEL_DIR = REPO_ROOT / "app" / "app" / "src" / "main" / "assets" / "model"
NAMES_PATH = REPO_ROOT / "ml" / "configs" / "species_names.yaml"
NO_BIRD = "no_bird"


def display_name(code: str, names: dict[str, str]) -> str:
    common = names.get(code)
    return f"{common} ({code})" if common else code


def load_audio_32k(path: Path, sample_rate: int) -> np.ndarray:
    data, sr = sf.read(str(path), dtype="float32", always_2d=True)
    mono = data.mean(axis=1)
    if sr != sample_rate:
        g = math.gcd(sr, sample_rate)
        mono = resample_poly(mono, sample_rate // g, sr // g).astype(np.float32)
    return mono


def softmax(z: np.ndarray) -> np.ndarray:
    z = z - z.max()
    e = np.exp(z)
    return e / e.sum()


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("audio", type=Path, help="wav/flac/ogg audio file")
    parser.add_argument("--top-k", type=int, default=3)
    parser.add_argument("--model-dir", type=Path, default=MODEL_DIR)
    args = parser.parse_args()

    meta = json.loads((args.model_dir / "model_meta.json").read_text())
    labels = meta["labels"]
    audio_cfg = meta["audio"]
    sr = int(audio_cfg["sample_rate"])
    win = int(audio_cfg["window_samples"])
    hop = int(round(audio_cfg["hop_seconds"] * sr))
    temp = float(meta["calibration"]["temperature"])
    tau = float(meta["calibration"]["threshold_tau"])
    species_idx = [i for i, lab in enumerate(labels) if lab != NO_BIRD]
    names = {}
    if NAMES_PATH.is_file():
        names = yaml.safe_load(NAMES_PATH.read_text(encoding="utf-8"))["names"]

    session = ort.InferenceSession(
        str(args.model_dir / "model.onnx"),
        sess_options=ort.SessionOptions(),
    )
    input_name = session.get_inputs()[0].name
    output_name = session.get_outputs()[0].name

    x = load_audio_32k(args.audio, sr)
    if len(x) < win:
        x = np.pad(x, (0, win - len(x)))
    print(
        f"{args.audio.name}: {len(x) / sr:.1f}s @ {sr} Hz | "
        f"T={temp:.4f} tau={tau:.4f} | model {meta['model_version']}"
    )

    accepted: dict[str, int] = {}
    n_windows = 0
    for start in range(0, len(x) - win + 1, hop):
        window = x[start : start + win]
        logits = session.run([output_name], {input_name: window[None, :].astype(np.float32)})[0][0]
        probs = softmax(logits / temp)
        species_probs = probs[species_idx]
        best_local = int(species_probs.argmax())
        best_idx = species_idx[best_local]
        best_prob = float(species_probs[best_local])
        p_no_bird = float(probs[labels.index(NO_BIRD)])
        is_accept = best_prob >= tau
        n_windows += 1
        if is_accept:
            accepted[labels[best_idx]] = accepted.get(labels[best_idx], 0) + 1

        top = np.argsort(-probs)[: args.top_k]
        top_str = ", ".join(f"{display_name(labels[i], names)}={probs[i]:.3f}" for i in top)
        verdict = f"ACCEPT {display_name(labels[best_idx], names)}" if is_accept else "reject"
        print(f"  [{start / sr:6.1f}s] {verdict:<22} p(no_bird)={p_no_bird:.3f} | {top_str}")

    if accepted:
        winner = max(accepted, key=accepted.get)
        print(f"\nAccepted windows: {sum(accepted.values())}/{n_windows}")
        print(f"Most accepted: {display_name(winner, names)}")
        ranked = sorted(accepted.items(), key=lambda kv: -kv[1])
        print(
            "All accepted:",
            ", ".join(f"{display_name(k, names)}({v})" for k, v in ranked[:10]),
        )
    else:
        print(f"\nNo species accepted ({n_windows} windows, all below tau or no_bird).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
