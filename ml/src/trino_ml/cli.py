import typer

app = typer.Typer(help="Trino ML pipeline: data, training and export commands.")


@app.callback()
def main() -> None:
    """Trino ML pipeline entry point."""


if __name__ == "__main__":
    app()
