"""BirdSet download (NES configuration) from Hugging Face.

The HF dataset only ships a loading script (BirdSet.py) that modern `datasets`
versions no longer execute, so we download the files directly from the repo's
`data` branch, the same way the script does: audio tar.gz shards plus the
metadata parquet files. See docs/decisions/birdset-loading.md.
"""

from pathlib import Path

from huggingface_hub import hf_hub_download

NES_DIR = "NES"
# Shard layout per BirdSet.py (data branch of the repo).
NES_TRAIN_SHARDS = 13
NES_TEST_SHARDS = 8
NES_TEST5S_SHARDS = 1
NES_METADATA = [
    "NES_metadata_train.parquet",
    "NES_metadata_test.parquet",
    "NES_metadata_test_5s.parquet",
]
NES_TEST5S_SHARD = "NES_test5s_shard_0001.tar.gz"


def _shard_names(prefix: str, count: int) -> list[str]:
    return [f"{NES_DIR}/{prefix}_shard_{n:04d}.tar.gz" for n in range(1, count + 1)]


def nes_files(smoke: bool = False) -> list[str]:
    """NES files to download, in order."""
    files = [f"{NES_DIR}/{name}" for name in NES_METADATA]
    if smoke:
        return files + [f"{NES_DIR}/NES_train_shard_0001.tar.gz"]
    return (
        files
        + _shard_names("NES_train", NES_TRAIN_SHARDS)
        + _shard_names("NES_test", NES_TEST_SHARDS)
        + _shard_names("NES_test5s", NES_TEST5S_SHARDS)
    )


def fetch_birdset(raw_dir: Path, revision: str, smoke: bool = False) -> Path:
    """Download the NES files into raw_dir/birdset. Returns that folder."""
    if not revision:
        raise ValueError("birdset.revision is not pinned in sources.yaml")
    dest = raw_dir / "birdset"
    dest.mkdir(parents=True, exist_ok=True)
    for filename in nes_files(smoke=smoke):
        hf_hub_download(
            repo_id="DBD-research-group/BirdSet",
            filename=filename,
            repo_type="dataset",
            revision=revision,
            local_dir=str(dest),
        )
    return dest


def field_files() -> list[str]:
    """Files needed for the field soundscapes (test_5s): metadata + audio."""
    return [f"{NES_DIR}/{NES_METADATA[2]}", f"{NES_DIR}/{NES_TEST5S_SHARD}"]


def fetch_field(raw_dir: Path, revision: str) -> tuple[Path, Path]:
    """Download the test_5s metadata parquet and audio shard.

    Returns (metadata_parquet, shard_tarball) under raw_dir/birdset/NES/.
    """
    if not revision:
        raise ValueError("birdset.revision is not pinned in sources.yaml")
    dest = raw_dir / "birdset"
    dest.mkdir(parents=True, exist_ok=True)
    paths = [
        Path(
            hf_hub_download(
                repo_id="DBD-research-group/BirdSet",
                filename=filename,
                repo_type="dataset",
                revision=revision,
                local_dir=str(dest),
            )
        )
        for filename in field_files()
    ]
    return paths[0], paths[1]


def dir_size_gb(path: Path) -> float:
    return sum(f.stat().st_size for f in path.rglob("*") if f.is_file()) / 1e9
