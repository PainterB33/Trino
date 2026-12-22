# Ideas

Extra features or improvements outside the current scope. They are
collected here and implemented only when approved as part of a future
phase.

## Considered and set aside

The features below were designed and partially scoped, then deliberately
left out of the current release: their expected utility did not justify
the implementation and maintenance cost. They are recorded here so the
reasoning is not lost; each entry describes how the feature would have
worked had it been built.

### Listening history with logical delete

A chronological list of every logged inference — species, confidence,
origin (microphone, file or demo), timestamp and, when available,
approximate place — with the ability to delete individual entries.
Deletion would have been logical (`deleted` flag plus `deletedAt`),
never a physical row removal, so a deleted listen could not resurrect a
discovery and a future sync layer could propagate the tombstone. The
storage layer already supports this (`deleted`, `deletedAt`,
`markListeningDeleted` in the repository contract); what was skipped is
the screen itself and its use-case wiring.

### Collection dashboard

Charts inside the history screen showing collection progress
(discovered of total), most-heard species and listens per hour of day,
drawn with custom Compose Canvas charts. The aggregation logic
(`ComputeDashboard` in `:core`) was already implemented and unit-tested;
what was skipped is the visualization layer and the screen that would
host it.

### Approximate listening location (opt-in)

An optional setting to record roughly where each bird was heard: coarse
location permission only (`ACCESS_COARSE_LOCATION`), coordinates
rounded to 2 decimals (~1 km), no reverse geocoding and no network
use. The `lat`/`lon` columns already exist in the local schema and in
the sync contract; what was skipped is the permission flow, the
settings UI and any consumer of the data.

### Why they were set aside

All three share the same trade-off: they add screens, a permission
prompt or privacy surface for information the album already conveys —
the collection itself is the product's core reward. History and
dashboard largely duplicate what the album grid and the species pages
already show, and location adds a sensitive permission for marginal
value. The data model deliberately keeps the `deleted`, `deletedAt`,
`lat` and `lon` fields so a future phase can enable any of these
features without a schema migration.
