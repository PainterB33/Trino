package io.github.PainterB33.trino.audio

/**
 * Fixed-capacity ring buffer holding the most recent 32 kHz mono samples.
 * The inference window is the last 5 s; older samples are overwritten.
 * Pure Kotlin so it is JVM-testable.
 */
class CircularBuffer(
    val capacity: Int = WINDOW_5S_32K,
) {
    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    private val data = FloatArray(capacity)
    private var writePos = 0
    private var count = 0

    /** Appends [samples]; when the buffer overflows, the oldest are dropped. */
    fun write(samples: FloatArray) {
        require(samples.isNotEmpty()) { "cannot write an empty chunk" }
        if (samples.size >= capacity) {
            // Keep only the tail that still fits.
            val tail = samples.copyOfRange(samples.size - capacity, samples.size)
            tail.copyInto(data)
            writePos = 0
            count = capacity
            return
        }
        var src = 0
        var remaining = samples.size
        while (remaining > 0) {
            val slot = minOf(remaining, capacity - writePos)
            samples.copyInto(data, writePos, src, src + slot)
            writePos = (writePos + slot) % capacity
            src += slot
            remaining -= slot
        }
        count = minOf(count + samples.size, capacity)
    }

    val size: Int get() = count

    /** True once the buffer holds a full inference window. */
    val isFull: Boolean get() = count == capacity

    /**
     * Returns the [n] most recent samples, oldest first. If fewer than [n]
     * samples were ever written, the front is zero-padded (silence).
     */
    fun latest(n: Int): FloatArray {
        require(n in 1..capacity) { "n must be in 1..$capacity" }
        val out = FloatArray(n)
        val available = minOf(n, count)
        // Most recent sample sits at writePos - 1 (mod capacity).
        var dst = n - 1
        var src = (writePos - 1 + capacity) % capacity
        repeat(available) {
            out[dst--] = data[src]
            src = (src - 1 + capacity) % capacity
        }
        return out
    }

    fun clear() {
        data.fill(0f)
        writePos = 0
        count = 0
    }

    companion object {
        /** 5 s of mono audio at the model rate. */
        const val WINDOW_5S_32K = 160_000

        /** One analysis chunk: 100 ms at 32 kHz. */
        const val CHUNK_100MS_32K = 3_200
    }
}
