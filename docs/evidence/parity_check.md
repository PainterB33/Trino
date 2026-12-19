# Parity check — model.onnx on device vs PC (RNF-006)

Filled in during T1.10. The debug-only `ParityActivity` runs the 100
golden clips (and their 48 kHz variants through the FIR resampler)
through ONNX Runtime on the device and compares with
`golden_expected.json` produced on the PC.

## Procedure

1. `trino-ml import-run <ruta>/bundle.zip` from the repo root.
2. Push the golden set (repo-root `golden/`, gitignored):
   `adb push golden /sdcard/Android/data/io.github.PainterB33.trino/files/trino_golden`
   (`/sdcard/Download/trino_golden` also works but needs all-files access).
3. Android Studio → Run → `ParityActivity` (debug build). Wait for the
   per-clip progress, then copy the numbers below.

## Environment

- Device model: Motorola Edge 50 Fusion (`cusco_g`)
- Android version / API level: Android 16 / API 36
- ONNX Runtime version (from build): 1.32.0 (`onnxruntime-android`)
- Model run: `exp-04` (`model_version` in model_meta.json)
- Date: 2026-12-19

## Results

| Metric | Value | Gate |
| --- | --- | --- |
| Top-1 match, 32 kHz clips | 100/100 (100.0%) | ≥98% |
| Top-1 match, 48 kHz clips | 100/100 (100.0%) | ≥98% |
| Max \|logit diff\|, 32 kHz | 0.000007 | reported |
| Max \|logit diff\|, 48 kHz | 0.000257 | reported |
| Inference time, mean | 79.7 ms | reported |
| Inference time, p95 | 204.6 ms | reported (R6: result shown ≤3 s) |

## Notes

- Clips with errors (if any): none — 200/200 clips decoded and inferred.
- Resampler path exercised: yes (48 kHz variants, FIR 2/3 vs scipy
  `resample_poly`, JVM tests 3/3 vs reference vectors).
- Debug build, CPU execution provider, 4 threads. Inference times are
  for the debug variant and are not representative of a release build.
- Sign-off: Thomas — all gates passed.
