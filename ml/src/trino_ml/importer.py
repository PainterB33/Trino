"""Import a model bundle.zip into the repo (T1.10, R3).

Validates the bundle produced by `trino-ml export` (schema, hashes, labels
against configs/species.yaml) and copies:

- model.onnx + model_meta.json -> app/app/src/main/assets/model/
- metrics.json -> ml/results/{run_id}/ and site/data/metrics.json
- golden_expected.json -> docs/evidence/ (and inside golden/ for adb push)
- golden clips -> golden/ at the repo root (gitignored, pushed to device)
"""

from __future__ import annotations

import hashlib
import json
import subprocess
import zipfile
from pathlib import Path

from trino_ml.config import NO_BIRD_LABEL, Configs, build_labels, load_configs

BUNDLE_ENTRIES = (
    "model.onnx",
    "model_meta.json",
    "metrics.json",
    "confusion_matrix.png",
    "golden/golden_expected.json",
)
META_REQUIRED_KEYS = {
    "schema_version",
    "model_version",
    "created_utc",
    "git_commit",
    "dataset_revision",
    "model_kind",
    "checkpoint",
    "labels",
    "audio",
    "frontend",
    "calibration",
    "metrics_summary",
    "onnx",
    "license",
}
GOLDEN_CLIP_REQUIRED = ("id", "file", "file_48k", "label", "logits", "top1_idx")


def _read_member(zf: zipfile.ZipFile, name: str) -> bytes:
    try:
        return zf.read(name)
    except KeyError:
        raise ValueError(f"bundle.zip is missing required entry {name!r}") from None


def _sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def _validate_meta(
    meta: dict, onnx_bytes: bytes, configs: Configs, expected_labels: list[str]
) -> str:
    """Check model_meta.json against the R3 contract; return run_id."""
    missing = META_REQUIRED_KEYS - set(meta)
    if missing:
        raise ValueError(f"model_meta.json missing keys: {sorted(missing)}")
    if meta["schema_version"] != 1:
        raise ValueError(f"model_meta.json schema_version={meta['schema_version']!r}, expected 1")
    run_id = str(meta["model_version"])
    if not run_id:
        raise ValueError("model_meta.json model_version is empty")

    labels = meta["labels"]
    if not isinstance(labels, list) or not labels or labels[-1] != NO_BIRD_LABEL:
        raise ValueError(f"model_meta.json labels must be N codes ending in {NO_BIRD_LABEL!r}")
    if list(labels) != expected_labels:
        raise ValueError(
            "model_meta.json labels do not match configs/species.yaml; "
            "the bundle was exported for a different album"
        )

    audio = meta["audio"]
    if audio.get("sample_rate") != configs.audio.sample_rate:
        raise ValueError(
            f"model_meta audio.sample_rate={audio.get('sample_rate')!r} != "
            f"configs/audio.yaml {configs.audio.sample_rate}"
        )
    if audio.get("window_samples") != configs.audio.window_samples:
        raise ValueError(
            f"model_meta audio.window_samples={audio.get('window_samples')!r} != "
            f"configs/audio.yaml {configs.audio.window_samples}"
        )

    cal = meta["calibration"]
    temperature = float(cal.get("temperature", 0.0))
    tau = float(cal.get("threshold_tau", -1.0))
    if not temperature > 0:
        raise ValueError("model_meta.json calibration.temperature must be > 0")
    if not 0.0 <= tau <= 1.0:
        raise ValueError(f"model_meta.json calibration.threshold_tau={tau} outside [0, 1]")

    onnx = meta["onnx"]
    if int(onnx.get("size_bytes", -1)) != len(onnx_bytes):
        raise ValueError(
            f"model_meta onnx.size_bytes={onnx.get('size_bytes')} != actual {len(onnx_bytes)}"
        )
    if onnx.get("sha256") != _sha256(onnx_bytes):
        raise ValueError("model_meta onnx.sha256 does not match model.onnx contents")
    if onnx.get("input_name") != "waveform" or onnx.get("output_name") != "logits":
        raise ValueError("model_meta onnx input/output names must be waveform/logits (R3)")
    return run_id


