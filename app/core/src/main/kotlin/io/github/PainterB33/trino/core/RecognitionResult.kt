package io.github.PainterB33.trino.core

/** One of the top species candidates of an accepted recognition. */
data class SpeciesCandidate(
    val speciesCode: String,
    val probability: Double,
)

/**
 * Outcome of the recognition policy for one analysis window.
 *
 * - [Accepted]: a species passed the calibrated threshold; carries the
 *   top-3 species candidates.
 * - [Uncertain]: a species won the argmax but stayed below the threshold.
 * - [NotBird]: `no_bird` won the argmax over all N+1 classes.
 */
sealed interface RecognitionResult {
    data class Accepted(
        val candidates: List<SpeciesCandidate>,
    ) : RecognitionResult

    data object Uncertain : RecognitionResult

    data object NotBird : RecognitionResult
}

/** Coarse outcome persisted with every listening for the local log. */
enum class ListeningOutcome {
    ACCEPTED,
    UNCERTAIN,
    NOT_BIRD,
}

fun RecognitionResult.toOutcome(): ListeningOutcome =
    when (this) {
        is RecognitionResult.Accepted -> ListeningOutcome.ACCEPTED
        RecognitionResult.Uncertain -> ListeningOutcome.UNCERTAIN
        RecognitionResult.NotBird -> ListeningOutcome.NOT_BIRD
    }
