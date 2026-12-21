package io.github.PainterB33.trino.ui.listen

import android.net.Uri
import android.util.Log
import io.github.PainterB33.trino.audio.FileAudioDecoder
import io.github.PainterB33.trino.core.ListeningOrigin
import io.github.PainterB33.trino.core.RecognitionResult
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
 * live listening, but with [ListeningOrigin.FILE] so results are
 * recorded as file analyses and never create album discoveries.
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
    ) {
        enum class Phase { IDLE, ANALYZING, DONE, FAILED }

        enum class Failure { DECODE, TOO_LONG }

        data class UiState(
            val phase: Phase = Phase.IDLE,
            val failure: Failure? = null,
            val result: RecognitionResult? = null,
            /** Inferences actually run (silent windows are excluded). */
            val windowsAnalyzed: Int = 0,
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
                    val session = pipeline.newSession()
                    var inferences = 0
                    var last: RecognitionResult? = null
                    var bestAccepted: Pair<Double, RecognitionResult>? = null
                    try {
                        decoder.decode(uri).collect { chunk ->
                            when (
                                val event =
                                    pipeline.processChunk(
                                        session,
                                        chunk,
                                        OWNER_ID,
                                        ListeningOrigin.FILE,
                                    )
                            ) {
                                null -> Unit
                                is ListeningPipeline.PipelineEvent.Silent -> Unit
                                is ListeningPipeline.PipelineEvent.Inferred -> {
                                    inferences++
                                    last = event.tick.result
                                    val score = topProbability(event.tick.result)
                                    if (score != null &&
                                        (bestAccepted == null || score > bestAccepted!!.first)
                                    ) {
                                        bestAccepted = score to event.tick.result
                                    }
                                }
                            }
                        }
                        _ui.value =
                            UiState(
                                phase = Phase.DONE,
                                result = bestAccepted?.second ?: last,
                                windowsAnalyzed = inferences,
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

        private fun topProbability(result: RecognitionResult): Double? =
            (result as? RecognitionResult.Accepted)?.candidates?.firstOrNull()?.probability

        private companion object {
            const val OWNER_ID = "local"
            const val TAG = "FileAnalysis"
        }
    }
