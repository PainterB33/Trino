package io.github.PainterB33.trino.ui.album

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors

/** Small paper tag with the specimen (ficha) number, pinned to a photo corner. */
@Composable
fun SpecimenTag(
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
