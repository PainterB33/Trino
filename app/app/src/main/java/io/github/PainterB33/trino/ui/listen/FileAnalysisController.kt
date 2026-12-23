package io.github.PainterB33.trino.ui.listen

import android.net.Uri
import android.util.Log
import io.github.PainterB33.trino.audio.FileAudioDecoder
import io.github.PainterB33.trino.core.ConfirmDiscovery
import io.github.PainterB33.trino.core.Discovery
import io.github.PainterB33.trino.core.ListeningOrigin
import io.github.PainterB33.trino.core.RecognitionResult
import io.github.PainterB33.trino.data.account.SessionOwner
import io.github.PainterB33.trino.data.sync.SyncScheduler
import io.github.PainterB33.trino.inference.ListeningPipeline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Analyzes a user-picked audio file (RF-004): decodes it to 32 kHz
 * chunks and feeds them through the same [ListeningPipeline] used for
 * live listening, but with [ListeningOrigin.FILE]. File windows can
 * also produce a discovery, but only after the user confirms it —
 * same rule as the microphone.
 *
 * The reported result is the strongest [RecognitionResult.Accepted]
 * across all analysis windows; when nothing was accepted, the last
 * decision stands. Windows gated as silence produce no inference.
 */
@Singleton
class FileAnalysisController
    @Inject
    constructor(
        private val decoder: FileAudioDecoder,
        private val pipeline: ListeningPipeline,
        private val discoveryConfirmer: ConfirmDiscovery,
        private val sessionOwner: SessionOwner,
        private val syncScheduler: SyncScheduler,
    ) {
        enum class Phase { IDLE, ANALYZING, DONE, FAILED }

        enum class Failure { DECODE, TOO_LONG }

        data class UiState(
            val phase: Phase = Phase.IDLE,
            val failure: Failure? = null,
            val result: RecognitionResult? = null,
            /**
             * New-species candidate for the reported result awaiting
             * the user's confirm tap; the discovery is written only
             * by [confirmPendingDiscovery].
             */
            val pendingDiscovery: Discovery? = null,
            /** Persisted discovery being celebrated; non-null while the overlay plays. */
            val celebration: Discovery? = null,
        )

        private val _ui = MutableStateFlow(UiState())
        val ui: StateFlow<UiState> = _ui.asStateFlow()

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private var job: Job? = null

        @Suppress("TooGenericExceptionCaught") // decode boundary: any failure -> FAILED
        fun analyze(uri: Uri) {
            job?.cancel()
            _ui.value = UiState(phase = Phase.ANALYZING)
            job =
                scope.launch {
                    val ownerId = sessionOwner.current()
                    val session = pipeline.newSession()
                    var last: RecognitionResult? = null
                    var bestAccepted: Pair<Double, RecognitionResult>? = null
                    val pendingBySpecies = mutableMapOf<String, Discovery>()
                    try {
                        decoder.decode(uri).collect { chunk ->
                            when (
                                val event =
                                    pipeline.processChunk(
                                        session,
                                        chunk,
                                        ownerId,
                                        ListeningOrigin.FILE,
                                    )
                            ) {
                                null -> Unit
                                is ListeningPipeline.PipelineEvent.Silent -> Unit
                                is ListeningPipeline.PipelineEvent.Inferred -> {
                                    last = event.tick.result
                                    event.tick.confirmation.pendingDiscovery?.let { pending ->
                                        pendingBySpecies.putIfAbsent(pending.speciesCode, pending)
                                    }
                                    val score = topProbability(event.tick.result)
                                    if (score != null &&
                                        (bestAccepted == null || score > bestAccepted!!.first)
                                    ) {
                                        bestAccepted = score to event.tick.result
                                    }
                                }
                            }
                        }
                        val result = bestAccepted?.second ?: last
                        _ui.value =
                            UiState(
                                phase = Phase.DONE,
                                result = result,
                                pendingDiscovery = pendingFor(result, pendingBySpecies),
                            )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: FileAudioDecoder.FileTooLongException) {
                        Log.d(TAG, "file too long", e)
                        _ui.value = UiState(phase = Phase.FAILED, failure = Failure.TOO_LONG)
                    } catch (e: Exception) {
                        // Decode/inference boundary: any unexpected failure
                        // becomes the FAILED state instead of crashing.
                        Log.w(TAG, "file analysis failed", e)
                        _ui.value = UiState(phase = Phase.FAILED, failure = Failure.DECODE)
                    }
                }
        }

        fun reset() {
            job?.cancel()
            job = null
            _ui.value = UiState()
        }

        fun release() {
            reset()
            scope.cancel()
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

        /** User declined the pending discovery; the file analysis stays in history. */
        fun dismissPendingDiscovery() {
            _ui.value = _ui.value.copy(pendingDiscovery = null)
        }

        fun dismissCelebration() {
            _ui.value = _ui.value.copy(celebration = null)
        }

        private fun pendingFor(
            result: RecognitionResult?,
            pendingBySpecies: Map<String, Discovery>,
        ): Discovery? {
            val speciesCode = (result as? RecognitionResult.Accepted)?.candidates?.firstOrNull()?.speciesCode
            return speciesCode?.let { pendingBySpecies[it] }
        }

        private fun topProbability(result: RecognitionResult): Double? =
            (result as? RecognitionResult.Accepted)?.candidates?.firstOrNull()?.probability

        private companion object {
            const val TAG = "FileAnalysis"
        }
    }
