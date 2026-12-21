package io.github.PainterB33.trino.inference

import io.github.PainterB33.trino.audio.CircularBuffer
import io.github.PainterB33.trino.core.Classifier
import io.github.PainterB33.trino.core.ConfirmDiscovery
import io.github.PainterB33.trino.core.Confirmation
import io.github.PainterB33.trino.core.ConfirmationRequest
import io.github.PainterB33.trino.core.ListeningOrigin
import io.github.PainterB33.trino.core.RecognitionPolicy
import io.github.PainterB33.trino.core.RecognitionResult
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared chunk-processing core of the listening pipeline.
 *
 * Both [ListeningSession] (headless flow) and the listen UI controller
 * feed the same 32 kHz chunks through a [Session]: a [CircularBuffer]
 * keeps the last 5 s, and every [INFER_EVERY_SAMPLES] input samples
 * (1 s) the window goes to the classifier, the [RecognitionPolicy]
 * decides and [ConfirmDiscovery] persists the listening — with the
 * `nanoTime`-measured inference latency attached (RNF-017).
 *
 * A [Session] holds the per-listening state (policy smoothing history,
 * buffer, sample counter); create one per listening via [newSession].
 */
@Singleton
class ListeningPipeline
    @Inject
    constructor(
        private val classifier: Classifier,
        private val modelMeta: ModelMeta,
        private val confirmDiscovery: ConfirmDiscovery,
    ) {
        /** One completed analysis: decision, latency and persisted records. */
        data class Tick(
            val result: RecognitionResult,
            val inferenceMs: Double,
            val confirmation: Confirmation,
        )

        class Session internal constructor(
            internal val policy: RecognitionPolicy,
            internal val buffer: CircularBuffer,
            internal val durationMs: Long,
        ) {
            internal var samplesSinceWindow = 0
        }

        fun newSession(): Session =
            Session(
                policy =
                    RecognitionPolicy(
                        album = modelMeta.albumSpec,
                        tau = modelMeta.tau,
                        temperature = modelMeta.temperature,
                    ),
                buffer = CircularBuffer(modelMeta.windowSamples),
                durationMs = modelMeta.windowSamples * MILLIS_PER_SECOND / SAMPLE_RATE,
            )

        /**
         * Feeds one audio chunk. Returns a [Tick] when an inference just
         * completed, null otherwise.
         */
        suspend fun processChunk(
            session: Session,
            chunk: FloatArray,
            ownerId: String,
        ): Tick? {
            session.buffer.write(chunk)
            session.samplesSinceWindow += chunk.size
            if (!session.buffer.isFull || session.samplesSinceWindow < INFER_EVERY_SAMPLES) {
                return null
            }
            session.samplesSinceWindow = 0
            val window = session.buffer.latest(modelMeta.windowSamples)
            val startNanos = System.nanoTime()
            val logits = classifier.infer(window)
            val inferenceMs = (System.nanoTime() - startNanos) / NANOS_PER_MS
            val result = session.policy.onWindow(logits)
            val confirmation =
                confirmDiscovery.confirm(
                    ConfirmationRequest(
                        ownerId = ownerId,
                        result = result,
                        origin = ListeningOrigin.MIC,
                        modelVersion = classifier.modelVersion,
                        durationMs = session.durationMs,
                        inferenceMs = inferenceMs,
                    ),
                )
            return Tick(result, inferenceMs, confirmation)
        }

        private companion object {
            const val SAMPLE_RATE = 32_000
            const val INFER_EVERY_SAMPLES = SAMPLE_RATE
            const val MILLIS_PER_SECOND = 1_000L
            const val NANOS_PER_MS = 1_000_000.0
        }
    }
