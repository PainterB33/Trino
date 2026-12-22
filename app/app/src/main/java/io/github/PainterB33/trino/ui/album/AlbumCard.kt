package io.github.PainterB33.trino.ui.album

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.ui.album.AlbumController.AlbumEntry
import io.github.PainterB33.trino.ui.theme.TrinoColors
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors

/**
 * One album cell: a paper ficha with the species photo on top and the
 * specimen number as a tag. Undiscovered species show a flat panel with
 * a bird glyph and a lock badge — the name stays hidden until the
 * species is discovered.
 */
@Composable
fun AlbumCard(
    entry: AlbumEntry,
    displayName: String,
    modifier: Modifier = Modifier,
) {
    val colors = trinoColors
    // Pending fichas never decode the photo: the slot shows a flat
    // "undiscovered" panel instead, which also saves memory.
    val photo =
        rememberSpeciesPhoto(
            file = if (entry.discovered) entry.info?.photo?.file else null,
        )
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.paper,
    ) {
        Column {
            PhotoArea(entry = entry, photo = photo, colors = colors)
            TextBlock(entry = entry, displayName = displayName)
        }
    }
}

@Composable
private fun PhotoArea(
    entry: AlbumEntry,
    photo: ImageBitmap?,
    colors: TrinoColors,
) {
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .aspectRatio(PHOTO_ASPECT)
                .background(if (entry.discovered) colors.paperShade else colors.mistDeep),
        contentAlignment = Alignment.Center,
    ) {
        if (entry.discovered) {
            DiscoveredPhoto(code = entry.code, photo = photo, colors = colors)
        } else {
            PendingPanel(
                colors = colors,
                lockModifier = Modifier.align(Alignment.TopEnd),
            )
        }
        SpecimenTag(
            number = entry.number,
            modifier = Modifier.align(Alignment.BottomStart),
        )
    }
}

@Composable
private fun DiscoveredPhoto(
    code: String,
    photo: ImageBitmap?,
    colors: TrinoColors,
) {
    if (photo != null) {
        Image(
            bitmap = photo,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        Text(
            text = code.take(CODE_INITIALS).uppercase(),
            style = MaterialTheme.typography.titleMedium,
            color = colors.inkSoft,
        )
    }
}

/** Flat panel for an undiscovered specimen: bird glyph + lock badge. */
@Composable
private fun PendingPanel(
    colors: TrinoColors,
    lockModifier: Modifier = Modifier,
) {
    Icon(
        painter = painterResource(R.drawable.ic_bird),
        contentDescription = null,
        tint = colors.paper,
        modifier = Modifier.size(PENDING_BIRD_SIZE),
    )
    Icon(
        painter = painterResource(R.drawable.ic_lock),
        contentDescription = null,
        tint = colors.paper,
        modifier =
            lockModifier
                .padding(TrinoSpacing.xs)
                .size(LOCK_SIZE),
    )
}

/** Small paper tag pinned to the photo corner with the ficha number. */
@Composable
private fun SpecimenTag(
    number: Int,
    modifier: Modifier = Modifier,
) {
    val colors = trinoColors
    Surface(
        modifier = modifier.padding(TrinoSpacing.xs),
        shape = MaterialTheme.shapes.extraSmall,
        color = colors.paper,
    ) {
        Text(
            text = stringResource(R.string.album_specimen_number, number),
            style = MaterialTheme.typography.labelSmall,
            color = colors.ink,
            modifier = Modifier.padding(horizontal = TrinoSpacing.xs, vertical = TrinoSpacing.xxs),
        )
    }
}

@Composable
private fun TextBlock(
    entry: AlbumEntry,
    displayName: String,
) {
    val colors = trinoColors
    Column(
        modifier = Modifier.padding(TrinoSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(TrinoSpacing.xxs),
    ) {
        if (entry.discovered) {
            Text(
                text = displayName,
                style = MaterialTheme.typography.titleSmall,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            entry.info?.scientificName?.let { scientific ->
                Text(
                    text = scientific,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSoft,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Text(
                text = stringResource(R.string.album_pending),
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkSoft,
            )
        }
    }
}

private const val PHOTO_ASPECT = 1.25f
private const val CODE_INITIALS = 2
private val PENDING_BIRD_SIZE = 56.dp
private val LOCK_SIZE = 16.dp
