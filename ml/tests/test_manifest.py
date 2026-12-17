import pandas as pd
import pytest

from trino_ml.data.manifest import build_manifest, is_nd_license


def _row(**overrides) -> dict:
    base = {
        "filepath": "XC1.ogg",
        "lat": 1.0,
        "long": -2.0,
        "length": 30,
        "call_type": "song",
        "sex": "u",
        "license": "//creativecommons.org/licenses/by-nc-sa/4.0/",
        "local_time": "10:00",
        "ebird_code": "aaaaa",
        "ebird_code_multilabel": ["aaaaa"],
        "ebird_code_secondary": ["bbbbb"],
        "quality": "A",
        "microphone": "focal",
        "source": "xenocanto",
        "detected_events": [[0.0, 1.0]],
        "event_cluster": [0],
        "peaks": [0.5],
        "recordist": "Someone",
        "order": "o",
        "species_group": "sg",
        "genus": "g",
    }
    base.update(overrides)
    return base


def _df(rows: list[dict]) -> pd.DataFrame:
    return pd.DataFrame(rows)


@pytest.mark.parametrize(
    ("license_str", "expected"),
    [
        ("//creativecommons.org/licenses/by-nc-nd/4.0/", True),
        ("//creativecommons.org/licenses/by-nd/4.0/", True),
        ("//creativecommons.org/licenses/by-nc-sa/4.0/", False),
        ("//creativecommons.org/publicdomain/zero/1.0/", False),
        ("//creativecommons.org/licenses/by/4.0/", False),
        (None, False),
        ("", False),
    ],
)
def test_nd_license_detection(license_str, expected) -> None:
    assert is_nd_license(license_str) is expected


def test_filters_nd_and_missing_author() -> None:
    df = _df(
        [
            _row(filepath="XC1.ogg", ebird_code="aaaaa"),
            _row(
                filepath="XC2.ogg",
                ebird_code="aaaaa",
                license="//creativecommons.org/licenses/by-nc-nd/4.0/",
            ),
            _row(filepath="XC3.ogg", ebird_code="aaaaa", recordist=None),
            _row(filepath="XC4.ogg", ebird_code="aaaaa", recordist="   "),
            _row(filepath="XC5.ogg", ebird_code="bbbbb", recordist="Other"),
        ]
    )
    manifest, counts, stats = build_manifest(df)
    assert stats["input_rows"] == 5
    assert stats["discarded_nd"] == 1
    assert stats["discarded_no_author"] == 2
    assert stats["kept_rows"] == 2
    assert set(manifest["recording_id"]) == {"XC1.ogg", "XC5.ogg"}


def test_species_counts() -> None:
    rows = [_row(filepath=f"XC{i}.ogg", ebird_code="aaaaa", recordist=f"r{i}") for i in range(3)]
    rows += [
        _row(filepath="XC9.ogg", ebird_code="bbbbb", recordist="r9"),
        _row(filepath="XC10.ogg", ebird_code="bbbbb", recordist="r9"),
    ]
    _, counts, _ = build_manifest(_df(rows))
    counts = counts.set_index("ebird_code")
    assert counts.loc["aaaaa", "n_recordings"] == 3
    assert counts.loc["aaaaa", "n_recordists"] == 3
    assert counts.loc["bbbbb", "n_recordings"] == 2
    assert counts.loc["bbbbb", "n_recordists"] == 1


def test_manifest_columns_and_xc_id() -> None:
    manifest, _, _ = build_manifest(_df([_row(filepath="XC783222.ogg")]))
    row = manifest.iloc[0]
    assert row["recording_id"] == "XC783222.ogg"
    assert row["xc_id"] == "783222"
    assert row["ebird_codes_secondary"] == ["bbbbb"]
    assert row["duration_s"] == 30.0
    assert row["detected_events"] == [[0.0, 1.0]]
