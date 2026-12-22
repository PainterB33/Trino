from pathlib import Path

import pandas as pd
import typer

from trino_ml import doctor as doctor_mod
from trino_ml import paths
from trino_ml.config import CONFIG_DIR, build_labels, load_configs, load_train_config
from trino_ml.data import audit as audit_mod
from trino_ml.data import birdset, field, lock, manifest, negatives, samples, splits, windows
from trino_ml.settings import Settings

app = typer.Typer(help="Trino ML pipeline: data, training and export commands.")
data_app = typer.Typer(help="Data preparation commands (run in Colab).")
app.add_typer(data_app, name="data")


@app.callback()
def main() -> None:
    """Trino ML pipeline entry point."""
    # Under `!trino-ml ...` in Colab stdout is a pipe (block-buffered);
    # line buffering keeps progress prints visible while jobs run.
    import contextlib
    import sys

    for stream in (sys.stdout, sys.stderr):
        with contextlib.suppress(Exception):
            stream.reconfigure(line_buffering=True)


@app.command()
def labels() -> None:
    """Print the model labels and N (never hardcoded)."""
    species = load_configs().species
    model_labels = build_labels(species)
    for label in model_labels:
        typer.echo(label)
    typer.echo(f"N = {len(model_labels) - 1} species + {model_labels[-1]}")


@app.command()
def doctor() -> None:
    """Diagnose the environment: Python, torch/GPU, disk, HF_TOKEN and repos."""
    raise typer.Exit(code=doctor_mod.main())


@data_app.command("fetch-birdset")
def fetch_birdset_cmd(smoke: bool = False) -> None:
    """Download the BirdSet NES configuration to /content/raw/birdset."""
    configs = load_configs()
    dest = birdset.fetch_birdset(
        paths.raw_dir(), configs.sources.birdset.revision or "", smoke=smoke
    )
    size_gb = birdset.dir_size_gb(dest)
    mode = "smoke" if smoke else "full"
    typer.echo(f"fetch-birdset ({mode}): {dest} — {size_gb:.2f} GB")


@data_app.command("manifest")
def manifest_cmd(force: bool = False) -> None:
    """Build manifest_raw.parquet and species_counts.csv and upload to trino-data."""
    settings = Settings()
    species = load_configs().species
    manifest.run_manifest(settings, paths.raw_dir(), species.min_recordings, force=force)


@data_app.command("splits")
def splits_cmd(force: bool = False) -> None:
    """Build splits.csv (leakage-free, seed 42), update species_counts.csv,
    upload both to trino-data/manifests/ and run the audit."""
    settings = Settings()
    configs = load_configs()
    try:
        splits.run_splits(settings, configs.species, paths.raw_dir() / "manifests", force=force)
    except splits.SpeciesMismatchError as exc:
        typer.echo(f"[FAIL] {exc}")
        raise typer.Exit(code=1) from exc


@data_app.command("windows")
def windows_cmd(
    kind: str = "birds",
    smoke: bool = False,
    max_gb: float = 2.4,
    force: bool = False,
) -> None:
    """Cut 5 s windows (birds: FLAC under trino-data/birds/)."""
    if kind != "birds":
        typer.echo(f"[FAIL] kind={kind!r} is not implemented yet (only 'birds')")
        raise typer.Exit(code=1)
    settings = Settings()
    species = load_configs().species
    windows.run_windows_birds(
        settings,
        species,
        paths.raw_dir(),
        paths.compact_dir(),
        max_gb=max_gb,
        smoke=smoke,
        force=force,
    )


@data_app.command("negatives")
def negatives_cmd(
    smoke: bool = False,
    max_gb: float = 0.3,
    force: bool = False,
    list_only: bool = typer.Option(False, "--list", help="Dry-run: show sources and sizes."),
) -> None:
    """Build no_bird windows (ESC-50 + MUSAN) under trino-data/negatives/."""
    settings = Settings()
    negatives.run_negatives(
        settings,
        paths.raw_dir(),
        paths.compact_dir(),
        max_gb=max_gb,
        smoke=smoke,
        force=force,
        list_only=list_only,
    )


@data_app.command("field")
def field_cmd(
    smoke: bool = False,
    max_gb: float = 0.3,
    force: bool = False,
) -> None:
    """Build field soundscape segments (BirdSet test_5s) under trino-data/field/."""
    settings = Settings()
    field.run_field(
        settings,
        paths.raw_dir(),
        paths.compact_dir(),
        max_gb=max_gb,
        smoke=smoke,
        force=force,
    )


@data_app.command("samples")
def samples_cmd(
    smoke: bool = False,
    force: bool = False,
) -> None:
    """Pick one train-split window per album species, encode it as Ogg
    (~64 kbps) and upload samples.zip + samples_credits.csv to
    trino-data/samples/."""
    settings = Settings()
    species = load_configs().species
    samples.run_samples(settings, species, smoke=smoke, force=force)


