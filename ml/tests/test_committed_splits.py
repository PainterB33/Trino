"""CI test (T0.7): run the split audit over the committed manifests.

Skips until Thomas downloads splits.csv from trino-data into
ml/data_manifests/ after the Colab run.
"""

from pathlib import Path

import pandas as pd
import pytest

from trino_ml.data import audit as audit_mod

SPLITS_CSV = Path(__file__).resolve().parents[1] / "data_manifests" / "splits.csv"


@pytest.mark.skipif(not SPLITS_CSV.exists(), reason="splits.csv not committed yet")
def test_committed_splits_have_no_leakage() -> None:
    splits = pd.read_csv(SPLITS_CSV)
    report = audit_mod.audit_splits(splits)
    assert report["ok"], report["errors"]
    assert report["stats"]["recordings_in_multiple_splits"] == 0
