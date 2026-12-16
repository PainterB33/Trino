"""Configuración por variables de entorno (R7). Sin secretos en el repo."""

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=".env", env_file_encoding="utf-8", extra="ignore")

    hf_token: str | None = Field(default=None, repr=False)
    hf_data_repo: str | None = None
    hf_runs_repo: str | None = None
    hf_data_repo_type: str = "dataset"
    hf_runs_repo_type: str = "model"