@data_app.command("lock")
def lock_cmd() -> None:
    """Seal trino-data: write dataset_lock.json (counts, sizes, manifest
    hashes, repo commit sha) and upload it to the repo root."""
    settings = Settings()
    lock.run_lock(settings, paths.compact_dir())


@data_app.command("pull")
def pull_cmd() -> None:
    """Download trino-data to /content/data and verify it against the lock."""
    settings = Settings()
    report = lock.run_pull(settings, paths.data_dir())
    raise typer.Exit(code=0 if report["ok"] else 1)


@data_app.command("status")
def status_cmd() -> None:
    """Compare the remote trino-data tree against dataset_lock.json."""
    settings = Settings()
    report = lock.run_status(settings)
    raise typer.Exit(code=0 if report["ok"] else 1)


@data_app.command("check-loader")
def check_loader_cmd(
    data_dir: str | None = None,
    batches: int = 2,
    batch_size: int = 8,
    split: str = "train",
) -> None:
    """Load batches from the compact dataset and print shapes, classes and
    value ranges. Sanity check before training."""
    import torch
    from torch.utils.data import DataLoader

    from trino_ml.data.dataset import BalancedEpochSampler, WindowDataset

    configs = load_configs()
    root = Path(data_dir) if data_dir else paths.data_dir()
    dataset = WindowDataset(
        root,
        labels=build_labels(configs.species),
        split=split,
        purpose="train",
        include_negatives=configs.train.dataset.include_negatives,
        synthetic_prob=configs.train.dataset.synthetic_prob,
        seed=configs.audio.seed,
        sample_rate=configs.audio.sample_rate,
        window_samples=configs.audio.window_samples,
    )
    typer.echo(
        f"check-loader: {len(dataset)} windows, {dataset.n_classes} classes "
        f"(split={split}, data_dir={root})"
    )
    for label, count in dataset.class_counts().items():
        typer.echo(f"  {label}: {count}")

    sampler = BalancedEpochSampler(
        dataset,
        samples_per_epoch=configs.train.dataset.samples_per_epoch,
        max_per_recording=configs.train.dataset.max_windows_per_recording,
        seed=configs.audio.seed,
        synthetic_prob=configs.train.dataset.synthetic_prob,
        balance_power=configs.train.dataset.balance_power,
    )
    loader = DataLoader(
        dataset,
        batch_size=batch_size,
        sampler=sampler,
        num_workers=0,
    )
    for i, (waveform, targets) in enumerate(loader):
        if i >= batches:
            break
        typer.echo(
            f"batch {i}: waveform {tuple(waveform.shape)} {waveform.dtype} "
            f"min={waveform.min().item():.4f} max={waveform.max().item():.4f} "
            f"targets={targets.tolist()}"
        )
        if not torch.isfinite(waveform).all():
            typer.echo("[FAIL] batch contains non-finite values")
            raise typer.Exit(code=1)


@app.command("train")
def train_cmd(
    model: str = typer.Option(..., "--model", help="baseline | cnn | effnet"),
    run_id: str = typer.Option(..., "--run-id"),
    runs_dir: str | None = typer.Option(None, "--runs-dir"),
    force: bool = typer.Option(False, "--force", help="Retrain even if metrics.json exists."),
    smoke: bool = typer.Option(False, "--smoke", help="Tiny run to check the pipeline."),
    max_minutes: float | None = typer.Option(
        None, "--max-minutes", help="Save and exit cleanly after this many minutes."
    ),
    num_workers: int = typer.Option(2, "--num-workers", help="DataLoader workers."),
    config: str | None = typer.Option(
        None,
        "--config",
        help="Experiment YAML merged on top of configs/train.yaml.",
    ),
) -> None:
    """Train a model and publish runs/{run_id}/ to trino-runs."""
    settings = Settings()
    configs = load_configs()
    runs_root = Path(runs_dir) if runs_dir else paths.runs_dir()

    experiment = None
    if config:
        exp_path = Path(config)
        if not exp_path.exists():
            exp_path = CONFIG_DIR / config
        configs.train = load_train_config(exp_path)
        experiment = exp_path.name

    if model == "baseline":
        from trino_ml.train import baseline as baseline_mod

        summary = baseline_mod.run_baseline(
            settings,
            configs,
            paths.data_dir(),
            runs_root,
            run_id,
            force=force,
            smoke=smoke,
        )
        if summary.get("skipped"):
            raise typer.Exit(code=0)
        typer.echo(
            f"train done: run_id={summary['run_id']} best_C={summary['best_C']} "
            f"top1={summary['top1']:.4f} top3={summary['top3']:.4f} "
            f"f1={summary['f1_macro']:.4f}"
        )
        return

    if model not in ("cnn", "effnet"):
        typer.echo(f"[FAIL] --model {model!r} is not implemented (baseline | cnn | effnet)")
        raise typer.Exit(code=1)

    from trino_ml.train import trainer

    train_cfg = configs.train.training
    summary = trainer.run_training(
        settings,
        configs,
        paths.data_dir(),
        runs_root,
        run_id,
        model,
        max_minutes=max_minutes,
        smoke=smoke,
        force=force,
        max_epochs=train_cfg.epochs,
        patience=train_cfg.patience,
        batch_size=train_cfg.batch_size,
        max_batches_per_epoch=train_cfg.max_batches_per_epoch,
        val_max_batches=train_cfg.val_max_batches,
        pretrained=train_cfg.pretrained,
        lr=train_cfg.lr,
        head_only_epochs=train_cfg.head_only_epochs,
        experiment=experiment,
        num_workers=num_workers,
    )
    if summary.get("skipped"):
        raise typer.Exit(code=0)
    if summary.get("stopped") == "max_minutes":
        typer.echo(
            f"train paused: run_id={run_id} hit --max-minutes; "
            "re-run the same command to resume from last.pt"
        )
        return
    typer.echo(
        f"train done: run_id={summary['run_id']} "
        f"top1={summary['top1']:.4f} top3={summary['top3']:.4f} "
        f"f1={summary['f1_macro']:.4f}"
    )


