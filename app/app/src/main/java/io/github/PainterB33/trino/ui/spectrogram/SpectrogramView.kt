package io.github.PainterB33.trino.ui.spectrogram

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.SharedFlow

private val spectrogramBackground = Color(0xFFB7DDF2)
private const val COLUMNS_PER_RENDER = 2

/**
 * Live scrolling spectrogram. Collects dB columns from [columns],
 * pushes them into a remembered [SpectrogramRenderer] and redraws a
 * bitmap on a dark background. Low frequencies sit at the bottom.
 * When the flow stops, the last image stays static.
 */
@Composable
fun SpectrogramView(
    columns: SharedFlow<FloatArray>,
    modifier: Modifier = Modifier,
    height: Dp = 180.dp,
) {
    val renderer = remember { SpectrogramRenderer() }
    val bitmap =
        remember(renderer) {
            Bitmap.createBitmap(renderer.width, renderer.rows, Bitmap.Config.ARGB_8888)
        }
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    var columnsSinceRender by remember { mutableIntStateOf(0) }

    LaunchedEffect(columns) {
        columns.collect { column ->
            renderer.push(column)
            // Render every other column: ~31 fps from the 62.5 col/s
            // engine, which is smooth without doubling the redraw cost.
            columnsSinceRender++
            if (renderer.isDirty && columnsSinceRender >= COLUMNS_PER_RENDER) {
                columnsSinceRender = 0
                bitmap.setPixels(
                    renderer.renderPixels(),
                    0,
                    renderer.width,
                    0,
                    0,
                    renderer.width,
                    renderer.rows,
                )
                renderer.consumeDirty()
                frame = bitmap.asImageBitmap()
            }
        }
    }

    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(12.dp))
            .background(spectrogramBackground),
    ) {
        frame?.let { image ->
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
