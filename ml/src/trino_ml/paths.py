"""Working-directory resolution. In Colab these are /content/...; they can be
overridden with TRINO_RAW_DIR, TRINO_COMPACT_DIR and TRINO_DATA_DIR
(see .env.example)."""

import os
from pathlib import Path


def raw_dir() -> Path:
    return Path(os.environ.get("TRINO_RAW_DIR", "/content/raw"))


def compact_dir() -> Path:
    return Path(os.environ.get("TRINO_COMPACT_DIR", "/content/compact"))


def data_dir() -> Path:
    return Path(os.environ.get("TRINO_DATA_DIR", "/content/data"))


def runs_dir() -> Path:
    return Path(os.environ.get("TRINO_RUNS_DIR", "/content/runs"))
