# `model.onnx` distributed via Git LFS (T1.10 decision)

Consulted on: 2026-12-19.

## The question

T1.10 requires the exported `model.onnx` (21.3 MB for exp-04) to live in
`app/app/src/main/assets/model/` inside the repository — the guide's
`.gitignore` spec even carves out an exception for it
(`!app/app/src/main/assets/model/model.onnx`). But the pre-commit hook
`check-added-large-files` rejects any added file over 2 MB, so the model
could not be committed.

## Options considered

1. **Raise the hook's `--maxkb` or exclude the path.** Works, but stores a
   21 MB binary blob in plain git history forever. Every future model
   update adds another ~21 MB, and every clone downloads all of them.
2. **Don't commit the model; fetch it at build time.** Rejected: the guide
   requires the model in assets, and a build-time download adds a
   network dependency and a failure mode to every build.
3. **Git LFS.** The standard mechanism for large binaries in git.

## Decision

Track `*.onnx` with Git LFS via `.gitattributes`:

```
*.onnx filter=lfs diff=lfs merge=lfs -text
```

The `check-added-large-files` hook explicitly skips files whose
`filter` attribute is `lfs` (verified in the hook source), so the guard
still protects against accidentally committed large files while the
model travels as an LFS pointer (~130 bytes) plus the real object in
GitHub's LFS storage.

## Consequences

- **Cloning the repo requires `git-lfs` installed** (`git lfs install`
  once per machine). Without it, `model.onnx` materializes as a small
  pointer file and the Android build fails at packaging time.
- GitHub Actions runners ship with `git-lfs` preinstalled, so CI is
  unaffected.
- GitHub free tier covers this comfortably: LFS quota is 1 GiB storage /
  1 GiB/month bandwidth; the model is ~21 MB.
- If the model is ever retrained and re-imported, the new `model.onnx`
  automatically goes through LFS — no extra steps.