def _validate_golden(golden: dict, run_id: str, labels: list[str], names: set[str]) -> int:
    """Check golden_expected.json; return the number of clips."""
    if golden.get("schema_version") != 1:
        raise ValueError("golden_expected.json schema_version must be 1")
    if golden.get("run_id") != run_id:
        raise ValueError(
            f"golden_expected.json run_id={golden.get('run_id')!r} != model_version {run_id!r}"
        )
    if golden.get("labels") != labels:
        raise ValueError("golden_expected.json labels do not match model_meta.json labels")
    clips = golden.get("clips")
    if not isinstance(clips, list) or not clips:
        raise ValueError("golden_expected.json has no clips")
    for i, clip in enumerate(clips):
        for key in GOLDEN_CLIP_REQUIRED:
            if key not in clip:
                raise ValueError(f"golden clip {i} missing key {key!r}")
        for key in ("file", "file_48k"):
            member = f"golden/{clip[key]}"
            if member not in names:
                raise ValueError(f"golden clip {clip.get('id')!r} references missing {member!r}")
        if len(clip["logits"]) != len(labels):
            raise ValueError(
                f"golden clip {clip.get('id')!r} logits length "
                f"{len(clip['logits'])} != {len(labels)} labels"
            )
    return len(clips)


def _git_ignored(repo_root: Path, rel_path: Path) -> bool | None:
    """True if git ignores rel_path; None when not inside a git work tree."""
    try:
        proc = subprocess.run(
            ["git", "check-ignore", "-q", str(rel_path)],
            cwd=repo_root,
            capture_output=True,
        )
    except OSError:
        return None
    if proc.returncode == 0:
        return True
    if proc.returncode == 1:
        return False
    return None  # not a git repo (128) or other error


def import_run(bundle: Path, repo_root: Path) -> dict:
    """Validate bundle.zip and install the model + golden set into the repo."""
    bundle = Path(bundle)
    repo_root = Path(repo_root)
    if not bundle.is_file():
        raise FileNotFoundError(f"{bundle} not found")
    if not zipfile.is_zipfile(bundle):
        raise ValueError(f"{bundle} is not a zip archive")

    with zipfile.ZipFile(bundle) as zf:
        names = set(zf.namelist())
        for entry in BUNDLE_ENTRIES:
            if entry not in names:
                raise ValueError(f"bundle.zip is missing required entry {entry!r}")

        meta = json.loads(_read_member(zf, "model_meta.json"))
        onnx_bytes = _read_member(zf, "model.onnx")
        configs = load_configs()
        expected_labels = build_labels(configs.species)
        run_id = _validate_meta(meta, onnx_bytes, configs, expected_labels)

        golden = json.loads(_read_member(zf, "golden/golden_expected.json"))
        n_clips = _validate_golden(golden, run_id, meta["labels"], names)

        metrics_bytes = _read_member(zf, "metrics.json")
        json.loads(metrics_bytes)  # must be valid JSON
        confusion_bytes = _read_member(zf, "confusion_matrix.png")
        if not confusion_bytes.startswith(b"\x89PNG"):
            raise ValueError("confusion_matrix.png is not a PNG file")

        golden_members = sorted(n for n in names if n.startswith("golden/") and not n.endswith("/"))

        model_dir = repo_root / "app" / "app" / "src" / "main" / "assets" / "model"
        model_dir.mkdir(parents=True, exist_ok=True)
        results_dir = repo_root / "ml" / "results" / run_id
        results_dir.mkdir(parents=True, exist_ok=True)
        site_dir = repo_root / "site" / "data"
        site_dir.mkdir(parents=True, exist_ok=True)
        evidence_dir = repo_root / "docs" / "evidence"
        evidence_dir.mkdir(parents=True, exist_ok=True)
        golden_dir = repo_root / "golden"
        golden_dir.mkdir(parents=True, exist_ok=True)

        (model_dir / "model.onnx").write_bytes(onnx_bytes)
        (model_dir / "model_meta.json").write_text(
            json.dumps(meta, indent=2) + "\n", encoding="utf-8"
        )
        (results_dir / "metrics.json").write_bytes(metrics_bytes)
        (site_dir / "metrics.json").write_bytes(metrics_bytes)
        (evidence_dir / "golden_expected.json").write_bytes(
            _read_member(zf, "golden/golden_expected.json")
        )
        for member in golden_members:
            dest = golden_dir / Path(member).name
            dest.write_bytes(zf.read(member))

    needs_force = []
    for rel in (
        Path("app/app/src/main/assets/model/model.onnx"),
        Path("app/app/src/main/assets/model/model_meta.json"),
    ):
        ignored = _git_ignored(repo_root, rel)
        if ignored:
            needs_force.append(rel)

    return {
        "run_id": run_id,
        "model_kind": meta["model_kind"],
        "n_labels": len(meta["labels"]),
        "golden_clips": n_clips,
        "onnx_mb": len(onnx_bytes) / 1e6,
        "needs_git_add_f": needs_force,
        "destinations": {
            "model": model_dir,
            "results": results_dir,
            "site_metrics": site_dir / "metrics.json",
            "evidence": evidence_dir / "golden_expected.json",
            "golden": golden_dir,
        },
    }
