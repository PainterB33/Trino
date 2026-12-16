import typer

from trino_ml import doctor as doctor_mod
from trino_ml.config import build_labels, load_configs

app = typer.Typer(help="Trino ML pipeline: data, training and export commands.")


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


if __name__ == "__main__":
    app()
