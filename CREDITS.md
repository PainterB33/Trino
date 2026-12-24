# Credits

Attribution for datasets, photos, sounds, fonts, icons, pretrained weights
and libraries used by Trino. Per-species credits also ship inside the app
(credits screen and each species sheet) and are generated from
`ml/curated/species_media.yaml` and `ml/curated/samples_credits.csv`.

## Fonts

Bundled in the app and on the site under the SIL Open Font License 1.1
(license texts in `app/app/src/main/assets/licenses/`):

- **Marcellus** — display and heading typeface.
  Copyright (c) 2012, Brian J. Bonislawsky DBA Astigmatic (AOETI)
  (astigma@astigmatic.com), with Reserved Font Name "Marcellus".
  https://fonts.google.com/specimen/Marcellus
- **Lato** — text and label typeface.
  Copyright (c) 2010-2014 by tyPoland Lukasz Dziedzic
  (team@latofonts.com) with Reserved Font Name "Lato".
  https://fonts.google.com/specimen/Lato

## Icons

Standard interface glyphs (mic, menu book, flutter dash, lock, arrow
back, play, pause, upload file) are derived from **Material Icons**,
licensed under the Apache License 2.0.
https://fonts.google.com/icons

The nature decorations and navigation/album icons are original
line-art created for this project (sources in `docs/design/nature/`).

## Training and evaluation datasets

The ML pipeline (`ml/`) combines several public datasets. Each keeps its own
license; Trino is non-commercial, which is compatible with all of them.

- **BirdSet — NES focal recordings and soundscapes.** Curated bird-song
  dataset by the DBD research group
  (https://github.com/DBD-research-group/BirdSet). Recordings originate mainly
  from **Xeno-Canto** (https://xeno-canto.org) and **iNaturalist**
  (https://www.inaturalist.org), each under the license chosen by its
  recorder (mostly CC BY / CC BY-SA / CC BY-NC-SA). Per-recording credits for
  the songs shipped in the app are in `ml/curated/samples_credits.csv`.
- **ESC-50.** Environmental sound classification dataset by Karol J. Piczak
  (https://github.com/karolpiczak/ESC-50), used as non-bird negatives.
  Licensed CC BY-NC 3.0.
- **MUSAN.** Music, speech and noise corpus from OpenSLR
  (https://www.openslr.org/17/), used as non-bird negatives. Licensed
  CC BY 4.0.
- **Synthetic negatives.** Non-bird sounds generated procedurally by the
  pipeline itself (`ml/`); no external license applies.

## Species photos and sample songs shipped in the app

- **Photos** (`app/app/src/main/assets/species/photos/`): one image per album
  species, sourced from **iNaturalist** and **Wikimedia Commons** under CC
  BY / CC BY-SA / CC0 licenses. Author, license, source URL and title for each
  photo are recorded in `ml/curated/species_media.yaml` and shown on the
  species sheet inside the app.
- **Sample songs** (`app/app/src/main/assets/species/samples/`): 5-second
  clips cut from Xeno-Canto recordings by the data pipeline. Recorder,
  license, recording URL and window are credited per file in
  `ml/curated/samples_credits.csv`.
- The hero image on the project site is a Blue-gray Tanager
  (*Thraupis episcopus*) photograph by Esteban Poveda, iNaturalist, CC BY.

## Pretrained model weights

The winning model (`exp-04`) is an **EfficientNet-B0** initialized with
ImageNet-pretrained weights obtained through
[timm — PyTorch Image Models](https://github.com/huggingface/pytorch-image-models).
The weights inherit the terms of the upstream model and dataset sources;
Trino's own training, calibration and exported `model.onnx` are released
under the project license (PolyForm Noncommercial 1.0.0).

## Third-party libraries

The app and the ML pipeline build on open-source libraries — Jetpack Compose,
AndroidX, Hilt, Room, WorkManager, Firebase, ONNX Runtime, Kotlin coroutines,
PyTorch, timm, ONNX, pandas, scikit-learn and others — each used under its own
license (Apache-2.0, MIT, BSD and similar). Exact versions are pinned in
`app/gradle/libs.versions.toml` and `ml/pyproject.toml` / `ml/uv.lock`.

## Project license

Original code, documentation, site design and curated data manifests are
licensed under [PolyForm Noncommercial 1.0.0](LICENSE). See
[README.md](README.md) / [README.es.md](README.es.md) for the stack and
architecture overview.
