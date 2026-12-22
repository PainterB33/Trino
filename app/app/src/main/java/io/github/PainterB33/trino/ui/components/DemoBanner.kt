package io.github.PainterB33.trino.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors

/**
 * Persistent «example data» marker shown while demo mode routes the
 * album to `trino_demo.db`, so seeded content is never mistaken for
 * the user's real collection.
 */
@Composable
fun DemoBanner(modifier: Modifier = Modifier) {
    val colors = trinoColors
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = colors.nightRaised,
        border = BorderStroke(1.dp, colors.sun),
    ) {
        Text(
            text = stringResource(R.string.demo_banner),
            style = MaterialTheme.typography.labelLarge,
            color = colors.sun,
            modifier = Modifier.padding(horizontal = TrinoSpacing.md, vertical = TrinoSpacing.xs),
        )
    }
}
