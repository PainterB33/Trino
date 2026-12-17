from pathlib import Path

import pytest
import yaml
from pydantic import ValidationError

from trino_ml.config import CONFIG_DIR, SpeciesConfig, build_labels, load_configs


def _species(**overrides) -> SpeciesConfig:
    base = {
        "min_recordings": 80,
        "expansion_min_recordings": 40,
        "merge": [],
        "album_codes": ["zzzzz", "aaaaa", "bbbbb"],
        "expansion_codes": [],
        "out_of_album_codes": [],
    }
    base.update(overrides)
    return SpeciesConfig.model_validate(base)


def test_labels_are_alphabetical_with_no_bird_last() -> None:
    labels = build_labels(_species())
    assert labels == ["aaaaa", "bbbbb", "zzzzz", "no_bird"]


def test_n_comes_from_config_never_hardcoded() -> None:
    species = _species(album_codes=["ccccc", "aaaaa"])
    assert species.n_species == 2
    assert build_labels(species)[-1] == "no_bird"


def test_merge_drops_codes_and_keeps_label() -> None:
    species = _species(
        album_codes=["rucwar", "rucwar1", "other1"],
        merge=[{"keep": "rucwar1", "drop": ["rucwar"]}],
    )
    assert species.n_species == 2
    assert "rucwar" not in species.labels
    assert "rucwar1" in species.labels


def test_invalid_ebird_code_rejected() -> None:
    with pytest.raises(ValueError, match="invalid eBird code"):
        _species(album_codes=["BAD CODE!"])


def test_duplicate_codes_rejected() -> None:
    with pytest.raises(ValueError, match="duplicate codes"):
        _species(album_codes=["aaaaa", "aaaaa"])


def _write_configs(tmp_path: Path, **files) -> Path:
    for name, content in files.items():
        (tmp_path / name).write_text(yaml.safe_dump(content), encoding="utf-8")
    return tmp_path


def test_load_configs_valid(tmp_path: Path) -> None:
    configs = _write_configs(
        tmp_path,
        **{
            "audio.yaml": {"sample_rate": 32000, "window_seconds": 5},
            "species.yaml": {
                "min_recordings": 80,
                "expansion_min_recordings": 40,
                "album_codes": ["aaaaa"],
            },
            "sources.yaml": {"birdset": {"repo": "x/y"}, "esc50": {}, "musan": {}},
        },
    )
    # An incomplete audio.yaml must fail: required fields are missing
    with pytest.raises(ValidationError):
        load_configs(configs)


def test_load_configs_rejects_invalid_yaml(tmp_path: Path) -> None:
    (tmp_path / "audio.yaml").write_text("sample_rate: [unclosed", encoding="utf-8")
    (tmp_path / "species.yaml").write_text("min_recordings: 80\n", encoding="utf-8")
    (tmp_path / "sources.yaml").write_text("birdset: {}\nesc50: {}\nmusan: {}\n")
    with pytest.raises(yaml.YAMLError):
        load_configs(tmp_path)


def test_real_configs_load_and_album_size() -> None:
    configs = load_configs(CONFIG_DIR)
    assert configs.species.min_recordings == 80
    assert configs.species.n_species >= 1
    assert configs.species.labels[-1] == "no_bird"
    assert configs.audio.window_samples == configs.audio.sample_rate * configs.audio.window_seconds
