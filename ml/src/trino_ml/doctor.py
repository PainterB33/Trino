"""Diagnóstico del entorno: `trino-ml doctor`."""

import platform
import shutil
import sys
from dataclasses import dataclass
from pathlib import Path

from huggingface_hub import HfApi

from trino_ml.config import CONFIG_DIR, load_configs
from trino_ml.settings import Settings

BIRDSET_REPO = "DBD-research-group/BirdSet"
MIN_DISK_FREE_GB = 5.0


@dataclass
class Check:
    name: str
    ok: bool
    detail: str


def check_python() -> Check:
    version = platform.python_version()
    ok = sys.version_info >= (3, 10)
    return Check("python", ok, f"{version} (se requiere >=3.10)")


def check_torch() -> Check:
    try:
        import torch
    except ImportError:
        return Check("torch", False, "no instalado (instala el extra 'train')")
    cuda = torch.cuda.is_available()
    detail = f"{torch.__version__}, CUDA={'disponible' if cuda else 'no disponible'}"
    return Check("torch", True, detail)


def check_disk(path: Path | None = None) -> Check:
    target = path or Path("/content" if Path("/content").exists() else Path.cwd())
    free_gb = shutil.disk_usage(target).free / 1e9
    ok = free_gb >= MIN_DISK_FREE_GB
    return Check("disco", ok, f"{free_gb:.1f} GB libres en {target}")


def check_hf_token(settings: Settings) -> Check:
    if settings.hf_token:
        return Check("hf_token", True, "definido (valor oculto)")
    return Check("hf_token", False, "HF_TOKEN no está definido")


def check_hf_repo(api: HfApi, repo_id: str, repo_type: str, label: str) -> Check:
    try:
        api.repo_info(repo_id, repo_type=repo_type)
    except Exception as exc:  # noqa: BLE001 - se reporta cualquier fallo de red/auth
        return Check(label, False, f"{repo_id}: {exc}")
    return Check(label, True, f"{repo_id} accesible")


def check_birdset(api: HfApi) -> Check:
    try:
        api.repo_info(BIRDSET_REPO, repo_type="dataset")
    except Exception as exc:  # noqa: BLE001
        return Check("birdset", False, f"{BIRDSET_REPO}: {exc}")
    return Check("birdset", True, f"{BIRDSET_REPO} accesible")


def run_checks(
    settings: Settings | None = None,
    api: HfApi | None = None,
    disk_path: Path | None = None,
) -> list[Check]:
    settings = settings or Settings()
    checks = [check_python(), check_torch(), check_disk(disk_path), check_hf_token(settings)]

    if api is None:
        api = HfApi(token=settings.hf_token) if settings.hf_token else HfApi()

    if settings.hf_token and settings.hf_data_repo and settings.hf_runs_repo:
        checks.append(
            check_hf_repo(api, settings.hf_data_repo, settings.hf_data_repo_type, "hf_data_repo")
        )
        checks.append(
            check_hf_repo(api, settings.hf_runs_repo, settings.hf_runs_repo_type, "hf_runs_repo")
        )
    else:
        reason = "faltan HF_TOKEN o los repos HF_DATA_REPO/HF_RUNS_REPO"
        checks.append(Check("hf_data_repo", False, reason))
        checks.append(Check("hf_runs_repo", False, reason))

    checks.append(check_birdset(api))
    return checks


def print_report(checks: list[Check]) -> bool:
    all_ok = True
    for check in checks:
        mark = "OK" if check.ok else "FALLÓ"
        if not check.ok:
            all_ok = False
        print(f"[{mark}] {check.name}: {check.detail}")
    return all_ok


def main() -> int:
    # Carga configs para que un YAML inválido también se detecte aquí.
    try:
        load_configs(CONFIG_DIR)
    except Exception as exc:  # noqa: BLE001
        print(f"[FALLÓ] configs: {exc}")
        return 1
    checks = run_checks()
    return 0 if print_report(checks) else 1
