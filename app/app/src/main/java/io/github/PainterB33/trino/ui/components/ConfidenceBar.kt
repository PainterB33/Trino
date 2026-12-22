package io.github.PainterB33.trino.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors
import kotlin.math.roundToInt

/**
 * Confidence bar («barra de confianza»): a horizontal gauge with ruler
 * ticks that fills with a leaf→sun gradient as confidence grows.
 * `confidence` is 0..1.
 */
@Composable
fun ConfidenceBar(
    confidence: Float,
    modifier: Modifier = Modifier,
    label: String? = null,
    trackHeight: Dp = TRACK_HEIGHT,
) {
    val colors = trinoColors
    val clamped = confidence.coerceIn(0f, 1f)
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (label != null) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.mist,
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            Text(
                text = "${(clamped * PERCENT).roundToInt()}%",
                style = MaterialTheme.typography.labelMedium,
                color = colors.mist,
            )
        }
        Canvas(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(top = TrinoSpacing.xs)
                    .height(trackHeight),
        ) {
            val corner = trackHeight.toPx() / 2f
            val radius = CornerRadius(corner, corner)
            drawRoundRect(
                color = colors.nightLine,
                size = Size(size.width, size.height),
                cornerRadius = radius,
            )
            val fillWidth = size.width * clamped
            if (fillWidth > 0f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(listOf(colors.leaf, colors.sun)),
                    size = Size(fillWidth, size.height),
                    cornerRadius = radius,
                )
            }
            val tickColor = colors.paper.copy(alpha = TICK_ALPHA)
            for (i in 1 until TICK_COUNT) {
                val x = size.width * i / TICK_COUNT
                drawLine(
                    color = tickColor,
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = TICK_WIDTH.toPx(),
                )
            }
        }
    }
}

private val TRACK_HEIGHT = 10.dp
private val TICK_WIDTH = 1.dp
private const val TICK_COUNT = 10
private const val TICK_ALPHA = 0.35f
private const val PERCENT = 100f
