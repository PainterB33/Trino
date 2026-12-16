import io
import tarfile
import tempfile
from pathlib import Path

import numpy as np
import pandas as pd
import soundfile as sf

from trino_ml.data import windows as w

SR = 32000


def _tone(seconds: float, freq: float = 440.0) -> np.ndarray:
    t = np.arange(int(seconds * SR)) / SR
    return (0.3 * np.sin(2 * np.pi * freq * t)).astype("float32")


def test_merge_events_joins_close_events() -> None:
    merged = w.merge_events([[0.0, 1.0], [4.0, 6.0], [20.0, 21.0]])
    assert merged == [(0.0, 6.0), (20.0, 21.0)]


def test_event_window_starts_centered_and_clamped() -> None:
    # Event at 10-11 s in a 30 s file -> window centered at 10.5 -> start 8.0
    starts = w.event_window_starts([(10.0, 11.0)], 30.0)
    assert starts == [8.0]
    # Event at 0-1 s -> window would start negative -> clamped to 0
    assert w.event_window_starts([(0.0, 1.0)], 30.0) == [0.0]
    # Event at the very end -> clamped to duration-5
    assert w.event_window_starts([(29.0, 30.0)], 30.0) == [25.0]


def test_long_event_gives_hop_windows() -> None:
    starts = w.event_window_starts([(10.0, 20.0)], 40.0)
    # 10 s event -> windows at 10.0, 12.5, 15.0 (hop 2.5, 5 s each)
    assert starts == [10.0, 12.5, 15.0]


def test_candidate_windows_exact_5s_at_32k() -> None:
    audio = np.zeros(30 * SR, dtype="float32")
    # Put a loud burst at 10-11 s so its window has the highest RMS.
    audio[int(10 * SR) : int(11 * SR)] = _tone(1.0)
    windows = w.candidate_windows(audio, SR, [[10.0, 11.0]], 30.0)
    assert len(windows) == 1
    assert windows[0]["start_s"] == 8.0


def test_no_events_uses_max_energy_window() -> None:
    audio = np.zeros(30 * SR, dtype="float32")
    audio[int(20 * SR) : int(21 * SR)] = _tone(1.0)
    windows = w.candidate_windows(audio, SR, [], 30.0)
    assert len(windows) == 1
    # Best 5 s window covering the burst: starts at 18.0 or 20.0 (hop 2.5)
    assert windows[0]["start_s"] in (17.5, 20.0)


def test_max_two_windows_per_recording() -> None:
    audio = np.zeros(60 * SR, dtype="float32")
    for pos in (5.0, 15.0, 25.0, 35.0, 45.0):
        audio[int(pos * SR) : int((pos + 1) * SR)] = _tone(1.0)
    events = [[p, p + 1.0] for p in (5.0, 15.0, 25.0, 35.0, 45.0)]
    windows = w.candidate_windows(audio, SR, events, 60.0)
    assert len(windows) <= w.MAX_WINDOWS_PER_RECORDING


def test_allocate_caps_respects_budget() -> None:
    counts = {"a": 1000, "b": 500, "c": 100}
    caps = w.allocate_caps(counts, budget_windows=800)
    assert sum(caps.values()) <= 800
    assert caps["a"] > caps["c"]
    # Never more than candidates
    assert all(caps[k] <= counts[k] for k in counts)


def test_allocate_caps_no_limit_when_under_budget() -> None:
    counts = {"a": 10, "b": 5}
    assert w.allocate_caps(counts, budget_windows=1000) == counts


def _make_shard(path: Path, members: dict[str, np.ndarray]) -> None:
    with tarfile.open(path, "w:gz") as tar:
        for name, audio in members.items():
            with tempfile.NamedTemporaryFile(suffix=".flac", delete=False) as tmp:
                tmp_path = Path(tmp.name)
            sf.write(str(tmp_path), audio, SR, format="FLAC", subtype="PCM_16")
            data = tmp_path.read_bytes()
            tmp_path.unlink()
            info = tarfile.TarInfo(name=name)
            info.size = len(data)
            tar.addfile(info, io.BytesIO(data))


def _manifest_df(rows: list[dict]) -> pd.DataFrame:
    base = {
        "recording_id": "x",
        "ebird_code": "aaaaa",
        "recordist": "auth",
        "lat": 1.0,
        "lon": 1.0,
        "duration_s": 30.0,
        "detected_events": [[10.0, 11.0]],
        "ebird_codes_secondary": None,
    }
    return pd.DataFrame([{**base, **r} for r in rows])


def test_run_windows_birds_end_to_end(tmp_path, monkeypatch) -> None:
    # Fake manifests: one album species, two recordings with events.
    manifest = _manifest_df(
        [
            {"recording_id": "XC1.flac", "ebird_code": "aaaaa"},
            {"recording_id": "XC2.flac", "ebird_code": "aaaaa"},
        ]
    )
    splits = pd.DataFrame({"recording_id": ["XC1.flac", "XC2.flac"], "split": ["train", "test"]})
    monkeypatch.setattr(w, "_download_manifests", lambda s, c: (manifest, splits))

    class FakeSpecies:
        effective_codes = ["aaaaa"]

    raw = tmp_path / "raw"
    shard_dir = raw / "birdset" / "NES"
    shard_dir.mkdir(parents=True)
    audio = np.zeros(30 * SR, dtype="float32")
    audio[int(10 * SR) : int(11 * SR)] = _tone(1.0)
    _make_shard(shard_dir / "NES_train_shard_0001.tar.gz", {"XC1.flac": audio, "XC2.flac": audio})

    from trino_ml.settings import Settings

    settings = Settings(hf_token=None, hf_data_repo=None, hf_runs_repo=None)
    out = w.run_windows_birds(settings, FakeSpecies(), raw, tmp_path / "compact", smoke=True)
    assert out["smoke"]
    audio_dir = tmp_path / "compact" / "birds_smoke" / "audio"
    flacs = list(audio_dir.rglob("*.flac"))
    assert flacs, "no FLAC files written"
    info = sf.info(str(flacs[0]))
    assert info.samplerate == SR
    assert abs(info.duration - w.WINDOW_S) < 0.01
    parquet = pd.read_parquet(tmp_path / "compact" / "birds_smoke" / "windows.parquet")
    assert set(parquet["label"]) == {"aaaaa"}
    assert set(parquet["split"]) <= {"train", "test"}