@app.command("calibrate")
def calibrate_cmd(
    run_id: str = typer.Option(..., "--run-id"),
    runs_dir: str | None = typer.Option(None, "--runs-dir"),
    force: bool = typer.Option(False, "--force", help="Recompute even if calibration.json exists."),
    num_workers: int = typer.Option(2, "--num-workers", help="DataLoader workers."),
) -> None:
    """Fit temperature T and rejection threshold tau on validation.

    Writes runs/{run_id}/calibration.json and uploads it to trino-runs.
    Only validation data is used; the test split stays untouched.
    """
    from trino_ml.train import calibrate as calibrate_mod

    settings = Settings()
    configs = load_configs()
    runs_root = Path(runs_dir) if runs_dir else paths.runs_dir()
    summary = calibrate_mod.run_calibrate(
        settings,
        configs,
        paths.data_dir(),
        runs_root,
        run_id,
        force=force,
        num_workers=num_workers,
    )
    if summary.get("skipped"):
        raise typer.Exit(code=0)
    typer.echo(
        f"calibrate done: run_id={summary['run_id']} "
        f"T={summary['temperature']:.4f} tau={summary['tau']:.6f} "
        f"ece={summary['ece']:.4f}"
    )


@app.command("evaluate")
def evaluate_cmd(
    run_id: str = typer.Option(..., "--run-id"),
    final: bool = typer.Option(False, "--final", help="Run the one-shot test evaluation."),
    allow_rerun: bool = typer.Option(
        False,
        "--allow-rerun",
        help="Re-run even if runs/{run_id}/eval/ already exists.",
    ),
    runs_dir: str | None = typer.Option(None, "--runs-dir"),
    num_workers: int = typer.Option(2, "--num-workers", help="DataLoader workers."),
) -> None:
    """One-shot test/field/rejection evaluation; writes runs/{run_id}/eval/
    and uploads it to trino-runs."""
    if not final:
        typer.echo(
            "[FAIL] evaluate only runs with --final: it measures the held-out "
            "test split once per run"
        )
        raise typer.Exit(code=1)
    from trino_ml.train import evaluate as evaluate_mod

    settings = Settings()
    configs = load_configs()
    runs_root = Path(runs_dir) if runs_dir else paths.runs_dir()
    summary = evaluate_mod.run_evaluate(
        settings,
        configs,
        paths.data_dir(),
        runs_root,
        run_id,
        final=True,
        allow_rerun=allow_rerun,
        num_workers=num_workers,
    )
    if summary.get("skipped"):
        raise typer.Exit(code=0)
    typer.echo(
        f"evaluate done: run_id={summary['run_id']} model={summary['model']} "
        f"top1={summary['top1']:.4f} top3={summary['top3']:.4f} "
        f"f1={summary['f1_macro']:.4f} field_top3={summary['field_top3']:.4f} "
        f"fa={summary['false_acceptance']:.4f} coverage={summary['bird_coverage']:.4f}"
    )


