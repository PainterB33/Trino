"""trino_ml: data pipeline, training and export for Trino."""

import os

try:
    import hf_transfer  # noqa: F401
except ImportError:
    pass
else:
    # ~18k small files make the standard downloader slow; hf_transfer is the
    # Rust client. huggingface_hub reads this constant at import time, so it
    # must be set before any submodule imports the hub.
    os.environ.setdefault("HF_HUB_ENABLE_HF_TRANSFER", "1")

__version__ = "0.1.0"
