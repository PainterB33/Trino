package io.github.PainterB33.trino.ui.components

import android.graphics.drawable.AnimatedVectorDrawable
import android.widget.ImageView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.ui.theme.trinoColors

private const val SCENE_ASPECT = 390f / 844f
private val TREE_WIDTH = 240.dp
private val TREE_OFFSET_X = 16.dp
private val TREE_OFFSET_Y = 150.dp
private val BIRDS_WIDTH = 320.dp
private val BIRDS_OFFSET_X = (-40).dp
private val BIRDS_OFFSET_Y = 10.dp
private val BIRDS_BIAS = BiasAlignment(-0.3f, -0.1f)
private const val VINE_SPREAD = 1.12f
private const val VINE_RISE = 0.85f
private const val BIRDS_MIRROR = -1f
private const val ORIGIN_CENTER_X = 0.5f
private const val ORIGIN_TOP = 0f

/**
 * «Field notebook» page frame: the hand-drawn nature scenes from
 * `docs/design/nature/` (converted to vector drawables by
 * `app/scripts/svg2vector.py`) painted behind the content — gnarled
 * tree at the bottom-right corner, flock mirrored mid-left, twin
 * vines raised and opened across the top. Wrap any screen whose
 * content should sit on the decorated night page:
 *
 * ```
 * NatureFrame(Modifier.fillMaxSize()) {
 *     Column(Modifier.padding(...)) { ... }
 * }
 * ```
 *
 * Animated layers are framework AnimatedVectorDrawables hosted in an
 * [AndroidView] — `painterResource` does not support them.
 * Decorations are non-interactive and purely decorative; keep them
 * behind content so cards and text always win.
 */
@Composable
fun NatureFrame(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = trinoColors
    // Each layer gets its own accent so the scene reads as several
    // botanical elements instead of one flat mist wash.
    val treeTint = colors.mist
    val birdsTint = colors.aqua
    val vineTint = colors.leaf
    Box(modifier) {
        AnimatedSceneLayer(
            res = R.drawable.nature_tree_anim,
            tint = treeTint,
            layerModifier =
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = TREE_OFFSET_X, y = TREE_OFFSET_Y)
                    .width(TREE_WIDTH)
                    .aspectRatio(SCENE_ASPECT),
        )
        SceneLayer(
            res = R.drawable.nature_birds,
            tint = birdsTint,
            layerModifier =
                Modifier
                    .align(BIRDS_BIAS)
                    .offset(x = BIRDS_OFFSET_X, y = BIRDS_OFFSET_Y)
                    .width(BIRDS_WIDTH)
                    .aspectRatio(SCENE_ASPECT)
                    .graphicsLayer { scaleX = BIRDS_MIRROR },
        )
        AnimatedSceneLayer(
            res = R.drawable.nature_vine_anim,
            tint = vineTint,
            layerModifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .aspectRatio(SCENE_ASPECT)
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(ORIGIN_CENTER_X, ORIGIN_TOP)
                        scaleX = VINE_SPREAD
                        scaleY = VINE_RISE
                    },
        )
        content()
    }
}

@Composable
private fun SceneLayer(
    res: Int,
    tint: Color,
    layerModifier: Modifier,
) {
    Image(
        painter = painterResource(res),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        colorFilter = ColorFilter.tint(tint),
        modifier = layerModifier,
    )
}

/** AnimatedVectorDrawable layer: Compose cannot inflate AVDs, so the
 * framework drawable plays inside a plain [ImageView]. */
@Composable
private fun AnimatedSceneLayer(
    res: Int,
    tint: Color,
    layerModifier: Modifier,
) {
    AndroidView(
        factory = {
            ImageView(it).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageResource(res)
                drawable?.mutate()?.setTint(tint.toArgb())
                (drawable as? AnimatedVectorDrawable)?.start()
            }
        },
        modifier = layerModifier.fillMaxSize(),
        update = { view ->
            view.drawable?.mutate()?.setTint(tint.toArgb())
        },
        onRelease = { view ->
            (view.drawable as? AnimatedVectorDrawable)?.stop()
            view.setImageDrawable(null)
        },
    )
}
