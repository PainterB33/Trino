# ADR-004 · Room-first sync with idempotent upserts over Firestore

Status: accepted

## Context

Trino keeps the album and the listening log in Room on the device. An
optional cloud account (Firebase Auth) must let the same account
show the same album on a second install, without duplicates, without
losing offline work, and without ever uploading audio. Firestore rules
(`app/firebase/firestore.rules`) already restrict every document to
`users/{uid}/...` with strict field whitelists.

## Decision

**Room stays the source of truth.** The UI never talks to Firestore;
a background sync engine mirrors Room rows both ways.

- **Remote schema** mirrors the local rows:
  `users/{uid}/listenings/{listeningId}` and
  `users/{uid}/discoveries/{speciesCode}`. Timestamps cross the wire as
  Firestore `timestamp`; locally they stay epoch milliseconds. All
  remote writes set `syncState = SYNCED`.
- **Upload** sends every local row with `syncState = PENDING` as a
  full-document `set()` (idempotent by document id) and only then marks
  the row `SYNCED`. A retry can never duplicate a row.
- **Download** fetches both collections and merges per row:
  - Listening: last `updatedAt` wins; remote only replaces local when
    it is strictly newer.
  - Discovery: union — `discoveredAt` keeps the **oldest** date (and
    the `listeningId` that produced it), `updatedAt` keeps the newest.
  - Logical deletes (`deleted = true`) propagate through `updatedAt`
    like any other update; a deleted listening never removes its
    discovery.
- **Owner model.** Rows carry `ownerId`: `"local"` while signed out,
  the Firebase `uid` while signed in. The effective owner also resolves
  to `"local"` in demo mode, so demo data can never sync.
- **Sign-in adoption.** When a session appears, every `"local"` row is
  moved to the `uid` (discoveries merge by `(ownerId, speciesCode)`
  keeping the oldest `discoveredAt`) and a sync is enqueued.
- **Sign-out cleanup.** When the session ends, all rows of that `uid`
  are deleted locally; the device returns to an empty `"local"`
  profile. Remote data is untouched, so signing back in restores it.
- **Scheduling.** WorkManager with a network constraint: a periodic
  request (15 min) plus one-shot requests fired on sign-in and after
  each confirmed discovery. The worker no-ops when signed out or when
  Firebase is not configured.
- **Demo isolation.** Sync only ever opens the real database
  (`trino.db`); `trino_demo.db` is unreachable by construction.

## Consequences

- Two installs converge without duplicates: uploads are idempotent
  upserts and downloads merge deterministically.
- Offline work queues as `PENDING` rows and flushes on the next
  networked worker run; force-closing the app loses nothing because
  rows are written before any UI work.
- The rules stay the security boundary: even a buggy client cannot
  read or write another user's subtree.
- A history UI and dashboard were considered and left out of this
  release, but listening rows still sync so a future history screen
  gets the full log.
