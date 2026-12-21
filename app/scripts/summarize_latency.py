#!/usr/bin/env python3
"""Summarize the exported inference log for the latency evidence file.

Reads the CSV produced by the debug InferenceLogActivity
(`inference_log.csv`) and prints a markdown table with the statistics
needed for docs/evidence/latency.md. Only rows with a non-empty
`inference_ms` count — silent windows never ran the model.

Usage::

    ml/.venv/Scripts/python app/scripts/summarize_latency.py inference_log.csv
"""

import csv
import math
import sys
from pathlib import Path


def percentile(sorted_values: list[float], pct: float) -> float:
    """Linear-interpolation percentile (same convention as numpy)."""
    if not sorted_values:
        return float("nan")
    if len(sorted_values) == 1:
        return sorted_values[0]
    rank = (len(sorted_values) - 1) * pct / 100.0
    low = math.floor(rank)
    high = math.ceil(rank)
    if low == high:
        return sorted_values[low]
    return sorted_values[low] + (sorted_values[high] - sorted_values[low]) * (
        rank - low
    )


def main() -> int:
    if len(sys.argv) != 2:
        print(__doc__, file=sys.stderr)
        return 2
    path = Path(sys.argv[1])
    if not path.is_file():
        print(f"missing {path}", file=sys.stderr)
        return 1

    values: list[float] = []
    with path.open(newline="", encoding="utf-8") as fh:
        for row in csv.DictReader(fh):
            raw = row.get("inference_ms", "")
            if raw:
                values.append(float(raw))

    if not values:
        print("no rows with inference_ms — run listenings first", file=sys.stderr)
        return 1

    values.sort()
    n = len(values)
    mean = sum(values) / n
    p50 = percentile(values, 50)
    p95 = percentile(values, 95)
    p99 = percentile(values, 99)
    gate = "PASS" if p95 <= 3000.0 else "FAIL"

    print("| metric | value |")
    print("| --- | --- |")
    print(f"| inferences recorded | {n} |")
    print(f"| mean inferenceMs | {mean:.1f} ms |")
    print(f"| p50 | {p50:.1f} ms |")
    print(f"| p95 | {p95:.1f} ms |")
    print(f"| p99 | {p99:.1f} ms |")
    print(f"| max | {values[-1]:.1f} ms |")
    print(f"| gate p95 ≤ 3000 ms | {gate} |")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
