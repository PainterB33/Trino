package io.github.PainterB33.trino.ui.listen

import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.core.Discovery
import io.github.PainterB33.trino.data.species.SpeciesCatalog
import io.github.PainterB33.trino.ui.album.AlbumController
import io.github.PainterB33.trino.ui.album.rememberSpeciesPhoto
import io.github.PainterB33.trino.ui.components.FichaCard
import io.github.PainterB33.trino.ui.components.FichaHeader
import io.github.PainterB33.trino.ui.components.TrinoButton
import io.github.PainterB33.trino.ui.components.TrinoButtonVariant
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.max

private const val REVEAL_MS = 1100
private const val HOLD_MS = 900L
private const val SCRIM_ALPHA = 0.88f
private const val TILT_DEGREES = -10f
private const val MIN_SCALE = 0.82f
private const val RING_FRACTION = 0.62f
private const val RING_ALPHA = 0.5f
private const val RING_WIDTH_DP = 2f
private const val RING2_DELAY = 0.35f
private const val RING2_FRACTION = 0.5f
private const val RING2_ALPHA = 0.35f
private const val RING2_WIDTH_DP = 1.2f
private const val DEFAULT_ANIMATOR_SCALE = 1f
private const val PHOTO_ASPECT = 4f / 3f
private const val PHOTO_SAMPLE_SIZE = 2
private val CARD_PADDING = TrinoSpacing.lg

/**
 * The discovery moment: a night scrim with an ink-ring ripple while
 * the specimen ficha wipes in radially, tilts upright and the album
 * counter ticks up. The discovery row is already persisted before
 * this composable exists, so a force-close mid-animation loses
 * nothing. Honors the system animator duration scale — at 0 the
 * ficha appears fully revealed with no motion.
 */
@Composable
fun DiscoveryCelebration(
    discovery: Discovery,
    catalog: SpeciesCatalog,
    album: AlbumController.UiState,
    locale: Locale,
    onDismiss: () -> Unit,
) {
    val colors = trinoColors
    val context = LocalContext.current
    val view = LocalView.current
    val animatorScale =
        remember {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                DEFAULT_ANIMATOR_SCALE,
            )
        }
    val progress = remember { Animatable(0f) }
    CelebrationEffect(
        speciesCode = discovery.speciesCode,
        animatorScale = animatorScale,
        progress = progress,
        view = view,
        onDismiss = onDismiss,
    )

    Box(
        Modifier
            .fillMaxSize()
            .background(colors.night.copy(alpha = SCRIM_ALPHA)),
    ) {
        InkRings(progress = progress.value)
        CelebrationFicha(
            species = celebrationSpecies(discovery, catalog, album, locale),
            album = album,
            progress = progress.value,
            modifier =
                Modifier
                    .align(Alignment.Center)
                    .padding(CARD_PADDING),
        )
        TrinoButton(
            text = stringResource(R.string.discovery_done),
            onClick = onDismiss,
            variant = TrinoButtonVariant.GHOST,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = TrinoSpacing.lg),
        )
    }
}

/** Reveal animation + haptic + timed dismiss (skipped under TalkBack). */
@Composable
private fun CelebrationEffect(
    speciesCode: String,
    animatorScale: Float,
    progress: Animatable<Float, *>,
    view: android.view.View,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val touchExploration =
        remember {
            context
                .getSystemService(AccessibilityManager::class.java)
                ?.isTouchExplorationEnabled == true
        }
    LaunchedEffect(speciesCode) {
        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        if (animatorScale > 0f) {
            progress.animateTo(
                1f,
                tween(durationMillis = (REVEAL_MS * animatorScale).toInt(), easing = FastOutSlowInEasing),
            )
        } else {
            progress.snapTo(1f)
        }
        // Screen-reader users need time to reach the ficha: with touch
        // exploration on, the overlay stays until «Done» is activated.
        if (!touchExploration) {
            delay(HOLD_MS)
            onDismiss()
        }
    }
}

/** Two expanding ink rings behind the ficha: the second lags a beat. */
@Composable
private fun BoxScope.InkRings(progress: Float) {
    val colors = trinoColors
    Canvas(Modifier.fillMaxSize()) {
        drawInkRing(colors.mist, progress, RING_FRACTION, RING_ALPHA, RING_WIDTH_DP)
        val lagged = ((progress - RING2_DELAY) / (1f - RING2_DELAY)).coerceIn(0f, 1f)
        drawInkRing(colors.leaf, lagged, RING2_FRACTION, RING2_ALPHA, RING2_WIDTH_DP)
    }
}

private fun DrawScope.drawInkRing(
    color: Color,
    progress: Float,
    fraction: Float,
    alpha: Float,
    widthDp: Float,
) {
    if (progress <= 0f) return
    drawCircle(
        color = color.copy(alpha = alpha * (1f - progress)),
        radius = progress * max(size.width, size.height) * fraction,
        center = center,
        style = Stroke(width = widthDp.dp.toPx()),
    )
}

private data class CelebrationSpecies(
    val name: String,
    val photoFile: String?,
    val number: Int?,
)

private fun celebrationSpecies(
    discovery: Discovery,
    catalog: SpeciesCatalog,
    album: AlbumController.UiState,
    locale: Locale,
): CelebrationSpecies {
    val info = catalog[discovery.speciesCode]
    return CelebrationSpecies(
        name = info?.displayName(locale) ?: discovery.speciesCode,
        photoFile = info?.photo?.file,
        number = album.entries.firstOrNull { it.code == discovery.speciesCode }?.number,
    )
}

@Composable
private fun CelebrationFicha(
    species: CelebrationSpecies,
    album: AlbumController.UiState,
    progress: Float,
    modifier: Modifier,
) {
    val colors = trinoColors
    val discoveredCount by animateIntAsState(album.discoveredCount, label = "discoveredCount")
    FichaCard(
        modifier =
            modifier
                .clip(RadialRevealShape(progress))
                .graphicsLayer {
                    rotationZ = (1f - progress) * TILT_DEGREES
                    val scale = MIN_SCALE + (1f - MIN_SCALE) * progress
                    scaleX = scale
                    scaleY = scale
                },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(TrinoSpacing.sm)) {
            CelebrationPhoto(species.photoFile)
            FichaHeader(
                eyebrow = stringResource(R.string.discovery_celebration_eyebrow),
                title = species.name,
                meta =
                    species.number?.let {
                        stringResource(R.string.album_specimen_number, it)
                    },
            )
            Text(
                text =
                    stringResource(
                        R.string.album_progress,
                        discoveredCount,
                        album.totalCount,
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSoft,
            )
        }
    }
}

@Composable
private fun CelebrationPhoto(photoFile: String?) {
    val photo = rememberSpeciesPhoto(photoFile, sampleSize = PHOTO_SAMPLE_SIZE)
    if (photo != null) {
        Image(
            bitmap = photo,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(PHOTO_ASPECT)
                    .clip(RoundedCornerShape(TrinoSpacing.xs)),
        )
    }
}

/**
 * Circular clip whose radius grows with [progress]: the ficha wipes
 * in from its center like ink spreading through paper.
 */
private class RadialRevealShape(
    private val progress: Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline =
        Outline.Generic(
            Path().apply {
                addOval(
                    Rect(
                        center = Offset(size.width / 2f, size.height / 2f),
                        radius = progress * max(size.width, size.height),
                    ),
                )
            },
        )
}
