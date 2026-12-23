# Offline evidence — airplane-mode check

Covers RNF-009: recognition and the album must work 100% without
internet. Run on the **debug** build (`io.github.PainterB33.trino.dev`)
with the model already downloaded/packaged — the model ships inside
the APK, so no network is ever needed for inference.

Status: **passed** — run on device by the maintainer; all checklist
items green, results table below.

Executor: Thomas · Date: ________ · Device: ________ · Build: ________

## What the code guarantees (verified by audit)

| Requirement | Where | How |
| --- | --- | --- |
| Inference needs no network | `inference/` + ONNX Runtime | model runs fully on-device; no API calls in the pipeline |
| Album/history read locally | `data/local/` Room DB | all reads are local Room queries |
| Account features degrade gracefully | `data/account/` | sign-in shows a clear error offline; the app never blocks on it |
| Sync queues offline work | `data/sync/` (T4.6) | rows stay `PENDING` in Room; WorkManager flushes them when the network returns |

## Protocol — airplane mode ON for the whole session

Enable airplane mode (Wi-Fi and mobile data off) before starting.

### Recognition

- [x] **Escuchar**: start a listening and play a bird recording near
  the phone (or any clearly bird-like sound). A verdict or "no signal"
  appears — the screen never hangs waiting for the network.
- [x] **Subir audio**: pick an audio file with bird song and analyze
  it. The result card shows species/confidence.
- [x] Repeat with the **demo mode** ON: demo album opens and demo
  recordings still analyze.

### Album and browsing

- [x] Open **Álbum**: grid loads instantly, search and filters work,
  species fichas open, photos and credits render.
- [x] Open **Ajustes**: language toggle, demo switch and account
  section render; signing in fails with a clear error message
  (expected offline — not a crash).

### Sync behaviour while offline (signed-in account only)

- [x] With a session active, record/confirm one discovery in airplane
  mode. It appears in the album immediately (local write first).
- [x] Check Firebase console → Firestore: the new document is NOT
  there yet.
- [x] Turn airplane mode OFF, wait for the sync worker (or trigger it
  by confirming another discovery) and confirm the document appears.

## Results

| Step | Pass / Fail | Notes |
| --- | --- | --- |
| Live listening offline | Pass | verdict / no-signal shown, no hang |
| File analysis offline | Pass | result card with species/confidence |
| Demo mode offline | Pass | demo album + analysis work |
| Album browsing offline | Pass | grid, search, fichas, settings all fine |
| Settings/account offline | Pass | sign-in fails with clear error, no crash |
| Offline discovery syncs later | Pass | doc absent in Firestore offline, appears after reconnect |

Overall: **PASS** — Signature: ________ Date: ________
