import json

import pytest

from trino_ml.species import (
    build_document,
    load_media_photos,
    load_names,
    load_song_credits,
    photo_license_allowed,
)

CODES = ["aaaaa", "bbbbb"]


def _names() -> dict:
    return {
        "aaaaa": {
            "ebird_code": "aaaaa",
            "scientific_name": "Genus one",
            "name_es": "Nombre uno",
            "name_en": "Name one",
            "source": "test",
        },
        "bbbbb": {
            "ebird_code": "bbbbb",
            "scientific_name": "Genus two",
            "name_es": "Nombre dos",
            "name_en": "Name two",
            "source": "test",
        },
    }


def _photos(license_str: str = "CC BY-SA 4.0") -> dict:
    return {
        code: {
            "file": f"photos/{code}.webp",
            "author": "Photographer",
            "license": license_str,
            "url": "https://example.org/photo",
            "title": "A bird",
        }
        for code in CODES
    }


def _songs() -> dict:
    return {
        code: {
            "code": code,
            "file": f"{code}.ogg",
            "author": "Recorder",
            "license": "CC BY-NC-SA 4.0",
            "url": "https://xeno-canto.org/1",
        }
        for code in CODES
    }


def _assets(tmp_path):
    for code in CODES:
        (tmp_path / "photos").mkdir(exist_ok=True)
        (tmp_path / "photos" / f"{code}.webp").write_bytes(b"x")
        (tmp_path / "samples").mkdir(exist_ok=True)
        (tmp_path / "samples" / f"{code}.ogg").write_bytes(b"x")
    return tmp_path


def test_build_document_happy_path(tmp_path) -> None:
    doc = build_document(CODES, _names(), _photos(), _songs(), assets_dir=_assets(tmp_path))
    assert doc["schema_version"] == 1
    assert doc["n_species"] == 2
    entry = doc["species"][0]
    assert entry["code"] == "aaaaa"
    assert entry["photo"]["file"] == "photos/aaaaa.webp"
    assert entry["sample"]["file"] == "samples/aaaaa.ogg"


def test_missing_name_row_fails() -> None:
    names = _names()
    del names["bbbbb"]
    with pytest.raises(ValueError, match="bbbbb"):
        build_document(CODES, names, _photos(), _songs())


def test_missing_photo_credit_fails() -> None:
    photos = _photos()
    del photos["bbbbb"]
    with pytest.raises(ValueError, match="bbbbb"):
        build_document(CODES, _names(), photos, _songs())


def test_nc_photo_license_fails() -> None:
    photos = _photos(license_str="CC BY-NC 4.0")
    with pytest.raises(ValueError, match="license"):
        build_document(CODES, _names(), photos, _songs())


def test_missing_song_credit_fails() -> None:
    songs = _songs()
    del songs["bbbbb"]
    with pytest.raises(ValueError, match="bbbbb"):
        build_document(CODES, _names(), _photos(), songs)


def test_missing_asset_file_fails(tmp_path) -> None:
    assets = _assets(tmp_path)
    (assets / "samples" / "bbbbb.ogg").unlink()
    with pytest.raises(ValueError, match="bbbbb.ogg"):
        build_document(CODES, _names(), _photos(), _songs(), assets_dir=assets)


@pytest.mark.parametrize(
    ("license_str", "expected"),
    [
        ("CC BY 4.0", True),
        ("CC BY-SA 4.0", True),
        ("CC0 1.0", True),
        ("Public domain", True),
        ("CC BY-NC 4.0", False),
        ("CC BY-ND 4.0", False),
        ("CC BY-NC-SA 4.0", False),
        ("", False),
        (None, False),
    ],
)
def test_photo_license_allowed(license_str, expected) -> None:
    assert photo_license_allowed(license_str) is expected


def test_loaders_read_curated_files(tmp_path) -> None:
    curated = tmp_path / "curated"
    curated.mkdir()
    (curated / "species_names.csv").write_text(
        "ebird_code,scientific_name,name_es,name_en,source\n"
        "aaaaa,Genus one,Nombre uno,Name one,test\n",
        encoding="utf-8",
    )
    (curated / "species_media.yaml").write_text(
        "photos:\n"
        "  aaaaa:\n"
        "    file: photos/aaaaa.webp\n"
        '    author: "P"\n'
        '    license: "CC BY 4.0"\n'
        '    url: "https://example.org/p"\n'
        '    title: "T"\n',
        encoding="utf-8",
    )
    (curated / "samples_credits.csv").write_text(
        "code,file,author,license,url\n"
        'aaaaa,aaaaa.ogg,"R","CC BY-NC-SA 4.0","https://xeno-canto.org/1"\n',
        encoding="utf-8",
    )
    names = load_names(curated / "species_names.csv")
    photos = load_media_photos(curated / "species_media.yaml")
    songs = load_song_credits(curated / "samples_credits.csv")
    doc = build_document(["aaaaa"], names, photos, songs)
    assert doc["n_species"] == 1
    entry = doc["species"][0]
    assert entry["name_es"] == "Nombre uno"
    assert entry["sample"]["license"] == "CC BY-NC-SA 4.0"
    json.dumps(doc, ensure_ascii=False)  # serializable
