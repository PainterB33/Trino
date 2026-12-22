package io.github.PainterB33.trino.ui.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.ui.theme.ErrorSoft
import io.github.PainterB33.trino.ui.theme.TrinoColors
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors

/**
 * Debug-only catalog of the design system: palette, type scale, spacing,
 * shapes and the base components on the night field-notebook theme.
 */
@Composable
fun DesignCatalogScreen(modifier: Modifier = Modifier) {
    val colors = trinoColors
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(colors.night)
                .verticalScroll(rememberScrollState())
                .padding(TrinoSpacing.md),
        verticalArrangement = Arrangement.spacedBy(TrinoSpacing.lg),
    ) {
        Text(
            text = stringResource(R.string.catalog_title),
            style = MaterialTheme.typography.displaySmall,
            color = colors.paper,
        )
        Text(
            text = stringResource(R.string.catalog_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.mist,
        )
        ColorTokensSection()
        TypographySection()
        SpacingShapesSection()
        ComponentsSection()
    }
}

@Composable
private fun CatalogSection(
    title: String,
    content: @Composable () -> Unit,
) {
    val colors = trinoColors
    Column(verticalArrangement = Arrangement.spacedBy(TrinoSpacing.sm)) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = colors.sun,
        )
        content()
    }
}

@Composable
private fun ColorTokensSection() {
    CatalogSection(stringResource(R.string.catalog_colors)) {
        val colors = trinoColors
        Column(verticalArrangement = Arrangement.spacedBy(TrinoSpacing.xs)) {
            ColorSwatchRow("night", colors.night, NIGHT_HEX)
            ColorSwatchRow("nightRaised", colors.nightRaised, NIGHT_RAISED_HEX)
            ColorSwatchRow("nightLine", colors.nightLine, NIGHT_LINE_HEX)
            ColorSwatchRow("paper", colors.paper, PAPER_HEX)
            ColorSwatchRow("paperShade", colors.paperShade, PAPER_SHADE_HEX)
            ColorSwatchRow("paperLine", colors.paperLine, PAPER_LINE_HEX)
            ColorSwatchRow("ink", colors.ink, INK_HEX)
            ColorSwatchRow("inkSoft", colors.inkSoft, INK_SOFT_HEX)
            ColorSwatchRow("mist", colors.mist, MIST_HEX)
            ColorSwatchRow("mistDeep", colors.mistDeep, MIST_DEEP_HEX)
            ColorSwatchRow("leaf", colors.leaf, LEAF_HEX)
            ColorSwatchRow("leafDeep", colors.leafDeep, LEAF_DEEP_HEX)
            ColorSwatchRow("onLeaf", colors.onLeaf, ON_LEAF_HEX)
            ColorSwatchRow("sun", colors.sun, SUN_HEX)
            ColorSwatchRow("sunDeep", colors.sunDeep, SUN_DEEP_HEX)
            ColorSwatchRow("onSun", colors.onSun, ON_SUN_HEX)
            ColorSwatchRow("aqua", colors.aqua, AQUA_HEX)
            ColorSwatchRow("clay", colors.clay, CLAY_HEX)
            ColorSwatchRow("clayDeep", colors.clayDeep, CLAY_DEEP_HEX)
            ColorSwatchRow("errorSoft", ErrorSoft, ERROR_SOFT_HEX)
        }
    }
}

@Composable
private fun TypographySection() {
    CatalogSection(stringResource(R.string.catalog_typography)) {
        val colors = trinoColors
        Column(verticalArrangement = Arrangement.spacedBy(TrinoSpacing.sm)) {
            TypeSample(
                "displaySmall · Marcellus",
                "Field notes",
                MaterialTheme.typography.displaySmall,
                colors.paper,
            )
            TypeSample(
                "headlineSmall · Marcellus",
                "Melanerpes formicivorus",
                MaterialTheme.typography.headlineSmall,
                colors.paper,
            )
            TypeSample(
                "titleMedium · Marcellus",
                "Acorn Woodpecker",
                MaterialTheme.typography.titleMedium,
                colors.paper,
            )
            TypeSample(
                "bodyLarge · Lato",
                "Play a bird song near the phone and Trino names it.",
                MaterialTheme.typography.bodyLarge,
                colors.paper,
            )
            TypeSample(
                "labelSmall · Lato",
                "SPECIMEN Nº 042",
                MaterialTheme.typography.labelSmall,
                colors.mist,
            )
        }
    }
}

