"""Descarga de BirdSet (configuración NES) desde Hugging Face.

El dataset de HF solo trae un script de carga (BirdSet.py) que los datasets
modernos ya no ejecutan, así que descargamos los archivos directamente de la
rama `data` del repo, igual que hace el script: shards tar.gz de audio más los
parquet de metadatos. Ver docs/decisions/birdset-loading.md.
"""

from pathlib import Path

from huggingface_hub import hf_hub_download

NES_DIR = "NES"
# Reparto de shards según BirdSet.py (rama data del repo).
NES_TRAIN_SHARDS = 13
NES_TEST_SHARDS = 8
NES_TEST5S_SHARDS = 1
NES_METADATA = [
    "NES_metadata_train.parquet",
    "NES_metadata_test.parquet",
    "NES_metadata_test_5s.parquet",
]


def _shard_names(prefix: str, count: int) -> list[str]:
    return [f"{NES_DIR}/{prefix}_shard_{n:04d}.tar.gz" for n in range(1, count + 1)]


def nes_files(smoke: bool = False) -> list[str]:
    """Archivos de la configuración NES a descargar, en orden."""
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
    """Descarga los archivos NES a raw_dir/birdset. Devuelve esa carpeta."""
    if not revision:
        raise ValueError("birdset.revision no está fijada en sources.yaml")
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


def dir_size_gb(path: Path) -> float:
    return sum(f.stat().st_size for f in path.rglob("*") if f.is_file()) / 1e9
