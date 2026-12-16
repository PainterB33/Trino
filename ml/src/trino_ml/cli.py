import typer

from trino_ml import doctor as doctor_mod
from trino_ml import paths
from trino_ml.config import build_labels, load_configs
from trino_ml.data import birdset, manifest
from trino_ml.settings import Settings

app = typer.Typer(help="Trino ML pipeline: data, training and export commands.")
data_app = typer.Typer(help="Data preparation commands (run in Colab).")
app.add_typer(data_app, name="data")


@app.callback()
def main() -> None:
    """Trino ML pipeline entry point."""


@app.command()
def labels() -> None:
    """Imprime las etiquetas del modelo y N (nunca hardcodeado)."""
    species = load_configs().species
    model_labels = build_labels(species)
    for label in model_labels:
        typer.echo(label)
    typer.echo(f"N = {len(model_labels) - 1} especies + {model_labels[-1]}")


@app.command()
def doctor() -> None:
    """Diagnostica el entorno: Python, torch/GPU, disco, HF_TOKEN y repos."""
    raise typer.Exit(code=doctor_mod.main())


@data_app.command("fetch-birdset")
def fetch_birdset_cmd(smoke: bool = False) -> None:
    """Descarga la configuración NES de BirdSet a /content/raw/birdset."""
    configs = load_configs()
    dest = birdset.fetch_birdset(
        paths.raw_dir(), configs.sources.birdset.revision or "", smoke=smoke
    )
    size_gb = birdset.dir_size_gb(dest)
    mode = "smoke" if smoke else "completo"
    typer.echo(f"fetch-birdset ({mode}): {dest} — {size_gb:.2f} GB")


@data_app.command("manifest")
def manifest_cmd(force: bool = False) -> None:
    """Construye manifest_raw.parquet y species_counts.csv y los sube a trino-data."""
    settings = Settings()
    species = load_configs().species
    manifest.run_manifest(settings, paths.raw_dir(), species.min_recordings, force=force)


if __name__ == "__main__":
    app()
