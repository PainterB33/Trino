package io.github.PainterB33.trino.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface AlbumDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertListening(entity: ListeningEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDiscovery(entity: DiscoveryEntity)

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

    @Query("UPDATE listenings SET deleted = 1, updatedAt = :deletedAt WHERE id = :id")
    suspend fun markListeningDeleted(
        id: String,
        deletedAt: Long,
    )
}
