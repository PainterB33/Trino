package io.github.PainterB33.trino.audio

import kotlinx.coroutines.flow.Flow

/** Source of 32 kHz mono PCM chunks, ~100 ms each. */
fun interface AudioSource {
    fun start(): Flow<FloatArray>
}
