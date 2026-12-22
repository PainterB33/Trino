import numpy as np
import pandas as pd
import pytest
import soundfile as sf

from trino_ml.data.samples import (
    is_redistributable_license,
    license_label,
    select_samples,
)

BY_NC_SA = "//creativecommons.org/licenses/by-nc-sa/4.0/"
BY_NC = "//creativecommons.org/licenses/by-nc/4.0/"
BY = "//creativecommons.org/licenses/by/4.0/"
CC0 = "//creativecommons.org/publicdomain/zero/1.0/"
ND = "//creativecommons.org/licenses/by-nc-nd/4.0/"


@pytest.mark.parametrize(
    ("license_str", "expected"),
    [
        (BY_NC_SA, True),
        (BY_NC, True),
        (BY, True),
        (CC0, True),
        ("CC BY-SA 4.0", True),
        ("CC0 1.0", True),
        (ND, False),
        ("//creativecommons.org/licenses/by-nd/4.0/", False),
        (None, False),
        ("", False),
        ("   ", False),
    ],
)
def test_redistributable_license(license_str, expected) -> None:
    assert is_redistributable_license(license_str) is expected


@pytest.mark.parametrize(
    ("license_str", "expected"),
    [
        (BY_NC_SA, "CC BY-NC-SA 4.0"),
        (BY, "CC BY 4.0"),
        (CC0, "CC0 1.0"),
        ("CC BY-SA 4.0", "CC BY-SA 4.0"),
        (None, ""),
    ],
)
def test_license_label(license_str, expected) -> None:
    assert license_label(license_str) == expected


def _window(window_id: str, recording_id: str, label: str, split: str, rms: float) -> dict:
    return {
        "window_id": window_id,
        "recording_id": recording_id,
        "split": split,
        "label": label,
        "start_s": 0.0,
        "rms": rms,
    }


def _manifest_row(recording_id: str, license_str: str, xc_id: str | None) -> dict:
    return {
        "recording_id": recording_id,
        "xc_id": xc_id,
        "recordist": f"author-{recording_id}",
        "license": license_str,
        "source": "xenocanto",
    }


def test_select_samples_picks_max_rms_train_window() -> None:
    windows = pd.DataFrame(
        [
            _window("w1", "XC1.ogg", "aaaaa", "train", 0.01),
            _window("w2", "XC2.ogg", "aaaaa", "train", 0.05),
            _window("w3", "XC3.ogg", "aaaaa", "val", 0.09),
            _window("w4", "XC4.ogg", "aaaaa", "test", 0.08),
            _window("w5", "XC5.ogg", "bbbbb", "train", 0.02),
        ]
    )
    manifest = pd.DataFrame(
        [
            _manifest_row("XC1.ogg", BY_NC_SA, "111"),
            _manifest_row("XC2.ogg", BY_NC_SA, "222"),
            _manifest_row("XC3.ogg", BY_NC_SA, "333"),
            _manifest_row("XC4.ogg", BY_NC_SA, "444"),
            _manifest_row("XC5.ogg", BY_NC_SA, "555"),
        ]
    )
    chosen = select_samples(windows, manifest, ["aaaaa", "bbbbb"])
    assert len(chosen) == 2
    row_a = chosen.set_index("label").loc["aaaaa"]
    assert row_a["window_id"] == "w2"  # highest RMS among train only
    assert row_a["rms"] == 0.05


def test_select_samples_skips_non_redistributable_and_missing_xc() -> None:
    windows = pd.DataFrame(
        [
            _window("w1", "XC1.ogg", "aaaaa", "train", 0.09),  # ND license
            _window("w2", "XC2.ogg", "aaaaa", "train", 0.05),  # no xc_id
            _window("w3", "XC3.ogg", "aaaaa", "train", 0.01),  # ok
        ]
    )
    manifest = pd.DataFrame(
        [
            _manifest_row("XC1.ogg", ND, "111"),
            _manifest_row("XC2.ogg", BY_NC_SA, None),
            _manifest_row("XC3.ogg", BY_NC_SA, "333"),
        ]
    )
    chosen = select_samples(windows, manifest, ["aaaaa"])
    assert len(chosen) == 1
    assert chosen.iloc[0]["window_id"] == "w3"


def test_select_samples_ignores_out_of_album() -> None:
    windows = pd.DataFrame([_window("w1", "XC1.ogg", "zzzzz", "train", 0.5)])
    manifest = pd.DataFrame([_manifest_row("XC1.ogg", BY_NC_SA, "111")])
    chosen = select_samples(windows, manifest, ["aaaaa"])
    assert chosen.empty


def test_encode_ogg_roundtrip(tmp_path) -> None:
    from trino_ml.data.samples import _encode_ogg

    sr = 32000
    flac = tmp_path / "in.flac"
    audio = (np.random.default_rng(0).standard_normal(sr * 5) * 0.05).astype("float32")
    sf.write(str(flac), audio, sr, format="FLAC", subtype="PCM_16")
    ogg = tmp_path / "out.ogg"
    _encode_ogg(flac, ogg)
    assert ogg.exists() and ogg.stat().st_size > 1000
    data, file_sr = sf.read(str(ogg), dtype="float32")
    assert file_sr == sr
    assert abs(len(data) - sr * 5) < 2000  # vorbis trims/pads slightly
