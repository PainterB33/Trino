package io.github.PainterB33.trino.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.ui.theme.trinoColors

private val VINE_SIZE = 150.dp
private val VINE_OFFSET = (-18).dp
private val TREE_WIDTH = 150.dp
private const val TREE_ASPECT = 140f / 180f
private val TREE_OFFSET_X = (-16).dp
private val TREE_OFFSET_Y = 20.dp
private val FLOWER_SIZES = listOf(52.dp, 44.dp, 58.dp)
private const val FLOWER_ASPECT = 48f / 72f
private const val FLOWER_ALPHA = 0.2f
private val BIRD_SIZES = listOf(105.dp, 85.dp, 95.dp)
private const val BIRD_ASPECT = 96f / 72f
private const val BIRD_ALPHA = 0.18f
private const val DECOR_ALPHA = 0.16f
private const val TREE_ALPHA = 0.15f
private const val MIRRORED_ROTATION = 180f

/**
 * «Field notebook» page frame: faint botanical line-art drawn behind
 * the content at low alpha — vines on the top corners, a gnarled tree
 * rising from the bottom-left edge, three flowers on the right and
 * three birds scattered around. Wrap any screen whose content should
 * sit on the decorated night page:
 *
 * ```
 * NatureFrame(Modifier.fillMaxSize()) {
 *     Column(Modifier.padding(...)) { ... }
 * }
 * ```
 *
 * Decorations are non-interactive and purely decorative; keep them
 * behind content so cards and text always win.
 */
@Composable
fun NatureFrame(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val tint = trinoColors.mist
    Box(modifier) {
        CornerVines(tint)
        GnarledTree(tint)
        FlowerScatter(tint)
        BirdScatter(tint)
        content()
    }
}

@Composable
private fun BoxScope.CornerVines(tint: Color) {
    DecorImage(
        res = R.drawable.ic_nature_vine,
        tint = tint,
        placement =
            Modifier
                .align(Alignment.TopStart)
                .offset(x = VINE_OFFSET, y = VINE_OFFSET)
                .size(VINE_SIZE)
                .alpha(DECOR_ALPHA),
    )
    DecorImage(
        res = R.drawable.ic_nature_vine,
        tint = tint,
        placement =
            Modifier
                .align(Alignment.TopEnd)
                .offset(x = -VINE_OFFSET, y = VINE_OFFSET)
                .size(VINE_SIZE)
                .rotate(MIRRORED_ROTATION)
                .alpha(DECOR_ALPHA),
    )
}

@Composable
private fun BoxScope.GnarledTree(tint: Color) {
    DecorImage(
        res = R.drawable.ic_nature_tree,
        tint = tint,
        placement =
            Modifier
                .align(Alignment.BottomStart)
                .offset(x = TREE_OFFSET_X, y = TREE_OFFSET_Y)
                .width(TREE_WIDTH)
                .aspectRatio(TREE_ASPECT)
                .alpha(TREE_ALPHA),
    )
}

@Composable
private fun BoxScope.FlowerScatter(tint: Color) {
    FLOWER_SPOTS.forEachIndexed { i, spot ->
        DecorImage(
            res = R.drawable.ic_nature_flower,
            tint = tint,
            placement =
                Modifier
                    .align(spot)
                    .width(FLOWER_SIZES[i])
                    .aspectRatio(FLOWER_ASPECT)
                    .rotate(FLOWER_TILTS[i])
                    .alpha(FLOWER_ALPHA),
        )
    }
}

@Composable
private fun BoxScope.BirdScatter(tint: Color) {
    BIRD_SPOTS.forEachIndexed { i, spot ->
        DecorImage(
            res = R.drawable.ic_nature_bird,
            tint = tint,
            placement =
                Modifier
                    .align(spot)
                    .width(BIRD_SIZES[i])
                    .aspectRatio(BIRD_ASPECT)
                    .rotate(BIRD_TILTS[i])
                    .alpha(BIRD_ALPHA),
        )
    }
}

@Composable
private fun DecorImage(
    res: Int,
    tint: Color,
    placement: Modifier,
) {
    Image(
        painter = painterResource(res),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        colorFilter = ColorFilter.tint(tint),
        modifier = placement,
    )
}

private val FLOWER_SPOTS =
    listOf(
        BiasAlignment(0.90f, 0.52f),
        BiasAlignment(0.99f, 0.68f),
        BiasAlignment(0.80f, 0.80f),
    )
private val FLOWER_TILTS = listOf(-8f, 12f, -15f)

private val BIRD_SPOTS =
    listOf(
        BiasAlignment(0.52f, 0.12f),
        BiasAlignment(-0.12f, 0.45f),
        BiasAlignment(0.5f, 0.85f),
    )
private val BIRD_TILTS = listOf(-4f, 6f, -3f)
