package io.github.PainterB33.trino.ui.listen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.core.RecognitionResult
import io.github.PainterB33.trino.core.SpeciesCandidate
import io.github.PainterB33.trino.data.species.SpeciesCatalog
import io.github.PainterB33.trino.ui.album.rememberSpeciesPhoto
import io.github.PainterB33.trino.ui.components.FichaCard
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors
import java.util.Locale
import kotlin.math.roundToInt

private val PHOTO_SIZE = 52.dp
private val STATE_ICON_SIZE = 22.dp
private val STATE_BORDER = 1.dp
private const val PERCENT = 100.0
private const val THUMB_SAMPLE_SIZE = 4

/**
 * Result cards shared by the listen and upload screens: one ficha per
 * candidate (species photo, common name, big confidence) and styled
 * state cards for uncertain / not-a-bird / file-error outcomes.
 */
@Composable
fun RecognitionResultCards(
    result: RecognitionResult,
    catalog: SpeciesCatalog,
    locale: Locale,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(TrinoSpacing.sm),
    ) {
        when (result) {
            is RecognitionResult.Accepted -> {
                Text(
                    text = stringResource(R.string.candidates_header),
                    style = MaterialTheme.typography.labelLarge,
                    color = trinoColors.aqua,
                )
                result.candidates.forEach { candidate ->
                    CandidateCard(candidate, catalog, locale)
                }
            }
            RecognitionResult.Uncertain ->
                StateCard(message = stringResource(R.string.uncertain_message))
            RecognitionResult.NotBird ->
                StateCard(message = stringResource(R.string.not_bird_message))
        }
    }
}

/** One candidate: photo (or bird glyph), common name, big percentage. */
@Composable
private fun CandidateCard(
    candidate: SpeciesCandidate,
    catalog: SpeciesCatalog,
    locale: Locale,
) {
    val colors = trinoColors
    val info = catalog[candidate.speciesCode]
    val name = info?.displayName(locale) ?: candidate.speciesCode
    FichaCard(contentPadding = TrinoSpacing.sm) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TrinoSpacing.sm),
        ) {
            SpeciesThumb(info?.photo?.file)
            Text(
                text = name,
                style = MaterialTheme.typography.titleSmall,
                color = colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text =
                    stringResource(
                        R.string.confidence_format,
                        (candidate.probability * PERCENT).roundToInt(),
                    ),
                style = MaterialTheme.typography.headlineSmall,
                color = colors.leafDeep,
            )
        }
    }
}

@Composable
private fun SpeciesThumb(photoFile: String?) {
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
                modifier = Modifier.size(STATE_ICON_SIZE),
            )
        }
    }
}

/** State card for non-accepted outcomes: clay-bordered night surface. */
@Composable
fun StateCard(
    message: String,
    modifier: Modifier = Modifier,
) {
    val colors = trinoColors
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.nightRaised,
        border = BorderStroke(STATE_BORDER, colors.clayDeep),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TrinoSpacing.sm),
            modifier = Modifier.padding(TrinoSpacing.md),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_bird),
                contentDescription = null,
                tint = colors.clay,
                modifier = Modifier.size(STATE_ICON_SIZE),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.paper,
            )
        }
    }
}
