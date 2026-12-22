"""Fetch candidate species photos from iNaturalist into the app assets.

Fills the empty entries of ml/curated/species_media.yaml and writes
640 px WebP files (<=80 KB) to app/app/src/main/assets/species/photos/.

Only iNaturalist photos licensed CC0 or CC BY are used (the project's
photo rule for iNaturalist). Entries already filled in the YAML are
never overwritten, so manual picks always win. Re-run safely: it only
touches species whose credit fields are still empty.

Requires the project venv (PyYAML + Pillow; Pillow ships with the
train extras via matplotlib). Run from anywhere:

    ml/.venv/Scripts/python ml/scripts/fetch_species_photos.py

A contact sheet of the downloaded photos is written to
ml/curated/photo_review.jpg (local review aid, not committed).
"""

from __future__ import annotations

import io
import json
import sys
import time
import urllib.parse
import urllib.request
from pathlib import Path

import yaml
from PIL import Image

REPO_ROOT = Path(__file__).resolve().parents[2]
NAMES_CSV = REPO_ROOT / "ml" / "curated" / "species_names.csv"
MEDIA_YAML = REPO_ROOT / "ml" / "curated" / "species_media.yaml"
OUT_DIR = REPO_ROOT / "app" / "app" / "src" / "main" / "assets" / "species" / "photos"
REVIEW_SHEET = REPO_ROOT / "ml" / "curated" / "photo_review.jpg"

TARGET_WIDTH = 640
MAX_BYTES = 80 * 1024
INAT_OK_LICENSES = {"cc0", "cc-by"}
INAT_LICENSE_LABELS = {"cc0": "CC0", "cc-by": "CC BY"}
HEADERS = {"User-Agent": "TrinoSpeciesFetcher/1.0 (photo credits pipeline)"}
SLEEP_S = 0.6


def _get_json(url: str, params: dict | None = None, timeout: int = 30) -> dict | list | None:
    if params:
        url = f"{url}?{urllib.parse.urlencode(params)}"
    req = urllib.request.Request(url, headers=HEADERS)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except Exception:
        return None


def _get_bytes(url: str, timeout: int = 30) -> bytes | None:
    req = urllib.request.Request(url, headers=HEADERS)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.read()
    except Exception:
        return None


def resolve_taxon_id(scientific_name: str) -> int | None:
    """Exact scientific-name match in iNaturalist; falls back to the
    first path of slash names (e.g. 'Setophaga aestiva/petechia')."""
    query = scientific_name.split("/")[0].strip()
    data = _get_json("https://api.inaturalist.org/v1/taxa", {"q": query, "rank": "species"})
    results = (data or {}).get("results", [])
    for taxon in results:
        if str(taxon.get("name", "")).lower() == query.lower():
            return int(taxon["id"])
    return int(results[0]["id"]) if results else None


def find_inat_photo(taxon_id: int) -> dict | None:
    """Best CC0/CC-BY photo across research-grade observations first,
    then any verifiable observation."""
    base = {
        "taxon_id": taxon_id,
        "photos": "true",
        "photo_license": "cc-by,cc0",
        "per_page": 10,
        "order_by": "votes",
    }
    for extra in ({"quality_grade": "research"}, {}):
        data = _get_json("https://api.inaturalist.org/v1/observations", {**base, **extra})
        for obs in (data or {}).get("results", []):
            for photo in obs.get("photos", []):
                lic = (photo.get("license_code") or "").lower()
                if lic not in INAT_OK_LICENSES:
                    continue
                raw_url = photo.get("url", "")
                img_url = raw_url.replace("square.", "large.")
                img_bytes = _get_bytes(img_url)
                if not img_bytes:
                    continue
                user = obs.get("user") or {}
                author = (
                    user.get("name") or user.get("login") or "iNaturalist contributor"
                ).strip()
                obs_id = obs.get("id")
                return {
                    "img_bytes": img_bytes,
                    "author": author or "iNaturalist contributor",
                    "license": INAT_LICENSE_LABELS[lic],
                    "url": obs.get("uri")
                    or (f"https://www.inaturalist.org/observations/{obs_id}" if obs_id else ""),
                }
        time.sleep(SLEEP_S)
    return None


