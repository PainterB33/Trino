"""Tests for negatives.py: bird-class exclusion, per-file MUSAN split,
5 s window duration, and member filtering. No network required."""

import io
import json
import tarfile
from pathlib import Path

import numpy as np
import pandas as pd
import pytest
import soundfile as sf

from trino_ml.data import negatives


def _esc50_meta() -> pd.DataFrame:
    rows = [
        {"filename": "1-10000-A-0.wav", "fold": 1, "category": "rain", "esc10": 0},
        {"filename": "1-10001-A-1.wav", "fold": 4, "category": "dog", "esc10": 0},
        {"filename": "1-10002-A-2.wav", "fold": 5, "category": "engine", "esc10": 0},
        {"filename": "1-10003-A-3.wav", "fold": 2, "category": "chirping_birds", "esc10": 1},
        {"filename": "1-10004-A-4.wav", "fold": 3, "category": "rooster", "esc10": 1},
        {"filename": "1-10005-A-5.wav", "fold": 1, "category": "hen", "esc10": 1},
        {"filename": "1-10006-A-6.wav", "fold": 4, "category": "crow", "esc10": 1},
    ]
    return pd.DataFrame(rows)


def test_esc50_excludes_bird_classes():
    kept = negatives.esc50_kept_rows(_esc50_meta())
    assert set(kept["category"]) == {"rain", "dog", "engine"}
    for bird in negatives.ESC50_BIRD_CLASSES:
        assert bird not in set(kept["category"])


def test_esc50_fold_to_split():
    kept = negatives.esc50_kept_rows(_esc50_meta())
    fold_split = dict(zip(kept["fold"], kept["split"], strict=True))
    for fold, expected in negatives.ESC50_FOLD_SPLITS.items():
        rows = kept[kept["fold"] == fold]
        if len(rows):
            assert set(rows["split"]) == {expected}
    assert fold_split  # non-empty


def test_esc50_missing_bird_class_raises():
    meta = _esc50_meta()
    meta = meta[meta["category"] != "chirping_birds"]
    with pytest.raises(RuntimeError, match="bird classes"):
        negatives.esc50_kept_rows(meta)


def test_musan_split_is_per_file_and_deterministic():
    path = "music/fma/some_track.wav"
    splits = {negatives.musan_split_for_path(path, seed=42) for _ in range(5)}
    assert len(splits) == 1
    # Different paths distribute across splits.
    all_splits = {
        negatives.musan_split_for_path(f"music/fma/track_{i:03d}.wav", seed=42) for i in range(300)
    }
    assert all_splits == {"train", "val", "test"}


def test_musan_member_info_filters():
    assert negatives._musan_member_info("musan/music/fma/a.wav") == (
        "music",
        ["music", "fma", "a.wav"],
    )
    assert negatives._musan_member_info("musan/speech/us-gov/b.wav") == (
        "speech",
        ["speech", "us-gov", "b.wav"],
    )
    assert negatives._musan_member_info("musan/noise/free-sound/c.wav") is None
    assert negatives._musan_member_info("musan/music/fma/README.txt") is None
    assert negatives._musan_member_info("musan/music/") is None


def test_window_segments_always_5s():
    sr = negatives.SAMPLE_RATE
    for seconds in (2.0, 5.0, 7.3, 12.0, 30.0):
        audio = np.random.default_rng(0).standard_normal(int(seconds * sr)).astype(np.float32)
        for win in negatives.window_segments(audio, sr):
            assert len(win["segment"]) == int(negatives.WINDOW_S * sr)


def test_window_segments_short_file_padded():
    sr = negatives.SAMPLE_RATE
    audio = np.ones(int(2.0 * sr), dtype=np.float32) * 0.5
    wins = negatives.window_segments(audio, sr)
    assert len(wins) == 1
    assert wins[0]["start_s"] == 0.0
    assert np.all(wins[0]["segment"][int(2.0 * sr) :] == 0)


def test_window_segments_too_short_skipped():
    sr = negatives.SAMPLE_RATE
    audio = np.zeros(int(0.5 * sr), dtype=np.float32)
    assert negatives.window_segments(audio, sr) == []


def test_resample_to_32k_lengths():
    for sr, seconds in ((44100, 5.0), (16000, 7.0), (48000, 3.0)):
        audio = np.zeros(int(seconds * sr), dtype=np.float32)
        out = negatives.resample_to_32k(audio, sr)
        assert abs(len(out) / negatives.SAMPLE_RATE - seconds) < 0.01


def _write_wav(path: Path, seconds: float, sr: int = 16000) -> None:
    t = np.arange(int(seconds * sr)) / sr
    sf.write(str(path), (0.3 * np.sin(2 * np.pi * 440 * t)).astype(np.float32), sr)