@Composable
private fun SpacingShapesSection() {
    CatalogSection(stringResource(R.string.catalog_spacing_shapes)) {
        val colors = trinoColors
        Column(verticalArrangement = Arrangement.spacedBy(TrinoSpacing.xs)) {
            SpacingBars(colors)
            ShapeRow(colors)
        }
    }
}

@Composable
private fun SpacingBars(colors: TrinoColors) {
    listOf(
        TrinoSpacing.xxs to "xxs",
        TrinoSpacing.xs to "xs",
        TrinoSpacing.sm to "sm",
        TrinoSpacing.md to "md",
        TrinoSpacing.lg to "lg",
        TrinoSpacing.xl to "xl",
        TrinoSpacing.xxl to "xxl",
    ).forEach { (spacing, name) ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TrinoSpacing.sm),
        ) {
            Box(
                modifier =
                    Modifier
                        .height(BAR_HEIGHT)
                        .width(spacing.coerceAtLeast(MIN_BAR_WIDTH))
                        .background(colors.leaf)
                        .clip(RoundedCornerShape(BAR_CORNER)),
            )
            Text(
                text = "$name · ${spacing.value.toInt()}dp",
                style = MaterialTheme.typography.labelMedium,
                color = colors.mist,
            )
        }
    }
}

@Composable
private fun ShapeRow(colors: TrinoColors) {
    Row(horizontalArrangement = Arrangement.spacedBy(TrinoSpacing.sm)) {
        ShapeSample(colors.paper, RoundedCornerShape(6.dp))
        ShapeSample(colors.leaf, RoundedCornerShape(10.dp))
        ShapeSample(colors.sun, RoundedCornerShape(16.dp))
        ShapeSample(colors.aqua, RoundedCornerShape(22.dp))
    }
}

@Composable
private fun ComponentsSection() {
    CatalogSection(stringResource(R.string.catalog_components)) {
        Column(verticalArrangement = Arrangement.spacedBy(TrinoSpacing.sm)) {
            ButtonsShowcase()
            ChipsShowcase()
            ConfidenceShowcase()
            FichaShowcase()
        }
    }
}

private const val NIGHT_HEX = "#0A2A1C"
private const val NIGHT_RAISED_HEX = "#11402A"
private const val NIGHT_LINE_HEX = "#1E5238"
private const val PAPER_HEX = "#F5EEDC"
private const val PAPER_SHADE_HEX = "#E9DCBF"
private const val PAPER_LINE_HEX = "#D6C69E"
private const val INK_HEX = "#1C3025"
private const val INK_SOFT_HEX = "#47604F"
private const val MIST_HEX = "#9FD3AE"
private const val MIST_DEEP_HEX = "#55705F"
private const val LEAF_HEX = "#4FC46A"
private const val LEAF_DEEP_HEX = "#2E8B57"
private const val ON_LEAF_HEX = "#0C2B18"
private const val SUN_HEX = "#F4B63F"
private const val SUN_DEEP_HEX = "#C98F2B"
private const val ON_SUN_HEX = "#33240A"
private const val AQUA_HEX = "#35C4B5"
private const val CLAY_HEX = "#E2703F"
private const val CLAY_DEEP_HEX = "#B04F2C"
private const val ERROR_SOFT_HEX = "#E8735F"
private val BAR_HEIGHT = 10.dp
private val MIN_BAR_WIDTH = 8.dp
private val BAR_CORNER = 3.dp
