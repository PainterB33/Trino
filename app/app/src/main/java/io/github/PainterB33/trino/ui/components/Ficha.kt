package io.github.PainterB33.trino.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors
import kotlin.random.Random

private const val GRAIN_TILE = 96
private const val GRAIN_ALPHA = 14
private const val GRAIN_SPECKLE_MODULUS = 7
private const val GRAIN_SEED = 20250117L
private const val ALPHA_SHIFT = 24
private const val FIBRE_WARM_RGB = 0x6B5A3E
private const val FIBRE_COOL_RGB = 0x3E4A44

/** A small tile of paper grain: sparse warm/cool speckles on transparency. */
private fun paperGrainBrush(): ShaderBrush {
    val pixels = IntArray(GRAIN_TILE * GRAIN_TILE)
    val random = Random(GRAIN_SEED)
    for (i in pixels.indices) {
        pixels[i] =
            if (random.nextInt(GRAIN_SPECKLE_MODULUS) == 0) {
                val rgb = if (random.nextBoolean()) FIBRE_WARM_RGB else FIBRE_COOL_RGB
                (GRAIN_ALPHA shl ALPHA_SHIFT) or rgb
            } else {
                0
            }
    }
    val bitmap =
        Bitmap.createBitmap(GRAIN_TILE, GRAIN_TILE, Bitmap.Config.ARGB_8888).also {
            it.setPixels(pixels, 0, GRAIN_TILE, 0, 0, GRAIN_TILE, GRAIN_TILE)
        }
    return ShaderBrush(
        ImageShader(
            image = bitmap.asImageBitmap(),
            tileModeX = TileMode.Repeated,
            tileModeY = TileMode.Repeated,
        ),
    )
}

/**
 * Specimen card («ficha»): warm paper stock with a subtle procedural
 * grain and ink-colored content. The signature surface of the
 * field-notebook direction — use it for album entries, species details
 * and any content that should read as a collected specimen.
 */
@Composable
fun FichaCard(
    modifier: Modifier = Modifier,
    contentPadding: Dp = TrinoSpacing.md,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = trinoColors
    val grain = remember { paperGrainBrush() }
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .background(colors.paper)
                .drawBehind { drawRect(grain) }
                .padding(contentPadding),
        content = content,
    )
}

/** Header row used inside fichas: eyebrow label + title + optional meta. */
@Composable
fun FichaHeader(
    eyebrow: String,
    title: String,
    meta: String? = null,
    modifier: Modifier = Modifier,
) {
    val colors = trinoColors
    Column(modifier = modifier) {
        Text(
            text = eyebrow.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = colors.inkSoft,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = colors.ink,
        )
        if (meta != null) {
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSoft,
            )
        }
    }
}