def compress_to_webp(img_bytes: bytes, out_path: Path) -> int:
    img = Image.open(io.BytesIO(img_bytes)).convert("RGB")
    if img.width != TARGET_WIDTH:
        new_h = round(img.height * TARGET_WIDTH / img.width)
        img = img.resize((TARGET_WIDTH, new_h), Image.Resampling.LANCZOS)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    for quality in range(85, 15, -5):
        buf = io.BytesIO()
        img.save(buf, format="WEBP", quality=quality, method=6)
        data = buf.getvalue()
        if len(data) <= MAX_BYTES:
            out_path.write_bytes(data)
            return len(data)
    buf = io.BytesIO()
    img.save(buf, format="WEBP", quality=15, method=6)
    data = buf.getvalue()
    out_path.write_bytes(data)
    return len(data)


def _is_filled(entry: dict) -> bool:
    return all(str(entry.get(k) or "").strip() for k in ("author", "license", "url"))


def main() -> int:
    import csv

    with NAMES_CSV.open(encoding="utf-8", newline="") as fh:
        rows = list(csv.DictReader(fh))

    raw = MEDIA_YAML.read_text(encoding="utf-8")
    header = raw.split("photos:", 1)[0]
    data = yaml.safe_load(raw) or {}
    photos_map = data.setdefault("photos", {})

    todo = [row for row in rows if not _is_filled(photos_map.get(row["ebird_code"].strip()) or {})]
    print(f"{len(todo)} species need a photo ({len(rows) - len(todo)} already filled)")

    ok, failed = 0, []
    thumbs = []
    for i, row in enumerate(todo, 1):
        code = row["ebird_code"].strip()
        sci = row["scientific_name"].strip()
        name_en = row["name_en"].strip()
        print(f"[{i}/{len(todo)}] {code} ({sci})...", end=" ", flush=True)

        taxon_id = resolve_taxon_id(sci)
        photo = find_inat_photo(taxon_id) if taxon_id else None
        if not photo:
            print("NOT FOUND")
            failed.append(code)
            time.sleep(SLEEP_S)
            continue

        out_path = OUT_DIR / f"{code}.webp"
        size_b = compress_to_webp(photo["img_bytes"], out_path)
        photos_map[code] = {
            "file": f"photos/{code}.webp",
            "author": photo["author"],
            "license": photo["license"],
            "url": photo["url"],
            "title": f"{name_en} ({sci})",
        }
        thumbs.append((code, name_en, out_path))
        print(f"OK ({size_b / 1024:.0f} KB, {photo['license']})")
        ok += 1
        time.sleep(SLEEP_S)

    MEDIA_YAML.write_text(
        header + yaml.dump({"photos": photos_map}, allow_unicode=True, sort_keys=False),
        encoding="utf-8",
    )

    if thumbs:
        _write_contact_sheet(thumbs)

    print(f"\nDone: {ok} downloaded, {len(failed)} not found: {failed}")
    if failed:
        print("Pick those manually (Wikimedia Commons / iNaturalist).")
    return 0


def _write_contact_sheet(thumbs: list[tuple[str, str, Path]], cols: int = 8) -> None:
    cell_w, cell_h, label_h = 160, 110, 18
    rows = (len(thumbs) + cols - 1) // cols
    sheet = Image.new("RGB", (cols * cell_w, rows * (cell_h + label_h)), "white")
    from PIL import ImageDraw

    draw = ImageDraw.Draw(sheet)
    for i, (code, name_en, path) in enumerate(thumbs):
        x = (i % cols) * cell_w
        y = (i // cols) * (cell_h + label_h)
        try:
            img = Image.open(path).convert("RGB")
            img.thumbnail((cell_w - 4, cell_h - 4))
            sheet.paste(img, (x + 2 + (cell_w - 4 - img.width) // 2, y + 2))
        except Exception:
            pass
        draw.text((x + 4, y + cell_h), f"{code} {name_en[:18]}", fill="black")
    sheet.save(REVIEW_SHEET, quality=88)
    print(f"Contact sheet: {REVIEW_SHEET}")


if __name__ == "__main__":
    sys.exit(main())
