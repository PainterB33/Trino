# Trino

Trino is an Android app that identifies bird species from their songs, entirely
on-device and without internet, and collects them in a field-guide album.

**Noncommercial use only.** See [LICENSE](LICENSE) (PolyForm Noncommercial 1.0.0).

This repository is being built following `docs/` and the development guide. The
ML pipeline lives in `ml/` (`trino-ml` command); the Android app will live in
`app/`; the public site in `site/`.

## Development

- **Git LFS is required to clone.** The trained model
  (`app/app/src/main/assets/model/model.onnx`, ~21 MB) is stored in Git LFS —
  see [docs/decisions/model-onnx-lfs.md](docs/decisions/model-onnx-lfs.md).
  Install it once with `git lfs install` before cloning, or the model will be
  a pointer file and the Android build will fail.
