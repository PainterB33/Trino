"""Generate app/app/src/main/assets/species/species.json.

Merges three curated inputs into the species sheet contract:

- ml/curated/species_names.csv      (code, scientific/ES/EN names, source)
- ml/curated/species_media.yaml    (photo credits per code)
- ml/curated/samples_credits.csv   (sample-song credits per code,
                                    produced by `trino-ml data samples`)

Fails while any album species is missing a credit field or its asset
file is absent, so species.json can never ship with broken references.
"""

import csv
import json
import re
from datetime import UTC, datetime
from pathlib import Path

import yaml

from trino_ml.config import load_configs

REPO_ROOT = Path(__file__).resolve().parents[3]
CURATED_DIR = REPO_ROOT / "ml" / "curated"
ASSETS_SPECIES_DIR = REPO_ROOT / "app" / "app" / "src" / "main" / "assets" / "species"
SPECIES_JSON_PATH = ASSETS_SPECIES_DIR / "species.json"

NAMES_CSV = CURATED_DIR / "species_names.csv"
MEDIA_YAML = CURATED_DIR / "species_media.yaml"
SONGS_CSV = CURATED_DIR / "samples_credits.csv"

SCHEMA_VERSION = 1
_PHOTO_REQUIRED = ("file", "author", "license", "url")
_SONG_REQUIRED = ("file", "author", "license", "url")
_NAME_REQUIRED = ("scientific_name", "name_es", "name_en")

# Photos may only use licenses that allow reuse in an app (no NC, no ND).
_PHOTO_BAD_TOKENS = {"nc", "nd"}


def _tokens(text: str) -> set[str]:
    return set(re.split(r"[/\-_\s.]+", text.lower()))


def photo_license_allowed(license_str: object) -> bool:
    if not isinstance(license_str, str) or not license_str.strip():
        return False
    text = license_str.strip().lower()
    tokens = _tokens(license_str)
    if tokens & _PHOTO_BAD_TOKENS:
        return False
    if "public domain" in text or "publicdomain" in text or "cc0" in text:
        return True
    return "by" in tokens


def load_names(path: Path) -> dict[str, dict[str, str]]:
    with path.open("r", encoding="utf-8", newline="") as fh:
        return {row["ebird_code"]: row for row in csv.DictReader(fh) if row.get("ebird_code")}


def load_media_photos(path: Path) -> dict[str, dict[str, str]]:
    data = yaml.safe_load(path.read_text(encoding="utf-8")) or {}
    photos = data.get("photos") or {}
    return {str(code): dict(entry or {}) for code, entry in photos.items()}


def load_song_credits(path: Path) -> dict[str, dict[str, str]]:
    with path.open("r", encoding="utf-8", newline="") as fh:
        rows = {row["code"]: row for row in csv.DictReader(fh) if row.get("code")}
    return rows


def _missing_fields(entry: dict, required: tuple[str, ...]) -> list[str]:
    return [f for f in required if not str(entry.get(f) or "").strip()]


def build_document(
    codes: list[str],
    names: dict[str, dict[str, str]],
    photos: dict[str, dict[str, str]],
    songs: dict[str, dict[str, str]],
    assets_dir: Path | None = None,
) -> dict:
    """Assemble the species.json payload; raises ValueError listing every
    species with incomplete credits or missing asset files."""
    problems: list[str] = []
    species_entries = []
    checked_files: list[tuple[str, str]] = []

    for code in codes:
        name_row = names.get(code)
        if name_row is None:
            problems.append(f"{code}: no row in species_names.csv")
            continue
        missing = _missing_fields(name_row, _NAME_REQUIRED)
        if missing:
            problems.append(f"{code}: species_names.csv missing {', '.join(missing)}")
            continue

        photo = photos.get(code)
        if photo is None:
            problems.append(f"{code}: no entry in species_media.yaml")
            continue
        photo = dict(photo)
        photo.setdefault("file", f"photos/{code}.webp")
        missing = _missing_fields(photo, _PHOTO_REQUIRED)
        if missing:
            problems.append(f"{code}: photo credit missing {', '.join(missing)}")
            continue
        if not photo_license_allowed(photo["license"]):
            problems.append(
                f"{code}: photo license {photo['license']!r} is not allowed "
                "(needs CC BY / CC BY-SA / CC0 / public domain)"
            )
            continue

        song = songs.get(code)
        if song is None:
            problems.append(f"{code}: no row in samples_credits.csv")
            continue
        missing = _missing_fields(song, _SONG_REQUIRED)
        if missing:
            problems.append(f"{code}: song credit missing {', '.join(missing)}")
            continue
        song_file = f"samples/{code}.ogg"

        if assets_dir is not None:
            for rel in (str(photo["file"]), song_file):
                checked_files.append((code, rel))

        species_entries.append(
            {
                "code": code,
                "scientific_name": name_row["scientific_name"].strip(),
                "name_es": name_row["name_es"].strip(),
                "name_en": name_row["name_en"].strip(),
                "photo": {
                    "file": str(photo["file"]).strip(),
                    "author": str(photo["author"]).strip(),
                    "license": str(photo["license"]).strip(),
                    "url": str(photo["url"]).strip(),
                    "title": str(photo.get("title") or "").strip(),
                },
                "sample": {
                    "file": song_file,
                    "author": str(song["author"]).strip(),
                    "license": str(song["license"]).strip(),
                    "url": str(song["url"]).strip(),
                },
            }
        )

    if problems:
        listing = "\n".join(f"  - {p}" for p in problems)
        raise ValueError(f"species.json cannot be built; {len(problems)} problem(s):\n{listing}")

    if assets_dir is not None:
        missing_files = [
            f"{code}: assets/species/{rel}"
            for code, rel in checked_files
            if not (assets_dir / rel).is_file()
        ]
        if missing_files:
            listing = "\n".join(f"  - {p}" for p in missing_files)
            raise ValueError(
                f"species.json cannot be built; {len(missing_files)} asset file(s) "
                f"missing under assets/species/:\n{listing}"
            )

    return {
        "schema_version": SCHEMA_VERSION,
        "generated_utc": datetime.now(UTC).isoformat(timespec="seconds"),
        "n_species": len(species_entries),
        "species": species_entries,
    }


def run_build_species(repo_root: Path | None = None) -> dict:
    """Load the curated inputs and write species.json into the app assets."""
    root = repo_root or REPO_ROOT
    curated = root / "ml" / "curated"
    assets_dir = root / "app" / "app" / "src" / "main" / "assets" / "species"

    configs = load_configs()
    codes = sorted(configs.species.effective_codes)

    inputs = {
        "species_names.csv": curated / "species_names.csv",
        "species_media.yaml": curated / "species_media.yaml",
        "samples_credits.csv": curated / "samples_credits.csv",
    }
    missing_inputs = [name for name, path in inputs.items() if not path.is_file()]
    if missing_inputs:
        raise FileNotFoundError(
            "missing curated input(s): "
            + ", ".join(missing_inputs)
            + " (samples_credits.csv comes from `trino-ml data samples` / "
            "trino-data/samples/)"
        )

    names = load_names(inputs["species_names.csv"])
    photos = load_media_photos(inputs["species_media.yaml"])
    songs = load_song_credits(inputs["samples_credits.csv"])

    doc = build_document(codes, names, photos, songs, assets_dir=assets_dir)
    out_path = assets_dir / "species.json"
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(doc, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return {"species": doc["n_species"], "out": str(out_path)}
