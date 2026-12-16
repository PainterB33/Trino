"""Resolución de rutas de trabajo. En Colab son /content/...; se pueden pisar
con TRINO_RAW_DIR, TRINO_COMPACT_DIR y TRINO_DATA_DIR (ver .env.example)."""

import os
from pathlib import Path


def raw_dir() -> Path:
    return Path(os.environ.get("TRINO_RAW_DIR", "/content/raw"))


def compact_dir() -> Path:
    return Path(os.environ.get("TRINO_COMPACT_DIR", "/content/compact"))


def data_dir() -> Path:
    return Path(os.environ.get("TRINO_DATA_DIR", "/content/data"))
