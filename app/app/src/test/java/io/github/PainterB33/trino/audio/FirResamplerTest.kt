package io.github.PainterB33.trino.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * JVM tests for the 48 -> 32 kHz FIR resampler.
 *
 * Reference vectors were generated with scipy.signal.resample_poly(x, 2, 3)
 * on the inputs in app/src/test/resources/audio/. The implementation must
 * match to float64 round-off; 1e-9 leaves ample margin.
 */
class FirResamplerTest {
    private fun readCsv(name: String): DoubleArray {
        val stream =
            FirResamplerTest::class.java.getResourceAsStream("/audio/$name")
                ?: error("missing test resource /audio/$name")
        return stream.bufferedReader().use { reader ->
            reader
                .lineSequence()
                .map { it.trim().toDouble() }
                .toList()
                .toDoubleArray()
        }
    }

    @Test
    fun outputLengthMatchesPolyphaseRule() {
        assertEquals(160000, FirResampler.outputLength(240000))
        assertEquals(32000, FirResampler.outputLength(48000))
        assertEquals(16000, FirResampler.outputLength(24000))
        assertEquals(106668, FirResampler.outputLength(160001))
    }

    @Test
    fun matchesScipyReference48k() {
        val input = readCsv("fir48k_in_1.csv")
        val expected = readCsv("fir48k_out_1.csv")
        val out = FirResampler.resample48to32k(input)
        assertEquals(expected.size, out.size)
        var maxDiff = 0.0
        for (i in out.indices) {
            maxDiff = maxOf(maxDiff, abs(out[i] - expected[i]))
        }
        assertTrue("max |diff| vs scipy = $maxDiff", maxDiff < 1e-9)
    }

    @Test
    fun matchesScipyReferenceShort() {
        val input = readCsv("fir48k_in_2.csv")
        val expected = readCsv("fir48k_out_2.csv")
        val out = FirResampler.resample48to32k(input)
        assertEquals(expected.size, out.size)
        var maxDiff = 0.0
        for (i in out.indices) {
            maxDiff = maxOf(maxDiff, abs(out[i] - expected[i]))
        }
        assertTrue("max |diff| vs scipy = $maxDiff", maxDiff < 1e-9)
    }
}
