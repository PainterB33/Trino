"""Tests for field.py: positive-segment filter, per-species selection,
budget enforcement and tar processing. Fake labels only; no network."""

import io
import json
import tarfile
from pathlib import Path

import numpy as np
import pandas as pd
import pytest
import soundfile as sf

from trino_ml.data import field
from trino_ml.data.negatives import _RowWriter

ALBUM = ["aaaone", "bbbtwo", "aaathree"]


def _meta(rows: list[tuple[str, list[str]]]) -> pd.DataFrame:
    return pd.DataFrame(
        {
            "filepath": [r[0] for r in rows],
            "ebird_code_multilabel": [np.array(r[1], dtype=object) for r in rows],
        }
    )


def test_load_field_metadata(tmp_path: Path):
    meta = pd.DataFrame(
        {"ebird_code_multilabel": [np.array(["aaaone"], dtype=object), np.array([], dtype=object)]},
        index=pd.Index(["a_000_005.ogg", "b_005_010.ogg"], name="filepath"),
    )
    p = tmp_path / "meta.parquet"
    meta.to_parquet(p)
    df = field.load_field_metadata(p)
    assert list(df.columns[:2]) == ["filepath", "ebird_code_multilabel"]
    assert len(df) == 2


def test_positive_segments_filters_album():
    meta = _meta(
        [
            ("s1_000_005.ogg", ["aaaone", "other1"]),
            ("s2_005_010.ogg", ["other1", "other2"]),
            ("s3_010_015.ogg", ["bbbtwo", "aaathree"]),
            ("s4_015_020.ogg", []),
        ]
    )
    pos = field.positive_segments(meta, ALBUM)
    assert len(pos) == 2
    by_id = pos.set_index("segment_id")
    assert by_id.loc["s1_000_005", "labels"] == ["aaaone"]
    assert by_id.loc["s3_010_015", "labels"] == ["aaathree", "bbbtwo"]


def test_positive_segments_empty_raises():
    meta = _meta([("s1.ogg", ["other1"])])
    with pytest.raises(RuntimeError, match="album species"):
        field.positive_segments(meta, ALBUM)


def _pos_frame(species_segments: dict[str, int]) -> pd.DataFrame:
    """pos df: each species owns `n` single-label segments, ids sorted."""
    rows = []
    for label, n in species_segments.items():
        for i in range(n):
            rows.append(
                {
                    "segment_id": f"{label}_{i:04d}",
                    "source_file": f"{label}_{i:04d}.ogg",
                    "labels": [label],
                }
            )
    return pd.DataFrame(rows)


def test_select_segments_respects_budget_and_is_deterministic():
    pos = _pos_frame({"aaaone": 100, "bbbtwo": 50, "aaathree": 10})
    sel1 = field.select_segments(pos, 30)
    sel2 = field.select_segments(pos, 30)
    assert sel1 == sel2
    assert len(sel1) <= 30
    # aaaone (largest) keeps the most segments.
    labels = pos["labels"].explode().unique()
    counts = {label: sum(1 for s in sel1 if s.startswith(label)) for label in labels}
    assert counts["aaaone"] > counts["bbbtwo"] > counts["aaathree"]


def test_select_segments_spreads_evenly():
    pos = _pos_frame({"aaaone": 20})
    sel = field.select_segments(pos, 5)
    ids = sorted(sel)
    positions = sorted(int(s.rsplit("_", 1)[1]) for s in ids)
    # Evenly spaced picks across the sorted id range, not clustered at 0.
    assert positions[-1] - positions[0] > 10


def test_select_segments_budget_covers_all():
    pos = _pos_frame({"aaaone": 4, "bbbtwo": 3})
    sel = field.select_segments(pos, 100)
    assert len(sel) == 7


def test_field_support_counts_labels():
    df = pd.DataFrame(
        {
            "segment_id": ["a", "b", "c"],
            "labels": [["aaaone"], ["aaaone", "bbbtwo"], ["bbbtwo"]],
        }
    )
    support = field.field_support(df)
    got = dict(zip(support["ebird_code"], support["segments"], strict=True))
    assert got == {"aaaone": 2, "bbbtwo": 2}


