"""Upload and lookup of files in the private Hugging Face repos."""

from pathlib import Path

from huggingface_hub import CommitOperationAdd, HfApi

from trino_ml.settings import Settings


def api_for(settings: Settings) -> HfApi:
    return HfApi(token=settings.hf_token) if settings.hf_token else HfApi()


def file_exists(repo_id: str, path_in_repo: str, repo_type: str, settings: Settings) -> bool:
    try:
        return api_for(settings).file_exists(repo_id, path_in_repo, repo_type=repo_type)
    except Exception:
        return False


def upload_file(
    local_path: Path,
    repo_id: str,
    path_in_repo: str,
    repo_type: str,
    settings: Settings,
    commit_message: str,
) -> None:
    api_for(settings).upload_file(
        path_or_fileobj=str(local_path),
        path_in_repo=path_in_repo,
        repo_id=repo_id,
        repo_type=repo_type,
        commit_message=commit_message,
    )


def upload_files(
    files: list[tuple[Path, str]],
    repo_id: str,
    repo_type: str,
    settings: Settings,
    commit_message: str,
) -> None:
    """Upload several files in a single repo commit.

    `files` is a list of (local_path, path_in_repo). One commit per call —
    HF rate-limits commit creation, so callers should batch per epoch.
    """
    api_for(settings).create_commit(
        repo_id=repo_id,
        repo_type=repo_type,
        operations=[
            CommitOperationAdd(path_in_repo=path_in_repo, path_or_fileobj=str(local_path))
            for local_path, path_in_repo in files
        ],
        commit_message=commit_message,
    )
