package io.github.PainterB33.trino.ui.listen

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.ui.theme.TrinoColors
import io.github.PainterB33.trino.ui.theme.trinoColors
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

private const val SPARKLE_SEED = 42
private const val PARTICLE_COUNT = 36
private val FULL_TURN = 2f * Math.PI.toFloat()
private const val DIST_MIN = 0.3f
private const val DIST_SPAN = 0.7f
private const val RADIUS_MIN_DP = 3f
private const val RADIUS_SPAN_DP = 7f
private const val SPARKLE_DELAY = 0.2f
private const val SPARKLE_SPAN = 0.8f
private const val SPARKLE_ALPHA = 0.9f
private const val CENTER_RATIO = 0.5f
private const val PARTICLE_GROWTH = 0.5f
private const val RING_ALPHA = 0.4f
private const val RING_RATIO = 0.8f
private val RING_WIDTH = 2.dp

private data class SparkleParticle(
    val angle: Float,
    val distanceRatio: Float,
    val radius: Float,
    val isGold: Boolean,
)

/** Animated celebratory sparkles and firework rays emitting from screen center. */
@Composable
internal fun CelebrationSparkles(progress: Float) {
    val colors = trinoColors
    val particles = remember { sparkleParticles() }

    if (progress > SPARKLE_DELAY) {
        val burstProgress = ((progress - SPARKLE_DELAY) / SPARKLE_SPAN).coerceIn(0f, 1f)
        Canvas(Modifier.fillMaxSize()) {
            drawSparkles(particles, burstProgress, colors)
        }
    }
}

private fun sparkleParticles(): List<SparkleParticle> {
    val rand = Random(SPARKLE_SEED)
    return List(PARTICLE_COUNT) {
        SparkleParticle(
            angle = rand.nextFloat() * FULL_TURN,
            distanceRatio = DIST_MIN + rand.nextFloat() * DIST_SPAN,
            radius = RADIUS_MIN_DP + rand.nextFloat() * RADIUS_SPAN_DP,
            isGold = rand.nextBoolean(),
        )
    }
}

private fun DrawScope.drawSparkles(
    particles: List<SparkleParticle>,
    burstProgress: Float,
    colors: TrinoColors,
) {
    val maxR = max(size.width, size.height) * CENTER_RATIO
    particles.forEach { p ->
        val currentDist = burstProgress * maxR * p.distanceRatio
        val alpha = (1f - burstProgress) * SPARKLE_ALPHA
        val x = center.x + cos(p.angle) * currentDist
        val y = center.y + sin(p.angle) * currentDist
        val particleColor = if (p.isGold) colors.sun else colors.aqua

        drawCircle(
            color = particleColor.copy(alpha = alpha),
            radius = p.radius.dp.toPx() * (1f + burstProgress * PARTICLE_GROWTH),
            center = Offset(x, y),
        )
    }

    // Central ring pulse
    drawCircle(
        color = colors.leaf.copy(alpha = (1f - burstProgress) * RING_ALPHA),
        radius = burstProgress * maxR * RING_RATIO,
        center = center,
        style = Stroke(width = RING_WIDTH.toPx()),
    )
}
