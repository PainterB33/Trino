# ADR-005 · Static site on GitHub Pages with release assets for the APK and demo video

Status: accepted

## Context

Trino needs a public page that presents the project, shows the demo
and offers the APK download, plus a way to distribute a ~21 MB model-backed
APK and an ~9 MB demo video. Constraints:

- No backend, no cost, no third-party trackers or requests (privacy posture).
- GitHub Pages does not allow custom HTTP headers, so a strict CSP must live
  in a `<meta>` tag; Pages also cannot serve files larger than the repo's
  practical limits comfortably and the project pre-commit hook rejects files
  over 2 MB.
- The APK must be a signed release build produced locally; CI has no signing
  secrets by design.
- The site must stay trivially maintainable and its figures must come from
  repo files, never hand-copied numbers.

## Decision

- **`site/` is a static bilingual site** (English `index.html`, Spanish
  `es.html`) with vanilla HTML/CSS/JS, self-hosted fonts and no external
  resources. Content data lives in `site/data/*.json` (metrics copied from
  `ml/results/*/metrics.json`) and `site/config.json` (version, APK URL,
  SHA-256, video URL).
- **GitHub Pages via GitHub Actions** (`site.yml`): validate HTML and internal
  links on every PR touching `site/`; deploy only on push to `main`.
- **Binary distribution through GitHub Releases**: the signed APK and the demo
  video are uploaded as release assets. `config.json` points the download
  button and the video element at those URLs; until the release exists the
  page degrades gracefully (placeholders and local fallbacks).
- **`model.onnx` stays in Git LFS** inside the app assets so clones get the
  real model while diffs stay small (see `docs/decisions/model-onnx-lfs.md`).

## Consequences

- The site cannot use build frameworks, custom headers or server-side logic;
  CSP is limited to what `<meta>` supports (`default-src 'self'` suffices
  because there are no inline scripts or third-party origins).
- Releasing requires a manual step: build → tag → GitHub Release → update
  `site/config.json`. This is acceptable for a portfolio project and keeps all
  secrets and signing material off CI.
- Page metrics can drift from `ml/results` if copied carelessly; `models.json`
  carries a `description` field stating the source files, and the figures are
  re-verified at release time.
- The demo video is not committed to git (size); it lives only as a release
  asset, so the site depends on the release existing for the video to play.
