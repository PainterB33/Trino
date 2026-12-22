package io.github.PainterB33.trino.ui.listen

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.ui.album.AlbumController
import io.github.PainterB33.trino.ui.album.rememberSpeciesPhoto
import io.github.PainterB33.trino.ui.components.FichaCard
import io.github.PainterB33.trino.ui.components.FichaHeader
import io.github.PainterB33.trino.ui.components.TrinoButton
import io.github.PainterB33.trino.ui.components.TrinoButtonVariant
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors
import java.util.Locale

private val PHOTO_SIZE = 64.dp
private val THUMB_ICON_SIZE = 26.dp
private const val THUMB_SAMPLE_SIZE = 4

/**
 * Confirmation card shown when the model accepts a species that is
 * not in the album yet: the listening is already recorded, and only
 * tapping «Add to album» writes the discovery — a false positive
 * never fills the collection silently.
 */
@Composable
fun DiscoveryConfirmCard(
    entry: AlbumController.AlbumEntry,
    locale: Locale,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val name = entry.info?.displayName(locale) ?: entry.code
    FichaCard(modifier = modifier, contentPadding = TrinoSpacing.md) {
        Column(verticalArrangement = Arrangement.spacedBy(TrinoSpacing.sm)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TrinoSpacing.sm),
            ) {
                DiscoveryThumb(entry.info?.photo?.file)
                Column(Modifier.weight(1f)) {
                    FichaHeader(
                        eyebrow = stringResource(R.string.discovery_pending_eyebrow),
                        title = name,
                        meta = stringResource(R.string.album_specimen_number, entry.number),
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(TrinoSpacing.sm),
                modifier = Modifier.fillMaxWidth(),
            ) {
                TrinoButton(
                    text = stringResource(R.string.discovery_confirm),
                    onClick = onConfirm,
                    modifier = Modifier.weight(1f),
                )
                TrinoButton(
                    text = stringResource(R.string.discovery_not_now),
                    onClick = onDismiss,
                    variant = TrinoButtonVariant.GHOST,
                )
            }
        }
    }
}

@Composable
private fun DiscoveryThumb(photoFile: String?) {
    val colors = trinoColors
    val photo = rememberSpeciesPhoto(photoFile, sampleSize = THUMB_SAMPLE_SIZE)
    Box(
        modifier =
            Modifier
                .size(PHOTO_SIZE)
                .clip(RoundedCornerShape(TrinoSpacing.xs)),
        contentAlignment = Alignment.Center,
    ) {
        if (photo != null) {
            Image(
                bitmap = photo,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(PHOTO_SIZE),
            )
        } else {
            Icon(
                painter = painterResource(R.drawable.ic_bird),
                contentDescription = null,
                tint = colors.inkSoft,
                modifier = Modifier.size(THUMB_ICON_SIZE),
            )
        }
    }
}
