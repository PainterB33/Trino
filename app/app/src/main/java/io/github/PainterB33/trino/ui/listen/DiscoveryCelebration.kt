package io.github.PainterB33.trino.ui.listen

import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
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

private const val REVEAL_MS = 2200
private const val HOLD_MS = 2200L
private const val SCRIM_ALPHA = 0.90f
private const val DEFAULT_ANIMATOR_SCALE = 1f
private const val PHOTO_ASPECT = 4f / 3f
private const val PHOTO_SAMPLE_SIZE = 2
private val CARD_PADDING = TrinoSpacing.lg

private const val FLIP_MIDPOINT = 0.5f
private const val FLIP_DEGREES = 90f
private const val MIN_SCALE = 0.65f
private const val SHRINK_SPAN = 0.35f
private const val ZOOM_PHASE = 0.6f
private const val ZOOM_SPAN = 0.5f
private const val MAX_SCALE = 1.15f
private const val SETTLE_PHASE = 0.4f
private const val SETTLE_SPAN = 0.15f
private const val CAMERA_DISTANCE = 12f
private val LOCK_ICON_SIZE = 48.dp

/**
 * The discovery moment: 3D card flip from unrevealed state, quick shrink & zoom
 * expansion reveal with fireworks/sparkle particles celebrating the new species discovery.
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
        CelebrationSparkles(progress = progress.value)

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
        if (!touchExploration) {
            delay(HOLD_MS)
            onDismiss()
        }
    }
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

/**
 * Smooth 3D card flip & zoom reveal:
 * - 0f to 0.5f: Unrevealed card rotates 0° -> 90° and shrinks slightly (1.0 -> 0.65).
 * - 0.5f: Midpoint edge-on view, card content flips to discovered bird details.
 * - 0.5f to 1.0f: Discovered card rotates -90° -> 0° (upright, unmirrored) and zooms out big (0.65 -> 1.15 -> 1.0).
 */
@Composable
private fun CelebrationFicha(
    species: CelebrationSpecies,
    album: AlbumController.UiState,
    progress: Float,
    modifier: Modifier,
) {
    val discoveredCount by animateIntAsState(album.discoveredCount, label = "discoveredCount")
    val isRevealed = progress >= FLIP_MIDPOINT
    val (rotationY, scale) = flipTransform(progress)

    FichaCard(
        modifier =
            modifier
                .graphicsLayer {
                    this.rotationY = rotationY
                    scaleX = scale
                    scaleY = scale
                    cameraDistance = CAMERA_DISTANCE * density
                },
    ) {
        if (isRevealed) {
            RevealedFace(species, album, discoveredCount)
        } else {
            UnrevealedFace()
        }
    }
}

/** Rotation and scale of the 3D flip at [progress] (0f..1f). */
private fun flipTransform(progress: Float): Pair<Float, Float> {
    val rotationY =
        if (progress < FLIP_MIDPOINT) {
            (progress / FLIP_MIDPOINT) * FLIP_DEGREES
        } else {
            (1f - (progress - FLIP_MIDPOINT) / FLIP_MIDPOINT) * -FLIP_DEGREES
        }
    val scale =
        if (progress < FLIP_MIDPOINT) {
            1f - (progress / FLIP_MIDPOINT) * SHRINK_SPAN
        } else {
            val rel = (progress - FLIP_MIDPOINT) / FLIP_MIDPOINT
            if (rel < ZOOM_PHASE) {
                MIN_SCALE + (rel / ZOOM_PHASE) * ZOOM_SPAN
            } else {
                MAX_SCALE - ((rel - ZOOM_PHASE) / SETTLE_PHASE) * SETTLE_SPAN
            }
        }
    return rotationY to scale
}

/** Locked card face shown while the ficha rotates away. */
@Composable
private fun UnrevealedFace() {
    val colors = trinoColors
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = TrinoSpacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TrinoSpacing.md),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(PHOTO_ASPECT)
                    .clip(RoundedCornerShape(TrinoSpacing.xs))
                    .background(colors.paperShade),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_lock),
                contentDescription = null,
                tint = colors.inkSoft,
                modifier = Modifier.size(LOCK_ICON_SIZE),
            )
        }
        Text(
            text = stringResource(R.string.album_pending),
            style = MaterialTheme.typography.titleLarge,
            color = colors.ink,
        )
    }
}

/** Discovered-species card face shown once the flip completes. */
@Composable
private fun RevealedFace(
    species: CelebrationSpecies,
    album: AlbumController.UiState,
    discoveredCount: Int,
) {
    val colors = trinoColors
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
