package io.github.PainterB33.trino.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln

class RecognitionPolicyTest {
    private val album = AlbumSpec.fromLabels(listOf("aaa", "bbb", AlbumSpec.NO_BIRD))

    /** Logits that give species 0 probability [p0] and split the rest evenly. */
    private fun logitsFor(p0: Double): FloatArray = floatArrayOf((ln(2 * p0 / (1 - p0))).toFloat(), 0f, 0f)

    @Test
    fun acceptsSpeciesAboveTau() {
        val policy = RecognitionPolicy(album, tau = 0.5, temperature = 1.0, smoothingWindow = 1)
        val result = policy.onWindow(logitsFor(0.9))
        assertTrue(result is RecognitionResult.Accepted)
        val accepted = result as RecognitionResult.Accepted
        assertEquals(2, accepted.candidates.size)
        assertEquals("aaa", accepted.candidates[0].speciesCode)
        assertEquals(0.9, accepted.candidates[0].probability, 1e-6)
        assertEquals("bbb", accepted.candidates[1].speciesCode)
    }

    @Test
    fun uncertainWhenSpeciesArgmaxBelowTau() {
        val policy = RecognitionPolicy(album, tau = 0.9, temperature = 1.0, smoothingWindow = 1)
        // p(aaa)=0.6 wins argmax over no_bird=0.2 but is below tau=0.9.
        val result = policy.onWindow(logitsFor(0.6))
        assertEquals(RecognitionResult.Uncertain, result)
    }

    @Test
    fun notBirdWhenNoBirdArgmax() {
        val policy = RecognitionPolicy(album, tau = 0.5, temperature = 1.0, smoothingWindow = 1)
        val result = policy.onWindow(floatArrayOf(0f, 0f, 5f))
        assertEquals(RecognitionResult.NotBird, result)
    }

    @Test
    fun noBirdArgmaxRejectsEvenIfSpeciesProbabilityIsHigh() {
        val policy = RecognitionPolicy(album, tau = 0.4, temperature = 1.0, smoothingWindow = 1)
        // Smoothed probs ~ [0.45, 0.05, 0.50]: aaa would pass tau=0.4, but
        // no_bird is the argmax, so the policy must reject.
        val result = policy.onWindow(floatArrayOf(-0.799f, -2.996f, -0.693f))
        assertEquals(RecognitionResult.NotBird, result)
    }

    @Test
    fun smoothingAveragesLastThreeWindows() {
        val policy = RecognitionPolicy(album, tau = 0.5, temperature = 1.0, smoothingWindow = 3)
        val strong = logitsFor(0.9)
        val weak = logitsFor(0.4)

        // Means after each window: 0.9, 0.65, 0.5667 -> all accepted.
        assertTrue(policy.onWindow(strong) is RecognitionResult.Accepted)
        assertTrue(policy.onWindow(weak) is RecognitionResult.Accepted)
        assertTrue(policy.onWindow(weak) is RecognitionResult.Accepted)

        // The oldest strong window leaves the window: mean of 0.4,0.4,0.4.
        assertEquals(RecognitionResult.Uncertain, policy.onWindow(weak))
    }

    @Test
    fun resetClearsSmoothingHistory() {
        val policy = RecognitionPolicy(album, tau = 0.5, temperature = 1.0, smoothingWindow = 3)
        policy.onWindow(logitsFor(0.9))
        policy.reset()
        // Without the reset, mean(0.9, 0.4) = 0.65 would still accept.
        assertEquals(RecognitionResult.Uncertain, policy.onWindow(logitsFor(0.4)))
    }

    @Test
    fun temperatureSoftmaxFlattensWithHigherTemperature() {
        val logits = floatArrayOf(2f, 0f, 0f)
        val sharp = temperatureSoftmax(logits, 1.0)
        val flat = temperatureSoftmax(logits, 4.0)
        assertTrue(sharp[0] > flat[0])
        assertEquals(1.0, sharp.sum(), 1e-9)
        assertEquals(1.0, flat.sum(), 1e-9)
    }

    @Test
    fun topCandidatesNeverIncludeNoBird() {
        val wide =
            AlbumSpec.fromLabels(
                listOf("aaa", "bbb", "ccc", "ddd", AlbumSpec.NO_BIRD),
            )
        val policy = RecognitionPolicy(wide, tau = 0.5, temperature = 1.0, smoothingWindow = 1)
        val result = policy.onWindow(floatArrayOf(3f, 1f, 0.5f, 0.2f, 0f)) as RecognitionResult.Accepted
        assertEquals(3, result.candidates.size)
        assertEquals(listOf("aaa", "bbb", "ccc"), result.candidates.map { it.speciesCode })
    }

    @Test
    fun rejectsWrongLogitsSize() {
        val policy = RecognitionPolicy(album, tau = 0.5, temperature = 1.0, smoothingWindow = 1)
        assertThrows(IllegalArgumentException::class.java) {
            policy.onWindow(floatArrayOf(1f, 2f))
        }
        assertThrows(IllegalArgumentException::class.java) {
            policy.decide(doubleArrayOf(0.5, 0.5))
        }
    }

    @Test
    fun rejectsInvalidParameters() {
        assertThrows(IllegalArgumentException::class.java) {
            RecognitionPolicy(album, tau = 1.5, temperature = 1.0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            RecognitionPolicy(album, tau = 0.5, temperature = 0.0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            RecognitionPolicy(album, tau = 0.5, temperature = 1.0, smoothingWindow = 0)
        }
    }
}
