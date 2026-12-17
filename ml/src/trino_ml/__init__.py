"""trino_ml: data pipeline, training and export for Trino."""

import os

# ~18k small files make the standard downloader slow. huggingface_hub 1.x
# serves them through the Xet backend (hf_xet ships as a hub dependency);
# HF_XET_HIGH_PERFORMANCE enables its high-performance mode. The env var is
# read when the hub client is created, so setting it at package import is
# early enough for every CLI entry point.
os.environ.setdefault("HF_XET_HIGH_PERFORMANCE", "1")

__version__ = "0.1.0"
