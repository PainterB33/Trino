package io.github.PainterB33.trino.inference

import io.github.PainterB33.trino.audio.AudioSource
import io.github.PainterB33.trino.audio.CircularBuffer
import io.github.PainterB33.trino.core.Classifier
import io.github.PainterB33.trino.core.ConfirmDiscovery
import io.github.PainterB33.trino.core.Confirmation
import io.github.PainterB33.trino.core.ConfirmationRequest
import io.github.PainterB33.trino.core.ListeningOrigin
import io.github.PainterB33.trino.core.RecognitionPolicy
import io.github.PainterB33.trino.core.RecognitionResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Live listening pipeline: microphone chunks -> 5 s window -> model ->
 * recognition policy -> album rules.
 *
 * Once the [CircularBuffer] holds a full window, inference runs every
 * [INFER_EVERY_SAMPLES] input samples (1 s at 32 kHz) over the most
 * recent [ModelMeta.windowSamples]. Each inference is timed with
 * `nanoTime` and the latency is stored on the resulting
 * [io.github.PainterB33.trino.core.ListeningRecord] (RNF-017 — no audio
 * is ever persisted).
 *
 * Each call to [listen] creates a fresh [RecognitionPolicy], so the
 * smoothing history resets when a new listening starts. Collect the
 * flow once per listening session.
 */
@Singleton
class ListeningSession
    @Inject
    constructor(
        private val audioSource: AudioSource,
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

        fun listen(ownerId: String): Flow<Tick> =
            flow {
                val policy =
                    RecognitionPolicy(
                        album = modelMeta.albumSpec,
                        tau = modelMeta.tau,
                        temperature = modelMeta.temperature,
                    )
                val buffer = CircularBuffer(modelMeta.windowSamples)
                val durationMs = modelMeta.windowSamples * MILLIS_PER_SECOND / SAMPLE_RATE
                var samplesSinceWindow = 0
                audioSource.start().collect { chunk ->
                    buffer.write(chunk)
                    samplesSinceWindow += chunk.size
                    if (!buffer.isFull || samplesSinceWindow < INFER_EVERY_SAMPLES) return@collect
                    samplesSinceWindow = 0
                    val window = buffer.latest(modelMeta.windowSamples)
                    val startNanos = System.nanoTime()
                    val logits = classifier.infer(window)
                    val inferenceMs = (System.nanoTime() - startNanos) / NANOS_PER_MS
                    val result = policy.onWindow(logits)
                    val confirmation =
                        confirmDiscovery.confirm(
                            ConfirmationRequest(
                                ownerId = ownerId,
                                result = result,
                                origin = ListeningOrigin.MIC,
                                modelVersion = classifier.modelVersion,
                                durationMs = durationMs,
                                inferenceMs = inferenceMs,
                            ),
                        )
                    emit(Tick(result, inferenceMs, confirmation))
                }
            }

        private companion object {
            const val SAMPLE_RATE = 32_000
            const val INFER_EVERY_SAMPLES = SAMPLE_RATE
            const val MILLIS_PER_SECOND = 1_000L
            const val NANOS_PER_MS = 1_000_000.0
        }
    }
