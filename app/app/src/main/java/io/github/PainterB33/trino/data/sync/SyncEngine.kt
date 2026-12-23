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
 * Room-first synchronization engine (ADR-004). [syncNow] uploads every
 * PENDING row of [ownerId] as an idempotent upsert and then merges the
 * remote collections back into Room:
 *
 * - Listenings: the newest `updatedAt` wins; a remote row only replaces
 *   local data when strictly newer. Logical deletes travel as ordinary
 *   `deleted` updates.
 * - Discoveries: union per species — the oldest `discoveredAt` (and the
 *   `listeningId` that produced it) is kept, `updatedAt` takes the max.
 *
 * Uploads happen before downloads so a pending local edit is never
 * overwritten by a stale remote copy within the same pass.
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
            val uploaded = uploadPending(ownerId)
            val downloaded = downloadRemote(ownerId)
            return SyncReport(
                uploadedListenings = uploaded.first,
                uploadedDiscoveries = uploaded.second,
                downloadedListenings = downloaded.first,
                downloadedDiscoveries = downloaded.second,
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

        private suspend fun downloadRemote(ownerId: String): Pair<Int, Int> {
            var listenings = 0
            var discoveries = 0
            cloudStore.downloadListenings(ownerId).forEach { remote ->
                val local = dao.listeningById(remote.id)?.toDomain()
                if (local == null || remote.updatedAt.isAfter(local.updatedAt)) {
                    dao.upsertListening(
                        remote.copy(ownerId = ownerId).toEntity(),
                    )
                    listenings++
                }
            }
            cloudStore.downloadDiscoveries(ownerId).forEach { remote ->
                val local = dao.discovery(ownerId, remote.speciesCode)?.toDomain()
                val merged = mergeDiscovery(ownerId, local, remote)
                if (local == null || merged != local) {
                    dao.upsertDiscovery(merged.toEntity())
                    discoveries++
                }
            }
            return listenings to discoveries
        }

        /**
         * Union merge for one species: oldest `discoveredAt` wins (with
         * its `listeningId`), newest `updatedAt` wins, and the row is
         * marked SYNCED because it now matches the remote state.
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
                syncState = SyncState.SYNCED,
            )
        }
    }