@app.command("export")
def export_cmd(
    run_id: str = typer.Option(..., "--run-id"),
    runs_dir: str | None = typer.Option(None, "--runs-dir"),
    force: bool = typer.Option(False, "--force", help="Re-export even if bundle.zip exists."),
    golden_clips: int = typer.Option(100, "--golden-clips", help="Focal test clips in golden/."),
) -> None:
    """Export a finished torch run to ONNX and pack bundle.zip for the app.
    Requires evaluate --final and calibrate to have run first."""
    from trino_ml.train import export as export_mod

    settings = Settings()
    configs = load_configs()
    runs_root = Path(runs_dir) if runs_dir else paths.runs_dir()
    summary = export_mod.run_export(
        settings,
        configs,
        paths.data_dir(),
        runs_root,
        run_id,
        force=force,
        golden_n=golden_clips,
    )
    if summary.get("skipped"):
        raise typer.Exit(code=0)
    typer.echo(
        f"export done: run_id={summary['run_id']} model={summary['model']} "
        f"onnx={summary['onnx_mb']:.1f} MB bundle={summary['bundle_mb']:.1f} MB "
        f"parity_max_diff={summary['max_parity_diff']:.2e} "
        f"golden={summary['golden_clips']}"
    )


@app.command("spike-export")
def spike_export_cmd(out: str | None = None) -> None:
    """Export spike_model.onnx, spike_input.wav and spike_expected.json."""
    from trino_ml import spike

    summary = spike.run_spike_export(Path(out) if out else None)
    typer.echo(
        f"spike-export: wrote {summary['onnx_path'].name}, "
        f"{summary['wav_path'].name}, {summary['json_path'].name} "
        f"to {summary['out_dir']}"
    )
    typer.echo(
        f"  labels={summary['n_labels']} onnx={summary['onnx_bytes'] / 1e6:.1f} MB "
        f"ort_vs_torch_max_diff={summary['max_diff_ort_vs_torch']:.2e}"
    )


@app.command("import-run")
def import_run_cmd(
    bundle: str = typer.Argument(..., help="Path to bundle.zip downloaded from trino-runs."),
    repo_root: str | None = typer.Option(
        None, "--repo-root", help="Repo root (default: current directory)."
    ),
) -> None:
    """Validate bundle.zip and install the model, metrics and golden set
    into the repo. Run from the repo root after downloading
    exports/{run_id}/bundle.zip from Hugging Face."""
    from trino_ml import importer

    root = Path(repo_root) if repo_root else Path.cwd()
    summary = importer.import_run(Path(bundle), root)
    typer.echo(
        f"import-run done: run_id={summary['run_id']} kind={summary['model_kind']} "
        f"labels={summary['n_labels']} golden={summary['golden_clips']} "
        f"onnx={summary['onnx_mb']:.1f} MB"
    )
    typer.echo(f"  model -> {summary['destinations']['model']}")
    typer.echo(f"  metrics -> {summary['destinations']['results']} and site/data/")
    typer.echo(f"  golden_expected.json -> {summary['destinations']['evidence']}")
    typer.echo(f"  golden clips -> {summary['destinations']['golden']} (gitignored)")
    if summary["needs_git_add_f"]:
        typer.echo(
            "warning: .gitignore blocks these paths; stage them with:",
            err=True,
        )
        for rel in summary["needs_git_add_f"]:
            typer.echo(f"  git add -f {rel}", err=True)


@app.command("build-species")
def build_species_cmd(
    repo_root: str | None = typer.Option(
        None, "--repo-root", help="Repo root (default: this checkout)."
    ),
) -> None:
    """Generate app/app/src/main/assets/species/species.json from the
    curated names, photo credits and sample-song credits. Fails while any
    album species is missing a credit field."""
    from trino_ml import species as species_mod

    root = Path(repo_root) if repo_root else None
    summary = species_mod.run_build_species(root)
    typer.echo(f"build-species done: {summary['species']} species -> {summary['out']}")


@app.command("audit-splits")
def audit_splits_cmd(
    splits_path: str | None = None,
    audio_dir: str | None = None,
) -> None:
    """Audit splits.csv for leakage. Defaults to the copy in trino-data."""
    from huggingface_hub import hf_hub_download

    if splits_path is None:
        settings = Settings()
        if not settings.hf_data_repo:
            typer.echo("[FAIL] HF_DATA_REPO is not defined; pass a local splits.csv")
            raise typer.Exit(code=1)
        local = hf_hub_download(
            repo_id=settings.hf_data_repo,
            filename="manifests/splits.csv",
            repo_type="dataset",
            token=settings.hf_token,
        )
        splits_path = local
    df = pd.read_csv(splits_path)
    report = audit_mod.audit_splits(df, audio_dir=Path(audio_dir) if audio_dir else None)
    audit_mod.print_report(report)
    raise typer.Exit(code=0 if report["ok"] else 1)


if __name__ == "__main__":
    app()
