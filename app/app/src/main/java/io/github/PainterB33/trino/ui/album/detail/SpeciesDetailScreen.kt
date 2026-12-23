package io.github.PainterB33.trino.ui.album.detail

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.ui.album.AlbumController
import io.github.PainterB33.trino.ui.album.AlbumController.AlbumEntry
import io.github.PainterB33.trino.ui.album.SpecimenTag
import io.github.PainterB33.trino.ui.album.rememberSpeciesPhoto
import io.github.PainterB33.trino.ui.components.FichaCard
import io.github.PainterB33.trino.ui.components.FichaHeader
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * Species ficha (RF-007): full-bleed photo, ES/EN/scientific names,
 * first-discovery date, the offline sample-song player and photo/song
 * credits. Reached by pushing `album/{code}` from the album grid; only
 * discovered species have a ficha.
 */
@Composable
fun SpeciesDetailScreen(
    albumController: AlbumController,
    speciesCode: String?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui by albumController.ui.collectAsState()
    val locale = LocalConfiguration.current.locales[0]
    val entry = ui.entries.firstOrNull { it.code == speciesCode }

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = TrinoSpacing.md)
                .padding(top = TrinoSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(TrinoSpacing.md),
    ) {
        DetailTopBar(entry = entry, onBack = onBack)
        if (entry == null || !entry.discovered || entry.info == null) {
            Text(
                text = stringResource(R.string.detail_not_discovered),
                style = MaterialTheme.typography.bodyLarge,
                color = trinoColors.mist,
                modifier = Modifier.padding(top = TrinoSpacing.xl),
            )
        } else {
            DetailHero(
                entry = entry,
                contentDescription = entry.info?.displayName(locale),
            )
            NamesCard(entry = entry, locale = locale)
            PlayerCard(info = entry.info)
            CreditsCard(info = entry.info)
        }
    }
}

@Composable
private fun DetailTopBar(
    entry: AlbumEntry?,
    onBack: () -> Unit,
) {
    val colors = trinoColors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TrinoSpacing.xs),
    ) {
        IconButton(onClick = onBack) {
            Icon(
                painter = painterResource(R.drawable.ic_arrow_back),
                contentDescription = stringResource(R.string.detail_back),
                tint = colors.leafDeep,
            )
        }
        if (entry != null) {
            Text(
                text = stringResource(R.string.album_specimen_number, entry.number),
                style = MaterialTheme.typography.labelLarge,
                color = colors.inkSoft,
            )
        }
    }
}

@Composable
private fun DetailHero(
    entry: AlbumEntry,
    contentDescription: String?,
) {
    val colors = trinoColors
    val photo = rememberSpeciesPhoto(entry.info?.photo?.file)
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .aspectRatio(HERO_ASPECT)
                .clip(MaterialTheme.shapes.medium)
                .background(colors.paperShade),
    ) {
        if (photo != null) {
            Image(
                bitmap = photo,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        SpecimenTag(number = entry.number, modifier = Modifier.align(Alignment.BottomStart))
    }
}

@Composable
private fun NamesCard(
    entry: AlbumEntry,
    locale: Locale,
) {
    val info = entry.info ?: return
    FichaCard {
        Column(verticalArrangement = Arrangement.spacedBy(TrinoSpacing.sm)) {
            FichaHeader(
                eyebrow = stringResource(R.string.album_specimen_number, entry.number),
                title = info.displayName(locale),
            )
            NameRow(
                label = stringResource(R.string.detail_scientific_name),
                value = info.scientificName,
                italic = true,
            )
            entry.discoveredAt?.let { discoveredAt ->
                NameRow(
                    label = stringResource(R.string.detail_first_discovered),
                    value = formatDiscoveryDate(discoveredAt, locale),
                )
            }
        }
    }
}

/** Label left / value right row; labels use the clay accent for contrast. */
@Composable
private fun NameRow(
    label: String,
    value: String,
    italic: Boolean = false,
) {
    val colors = trinoColors
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(TrinoSpacing.sm),
    ) {
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = colors.clayDeep,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style =
                if (italic) {
                    MaterialTheme.typography.titleSmall.copy(fontStyle = FontStyle.Italic)
                } else {
                    MaterialTheme.typography.bodyLarge
                },
            color = colors.ink,
            textAlign = TextAlign.End,
            maxLines = MAX_NAME_LINES,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun formatDiscoveryDate(
    instant: java.time.Instant,
    locale: Locale,
): String {
    val formatter =
        DateTimeFormatter
            .ofLocalizedDate(FormatStyle.LONG)
            .withLocale(locale)
    return instant.atZone(ZoneId.systemDefault()).format(formatter)
}

private const val HERO_ASPECT = 1.25f
private const val MAX_NAME_LINES = 2
