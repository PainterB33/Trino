package io.github.PainterB33.trino.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class SpectrogramEngineTest {
    private val engine = SpectrogramEngine()

    private fun sine(
        freqHz: Double,
        amplitude: Float = 0.5f,
        samples: Int,
    ): FloatArray =
        FloatArray(samples) {
            (amplitude * sin(2.0 * Math.PI * freqHz * it / 32_000.0)).toFloat()
        }

    private fun argmaxRow(column: FloatArray): Int = column.indices.maxBy { column[it] }

    @Test
    fun silenceProducesQuietColumns() {
        val columns = engine.process(FloatArray(32_000))

        // Frames at offsets 0,512,...: (32000-1024)/512 + 1 = 61 columns.
        assertEquals(61, columns.size)
        for (column in columns) {
            assertEquals(128, column.size)
            assertTrue(column.all { it <= -90f })
        }
    }

    @Test
    fun sinePeakLandsOnExpectedFrequencyRow() {
        // 1000 Hz at 32 kHz is FFT bin 32, well inside the 250 Hz-16 kHz range.
        val columns = engine.process(sine(freqHz = 1_000.0, samples = 16_384))

        assertTrue(columns.isNotEmpty())
        for (column in columns) {
            val peak = argmaxRow(column)
            // log-spaced row for 1 kHz: floor(128*ln(4)/ln(64)) = 42.
            assertTrue("peak row $peak out of range", peak in 40..44)
        }
    }

    @Test
    fun chunkedInputMatchesSingleShot() {
        val whole = engine.process(sine(freqHz = 2_000.0, samples = 32_000))

        val chunked = SpectrogramEngine()
        val part1 = chunked.process(sine(freqHz = 2_000.0, samples = 17_000))
        val part2 = chunked.process(sine(freqHz = 2_000.0, samples = 15_000))

        assertEquals(whole.size, part1.size + part2.size)
        val lastWhole = whole.last()
        val lastChunked = (part1 + part2).last()
        assertArrayEquals(lastWhole, lastChunked, 1e-6f)
    }

    @Test
    fun resetClearsPendingAudio() {
        engine.process(FloatArray(16_000))
        engine.reset()
        val columns = engine.process(FloatArray(32_000))
        assertEquals(61, columns.size)
    }
}
