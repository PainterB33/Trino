"""Loading and validation of the ml/configs YAML files with pydantic."""

from pathlib import Path
from typing import Any

import yaml
from pydantic import BaseModel, Field, field_validator

CONFIG_DIR = Path(__file__).resolve().parents[2] / "configs"

EBIRD_CODE_PATTERN = r"^[a-z0-9]{5,8}$"
NO_BIRD_LABEL = "no_bird"


class MergeRule(BaseModel):
    keep: str
    drop: list[str]


class SpeciesConfig(BaseModel):
    min_recordings: int = Field(gt=0)
    expansion_min_recordings: int = Field(gt=0)
    merge: list[MergeRule] = Field(default_factory=list)
    album_codes: list[str]
    expansion_codes: list[str] = Field(default_factory=list)
    out_of_album_codes: list[str] = Field(default_factory=list)

    @field_validator("album_codes", "expansion_codes", "out_of_album_codes")
    @classmethod
    def _validate_codes(cls, codes: list[str]) -> list[str]:
        import re

        for code in codes:
            if not re.fullmatch(EBIRD_CODE_PATTERN, code):
                raise ValueError(f"invalid eBird code: {code!r}")
        if len(set(codes)) != len(codes):
            raise ValueError("duplicate codes in the list")
        return codes

    @field_validator("merge")
    @classmethod
    def _validate_merge(cls, rules: list[MergeRule]) -> list[MergeRule]:
        dropped = [code for rule in rules for code in rule.drop]
        if len(dropped) != len(set(dropped)):
            raise ValueError("a code appears in drop of more than one merge rule")
        return rules

    @property
    def effective_codes(self) -> list[str]:
        dropped = {code for rule in self.merge for code in rule.drop}
        return [code for code in self.album_codes if code not in dropped]

    @property
    def labels(self) -> list[str]:
        return sorted(self.effective_codes) + [NO_BIRD_LABEL]

    @property
    def n_species(self) -> int:
        return len(self.labels) - 1


class AudioConfig(BaseModel):
    sample_rate: int = Field(gt=0)
    window_seconds: float = Field(gt=0)
    window_samples: int = Field(gt=0)
    live_hop_seconds: float = Field(gt=0)
    n_fft: int = Field(gt=0)
    hop_length: int = Field(gt=0)
    n_mels: int = Field(gt=0)
    fmin_hz: float = Field(ge=0)
    fmax_hz: float = Field(gt=0)
    log_floor: float = Field(gt=0)
    normalize_per_window: bool
    num_species_outputs: int | None = None
    no_bird_label: str
    precision: str
    seed: int
    dataset_budget_gb: dict[str, float]
    max_model_mb: float = Field(gt=0)
    max_apk_mb: float = Field(gt=0)

    @field_validator("dataset_budget_gb")
    @classmethod
    def _validate_budget(cls, budget: dict[str, float]) -> dict[str, float]:
        if budget.get("total", 0) <= 0:
            raise ValueError("dataset_budget_gb.total must be positive")
        parts = budget.get("birds", 0) + budget.get("negatives", 0) + budget.get("field", 0)
        if parts > budget["total"]:
            raise ValueError("the parts add up to more than the total budget")
        return budget


class SourceConfig(BaseModel):
    model_config = {"extra": "allow"}

    repo: str | None = None
    repo_type: str | None = None
    config: str | None = None
    revision: str | None = None


class SourcesConfig(BaseModel):
    model_config = {"extra": "allow"}

    birdset: SourceConfig
    esc50: SourceConfig
    musan: SourceConfig


class DatasetConfig(BaseModel):
    samples_per_epoch: int | None = Field(default=None, gt=0)
    max_windows_per_recording: int = Field(gt=0)
    synthetic_prob: float = Field(ge=0, le=1)
    include_negatives: bool


class AugmentConfig(BaseModel):
    time_shift: bool
    gain: bool
    additive_noise: bool
    lowpass: bool
    eq_tilt: bool
    speaker: bool
    spec_augment: bool


class TrainConfig(BaseModel):
    dataset: DatasetConfig
    augment: AugmentConfig


class Configs(BaseModel):
    audio: AudioConfig
    species: SpeciesConfig
    sources: SourcesConfig
    train: TrainConfig


def _load_yaml(path: Path) -> dict[str, Any]:
    with path.open("r", encoding="utf-8") as fh:
        data = yaml.safe_load(fh)
    if not isinstance(data, dict):
        raise ValueError(f"{path} does not contain a YAML mapping")
    return data


def load_configs(config_dir: Path | None = None) -> Configs:
    directory = config_dir or CONFIG_DIR
    return Configs(
        audio=AudioConfig.model_validate(_load_yaml(directory / "audio.yaml")),
        species=SpeciesConfig.model_validate(_load_yaml(directory / "species.yaml")),
        sources=SourcesConfig.model_validate(_load_yaml(directory / "sources.yaml")),
        train=TrainConfig.model_validate(_load_yaml(directory / "train.yaml")),
    )


def build_labels(species: SpeciesConfig) -> list[str]:
    """Model labels: species codes in alphabetical order, no_bird last."""
    return species.labels
