package io.github.PainterB33.trino.data

import io.github.PainterB33.trino.core.AlbumRepository
import io.github.PainterB33.trino.core.Discovery
import io.github.PainterB33.trino.core.ListeningRecord
import io.github.PainterB33.trino.data.preferences.SettingsStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Single [AlbumRepository] seen by the UI. Routes every call to the real
 * database or to the demo database depending on the demo-mode preference,
 * so demo data can never leak into real album data and vice versa.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class RoutedAlbumRepository
    @Inject
    constructor(
        private val real: AlbumRepository,
        private val demo: AlbumRepository,
        private val settings: SettingsStore,
    ) : AlbumRepository {
        private suspend fun <T> route(block: suspend (AlbumRepository) -> T): T =
            block(if (settings.demoMode.first()) demo else real)

        override suspend fun record(
            listening: ListeningRecord,
            discovery: Discovery?,
        ) = route { it.record(listening, discovery) }

        override suspend fun addDiscovery(discovery: Discovery): Boolean = route { it.addDiscovery(discovery) }

        override suspend fun existsDiscovery(
            ownerId: String,
            speciesCode: String,
        ): Boolean = route { it.existsDiscovery(ownerId, speciesCode) }

        override fun observeListenings(ownerId: String): Flow<List<ListeningRecord>> =
            settings.demoMode.flatMapLatest { demoMode ->
                if (demoMode) demo.observeListenings(ownerId) else real.observeListenings(ownerId)
            }

        override fun observeDiscoveries(ownerId: String): Flow<List<Discovery>> =
            settings.demoMode.flatMapLatest { demoMode ->
                if (demoMode) demo.observeDiscoveries(ownerId) else real.observeDiscoveries(ownerId)
            }

        override suspend fun markListeningDeleted(
            id: String,
            deletedAt: Instant,
        ) = route { it.markListeningDeleted(id, deletedAt) }
    }
