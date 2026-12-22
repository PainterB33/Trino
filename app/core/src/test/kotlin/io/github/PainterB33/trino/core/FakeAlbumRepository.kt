package io.github.PainterB33.trino.core

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.Instant

/** In-memory [AlbumRepository] for unit tests. */
class FakeAlbumRepository : AlbumRepository {
    val listenings = mutableListOf<ListeningRecord>()
    val discoveries = mutableListOf<Discovery>()

    override suspend fun record(
        listening: ListeningRecord,
        discovery: Discovery?,
    ) {
        listenings += listening
        if (discovery != null) discoveries += discovery
    }

    override suspend fun addDiscovery(discovery: Discovery): Boolean {
        val exists =
            discoveries.any { it.ownerId == discovery.ownerId && it.speciesCode == discovery.speciesCode }
        if (exists) return false
        discoveries += discovery
        return true
    }

    override suspend fun existsDiscovery(
        ownerId: String,
        speciesCode: String,
    ): Boolean = discoveries.any { it.ownerId == ownerId && it.speciesCode == speciesCode }

    override fun observeListenings(ownerId: String): Flow<List<ListeningRecord>> =
        MutableStateFlow(listenings.filter { it.ownerId == ownerId })

    override fun observeDiscoveries(ownerId: String): Flow<List<Discovery>> =
        MutableStateFlow(discoveries.filter { it.ownerId == ownerId })

    override suspend fun markListeningDeleted(
        id: String,
        deletedAt: Instant,
    ) {
        val index = listenings.indexOfFirst { it.id == id }
        if (index >= 0) {
            listenings[index] = listenings[index].copy(deleted = true, updatedAt = deletedAt)
        }
    }
}
