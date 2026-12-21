package io.github.PainterB33.trino.core

import kotlin.math.exp

/**
 * Turns raw model logits into a [RecognitionResult] following the
 * calibrated acceptance policy:
 *
 * 1. Apply the calibration temperature and softmax to get probabilities
 *    over the N+1 classes.
 * 2. Average the probabilities of the last [smoothingWindow] windows.
 * 3. Accept a species iff the argmax over the N+1 smoothed probabilities
 *    is not `no_bird` and the max species probability is >= [tau].
 *    The candidates are the top-3 species.
 *
 * [tau] and [temperature] come from `model_meta.json` and are fixed at
 * export time; they are never tuned on test data.
 */
class RecognitionPolicy(
    private val album: AlbumSpec,
    private val tau: Double,
    private val temperature: Double,
    private val smoothingWindow: Int = DEFAULT_SMOOTHING_WINDOW,
) {
    init {
        require(tau in 0.0..1.0) { "tau must be in [0, 1]" }
        require(temperature > 0.0) { "temperature must be positive" }
        require(smoothingWindow >= 1) { "smoothingWindow must be >= 1" }
    }

    private val recentProbabilities = ArrayDeque<DoubleArray>()

    /**
     * Feeds the logits of one 5 s window and returns the decision based on
     * the mean probabilities of the most recent windows.
     */
    fun onWindow(logits: FloatArray): RecognitionResult {
        require(logits.size == album.classCount) {
            "expected ${album.classCount} logits, got ${logits.size}"
        }
        val probabilities = temperatureSoftmax(logits, temperature)
        recentProbabilities.addLast(probabilities)
        while (recentProbabilities.size > smoothingWindow) {
            recentProbabilities.removeFirst()
        }
        return decide(average(recentProbabilities))
    }

    /** Clears the smoothing history (e.g. when a new listening starts). */
    fun reset() {
        recentProbabilities.clear()
    }

    /** Decides on an already-smoothed probability vector over N+1 classes. */
    fun decide(probabilities: DoubleArray): RecognitionResult {
        require(probabilities.size == album.classCount) {
            "expected ${album.classCount} probabilities, got ${probabilities.size}"
        }
        val argmax = probabilities.indices.maxBy { probabilities[it] }
        val topSpecies =
            (0 until album.noBirdIndex)
                .sortedByDescending { probabilities[it] }
                .take(TOP_CANDIDATES)
        val best = topSpecies.first()
        return when {
            album.isNoBirdIndex(argmax) -> RecognitionResult.NotBird
            probabilities[best] < tau -> RecognitionResult.Uncertain
            else ->
                RecognitionResult.Accepted(
                    topSpecies.map { SpeciesCandidate(album.speciesCodeAt(it), probabilities[it]) },
                )
        }
    }

    companion object {
        const val DEFAULT_SMOOTHING_WINDOW = 3
        const val TOP_CANDIDATES = 3
    }
}

internal fun temperatureSoftmax(
    logits: FloatArray,
    temperature: Double,
): DoubleArray {
    val scaled = DoubleArray(logits.size) { logits[it] / temperature }
    val max = scaled.max()
    val exps = DoubleArray(logits.size) { exp(scaled[it] - max) }
    val sum = exps.sum()
    return DoubleArray(logits.size) { exps[it] / sum }
}

private fun average(vectors: Collection<DoubleArray>): DoubleArray {
    val size = vectors.first().size
    val result = DoubleArray(size)
    for (vector in vectors) {
        for (i in 0 until size) result[i] += vector[i]
    }
    val count = vectors.size.toDouble()
    for (i in 0 until size) result[i] /= count
    return result
}
