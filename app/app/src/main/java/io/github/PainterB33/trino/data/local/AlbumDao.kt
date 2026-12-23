package io.github.PainterB33.trino.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
@Suppress("TooManyFunctions") // one DAO per table; query count is inherent
interface AlbumDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertListening(entity: ListeningEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDiscovery(entity: DiscoveryEntity)

    /**
     * Inserts a discovery only when (ownerId, speciesCode) is free.
     * Returns the row id, or -1 when a discovery already exists.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDiscovery(entity: DiscoveryEntity): Long

    /**
     * Persists a listening and its optional discovery atomically. Must be
     * called before any discovery animation so a force-close cannot lose it.
     */
    @Transaction
    suspend fun record(
        listening: ListeningEntity,
        discovery: DiscoveryEntity?,
    ) {
        upsertListening(listening)
        if (discovery != null) upsertDiscovery(discovery)
    }

    @Query("SELECT EXISTS(SELECT 1 FROM discoveries WHERE ownerId = :ownerId AND speciesCode = :speciesCode)")
    suspend fun existsDiscovery(
        ownerId: String,
        speciesCode: String,
    ): Boolean

    @Query("SELECT * FROM listenings WHERE ownerId = :ownerId ORDER BY timestamp DESC")
    fun observeListenings(ownerId: String): Flow<List<ListeningEntity>>

    @Query("SELECT * FROM discoveries WHERE ownerId = :ownerId ORDER BY discoveredAt DESC")
    fun observeDiscoveries(ownerId: String): Flow<List<DiscoveryEntity>>

    @Query("UPDATE listenings SET deleted = 1, updatedAt = :deletedAt, syncState = 'PENDING' WHERE id = :id")
    suspend fun markListeningDeleted(
        id: String,
        deletedAt: Long,
    )

    // --- Sync support (T4.6): pending rows, remote merge, owner moves ---

    @Query("SELECT * FROM listenings WHERE ownerId = :ownerId AND syncState = 'PENDING'")
    suspend fun pendingListenings(ownerId: String): List<ListeningEntity>

    @Query("SELECT * FROM discoveries WHERE ownerId = :ownerId AND syncState = 'PENDING'")
    suspend fun pendingDiscoveries(ownerId: String): List<DiscoveryEntity>

    @Query("SELECT * FROM listenings WHERE id = :id")
    suspend fun listeningById(id: String): ListeningEntity?

    @Query("SELECT * FROM discoveries WHERE ownerId = :ownerId AND speciesCode = :speciesCode")
    suspend fun discovery(
        ownerId: String,
        speciesCode: String,
    ): DiscoveryEntity?

    @Query("SELECT * FROM discoveries WHERE ownerId = :ownerId")
    suspend fun discoveriesOf(ownerId: String): List<DiscoveryEntity>

    @Query("DELETE FROM discoveries WHERE ownerId = :ownerId AND speciesCode = :speciesCode")
    suspend fun deleteDiscovery(
        ownerId: String,
        speciesCode: String,
    )

    @Query("UPDATE listenings SET syncState = 'SYNCED' WHERE id = :id")
    suspend fun markListeningSynced(id: String)

    @Query("UPDATE discoveries SET syncState = 'SYNCED' WHERE ownerId = :ownerId AND speciesCode = :speciesCode")
    suspend fun markDiscoverySynced(
        ownerId: String,
        speciesCode: String,
    )

    @Query("UPDATE listenings SET ownerId = :toOwnerId WHERE ownerId = :fromOwnerId")
    suspend fun reassignListenings(
        fromOwnerId: String,
        toOwnerId: String,
    )

    @Query("DELETE FROM listenings WHERE ownerId = :ownerId")
    suspend fun deleteListeningsOf(ownerId: String)

    @Query("DELETE FROM discoveries WHERE ownerId = :ownerId")
    suspend fun deleteDiscoveriesOf(ownerId: String)

    /**
     * Moves every `"local"` row to [toOwnerId] on sign-in. Discovery rows
     * merge by (ownerId, speciesCode): the oldest `discoveredAt` wins and
     * the row stays PENDING when either side was pending. Listening ids
     * are globally unique UUIDs, so reassignment cannot collide.
     */
    @Transaction
    suspend fun adoptOwnerData(
        fromOwnerId: String,
        toOwnerId: String,
    ) {
        discoveriesOf(fromOwnerId).forEach { local ->
            val existing = discovery(toOwnerId, local.speciesCode)
            if (existing == null) {
                upsertDiscovery(local.copy(ownerId = toOwnerId))
            } else {
                val keepLocal = local.discoveredAt < existing.discoveredAt
                upsertDiscovery(
                    existing.copy(
                        discoveredAt = minOf(local.discoveredAt, existing.discoveredAt),
                        listeningId = if (keepLocal) local.listeningId else existing.listeningId,
                        updatedAt = maxOf(local.updatedAt, existing.updatedAt),
                        syncState =
                            if (local.syncState == "PENDING" || existing.syncState == "PENDING") {
                                "PENDING"
                            } else {
                                "SYNCED"
                            },
                    ),
                )
            }
            deleteDiscovery(fromOwnerId, local.speciesCode)
        }
        reassignListenings(fromOwnerId, toOwnerId)
    }

    /** Deletes every row of [ownerId]; used on sign-out. */
    @Transaction
    suspend fun deleteOwnerData(ownerId: String) {
        deleteListeningsOf(ownerId)
        deleteDiscoveriesOf(ownerId)
    }
}
