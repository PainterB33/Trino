# ADR-002 · PyTorch → ONNX float32 export with ONNX Runtime on both sides

Status: accepted

## Context

Training happens in PyTorch on Colab; inference must run identically on the
PC and on an Android device with no internet. The most common failure mode
in bird-ID projects is a preprocessing mismatch between training and
deployment. The model must match the PC model on top-1 for ≥98% of 100
golden clips, stay ≤30 MB and keep the APK ≤150 MB.

## Decision

Export `best.pt` to `model.onnx` (opset 18, static input `[1, 160000]`
float32 waveform, output `[1, N+1]` logits) with the log-mel front-end
**inside** the ONNX graph, so training, PC inference and device inference
share one frontend by construction. No quantization: float32 keeps the
parity margin comfortable and the model is 21.3 MB, well under the limit.
ONNX Runtime executes the model on both sides (Python `onnxruntime` on the
PC, `onnxruntime-android` on the device), which is what makes parity
meaningful.

The fallback plan, documented but not needed: LiteRT with `litert-torch` if
ONNX Runtime failed on the device (an early spike showed it works — 100/100
top-1 parity on the Motorola Edge 50 Fusion).

`model_meta.json` carries every parameter the app needs (labels, audio and
frontend params, calibration T/τ, metrics summary, ONNX hash), so the app
never hardcodes model facts.

## Consequences

- Any frontend or label change requires re-export and re-import; the meta
  contract is versioned (`schema_version`).
- float32 inference is slower than quantized, but measured p95 is ~205 ms in
  a debug build — far below the 3 s budget.
- ONNX Runtime is an external dependency on both sides; version bumps must
  be re-verified against `golden_expected.json`.
