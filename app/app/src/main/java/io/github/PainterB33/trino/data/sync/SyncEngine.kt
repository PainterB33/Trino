package io.github.PainterB33.trino.data.sync

import io.github.PainterB33.trino.core.Discovery
import io.github.PainterB33.trino.core.SyncState
import io.github.PainterB33.trino.data.local.AlbumDao
import io.github.PainterB33.trino.data.local.TrinoDatabase
import io.github.PainterB33.trino.data.local.toDomain
import io.github.PainterB33.trino.data.local.toEntity
import io.github.PainterB33.trino.di.RealDatabase
import javax.inject.Inject
import javax.inject.Singleton

/** Counters of one sync pass, for logging and tests. */
data class SyncReport(
    val uploadedListenings: Int = 0,
    val uploadedDiscoveries: Int = 0,
    val downloadedListenings: Int = 0,
    val downloadedDiscoveries: Int = 0,
)

/**
 * Room-first synchronization engine (ADR-004). [syncNow] runs three
 * steps in a deliberate order:
 *
 * 1. Remote discoveries merge into Room FIRST. The union keeps the
 *    oldest `discoveredAt`, so a local PENDING discovery is corrected
 *    to the union value before it is uploaded — the security rules
 *    reject a `discoveredAt` newer than the remote one, and uploading
 *    first would poison every later sync.
 * 2. Every PENDING row of [ownerId] uploads as an idempotent
 *    full-document upsert and is then marked SYNCED.
 * 3. Remote listenings merge last: the newest `updatedAt` wins and a
 *    remote row only replaces local data when strictly newer. Logical
 *    deletes travel as ordinary `deleted` updates.
 */
@Singleton
class SyncEngine
    @Inject
    constructor(
        @RealDatabase private val database: TrinoDatabase,
        private val cloudStore: CloudStore,
    ) {
        private val dao: AlbumDao get() = database.albumDao()

        suspend fun syncNow(ownerId: String): SyncReport {
            val mergedDiscoveries = mergeRemoteDiscoveries(ownerId)
            val uploaded = uploadPending(ownerId)
            val downloadedListenings = mergeRemoteListenings(ownerId)
            return SyncReport(
                uploadedListenings = uploaded.first,
                uploadedDiscoveries = uploaded.second,
                downloadedListenings = downloadedListenings,
                downloadedDiscoveries = mergedDiscoveries,
            )
        }

        private suspend fun uploadPending(ownerId: String): Pair<Int, Int> {
            var listenings = 0
            var discoveries = 0
            dao.pendingListenings(ownerId).forEach { row ->
                cloudStore.uploadListening(ownerId, row.toDomain())
                dao.markListeningSynced(row.id)
                listenings++
            }
            dao.pendingDiscoveries(ownerId).forEach { row ->
                cloudStore.uploadDiscovery(ownerId, row.toDomain())
                dao.markDiscoverySynced(ownerId, row.speciesCode)
                discoveries++
            }
            return listenings to discoveries
        }

        private suspend fun mergeRemoteDiscoveries(ownerId: String): Int {
            var merged = 0
            cloudStore.downloadDiscoveries(ownerId).forEach { remote ->
                val local = dao.discovery(ownerId, remote.speciesCode)?.toDomain()
                val union = mergeDiscovery(ownerId, local, remote)
                if (local == null || union != local) {
                    dao.upsertDiscovery(union.toEntity())
                    merged++
                }
            }
            return merged
        }

        private suspend fun mergeRemoteListenings(ownerId: String): Int {
            var merged = 0
            cloudStore.downloadListenings(ownerId).forEach { remote ->
                val local = dao.listeningById(remote.id)?.toDomain()
                if (local == null || remote.updatedAt.isAfter(local.updatedAt)) {
                    dao.upsertListening(
                        remote.copy(ownerId = ownerId).toEntity(),
                    )
                    merged++
                }
            }
            return merged
        }

        /**
         * Union merge for one species: oldest `discoveredAt` wins (with
         * its `listeningId`), newest `updatedAt` wins. The result stays
         * PENDING when the local row was pending so the corrected union
         * is what gets uploaded next; otherwise it is SYNCED.
         */
        private fun mergeDiscovery(
            ownerId: String,
            local: Discovery?,
            remote: Discovery,
        ): Discovery {
            if (local == null) return remote.copy(ownerId = ownerId)
            val remoteIsOlder =
                !remote.discoveredAt.isAfter(local.discoveredAt)
            return Discovery(
                ownerId = ownerId,
                speciesCode = remote.speciesCode,
                discoveredAt = minOf(local.discoveredAt, remote.discoveredAt),
                listeningId =
                    if (remoteIsOlder) remote.listeningId else local.listeningId,
                updatedAt = maxOf(local.updatedAt, remote.updatedAt),
                syncState =
                    if (local.syncState == SyncState.PENDING) {
                        SyncState.PENDING
                    } else {
                        SyncState.SYNCED
                    },
            )
        }
    }
