package io.github.PainterB33.trino.core

import java.time.Instant

/** Everything needed to record one analysis and maybe a discovery. */
data class ConfirmationRequest(
    val ownerId: String,
    val result: RecognitionResult,
    val origin: ListeningOrigin,
    val modelVersion: String,
    val durationMs: Long,
    /** Defaults to [Clock.now] when null. */
    val timestamp: Instant? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    /** Model inference latency in milliseconds, when measured. */
    val inferenceMs: Double? = null,
)

/** Result of [ConfirmDiscovery.confirm]. */
data class Confirmation(
    val listening: ListeningRecord,
    /** Non-null only when a new discovery was persisted. */
    val discovery: Discovery?,
    /** True when the species was already discovered for this owner. */
    val alreadyDiscovered: Boolean,
)

/**
 * Applies the album rules after each recognition:
 *
 * - Every analysis appends a [ListeningRecord] to the history.
 * - A [Discovery] is created only when the origin is [ListeningOrigin.MIC],
 *   the result is [RecognitionResult.Accepted] and the species is not yet
 *   discovered for that owner. FILE and DEMO origins are marked by their
 *   origin and never create real discoveries.
 * - The listening and the discovery are persisted atomically, before any
 *   UI animation, so force-closing the app cannot lose a discovery.
 */
class ConfirmDiscovery(
    private val repository: AlbumRepository,
    private val clock: Clock,
    private val idGenerator: IdGenerator = UuidIdGenerator(),
) {
    suspend fun confirm(request: ConfirmationRequest): Confirmation {
        val timestamp = request.timestamp ?: clock.now()
        val topCandidate = (request.result as? RecognitionResult.Accepted)?.candidates?.firstOrNull()
        val listening =
            ListeningRecord(
                id = idGenerator.newId(),
                ownerId = request.ownerId,
                outcome = request.result.toOutcome(),
                speciesCode = topCandidate?.speciesCode,
                confidence = topCandidate?.probability,
                origin = request.origin,
                timestamp = timestamp,
                modelVersion = request.modelVersion,
                durationMs = request.durationMs,
                lat = request.lat,
                lon = request.lon,
                updatedAt = timestamp,
                inferenceMs = request.inferenceMs,
            )

        var discovery: Discovery? = null
        var alreadyDiscovered = false
        if (request.origin == ListeningOrigin.MIC && topCandidate != null) {
            if (repository.existsDiscovery(request.ownerId, topCandidate.speciesCode)) {
                alreadyDiscovered = true
            } else {
                discovery =
                    Discovery(
                        ownerId = request.ownerId,
                        speciesCode = topCandidate.speciesCode,
                        discoveredAt = timestamp,
                        listeningId = listening.id,
                        updatedAt = timestamp,
                    )
            }
        }

        repository.record(listening, discovery)
        return Confirmation(listening, discovery, alreadyDiscovered)
    }
}
