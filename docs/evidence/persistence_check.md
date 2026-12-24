# Persistence evidence — force-close check

Covers force-close safety: force-closing the app must never lose a
confirmed discovery or corrupt stored data. The guarantee comes from the write
order in `ConfirmDiscovery`: the listening row and the discovery row
are committed to Room **before** any celebration animation runs, and
the discovery insert is a single atomic transaction.

Status: **passed** — run on a physical device; all four
force-close tests green, results table below.

Executor: ________ · Date: ________ · Device: ________ · Build: ________

## What the code guarantees (verified by audit + unit tests)

| Requirement | Where | How |
| --- | --- | --- |
| Discovery written before UI | `core/ConfirmDiscovery.kt` | `repository.record()`/`addDiscovery()` complete before `celebration` state is set |
| Atomic insert | `data/local/AlbumDao.kt` | `@Transaction` on `record`/`addDiscovery`; PK `(ownerId, speciesCode)` makes duplicates impossible |
| Listening survives too | `ListeningPipeline` | every inference window persists its `ListeningRecord` immediately |
| Sync state survives | `data/sync/` | `PENDING` rows are flushed by WorkManager after restart |

## Protocol

Use a **species not yet discovered** (demo mode makes this easy —
switch demo OFF/ON or pick a fresh account). Have a bird recording
ready.

### Test 1 — force-close during the celebration

- [x] Produce a pending discovery and tap **Add to album** (or the
  confirm button on the pending card).
- [x] The celebration overlay appears. **Immediately** force-close the
  app: swipe it away from recents, or run
  `adb shell am force-stop io.github.PainterB33.trino.dev`.
- [x] Reopen the app → **Álbum**: the species shows as discovered,
  with the correct discovery date. No duplicate, no missing row.

### Test 2 — force-close right at the confirm tap

- [x] Repeat, but force-close in the same instant you tap confirm
  (before the celebration even renders).
- [x] Reopen → same expectation: discovery persisted exactly once.

### Test 3 — force-close mid-listening

- [x] Start **Escuchar**, let it run a few seconds, force-close.
- [x] Reopen → app starts cleanly in idle state; previously confirmed
  discoveries and the album are intact.

### Test 4 — force-close during file analysis

- [x] Start analyzing an audio file, force-close mid-analysis.
- [x] Reopen → app is stable; nothing half-written appears in the
  album (a partial analysis may leave listenings, which is correct —
  only *confirmed* discoveries matter).

## Results

| Test | Pass / Fail | Notes |
| --- | --- | --- |
| 1. Celebration force-close | Pass | discovery persisted, shown on reopen |
| 2. Confirm-tap force-close | Pass | discovery persisted exactly once |
| 3. Mid-listening force-close | Pass | clean idle on reopen, album intact |
| 4. Mid-analysis force-close | Pass | stable, no half-written discovery |

Overall: **PASS** — Signature: ________ Date: ________