def test_process_esc50_end_to_end(tmp_path: Path):
    esc50_dir = tmp_path / "esc50"
    (esc50_dir / "meta").mkdir(parents=True)
    (esc50_dir / "audio").mkdir()
    meta_rows = []
    for i, (category, fold) in enumerate(
        [("rain", 1), ("dog", 4), ("chirping_birds", 2), ("hen", 5), ("rooster", 3), ("crow", 2)]
    ):
        name = f"1-100{i}-A-{i}.wav"
        _write_wav(esc50_dir / "audio" / name, 5.0, sr=44100)
        meta_rows.append({"filename": name, "fold": fold, "category": category, "esc10": 0})
    pd.DataFrame(meta_rows).to_csv(esc50_dir / "meta" / "esc50.csv", index=False)

    out_dir = tmp_path / "out"
    n = negatives.process_esc50(esc50_dir, out_dir)
    assert n == 2  # rain + dog; all four bird classes excluded
    flacs = list((out_dir / "audio" / "esc50").glob("*.flac"))
    assert len(flacs) == 2
    audio, sr = sf.read(str(flacs[0]))
    assert sr == negatives.SAMPLE_RATE
    assert len(audio) == int(negatives.WINDOW_S * sr)

    # Resume: second run writes nothing new.
    n2 = negatives.process_esc50(esc50_dir, out_dir)
    assert n2 == 0


def test_process_musan_streaming(tmp_path: Path):
    # Build a tiny musan-like tar.gz: 2 music files, 1 speech, 1 noise (skipped).
    tar_path = tmp_path / "musan.tar.gz"
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode="w:gz") as tar:
        for rel, seconds in [
            ("musan/music/fma/track_a.wav", 12.0),
            ("musan/music/jamendo/track_b.wav", 3.0),
            ("musan/speech/us-gov/utt_c.wav", 6.0),
            ("musan/noise/free-sound/n.wav", 8.0),
        ]:
            wav_buf = io.BytesIO()
            sr = 16000
            t = np.arange(int(seconds * sr)) / sr
            signal = (0.3 * np.sin(2 * np.pi * 440 * t)).astype(np.float32)
            sf.write(wav_buf, signal, sr, format="WAV")
            data = wav_buf.getvalue()
            info = tarfile.TarInfo(rel)
            info.size = len(data)
            tar.addfile(info, io.BytesIO(data))
    tar_path.write_bytes(buf.getvalue())

    out_dir = tmp_path / "out"
    n = negatives.process_musan(tar_path, out_dir, seed=42)
    assert n == 3  # noise/ member skipped

    flacs = list((out_dir / "audio" / "musan").rglob("*.flac"))
    assert flacs
    for f in flacs:
        audio, sr = sf.read(str(f))
        assert sr == negatives.SAMPLE_RATE
        assert len(audio) == int(negatives.WINDOW_S * sr)

    rows_path = out_dir / "windows_rows.jsonl"
    rows = [json.loads(line) for line in rows_path.read_text().splitlines()]
    assert all(r["label"] == "no_bird" for r in rows)
    assert all(r["split"] in {"train", "val", "test"} for r in rows)
    # Per-file split: all windows of one source_file share the same split.
    by_file = {}
    for r in rows:
        by_file.setdefault(r["source_file"], set()).add(r["split"])
    assert all(len(s) == 1 for s in by_file.values())

    # Resume: nothing reprocessed.
    n2 = negatives.process_musan(tar_path, out_dir, seed=42)
    assert n2 == 0


def _flac(path: Path) -> None:
    sf.write(
        str(path),
        np.zeros(int(negatives.WINDOW_S * negatives.SAMPLE_RATE), dtype=np.float32),
        negatives.SAMPLE_RATE,
        format="FLAC",
        subtype="PCM_16",
    )


def test_cap_musan_categories_deletes_flacs(tmp_path: Path):
    audio = tmp_path / "audio" / "musan" / "music"
    audio.mkdir(parents=True)
    rows = []
    for i in range(negatives.MUSAN_TARGET_PER_CATEGORY + 5):
        wid = f"musan_music_ab12_{i:03d}_track"
        _flac(audio / f"{wid}.flac")
        rows.append(
            {
                "window_id": wid,
                "category": "musan_music",
                "source": "musan",
                "split": "train",
                "rms": float(i),
            }
        )
    df = pd.DataFrame(rows)
    out = negatives._cap_musan_categories(df, tmp_path)
    assert len(out) == negatives.MUSAN_TARGET_PER_CATEGORY
    assert len(list(audio.glob("*.flac"))) == negatives.MUSAN_TARGET_PER_CATEGORY


def test_trim_to_budget_deletes_flacs(tmp_path: Path):
    audio = tmp_path / "audio" / "esc50"
    audio.mkdir(parents=True)
    rows = []
    for i in range(10):
        wid = f"esc50_{i:03d}"
        _flac(audio / f"{wid}.flac")
        rows.append(
            {
                "window_id": wid,
                "category": "rain",
                "source": "esc50",
                "split": "train",
                "rms": float(i),
            }
        )
    df = pd.DataFrame(rows)
    out = negatives._trim_to_budget(df, tmp_path, max_bytes=1)
    assert len(out) == 0
    assert list(audio.glob("*.flac")) == []
