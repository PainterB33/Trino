package io.github.PainterB33.trino.ui.spectrogram

import io.github.PainterB33.trino.audio.AudioSource
import io.github.PainterB33.trino.audio.SpectrogramEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bridges [AudioSource] chunks into spectrogram columns.
 *
 * [start] collects the audio flow on a background scope, runs each
 * chunk through [SpectrogramEngine] and emits the resulting columns on
 * [columns] (oldest dropped if the consumer falls behind — the view
 * only needs the latest image). [stop] cancels the collection and
 * resets the engine so the next start shows a clean image.
 */
@Singleton
class SpectrogramController
    @Inject
    constructor(
        private val audioSource: AudioSource,
        private val engine: SpectrogramEngine,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private var job: Job? = null

        private val _columns =
            MutableSharedFlow<FloatArray>(
                extraBufferCapacity = COLUMN_BUFFER,
                onBufferOverflow = BufferOverflow.DROP_OLDEST,
            )
        val columns: SharedFlow<FloatArray> = _columns

        val isRunning: Boolean
            get() = job?.isActive == true

        fun start() {
            if (job?.isActive == true) return
            job =
                scope.launch {
                    audioSource.start().collect { chunk ->
                        for (column in engine.process(chunk)) {
                            _columns.emit(column)
                        }
                    }
                }
        }

        fun stop() {
            job?.cancel()
            job = null
            engine.reset()
        }

        fun release() {
            stop()
            scope.cancel()
        }

        private companion object {
            const val COLUMN_BUFFER = 256
        }
    }
