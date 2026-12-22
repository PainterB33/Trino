package io.github.PainterB33.trino.data.local

import io.github.PainterB33.trino.core.AlbumRepository
import io.github.PainterB33.trino.core.Discovery
import io.github.PainterB33.trino.core.ListeningRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Instant

/** Room-backed [AlbumRepository] bound to one [TrinoDatabase] instance. */
class RoomAlbumRepository(
    private val database: TrinoDatabase,
) : AlbumRepository {
    private val dao: AlbumDao get() = database.albumDao()

    override suspend fun record(
        listening: ListeningRecord,
        discovery: Discovery?,
    ) {
        dao.record(listening.toEntity(), discovery?.toEntity())
    }

    override suspend fun addDiscovery(discovery: Discovery): Boolean = dao.insertDiscovery(discovery.toEntity()) != -1L

    override suspend fun existsDiscovery(
        ownerId: String,
        speciesCode: String,
    ): Boolean = dao.existsDiscovery(ownerId, speciesCode)

    override fun observeListenings(ownerId: String): Flow<List<ListeningRecord>> =
        dao.observeListenings(ownerId).map { rows -> rows.map { it.toDomain() } }

    override fun observeDiscoveries(ownerId: String): Flow<List<Discovery>> =
        dao.observeDiscoveries(ownerId).map { rows -> rows.map { it.toDomain() } }

    override suspend fun markListeningDeleted(
        id: String,
        deletedAt: Instant,
    ) {
        dao.markListeningDeleted(id, deletedAt.toEpochMilli())
    }
}
