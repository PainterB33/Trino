package io.github.PainterB33.trino.ui.spectrogram

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpectrogramRendererTest {
    private val renderer = SpectrogramRenderer(width = 8, rows = 4)

    private fun column(value: Float): FloatArray = FloatArray(4) { value }

    /** Pixel for display column [x], frequency row [r] (0 = lowest). */
    private fun pixel(
        pixels: IntArray,
        x: Int,
        r: Int,
    ): Int = pixels[x * 4 + (4 - 1 - r)]

    @Test
    fun quietColumnRendersBlackAndLoudRendersBright() {
        renderer.push(column(-120f))
        val quiet = renderer.renderPixels()
        assertEquals(SpectrogramColors.lut().first(), pixel(quiet, 0, 0))

        renderer.reset()
        renderer.push(column(0f))
        val loud = renderer.renderPixels()
        assertEquals(SpectrogramColors.lut().last(), pixel(loud, 0, 0))
    }

    @Test
    fun columnsScrollLeftOnceBufferIsFull() {
        // Eight distinct dB levels fill the 8-column buffer.
        for (i in 0 until 8) {
            renderer.push(column(-80f + i * 10f))
        }
        val before = renderer.renderPixels().copyOf()

        // Ninth column evicts the oldest (leftmost): after[x] = before[x+1].
        renderer.push(column(0f))
        val after = renderer.renderPixels()

        assertEquals(pixel(before, 1, 0), pixel(after, 0, 0))
        assertEquals(pixel(before, 7, 0), pixel(after, 6, 0))
        assertEquals(SpectrogramColors.lut().last(), pixel(after, 7, 0))
        assertNotEquals(pixel(before, 0, 0), pixel(after, 0, 0))
    }

    @Test
    fun dirtyFlagTracksChanges() {
        assertTrue(renderer.isDirty)
        renderer.consumeDirty()
        assertTrue(!renderer.isDirty)
        renderer.push(column(-50f))
        assertTrue(renderer.isDirty)
    }
}
