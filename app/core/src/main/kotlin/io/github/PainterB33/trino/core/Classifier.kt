package io.github.PainterB33.trino.core

/**
 * Runs the on-device model. Implemented by the ONNX Runtime classifier in
 * the app module; kept as an interface so the domain never depends on ONNX.
 *
 * [infer] receives one 5 s window of mono audio at 32 kHz
 * ([AlbumSpec]-aligned length, 160000 samples) and returns the raw logits
 * over the N+1 classes, without temperature applied.
 */
interface Classifier {
    val modelVersion: String

    /** Number of output classes: N species plus `no_bird`. */
    val classCount: Int

    suspend fun infer(waveform: FloatArray): FloatArray
}
