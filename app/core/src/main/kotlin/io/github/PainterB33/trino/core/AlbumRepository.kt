package io.github.PainterB33.trino.core

import kotlinx.coroutines.flow.Flow
import java.time.Instant

/** Sync state of a row waiting to be uploaded or already synced. */
enum class SyncState {
    PENDING,
    SYNCED,
}

/**
 * One inference logged locally. Never contains audio; only duration,
 * outcome, species, confidence, model version and optional coarse location.
 */
data class ListeningRecord(
    val id: String,
    val ownerId: String,
    val outcome: ListeningOutcome,
    val speciesCode: String?,
    val confidence: Double?,
    val origin: ListeningOrigin,
    val timestamp: Instant,
    val modelVersion: String,
    val durationMs: Long,
    val lat: Double? = null,
    val lon: Double? = null,
    val deleted: Boolean = false,
    val updatedAt: Instant,
    val syncState: SyncState = SyncState.PENDING,
    /** Wall time the model inference took, in milliseconds. */
    val inferenceMs: Double? = null,
)

/** A species discovered once per owner; the key is (ownerId, speciesCode). */
data class Discovery(
    val ownerId: String,
    val speciesCode: String,
    val discoveredAt: Instant,
    val listeningId: String,
    val updatedAt: Instant,
    val syncState: SyncState = SyncState.PENDING,
)

/**
 * Persistence boundary for the local album. Implementations must write a
 * listening and its optional discovery atomically, and must keep the demo
 * database fully separate from the real one.
 */
interface AlbumRepository {
    /**
     * Persists [listening] and, when non-null, [discovery] in a single
     * transaction. Must be called before any UI animation.
     */
    suspend fun record(
        listening: ListeningRecord,
        discovery: Discovery?,
    )

    /**
     * Persists [discovery] only when no discovery exists yet for
     * (ownerId, speciesCode); a concurrent duplicate loses. Returns
     * true when the row was actually inserted. Used when the user
     * confirms a pending discovery after the listening was recorded.
     */
    suspend fun addDiscovery(discovery: Discovery): Boolean

    suspend fun existsDiscovery(
        ownerId: String,
        speciesCode: String,
    ): Boolean

    fun observeListenings(ownerId: String): Flow<List<ListeningRecord>>

    fun observeDiscoveries(ownerId: String): Flow<List<Discovery>>

    suspend fun markListeningDeleted(
        id: String,
        deletedAt: Instant,
    )
}
