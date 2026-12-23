package io.github.PainterB33.trino.data.sync

import io.github.PainterB33.trino.core.Discovery
import io.github.PainterB33.trino.core.ListeningRecord

/**
 * Remote persistence boundary for sync (Firestore behind the scenes).
 * Every method addresses documents under `users/{ownerId}`; the owner
 * id doubles as the path segment and the `ownerId` field inside each
 * document, which the security rules enforce.
 *
 * Uploads are full-document upserts keyed by the row's natural id
 * (`listeningId`, `speciesCode`), so retries are idempotent. Downloads
 * return every document the account owns; merging is the engine's job.
 */
interface CloudStore {
    suspend fun uploadListening(
        ownerId: String,
        record: ListeningRecord,
    )

    suspend fun uploadDiscovery(
        ownerId: String,
        discovery: Discovery,
    )

    suspend fun downloadListenings(ownerId: String): List<ListeningRecord>

    suspend fun downloadDiscoveries(ownerId: String): List<Discovery>
}
