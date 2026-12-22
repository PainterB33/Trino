package io.github.PainterB33.trino.ui.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.ui.components.ConfidenceBar
import io.github.PainterB33.trino.ui.components.FichaCard
import io.github.PainterB33.trino.ui.components.FichaHeader
import io.github.PainterB33.trino.ui.components.TrinoButton
import io.github.PainterB33.trino.ui.components.TrinoButtonVariant
import io.github.PainterB33.trino.ui.components.TrinoChip
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors

@Composable
internal fun ShapeSample(
    color: Color,
    shape: RoundedCornerShape,
) {
    Box(
        modifier =
            Modifier
                .size(SHAPE_SAMPLE_SIZE)
                .clip(shape)
                .background(color),
    )
}

@Composable
internal fun ComponentLabel(text: String) {
    val colors = trinoColors
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = colors.mist,
        modifier = Modifier.padding(top = TrinoSpacing.md),
    )
}

@Composable
internal fun ButtonsShowcase() {
    ComponentLabel(stringResource(R.string.catalog_buttons))
    Row(horizontalArrangement = Arrangement.spacedBy(TrinoSpacing.sm)) {
        TrinoButton(
            text = stringResource(R.string.catalog_button_primary),
            onClick = {},
        )
        TrinoButton(
            text = stringResource(R.string.catalog_button_secondary),
            onClick = {},
            variant = TrinoButtonVariant.SECONDARY,
        )
        TrinoButton(
            text = stringResource(R.string.catalog_button_ghost),
            onClick = {},
            variant = TrinoButtonVariant.GHOST,
        )
    }
    TrinoButton(
        text = stringResource(R.string.catalog_button_disabled),
        onClick = {},
        enabled = false,
    )
}

@Composable
internal fun ChipsShowcase() {
    ComponentLabel(stringResource(R.string.catalog_chips))
    var selectedChip by remember { mutableStateOf(0) }
    Row(horizontalArrangement = Arrangement.spacedBy(TrinoSpacing.sm)) {
        listOf(
            R.string.catalog_chip_all,
            R.string.catalog_chip_discovered,
            R.string.catalog_chip_pending,
        ).forEachIndexed { index, labelRes ->
            TrinoChip(
                label = stringResource(labelRes),
                selected = selectedChip == index,
                onClick = { selectedChip = index },
            )
        }
    }
}

@Composable
internal fun ConfidenceShowcase() {
    ComponentLabel(stringResource(R.string.catalog_confidence))
    ConfidenceBar(confidence = CONFIDENCE_LOW, label = "Troglodytes aedon")
    ConfidenceBar(confidence = CONFIDENCE_MID, label = "Setophaga aestiva")
    ConfidenceBar(confidence = CONFIDENCE_HIGH, label = "Melanerpes formicivorus")
}

@Composable
internal fun FichaShowcase() {
    ComponentLabel(stringResource(R.string.catalog_ficha))
    val colors = trinoColors
    FichaCard {
        FichaHeader(
            eyebrow = stringResource(R.string.catalog_eyebrow),
            title = "Northern House Wren",
            meta = "Troglodytes aedon · Chochín criollo norteño",
        )
        Text(
            text = stringResource(R.string.catalog_ficha_body),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSoft,
            modifier = Modifier.padding(top = TrinoSpacing.sm),
        )
    }
}

@Composable
internal fun ColorSwatchRow(
    name: String,
    color: Color,
    hex: String,
) {
    val colors = trinoColors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TrinoSpacing.sm),
    ) {
        Box(
            modifier =
                Modifier
                    .size(SWATCH_SIZE)
                    .clip(RoundedCornerShape(SWATCH_CORNER))
                    .background(color)
                    .border(1.dp, colors.nightLine, RoundedCornerShape(SWATCH_CORNER)),
        )
        Text(
            text = name,
            style = MaterialTheme.typography.bodySmall,
            color = colors.paper,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = hex,
            style = MaterialTheme.typography.bodySmall,
            color = colors.mist,
        )
    }
}

@Composable
internal fun TypeSample(
    label: String,
    text: String,
    style: TextStyle,
    color: Color,
) {
    val colors = trinoColors
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.mist,
        )
        Text(text = text, style = style, color = color)
    }
}

private const val CONFIDENCE_LOW = 0.35f
private const val CONFIDENCE_MID = 0.72f
private const val CONFIDENCE_HIGH = 0.95f
private val SHAPE_SAMPLE_SIZE = 56.dp
private val SWATCH_SIZE = 28.dp
private val SWATCH_CORNER = 6.dp
