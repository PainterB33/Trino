package io.github.PainterB33.trino.ui.listen

import io.github.PainterB33.trino.audio.AudioCapture
import io.github.PainterB33.trino.audio.SpectrogramEngine
import io.github.PainterB33.trino.core.ConfirmDiscovery
import io.github.PainterB33.trino.core.Discovery
import io.github.PainterB33.trino.core.RecognitionResult
import io.github.PainterB33.trino.data.account.SessionOwner
import io.github.PainterB33.trino.data.sync.SyncScheduler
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
        private val discoveryConfirmer: ConfirmDiscovery,
        private val sessionOwner: SessionOwner,
        private val syncScheduler: SyncScheduler,
    ) {
        enum class Phase { IDLE, LISTENING, FAILED }

        data class UiState(
            val phase: Phase = Phase.IDLE,
            val failureReason: String? = null,
            val latestResult: RecognitionResult? = null,
            val tickCount: Int = 0,
            /**
             * New-species candidate awaiting the user's confirm tap.
             * The listening is already recorded; the discovery is not
             * written until [confirmPendingDiscovery] succeeds.
             */
            val pendingDiscovery: Discovery? = null,
            /** Persisted discovery being celebrated; non-null while the overlay plays. */
            val celebration: Discovery? = null,
            /** Last pipeline event saw only silence (no model inference). */
            val silent: Boolean = false,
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
        private var eventsWithoutAccept = 0

        val isListening: Boolean
            get() = _ui.value.phase == Phase.LISTENING

        fun start() {
            if (job?.isActive == true) return
            val engine = SpectrogramEngine()
            val session = pipeline.newSession()
            _ui.value = UiState(phase = Phase.LISTENING)
            eventsWithoutAccept = 0
            job =
                scope.launch {
                    val ownerId = sessionOwner.current()
                    coroutineScope {
                        launch { collectCaptureState() }
                        launch { collectAudio(engine, session, ownerId) }
                    }
                }
        }

        fun stop() {
            job?.cancel()
            job = null
            _ui.value =
                _ui.value.copy(phase = Phase.IDLE, failureReason = null, silent = false)
        }

        fun release() {
            stop()
            scope.cancel()
        }

        private suspend fun collectAudio(
            engine: SpectrogramEngine,
            session: ListeningPipeline.Session,
            ownerId: String,
        ) {
            audioCapture.start().collect { chunk ->
                for (column in engine.process(chunk)) {
                    _columns.emit(column)
                }
                when (val event = pipeline.processChunk(session, chunk, ownerId)) {
                    null -> Unit
                    is ListeningPipeline.PipelineEvent.Silent -> onSilent()
                    is ListeningPipeline.PipelineEvent.Inferred -> onTick(event.tick)
                }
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

        private fun onSilent() {
            _ui.value = _ui.value.copy(silent = true)
            eventsWithoutAccept++
            if (eventsWithoutAccept >= MAX_EVENTS_WITHOUT_ACCEPT) {
                stop()
            }
        }

        private fun onTick(tick: ListenTick) {
            _ui.value =
                _ui.value.copy(
                    latestResult = tick.result,
                    tickCount = _ui.value.tickCount + 1,
                    pendingDiscovery =
                        tick.confirmation.pendingDiscovery ?: _ui.value.pendingDiscovery,
                    silent = false,
                )
            // A confident verdict ends the session: an accepted species
            // is the answer, and a confident not-a-bird is final too —
            // staying alive would only give noise more chances to flip
            // the result. Only Uncertain keeps listening.
            if (tick.result is RecognitionResult.Accepted ||
                tick.result == RecognitionResult.NotBird
            ) {
                stop()
                return
            }
            // Give up honestly instead of guessing forever: after enough
            // analyzed windows (or silent stretches) without a verdict,
            // end the session and keep the last message.
            eventsWithoutAccept++
            if (eventsWithoutAccept >= MAX_EVENTS_WITHOUT_ACCEPT) {
                stop()
            }
        }

        /**
         * User confirmed the pending discovery: the row is written
         * first (single atomic insert), then [UiState.celebration] is
         * set so the UI can play the reveal — a force-close between
         * the write and the animation loses nothing.
         */
        fun confirmPendingDiscovery() {
            val pending = _ui.value.pendingDiscovery ?: return
            scope.launch {
                val stored = discoveryConfirmer.persistDiscovery(pending)
                if (stored != null) syncScheduler.enqueueNow()
                _ui.value =
                    _ui.value.copy(
                        pendingDiscovery = null,
                        celebration = stored ?: _ui.value.celebration,
                    )
            }
        }

        /** User declined the pending discovery; the listening stays in history. */
        fun dismissPendingDiscovery() {
            _ui.value = _ui.value.copy(pendingDiscovery = null)
        }

        fun dismissCelebration() {
            _ui.value = _ui.value.copy(celebration = null)
        }

        private companion object {
            const val COLUMN_BUFFER = 256

            /**
             * Pipeline events (~1/s: inferences or silence gates) without
             * a verdict before the session stops on its own — roughly
             * 20 s of listening.
             */
            const val MAX_EVENTS_WITHOUT_ACCEPT = 20
        }
    }
