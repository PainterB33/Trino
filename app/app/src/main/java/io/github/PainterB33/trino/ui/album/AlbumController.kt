package io.github.PainterB33.trino.ui.album

import io.github.PainterB33.trino.core.AlbumRepository
import io.github.PainterB33.trino.core.AlbumSpec
import io.github.PainterB33.trino.data.account.SessionOwner
import io.github.PainterB33.trino.data.preferences.SettingsStore
import io.github.PainterB33.trino.data.species.SpeciesCatalog
import io.github.PainterB33.trino.data.species.SpeciesInfo
import io.github.PainterB33.trino.inference.ModelMeta
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * State for the album grid: every species in [AlbumSpec] order with its
 * discovery status from the routed repository (real or demo database).
 * Species missing from the catalog still appear, with null info.
 */
@Singleton
class AlbumController
    @Inject
    constructor(
        private val repository: AlbumRepository,
        modelMeta: ModelMeta,
        private val catalog: SpeciesCatalog,
        private val settings: SettingsStore,
        private val sessionOwner: SessionOwner,
    ) {
        /** One grid cell: catalog position + discovery state. */
        data class AlbumEntry(
            val code: String,
            /** 1-based specimen number shown on the ficha. */
            val number: Int,
            val discovered: Boolean,
            val discoveredAt: Instant?,
            val info: SpeciesInfo?,
        )

        data class UiState(
            val entries: List<AlbumEntry> = emptyList(),
            val discoveredCount: Int = 0,
            val totalCount: Int = 0,
        ) {
            val progress: Float
                get() = if (totalCount == 0) 0f else discoveredCount.toFloat() / totalCount
        }

        private val spec: AlbumSpec = modelMeta.albumSpec

        private val _ui = MutableStateFlow(UiState(totalCount = spec.speciesCount))
        val ui: StateFlow<UiState> = _ui.asStateFlow()

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        /** True while the demo database is routed in — the UI must say so. */
        val demoMode: StateFlow<Boolean> =
            settings.demoMode.stateIn(scope, SharingStarted.Eagerly, false)

        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        private fun observeOwnerDiscoveries() =
            sessionOwner.ownerId
                .flatMapLatest { ownerId -> repository.observeDiscoveries(ownerId) }

        init {
            scope.launch {
                observeOwnerDiscoveries().collect { discoveries ->
                    _ui.value =
                        buildState(
                            discoveries.associate { it.speciesCode to it.discoveredAt },
                        )
                }
            }
        }

        private fun buildState(discoveredByCode: Map<String, Instant>): UiState {
            val entries =
                spec.speciesCodes.mapIndexed { index, code ->
                    AlbumEntry(
                        code = code,
                        number = index + 1,
                        discovered = code in discoveredByCode,
                        discoveredAt = discoveredByCode[code],
                        info = catalog[code],
                    )
                }
            return UiState(
                entries = entries,
                discoveredCount = entries.count { it.discovered },
                totalCount = entries.size,
            )
        }
    }
