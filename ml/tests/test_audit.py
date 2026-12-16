import pandas as pd

from trino_ml.data import audit as audit_mod


def _splits(rows: list[tuple]) -> pd.DataFrame:
    return pd.DataFrame(
        rows, columns=["recording_id", "ebird_code", "recordist", "group_id", "split"]
    )


def test_clean_splits_pass() -> None:
    df = _splits(
        [
            ("XC1.ogg", "aaaaa", "a1", "g1", "train"),
            ("XC2.ogg", "aaaaa", "a2", "g2", "val"),
            ("XC3.ogg", "aaaaa", "a1", "g1", "train"),  # same group+split: ok
        ]
    )
    report = audit_mod.audit_splits(df)
    assert report["ok"]
    assert report["stats"]["recordings_in_multiple_splits"] == 0


def test_injected_recording_leakage_fails() -> None:
    df = _splits(
        [
            ("XC1.ogg", "aaaaa", "a1", "g1", "train"),
            ("XC1.ogg", "aaaaa", "a1", "g1", "test"),  # same recording, two splits
        ]
    )
    report = audit_mod.audit_splits(df)
    assert not report["ok"]
    assert report["stats"]["recordings_in_multiple_splits"] == 1


def test_shared_authors_are_reported_not_fatal() -> None:
    df = _splits(
        [
            ("XC1.ogg", "aaaaa", "a1", "g1", "train"),
            ("XC2.ogg", "aaaaa", "a1", "g2", "test"),  # same author, two splits
        ]
    )
    report = audit_mod.audit_splits(df)
    assert report["ok"]
    assert report["stats"]["authors_in_multiple_splits"] == 1
    assert report["stats"]["species_with_shared_authors"] == {"aaaaa": 1}


def test_duplicate_audio_hashes_fail(tmp_path) -> None:
    (tmp_path / "a.ogg").write_bytes(b"same audio content")
    (tmp_path / "b.ogg").write_bytes(b"same audio content")
    (tmp_path / "c.ogg").write_bytes(b"different")
    df = _splits([("XC1.ogg", "aaaaa", "a1", "g1", "train")])
    report = audit_mod.audit_splits(df, audio_dir=tmp_path)
    assert not report["ok"]
    assert report["stats"]["audio_files_hashed"] == 3
    assert report["stats"]["duplicate_audio_hashes"] == 1


def test_no_audio_dir_skips_hash_check() -> None:
    df = _splits([("XC1.ogg", "aaaaa", "a1", "g1", "train")])
    report = audit_mod.audit_splits(df)
    assert report["stats"]["audio_files_hashed"] == "skipped (no --audio-dir)"
