import subprocess
import sys


def test_package_imports() -> None:
    import trino_ml

    assert trino_ml.__version__


def test_cli_help() -> None:
    result = subprocess.run(
        [sys.executable, "-m", "trino_ml.cli", "--help"],
        capture_output=True,
        text=True,
        check=False,
    )
    assert result.returncode == 0
    assert "Trino" in result.stdout
