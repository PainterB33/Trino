package io.github.PainterB33.trino.ui.listen

import io.github.PainterB33.trino.audio.AudioCapture
import io.github.PainterB33.trino.audio.SpectrogramEngine
import io.github.PainterB33.trino.core.RecognitionResult
import io.github.PainterB33.trino.inference.ListenTick
import io.github.PainterB33.trino.inference.ListeningPipeline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Drives the Listen screen: one microphone capture feeds both the live
 * spectrogram and the recognition pipeline, so a single [AudioRecord]
 * is opened per listening.
 *
 * State is exposed through [ui] (phase, latest decision, discovery
 * banner) and spectrogram columns through [columns]. [start] is a
 * no-op while already listening; [stop] ends the session and the last
 * spectrogram image stays static on screen.
 */
@Singleton
class ListenController
    @Inject
    constructor(
        private val audioCapture: AudioCapture,
        private val pipeline: ListeningPipeline,
    ) {
        enum class Phase { IDLE, LISTENING, FAILED }

        data class UiState(
            val phase: Phase = Phase.IDLE,
            val failureReason: String? = null,
            val latestResult: RecognitionResult? = null,
            val tickCount: Int = 0,
            /** Species code of the newest discovery this session, for the banner. */
            val discoveryBanner: String? = null,
        )

        private val _ui = MutableStateFlow(UiState())
        val ui: StateFlow<UiState> = _ui.asStateFlow()

        private val _columns =
            MutableSharedFlow<FloatArray>(
                extraBufferCapacity = COLUMN_BUFFER,
                onBufferOverflow = BufferOverflow.DROP_OLDEST,
            )
        val columns: SharedFlow<FloatArray> = _columns.asSharedFlow()

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private var job: Job? = null

        val isListening: Boolean
            get() = _ui.value.phase == Phase.LISTENING

        fun start() {
            if (job?.isActive == true) return
            val engine = SpectrogramEngine()
            val session = pipeline.newSession()
            _ui.value = UiState(phase = Phase.LISTENING)
            job =
                scope.launch {
                    coroutineScope {
                        launch { collectCaptureState() }
                        launch { collectAudio(engine, session) }
                    }
                }
        }

        fun stop() {
            job?.cancel()
            job = null
            _ui.value = _ui.value.copy(phase = Phase.IDLE, failureReason = null)
        }

        fun release() {
            stop()
            scope.cancel()
        }

        private suspend fun collectAudio(
            engine: SpectrogramEngine,
            session: ListeningPipeline.Session,
        ) {
            audioCapture.start().collect { chunk ->
                for (column in engine.process(chunk)) {
                    _columns.emit(column)
                }
                val tick = pipeline.processChunk(session, chunk, OWNER_ID) ?: return@collect
                onTick(tick)
            }
            // The flow ended without a failure state: back to idle.
            if (_ui.value.phase == Phase.LISTENING) {
                _ui.value = _ui.value.copy(phase = Phase.IDLE)
            }
        }

        private suspend fun collectCaptureState() {
            audioCapture.state.collect { state ->
                val failed = state as? AudioCapture.CaptureState.Failed ?: return@collect
                _ui.value =
                    _ui.value.copy(
                        phase = Phase.FAILED,
                        failureReason = failed.reason,
                    )
            }
        }

        private fun onTick(tick: ListenTick) {
            val discovery = tick.confirmation.discovery?.speciesCode
            _ui.value =
                _ui.value.copy(
                    latestResult = tick.result,
                    tickCount = _ui.value.tickCount + 1,
                    discoveryBanner = discovery ?: _ui.value.discoveryBanner,
                )
        }

        private companion object {
            const val OWNER_ID = "local"
            const val COLUMN_BUFFER = 256
        }
    }
