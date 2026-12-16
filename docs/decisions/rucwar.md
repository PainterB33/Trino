# `rucwar` vs `rucwar1` decision (T0.6)

Consulted on: 2026-12-16.

## The question

The BirdSet NES metadata contains two nearly identical eBird codes,
`rucwar` and `rucwar1`. If they were the same species (e.g. an old code and
a current one, or a species and a subspecies group), training them
separately would confuse the model and the album would show a duplicated
card.

## Evidence

The eBird taxonomy lists them as **two different species**:

| Code | Common name | Scientific name | Genus |
| --- | --- | --- | --- |
| `rucwar` | Rufous-capped Warbler | *Basileuterus rufifrons* | Basileuterus |
| `rucwar1` | Russet-crowned Warbler | *Myiothlypis coronata* | Myiothlypis |

- eBird species pages (blocked for automated fetch, indexed content):
  - https://ebird.org/species/rucwar — "Rufous-capped Warbler
    *Basileuterus rufifrons*"
  - https://ebird.org/species/rucwar1 — "Russet-crowned Warbler
    *Myiothlypis coronata*"
- eBird taxonomy export (species.csv, Zenodo record 7525349, mirror of the
  eBird/Clements list): both codes appear as separate species entries:
  `rucwar,Basileuterus rufifrons,Rufous-capped Warbler` and
  `rucwar1,Myiothlypis coronata,Russet-crowned Warbler`.
- Birds of the World confirms *Myiothlypis coronata* (Russet-crowned
  Warbler, 8 subspecies) as a distinct species; it was formerly placed in
  *Basileuterus* and once considered partly conspecific with other
  warblers, but is currently a separate species in a different genus.
- The digit in `rucwar1` is only an eBird disambiguation suffix (the base
  code `rucwar` was already taken), not a subspecies or group code.

Counts in `species_counts.csv` (after T0.5 filters):
`rucwar` 135 recordings / 31 authors; `rucwar1` 174 recordings / 68 authors.

## Options

- **Merge under one code**: not applicable — they are different species.
  Would produce 309 recordings under a single wrong label and lose a real
  species from the album (N = 60).
- **Keep both**: the model learns two visually/acoustically distinct
  warblers (different genera, different ranges — *B. rufifrons* is
  Mexico–Central America, *M. coronata* is Andean South America). The
  album gets two correct cards.

## Recommendation

**Keep both.** No merge rule is needed; `merge` in `species.yaml` stays
empty and N = 61 after the `yebela1` exclusion (not 62, and not 60).

## Decision

**Thomas decided: keep both** (2026-12-16). `merge` stays empty in
`species.yaml`; the album keeps `rucwar` and `rucwar1` as separate species.
Final N = 61 (the original 62 minus `yebela1`).
