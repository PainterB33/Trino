#!/usr/bin/env python3
"""Generates assets/demo_seed.json for the demo-mode database.

Reads the species labels and model version from
app/src/main/assets/model/model_meta.json and writes a deterministic
dataset (fixed RNG seed) with a plausible listening history: a set of
discovered species, accepted listenings clustered around each discovery,
plus uncertain and no-bird windows. All records use origin "DEMO" and
syncState "SYNCED" so the demo album looks like a used, synced account.

Usage: python scripts/generate_demo_seed.py   (from the app/ directory)
"""

import json
import random
import sys
from datetime import UTC, datetime, timedelta
from pathlib import Path

APP_DIR = Path(__file__).resolve().parent.parent / "app"
META_PATH = APP_DIR / "src/main/assets/model/model_meta.json"
OUT_PATH = APP_DIR / "src/main/assets/demo_seed.json"

OWNER_ID = "demo-user"
SEED = 42
N_SPECIES = 12
N_UNCERTAIN = 25
N_NOT_BIRD = 8
HISTORY_DAYS = 14


def iso(dt: datetime) -> str:
    return dt.astimezone(UTC).isoformat().replace("+00:00", "Z")


def main() -> None:
    meta = json.loads(META_PATH.read_text())
    species = [label for label in meta["labels"] if label != "no_bird"]
    model_version = meta["model_version"]

    rng = random.Random(SEED)
    discovered = rng.sample(species, N_SPECIES)

    now = datetime.now(UTC)
    listenings: list[dict] = []
    discoveries: list[dict] = []
    counter = 0

    def add_listening(
        timestamp: datetime,
        outcome: str,
        species_code: str | None,
        confidence: float | None,
    ) -> str:
        nonlocal counter
        counter += 1
        listening_id = f"demo-l-{counter:04d}"
        listenings.append(
            {
                "id": listening_id,
                "ownerId": OWNER_ID,
                "outcome": outcome,
                "speciesCode": species_code,
                "confidence": confidence,
                "origin": "DEMO",
                "timestamp": iso(timestamp),
                "modelVersion": model_version,
                "durationMs": 5000,
                "inferenceMs": round(rng.uniform(30.0, 300.0), 1),
                "lat": None,
                "lon": None,
                "deleted": False,
                "updatedAt": iso(timestamp),
                "syncState": "SYNCED",
            }
        )
        return listening_id

    # Per discovered species: one discovery plus a burst of accepted
    # listenings around it, plus occasional later re-sightings.
    for species_code in discovered:
        discovery_day = now - timedelta(
            days=rng.uniform(0.5, HISTORY_DAYS - 1),
            hours=rng.uniform(0, 23),
        )
        first_id = None
        for i in range(rng.randint(3, 6)):
            ts = discovery_day + timedelta(
                hours=rng.uniform(-2, 30),
                minutes=rng.uniform(0, 59),
            )
            if ts > now:
                ts = now - timedelta(minutes=rng.uniform(1, 120))
            lid = add_listening(
                ts,
                "ACCEPTED",
                species_code,
                round(rng.uniform(0.46, 0.98), 4),
            )
            if first_id is None or ts < listenings_ts(first_id, listenings):
                first_id = lid
        discoveries.append(
            {
                "ownerId": OWNER_ID,
                "speciesCode": species_code,
                "discoveredAt": iso(discovery_day),
                "listeningId": first_id or listenings[-1]["id"],
                "updatedAt": iso(discovery_day),
                "syncState": "SYNCED",
            }
        )

    # Later re-sightings of already-discovered species.
    for _ in range(15):
        ts = now - timedelta(
            days=rng.uniform(0, HISTORY_DAYS), hours=rng.uniform(0, 23)
        )
        add_listening(
            ts,
            "ACCEPTED",
            rng.choice(discovered),
            round(rng.uniform(0.46, 0.98), 4),
        )

    # Uncertain and no-bird windows scattered through the history.
    for _ in range(N_UNCERTAIN):
        ts = now - timedelta(
            days=rng.uniform(0, HISTORY_DAYS), hours=rng.uniform(0, 23)
        )
        add_listening(ts, "UNCERTAIN", None, None)
    for _ in range(N_NOT_BIRD):
        ts = now - timedelta(
            days=rng.uniform(0, HISTORY_DAYS), hours=rng.uniform(0, 23)
        )
        add_listening(ts, "NOT_BIRD", None, None)

    listenings.sort(key=lambda row: row["timestamp"])
    discoveries.sort(key=lambda row: row["discoveredAt"])

    OUT_PATH.write_text(
        json.dumps(
            {"version": 1, "listenings": listenings, "discoveries": discoveries},
            indent=2,
        )
        + "\n"
    )
    print(
        f"wrote {OUT_PATH} "
        f"({len(listenings)} listenings, {len(discoveries)} discoveries)"
    )


def listenings_ts(listening_id: str, listenings: list[dict]) -> datetime:
    for row in listenings:
        if row["id"] == listening_id:
            return datetime.fromisoformat(row["timestamp"])
    return datetime.min.replace(tzinfo=UTC)


if __name__ == "__main__":
    sys.exit(main())
