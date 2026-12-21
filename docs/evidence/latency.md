# Latency — on-device inference time

Measures the wall time of a single model inference on the device
(RNF-007). Pass gate: **p95 ≤ 3000 ms** over at least 100 recorded
inferences.

## What is measured

Every analysis window that passes the silence gate runs one ONNX
inference; the pipeline records `inferenceMs` (nanoTime around
`Classifier.infer`) on the listening row. Silent windows are not
inferences and are excluded.

## Procedure

1. Use the debug build on the device. Accumulate **≥ 100 listenings
   with `inferenceMs`** by running normal sessions: bird songs, music,
   speech, noise — anything loud enough to pass the silence gate. Each
   session auto-stops on a verdict or after ~20 s; several sessions are
   expected.
2. Open `InferenceLogActivity` (debug only):
   `adb shell am start -n io.github.PainterB33.trino/.InferenceLogActivity`
3. Tap **Export inference log CSV**, then pull the file:
   `adb pull /sdcard/Android/data/io.github.PainterB33.trino/files/inference_logs/inference_log.csv`
4. Summarize with the repo script (ml venv):
   `ml/.venv/Scripts/python app/scripts/summarize_latency.py inference_log.csv`
5. Paste the printed table below.

## Environment

- Device: Motorola Edge 50 Fusion (`ZY22LBMKGL`)
- Build variant: debug (CPU execution provider, 4 intra-op threads)
- Model: `exp-04` (`model_version` in model_meta.json)
- Date: 2026-12-21

## Results

| metric | value |
| --- | --- |
| inferences recorded | 201 |
| mean inferenceMs | 72.0 ms |
| p50 | 56.1 ms |
| p95 | 304.8 ms |
| p99 | 316.7 ms |
| max | 320.6 ms |
| gate p95 ≤ 3000 ms | PASS |

## Notes

- Debug-build numbers are conservative; a release build may differ.
- First inference after app start includes model warmup — it is one
  sample among ≥100 and does not need special handling, but note it if
  the max looks like an outlier.
