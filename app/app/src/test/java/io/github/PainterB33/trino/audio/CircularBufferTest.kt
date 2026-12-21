package io.github.PainterB33.trino.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CircularBufferTest {
    private fun ramp(
        start: Int,
        count: Int,
    ): FloatArray = FloatArray(count) { (start + it).toFloat() }

    @Test
    fun latestReturnsSamplesOldestFirst() {
        val buffer = CircularBuffer(capacity = 8)
        buffer.write(ramp(0, 5))

        assertArrayEquals(ramp(0, 5), buffer.latest(5), 0f)
        assertEquals(5, buffer.size)
        assertFalse(buffer.isFull)
    }

    @Test
    fun wrapsAroundAndKeepsMostRecent() {
        val buffer = CircularBuffer(capacity = 8)
        buffer.write(ramp(0, 8))
        buffer.write(ramp(8, 8))

        assertTrue(buffer.isFull)
        assertEquals(8, buffer.size)
        // Most recent 8 samples are 8..15.
        assertArrayEquals(ramp(8, 8), buffer.latest(8), 0f)
    }

    @Test
    fun oversizedWriteKeepsOnlyTheTail() {
        val buffer = CircularBuffer(capacity = 8)
        buffer.write(ramp(0, 20))

        assertArrayEquals(ramp(12, 8), buffer.latest(8), 0f)
        assertTrue(buffer.isFull)
    }

    @Test
    fun latestZeroPadsWhenHistoryIsShort() {
        val buffer = CircularBuffer(capacity = 8)
        buffer.write(ramp(100, 3))

        val out = buffer.latest(5)
        assertEquals(0f, out[0], 0f)
        assertEquals(0f, out[1], 0f)
        assertArrayEquals(floatArrayOf(0f, 0f, 100f, 101f, 102f), out, 0f)
    }

    @Test
    fun clearResetsTheBuffer() {
        val buffer = CircularBuffer(capacity = 8)
        buffer.write(ramp(0, 8))
        buffer.clear()

        assertEquals(0, buffer.size)
        assertFalse(buffer.isFull)
        assertArrayEquals(FloatArray(4), buffer.latest(4), 0f)
    }

    @Test
    fun defaultCapacityHoldsFiveSecondsAt32k() {
        assertEquals(160_000, CircularBuffer.WINDOW_5S_32K)
        assertEquals(3_200, CircularBuffer.CHUNK_100MS_32K)
        val buffer = CircularBuffer()
        buffer.write(FloatArray(CircularBuffer.WINDOW_5S_32K) { it.toFloat() })
        assertTrue(buffer.isFull)
    }
}
