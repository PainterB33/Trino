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

- Device model:
- Android version / API level:
- ONNX Runtime version (from build):
- Model run: `exp-04` (`model_version` in model_meta.json)
- Date:

## Results

| Metric | Value | Gate |
| --- | --- | --- |
| Top-1 match, 32 kHz clips | /100 ( %) | ≥98% |
| Top-1 match, 48 kHz clips | /100 ( %) | ≥98% |
| Max \|logit diff\|, 32 kHz | | reported |
| Max \|logit diff\|, 48 kHz | | reported |
| Inference time, mean | ms | reported |
| Inference time, p95 | ms | reported (R6: result shown ≤3 s) |

## Notes

- Clips with errors (if any):
- Resampler path exercised: yes (48 kHz variants)
- Sign-off:
