package io.github.PainterB33.trino.ui.album

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.ui.album.AlbumController.AlbumEntry
import io.github.PainterB33.trino.ui.components.ChipAccent
import io.github.PainterB33.trino.ui.components.DemoBanner
import io.github.PainterB33.trino.ui.components.TrinoChip
import io.github.PainterB33.trino.ui.theme.TrinoColors
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors
import java.util.Locale

/** Collection filter applied on top of the search query. */
private enum class AlbumFilter {
    ALL,
    DISCOVERED,
    PENDING,
}

/**
 * Album tab: progress header, name search, discovered/pending filter
 * and the specimen grid. Undiscovered fichas stay locked placeholders —
 * the species name is revealed only after discovery.
 */
@Composable
fun AlbumScreen(
    controller: AlbumController,
    modifier: Modifier = Modifier,
    onSpeciesClick: (String) -> Unit = {},
) {
    val ui by controller.ui.collectAsState()
    val demoMode by controller.demoMode.collectAsState()
    val locale = LocalConfiguration.current.locales[0]
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(AlbumFilter.ALL) }

    val visible =
        ui.entries.filter { entry ->
            matchesFilter(entry, filter) && matchesQuery(entry, query, locale.language)
        }

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .padding(horizontal = TrinoSpacing.md),
        verticalArrangement = Arrangement.spacedBy(TrinoSpacing.md),
    ) {
        if (demoMode) {
            DemoBanner()
        }
        AlbumHeader(discovered = ui.discoveredCount, total = ui.totalCount)
        AlbumControls(
            query = query,
            onQueryChange = { query = it },
            filter = filter,
            onFilterChange = { filter = it },
        )
        AlbumGrid(
            entries = visible,
            localeLanguage = locale.language,
            onSpeciesClick = onSpeciesClick,
        )
    }
}

@Composable
private fun AlbumHeader(
    discovered: Int,
    total: Int,
) {
    val colors = trinoColors
    Column(verticalArrangement = Arrangement.spacedBy(TrinoSpacing.xxs)) {
        Text(
            text = stringResource(R.string.album_title),
            style = MaterialTheme.typography.headlineMedium,
            color = colors.ink,
        )
        Text(
            text = stringResource(R.string.album_progress, discovered, total),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSoft,
        )
    }
}

@Composable
private fun AlbumControls(
    query: String,
    onQueryChange: (String) -> Unit,
    filter: AlbumFilter,
    onFilterChange: (AlbumFilter) -> Unit,
) {
    val colors = trinoColors
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(R.string.album_search_hint)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        shape = MaterialTheme.shapes.medium,
        colors =
            TextFieldDefaults.colors(
                focusedContainerColor = colors.nightRaised,
                unfocusedContainerColor = colors.nightRaised,
                focusedTextColor = colors.paper,
                unfocusedTextColor = colors.paper,
                focusedPlaceholderColor = colors.mist,
                unfocusedPlaceholderColor = colors.mist,
                cursorColor = colors.aqua,
                focusedIndicatorColor = colors.aqua,
                unfocusedIndicatorColor = colors.aqua.copy(alpha = UNFOCUSED_LINE_ALPHA),
            ),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(TrinoSpacing.xs)) {
        AlbumFilter.entries.forEach { option ->
            TrinoChip(
                label = stringResource(option.labelRes()),
                selected = filter == option,
                onClick = { onFilterChange(option) },
                accent = option.accent(colors),
            )
        }
    }
}

/** Accent identity per filter: aqua for all, leaf for discovered, sun for pending. */
private fun AlbumFilter.accent(colors: TrinoColors): ChipAccent? =
    when (this) {
        AlbumFilter.ALL -> ChipAccent(container = colors.aqua, content = colors.night)
        AlbumFilter.DISCOVERED -> null
        AlbumFilter.PENDING -> ChipAccent(container = colors.sun, content = colors.onSun)
    }

@Composable
private fun AlbumGrid(
    entries: List<AlbumEntry>,
    localeLanguage: String,
    onSpeciesClick: (String) -> Unit,
) {
    val colors = trinoColors
    if (entries.isEmpty()) {
        Text(
            text = stringResource(R.string.album_empty_search),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.mist,
            textAlign = TextAlign.Center,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(top = TrinoSpacing.xl),
        )
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = GRID_MIN_CELL),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = TrinoSpacing.lg),
        horizontalArrangement = Arrangement.spacedBy(TrinoSpacing.md),
        verticalArrangement = Arrangement.spacedBy(TrinoSpacing.md),
    ) {
        items(entries, key = { it.code }) { entry ->
            AlbumCard(
                entry = entry,
                displayName = entry.info?.displayName(Locale(localeLanguage)) ?: entry.code,
                onClick =
                    if (entry.discovered) {
                        { onSpeciesClick(entry.code) }
                    } else {
                        null
                    },
            )
        }
    }
}

private fun matchesFilter(
    entry: AlbumEntry,
    filter: AlbumFilter,
): Boolean =
    when (filter) {
        AlbumFilter.ALL -> true
        AlbumFilter.DISCOVERED -> entry.discovered
        AlbumFilter.PENDING -> !entry.discovered
    }

private fun matchesQuery(
    entry: AlbumEntry,
    query: String,
    localeLanguage: String,
): Boolean {
    val info = entry.info
    return when {
        query.isBlank() -> true
        info == null -> entry.code.contains(query, ignoreCase = true)
        else -> {
            val locale = Locale(localeLanguage)
            listOf(
                info.displayName(locale),
                info.nameEn,
                info.nameEs,
                info.scientificName,
                info.code,
            ).any { it.contains(query, ignoreCase = true) }
        }
    }
}

private fun AlbumFilter.labelRes(): Int =
    when (this) {
        AlbumFilter.ALL -> R.string.album_filter_all
        AlbumFilter.DISCOVERED -> R.string.album_filter_discovered
        AlbumFilter.PENDING -> R.string.album_filter_pending
    }

private val GRID_MIN_CELL = 160.dp
private const val UNFOCUSED_LINE_ALPHA = 0.35f
