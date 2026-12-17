import pandas as pd
import pytest

from trino_ml.data.splits import (
    SpeciesMismatchError,
    apply_merge,
    author_group_id,
    make_splits,
)


def _manifest(rows: list[dict]) -> pd.DataFrame:
    base = {
        "recording_id": "XC0.ogg",
        "ebird_code": "aaaaa",
        "recordist": "author",
        "lat": 4.0,
        "lon": -74.0,
        "duration_s": 30.0,
    }
    out = []
    for i, over in enumerate(rows):
        row = {**base, "recording_id": f"XC{i}.ogg"}
        row.update(over)
        out.append(row)
    return pd.DataFrame(out)


def _species_df(n_authors: int = 10, per_author: int = 10, code: str = "aaaaa") -> pd.DataFrame:
    rows = []
    for a in range(n_authors):
        for r in range(per_author):
            rows.append(
                {
                    "ebird_code": code,
                    "recordist": f"author{a}",
                    "lat": 4.0 + a * 0.01,
                    "lon": -74.0,
                    "duration_s": 30.0 + r,
                }
            )
    return _manifest(rows)


def test_same_author_place_duration_share_a_group() -> None:
    df = _manifest(
        [
            {
                "recording_id": "XC1.ogg",
                "recordist": "a",
                "lat": 1.0,
                "lon": 2.0,
                "duration_s": 10.0,
            },
            {
                "recording_id": "XC2.ogg",
                "recordist": "a",
                "lat": 1.0,
                "lon": 2.0,
                "duration_s": 10.0,
            },
            {
                "recording_id": "XC3.ogg",
                "recordist": "a",
                "lat": 1.001,
                "lon": 2.0,
                "duration_s": 10.0,
            },
        ]
    )
    g = df.apply(author_group_id, axis=1)
    assert g.iloc[0] == g.iloc[1]
    assert g.iloc[0] != g.iloc[2]  # different place -> different group


def test_author_grouping_is_respected() -> None:
    # 10 authors x 10 recordings, each recording a distinct duration ->
    # each author still collapses? No: author+place+duration groups.
    # Use same duration so each author is ONE group of 10 recordings.
    rows = []
    for a in range(10):
        for _ in range(10):
            rows.append(
                {
                    "ebird_code": "aaaaa",
                    "recordist": f"author{a}",
                    "lat": 4.0,
                    "lon": -74.0,
                    "duration_s": 30.0,
                }
            )
    df = _manifest(rows)
    splits, counts, report = make_splits(df, merge=[], min_recordings=5, album_codes={"aaaaa"})
    # Every author's recordings must be in a single split.
    per_author = splits.groupby("recordist")["split"].nunique()
    assert (per_author == 1).all()
    # Roughly 70/15/15 of 100 recordings.
    vc = splits["split"].value_counts()
    assert vc["train"] >= 50
    assert 5 <= vc["val"] <= 30
    assert 5 <= vc["test"] <= 30
    assert counts.loc[0, "in_album"]
    assert report["fallback_species"] == []


def test_same_seed_gives_same_result() -> None:
    df = _species_df()
    s1, _, _ = make_splits(df, merge=[], min_recordings=50, album_codes={"aaaaa"})
    s2, _, _ = make_splits(df, merge=[], min_recordings=50, album_codes={"aaaaa"})
    pd.testing.assert_frame_equal(s1, s2)


def test_fallback_to_recording_split_for_single_author() -> None:
    rows = [
        {"ebird_code": "aaaaa", "recordist": "only", "lat": 4.0, "lon": -74.0, "duration_s": 30.0}
        for _ in range(30)
    ]
    df = _manifest(rows)
    splits, _, report = make_splits(df, merge=[], min_recordings=5, album_codes={"aaaaa"})
    assert len(report["fallback_species"]) == 1
    assert "split by recording" in report["fallback_species"][0]
    # group_id becomes the recording_id in fallback mode
    assert set(splits["group_id"]) == set(splits["recording_id"])


def test_species_mismatch_raises() -> None:
    df = _species_df(n_authors=10, per_author=10, code="aaaaa")
    with pytest.raises(SpeciesMismatchError):
        make_splits(df, merge=[], min_recordings=50, album_codes={"bbbbb"})


def test_merge_relates_dropped_code() -> None:
    rows = [{"ebird_code": "drop1"} for _ in range(10)] + [
        {"ebird_code": "keep1"} for _ in range(10)
    ]
    df = _manifest(rows)
    from trino_ml.config import MergeRule

    out = apply_merge(df, [MergeRule(keep="keep1", drop=["drop1"])])
    assert set(out["ebird_code"]) == {"keep1"}
    splits, counts, _ = make_splits(
        df,
        merge=[MergeRule(keep="keep1", drop=["drop1"])],
        min_recordings=5,
        album_codes={"keep1"},
    )
    assert set(splits["ebird_code"]) == {"keep1"}
    assert counts.loc[0, "n_recordings"] == 20


def test_out_of_album_species_still_gets_splits() -> None:
    rows_a = [
        {"ebird_code": "aaaaa", "recordist": f"a{i}", "lat": 1.0, "lon": 1.0, "duration_s": 5.0}
        for i in range(20)
    ]
    rows_b = [
        {"ebird_code": "bbbbb", "recordist": f"b{i}", "lat": 2.0, "lon": 2.0, "duration_s": 5.0}
        for i in range(3)  # below min_recordings -> not eligible, not in album
    ]
    df = _manifest(rows_a + rows_b)
    splits, counts, report = make_splits(df, merge=[], min_recordings=5, album_codes={"aaaaa"})
    assert set(splits["ebird_code"]) == {"aaaaa", "bbbbb"}
    assert not counts.set_index("ebird_code").loc["bbbbb", "in_album"]