def _write_member(tar: tarfile.TarFile, name: str, seconds: float = 5.0, sr: int = 32000) -> None:
    t = np.arange(int(seconds * sr)) / sr
    signal = (0.3 * np.sin(2 * np.pi * 440 * t)).astype(np.float32)
    buf = io.BytesIO()
    sf.write(buf, signal, sr, format="WAV")
    data = buf.getvalue()
    info = tarfile.TarInfo(name)
    info.size = len(data)
    tar.addfile(info, io.BytesIO(data))


def test_process_field_end_to_end(tmp_path: Path):
    shard = tmp_path / "test5s.tar.gz"
    names = ["NES_a_000_005.ogg", "NES_b_005_010.ogg", "NES_c_010_015.ogg", "other.ogg"]
    with tarfile.open(shard, "w:gz") as tar:
        for name in names:
            _write_member(tar, name)
    pos = pd.DataFrame(
        {
            "segment_id": ["NES_a_000_005", "NES_b_005_010", "NES_c_010_015"],
            "source_file": names[:3],
            "labels": [["aaaone"], ["bbbtwo"], ["aaaone", "bbbtwo"]],
        }
    )
    out_dir = tmp_path / "out"
    writer = _RowWriter(out_dir, rows_name="segments_rows.jsonl")
    try:
        n = field.process_field(shard, pos, out_dir, writer)
    finally:
        writer.close()
    assert n == 3
    flacs = list((out_dir / "audio").glob("*.flac"))
    assert len(flacs) == 3
    audio, sr = sf.read(str(flacs[0]))
    assert sr == field.SAMPLE_RATE
    assert len(audio) == int(field.WINDOW_S * field.SAMPLE_RATE)

    rows = [json.loads(line) for line in (out_dir / "segments_rows.jsonl").read_text().splitlines()]
    assert len(rows) == 3
    assert rows[0]["labels"] in (["aaaone"], ["bbbtwo"], ["aaaone", "bbbtwo"])

    # Resume: nothing reprocessed.
    writer2 = _RowWriter(out_dir, rows_name="segments_rows.jsonl")
    try:
        assert field.process_field(shard, pos, out_dir, writer2) == 0
    finally:
        writer2.close()


def _flac(path: Path) -> None:
    sf.write(
        str(path),
        np.zeros(int(field.WINDOW_S * field.SAMPLE_RATE), dtype=np.float32),
        field.SAMPLE_RATE,
        format="FLAC",
        subtype="PCM_16",
    )


def test_enforce_budget_trims_and_deletes(tmp_path: Path):
    audio = tmp_path / "audio"
    audio.mkdir()
    rows = []
    pos_rows = []
    for i in range(20):
        sid = f"seg_{i:03d}"
        _flac(audio / f"{sid}.flac")
        label = "aaaone" if i < 10 else "bbbtwo"
        rows.append(
            {
                "segment_id": sid,
                "source_file": f"{sid}.ogg",
                "start_s": 0.0,
                "end_s": 5.0,
                "labels": [label],
                "rms": float(i),
                "source": "birdset_test5s",
            }
        )
        pos_rows.append({"segment_id": sid, "source_file": f"{sid}.ogg", "labels": [label]})
    df = pd.DataFrame(rows)
    pos = pd.DataFrame(pos_rows)
    out = field._enforce_budget(df, pos, tmp_path, max_bytes=1)
    assert len(out) < 20
    on_disk = {f.stem for f in audio.glob("*.flac")}
    assert on_disk == set(out["segment_id"])


def test_enforce_budget_noop_when_fits(tmp_path: Path):
    audio = tmp_path / "audio"
    audio.mkdir()
    pos = pd.DataFrame(
        [
            {"segment_id": f"seg_{i}", "source_file": f"seg_{i}.ogg", "labels": ["aaaone"]}
            for i in range(3)
        ]
    )
    rows = []
    for i in range(3):
        sid = f"seg_{i}"
        _flac(audio / f"{sid}.flac")
        rows.append({"segment_id": sid, "labels": ["aaaone"], "rms": 1.0})
    df = pd.DataFrame(rows)
    out = field._enforce_budget(df, pos, tmp_path, max_bytes=10**9)
    assert len(out) == 3
