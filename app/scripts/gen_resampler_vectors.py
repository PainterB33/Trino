#!/usr/bin/env python3
"""Generates JVM test vectors for audio/PolyphaseResampler.kt.

The Kotlin class implements the same math as resample_block() below:
a windowed-sinc lowpass designed per (inputRate, outputRate) pair,
split into `up` polyphase branches of TAPS_PER_PHASE taps each, applied
as y[n] = sum_t branch[r][t] * x[c - t] with out-of-range reads = 0.

The script sanity-checks DC gain and a sine sweep, then writes CSV
vectors to app/src/test/resources/audio/. Regenerate with:

    python scripts/gen_resampler_vectors.py   (from the app/ directory)
"""

import json
import math
from functools import reduce
from pathlib import Path

import numpy as np

APP_DIR = Path(__file__).resolve().parent.parent / "app"
OUT_DIR = APP_DIR / "src/test/resources/audio"

TAPS_PER_PHASE = 32
BETA = 5.0
OUTPUT_RATE = 32000


def gcd(a: int, b: int) -> int:
    return reduce(math.gcd, (a, b))


def i0(x: float) -> float:
    """Modified Bessel function I0 (Numerical Recipes approximation)."""
    ax = abs(x)
    if ax < 3.75:
        y = (x / 3.75) ** 2
        return 1.0 + y * (
            3.5156229
            + y
            * (
                3.0899424
                + y * (1.2067492 + y * (0.2659732 + y * (0.0360768 + y * 0.0045813)))
            )
        )
    y = 3.75 / ax
    poly = 0.39894228 + y * (
        0.01328592
        + y
        * (
            0.00225319
            + y
            * (
                -0.00157565
                + y
                * (
                    0.00916281
                    + y
                    * (
                        -0.02057706
                        + y * (0.02635537 + y * (-0.01647633 + y * 0.00392377))
                    )
                )
            )
        )
    )
    return math.exp(ax) / math.sqrt(ax) * poly


def kaiser_window(n: int, beta: float) -> np.ndarray:
    idx = np.arange(n, dtype=np.float64)
    x = 2.0 * idx / (n - 1) - 1.0
    return np.array([i0(beta * math.sqrt(max(0.0, 1.0 - v * v))) / i0(beta) for v in x])


def design(input_rate: int):
    """Returns (up, down, branches) where branches[p][t] = h[p + up*t]."""
    g = gcd(input_rate, OUTPUT_RATE)
    up, down = OUTPUT_RATE // g, input_rate // g
    n_taps = TAPS_PER_PHASE * up
    # The filter runs on the signal upsampled by `up`, so its rate is
    # input_rate * up; cutoff is min(in, out)/2 Hz expressed in cycles
    # per upsampled sample (equivalent to resample_poly's 1/max(up, down)
    # normalized to the upsampled Nyquist).
    fc = min(input_rate, OUTPUT_RATE) / 2.0 / (input_rate * up)
    center = (n_taps - 1) / 2.0
    idx = np.arange(n_taps, dtype=np.float64)
    x = idx - center
    # np.sinc is sin(pi x)/(pi x); argument is already in cycles.
    h = 2.0 * fc * np.sinc(2.0 * fc * x) * kaiser_window(n_taps, BETA) * up
    branches = [h[p : p + TAPS_PER_PHASE * up : up].copy() for p in range(up)]
    return up, down, branches


def resample_block(
    x: np.ndarray, up: int, down: int, branches: list[np.ndarray]
) -> np.ndarray:
    n_in = len(x)
    n_out = math.ceil(n_in * up / down)
    y = np.zeros(n_out, dtype=np.float64)
    for n in range(n_out):
        r = (n * down) % up
        c = (n * down - r) // up
        acc = 0.0
        for t, tap in enumerate(branches[r]):
            i = c - t
            if 0 <= i < n_in:
                acc += tap * x[i]
        y[n] = acc
    return y


def sanity(input_rate: int, up: int, down: int, branches: list[np.ndarray]) -> dict:
    # DC gain: constant input must give ~constant output of the same level.
    n_in = 4 * input_rate
    x = np.ones(n_in)
    y = resample_block(x, up, down, branches)
    steady = y[n_out_trim(len(y)) :]
    dc_gain = float(np.mean(steady)) if steady.size else float("nan")

    # Sine sweep: 1 kHz tone must keep amplitude and frequency.
    t = np.arange(n_in) / input_rate
    s = 0.5 * np.sin(2 * np.pi * 1000.0 * t)
    ys = resample_block(s, up, down, branches)
    # Skip edges (group delay + zero padding).
    skip = int(0.05 * OUTPUT_RATE)
    core = ys[skip:-skip] if ys.size > 2 * skip else ys
    amp = float(np.sqrt(2.0 * np.mean(core**2))) if core.size else float("nan")

    # External check: scipy.signal.resample_poly uses a different but
    # equivalent-quality filter; outputs should agree to ~1e-2.
    try:
        from scipy.signal import resample_poly

        ref = resample_poly(s, up, down)
        n_cmp = min(len(ref), len(ys))
        edge = int(0.02 * OUTPUT_RATE)
        diff = float(np.abs(ys[edge : n_cmp - edge] - ref[edge : n_cmp - edge]).max())
    except (ImportError, ValueError):
        diff = float("nan")
    return {
        "dc_gain": round(dc_gain, 6),
        "sine_1k_amp": round(amp, 6),
        "max_abs_diff_vs_scipy": round(diff, 6),
    }


def n_out_trim(n: int) -> int:
    return n // 4


def write_csv(path: Path, values: np.ndarray) -> None:
    path.write_text("\n".join(f"{v:.17g}" for v in values) + "\n")


def signal(seed: int, n: int, rate: int) -> np.ndarray:
    rng = np.random.default_rng(seed)
    t = np.arange(n) / rate
    x = (
        0.30 * np.sin(2 * np.pi * 1200 * t)
        + 0.20 * np.sin(2 * np.pi * 3400 * t + 0.7)
        + 0.10 * np.sin(2 * np.pi * 7800 * t + 1.9)
        + 0.05 * rng.standard_normal(n)
    )
    return np.clip(x, -1.0, 1.0)


def main() -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    manifest = {}
    for rate in (48000, 44100):
        up, down, branches = design(rate)
        tag = f"rs{rate // 1000}"
        manifest[tag] = {"up": up, "down": down, "n_taps": TAPS_PER_PHASE * up}
        manifest[tag]["sanity"] = sanity(rate, up, down, branches)

        cases = {
            "short": int(rate * 0.10),  # one 100 ms chunk
            "mid": int(rate * 0.53),  # non-integer number of chunks
            "long": int(rate * 1.37),
        }
        for name, n in cases.items():
            x = signal(seed=1000 + rate + n, n=n, rate=rate)
            y = resample_block(x, up, down, branches)
            write_csv(OUT_DIR / f"{tag}_in_{name}.csv", x)
            write_csv(OUT_DIR / f"{tag}_out_{name}.csv", y)
            print(f"{tag}_{name}: {n} -> {len(y)} samples")

    (OUT_DIR / "resampler_manifest.json").write_text(
        json.dumps(manifest, indent=2) + "\n"
    )
    print(json.dumps(manifest, indent=2))


if __name__ == "__main__":
    main()
