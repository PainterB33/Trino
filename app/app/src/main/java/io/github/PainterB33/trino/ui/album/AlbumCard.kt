package io.github.PainterB33.trino.ui.album

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.ui.album.AlbumController.AlbumEntry
import io.github.PainterB33.trino.ui.theme.TrinoColors
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors

/**
 * One album cell: a paper ficha with the species photo on top and the
 * specimen number as a tag. Undiscovered species show a dark grayscale
 * silhouette and only their catalog number — the name stays hidden
 * until the species is discovered.
 */
@Composable
fun AlbumCard(
    entry: AlbumEntry,
    displayName: String,
    modifier: Modifier = Modifier,
) {
    val colors = trinoColors
    val photo =
        rememberSpeciesPhoto(
            file = entry.info?.photo?.file,
            sampleSize = if (entry.discovered) 1 else SILHOUETTE_SAMPLE_SIZE,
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
                .background(colors.paperShade),
        contentAlignment = Alignment.Center,
    ) {
        if (photo != null) {
            Image(
                bitmap = photo,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter =
                    if (entry.discovered) {
                        null
                    } else {
                        ColorFilter.colorMatrix(silhouetteMatrix())
                    },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Text(
                text = entry.code.take(CODE_INITIALS).uppercase(),
                style = MaterialTheme.typography.titleMedium,
                color = colors.inkSoft,
            )
        }
        SpecimenTag(
            number = entry.number,
            modifier = Modifier.align(Alignment.BottomStart),
        )
    }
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

/** Dark grayscale matrix used for the undiscovered silhouette. */
private fun silhouetteMatrix(): ColorMatrix =
    ColorMatrix(
        floatArrayOf(
            SILHOUETTE_GRAY_R,
            0f,
            0f,
            0f,
            SILHOUETTE_DARK,
            0f,
            SILHOUETTE_GRAY_G,
            0f,
            0f,
            SILHOUETTE_DARK,
            0f,
            0f,
            SILHOUETTE_GRAY_B,
            0f,
            SILHOUETTE_DARK,
            0f,
            0f,
            0f,
            1f,
            0f,
        ),
    )

private const val PHOTO_ASPECT = 1.25f
private const val SILHOUETTE_SAMPLE_SIZE = 2
private const val SILHOUETTE_DARK = -40f
private const val SILHOUETTE_LEVEL = 0.45f
private const val SILHOUETTE_GRAY_R = 0.299f * SILHOUETTE_LEVEL
private const val SILHOUETTE_GRAY_G = 0.587f * SILHOUETTE_LEVEL
private const val SILHOUETTE_GRAY_B = 0.114f * SILHOUETTE_LEVEL
private const val CODE_INITIALS = 2
