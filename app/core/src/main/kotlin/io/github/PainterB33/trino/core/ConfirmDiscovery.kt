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
    /**
     * Discovery awaiting explicit user confirmation; null when the
     * species was already discovered or the result/origin cannot
     * create one. It is NOT persisted yet — call
     * [ConfirmDiscovery.persistDiscovery] to store it.
     */
    val pendingDiscovery: Discovery?,
    /** True when the species was already discovered for this owner. */
    val alreadyDiscovered: Boolean,
)

/**
 * Applies the album rules after each recognition:
 *
 * - Every analysis appends a [ListeningRecord] to the history.
 * - A MIC [RecognitionResult.Accepted] for a species that is not yet
 *   discovered produces a [Confirmation.pendingDiscovery] that only
 *   becomes a real [Discovery] when the user confirms it through
 *   [persistDiscovery]. FILE and DEMO origins are marked by their
 *   origin and never produce discoveries.
 * - The listening is persisted immediately; the discovery is written
 *   in its own atomic insert before any UI animation, so a
 *   force-close cannot lose a confirmed discovery.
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

        var pendingDiscovery: Discovery? = null
        var alreadyDiscovered = false
        if (request.origin == ListeningOrigin.MIC && topCandidate != null) {
            if (repository.existsDiscovery(request.ownerId, topCandidate.speciesCode)) {
                alreadyDiscovered = true
            } else {
                pendingDiscovery =
                    Discovery(
                        ownerId = request.ownerId,
                        speciesCode = topCandidate.speciesCode,
                        discoveredAt = timestamp,
                        listeningId = listening.id,
                        updatedAt = timestamp,
                    )
            }
        }

        repository.record(listening, null)
        return Confirmation(listening, pendingDiscovery, alreadyDiscovered)
    }

    /**
     * Persists [pending] after the user confirms the discovery, with
     * fresh timestamps. Returns the stored [Discovery], or null when
     * the species was already discovered meanwhile — a species is
     * discovered once per owner no matter how many times it is
     * confirmed.
     */
    suspend fun persistDiscovery(pending: Discovery): Discovery? {
        val now = clock.now()
        val stored = pending.copy(discoveredAt = now, updatedAt = now)
        return if (repository.addDiscovery(stored)) stored else null
    }
}
