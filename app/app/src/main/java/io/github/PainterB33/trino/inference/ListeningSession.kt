package io.github.PainterB33.trino.inference

import io.github.PainterB33.trino.audio.AudioSource
import io.github.PainterB33.trino.core.Classifier
import io.github.PainterB33.trino.core.ConfirmDiscovery
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject
import javax.inject.Singleton

typealias ListenTick = ListeningPipeline.Tick

/**
 * Headless listening flow: microphone chunks -> 5 s window -> model ->
 * recognition policy -> album rules. Delegates the per-chunk work to
 * [ListeningPipeline], shared with the listen UI controller.
 *
 * Each call to [listen] creates a fresh pipeline session, so the
 * smoothing history resets when a new listening starts. Collect the
 * flow once per listening session.
 */
@Singleton
class ListeningSession
    @Inject
    constructor(
        private val audioSource: AudioSource,
        classifier: Classifier,
        modelMeta: ModelMeta,
        confirmDiscovery: ConfirmDiscovery,
    ) {
        private val pipeline = ListeningPipeline(classifier, modelMeta, confirmDiscovery)

        fun listen(ownerId: String): Flow<ListenTick> =
            flow {
                val session = pipeline.newSession()
                audioSource.start().collect { chunk ->
                    when (val event = pipeline.processChunk(session, chunk, ownerId)) {
                        is ListeningPipeline.PipelineEvent.Inferred -> emit(event.tick)
                        else -> Unit
                    }
                }
            }
    }
