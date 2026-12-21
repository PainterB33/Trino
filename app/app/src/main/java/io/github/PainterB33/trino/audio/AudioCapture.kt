package io.github.PainterB33.trino.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Microphone capture for the listening pipeline.
 *
 * Tries 32000 Hz first (the model rate); falls back to 48000 or 44100 and
 * resamples to 32 kHz with [PolyphaseResampler]. Source prefers raw
 * UNPROCESSED and falls back to the platform-preferred source
 * (UNPROCESSED if reported, else VOICE_RECOGNITION) when it cannot
 * be opened.
 * Emits mono FloatArray chunks of ~100 ms at 32 kHz on [Dispatchers.IO].
 */
@Singleton
class AudioCapture
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
    ) : AudioSource {
        sealed interface CaptureState {
            data object Idle : CaptureState

            data class Running(
                val sampleRate: Int,
            ) : CaptureState

            data class Failed(
                val reason: String,
            ) : CaptureState
        }

        private val _state = MutableStateFlow<CaptureState>(CaptureState.Idle)
        val state: StateFlow<CaptureState> = _state.asStateFlow()

        fun hasMicPermission(): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED

        /**
         * Starts capturing. Each collector gets its own [AudioRecord]; the
         * flow completes when the collector is cancelled. Fails with
         * [CaptureState.Failed] (and an empty flow) when the permission is
         * missing or no usable input config exists — it never crashes.
         */
        override fun start(): Flow<FloatArray> =
            callbackFlow {
                if (!hasMicPermission()) {
                    _state.value = CaptureState.Failed("microphone permission not granted")
                    close()
                    return@callbackFlow
                }
                val session = withContext(Dispatchers.IO) { openSession() }
                if (session == null) {
                    _state.value = CaptureState.Failed("no supported microphone configuration")
                    close()
                    return@callbackFlow
                }
                _state.value = CaptureState.Running(session.sampleRate)
                val job = launch(Dispatchers.IO) { readLoop(session) }
                awaitClose {
                    job.cancel()
                    runCatching { session.record.stop() }
                    session.record.release()
                    if (_state.value !is CaptureState.Failed) {
                        _state.value = CaptureState.Idle
                    }
                }
            }

        private class Session(
            val record: AudioRecord,
            val sampleRate: Int,
            val resampler: PolyphaseResampler?,
        )

        private fun openSession(): Session? {
            // Raw UNPROCESSED first (no AGC/noise-suppression coloring the
            // spectrogram); devices that can't open it fall back to the
            // platform-preferred source. A debug override wins outright.
            // Devices that explicitly report no UNPROCESSED support skip
            // straight to the fallback — some HALs accept the source but
            // deliver digital silence.
            val sources =
                MicSourceOverride.forcedSource?.let { intArrayOf(it) }
                    ?: preferredSources()
            for (source in sources) {
                for (rate in SAMPLE_RATE_CANDIDATES) {
                    openSessionAt(rate, source)?.let { return it }
                }
            }
            return null
        }

        private fun preferredSources(): IntArray {
            val audioManager = context.getSystemService(AudioManager::class.java)
            val unprocessedBlocked =
                audioManager
                    ?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)
                    ?.equals("false", ignoreCase = true) == true
            return if (unprocessedBlocked) {
                intArrayOf(autoSource())
            } else {
                intArrayOf(MediaRecorder.AudioSource.UNPROCESSED, autoSource()).distinct().toIntArray()
            }
        }

        private fun autoSource(): Int {
            val audioManager = context.getSystemService(AudioManager::class.java)
            return if (audioManager
                    ?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)
                    ?.equals("true", ignoreCase = true) == true
            ) {
                MediaRecorder.AudioSource.UNPROCESSED
            } else {
                MediaRecorder.AudioSource.VOICE_RECOGNITION
            }
        }

        private fun openSessionAt(
            rate: Int,
            source: Int,
        ): Session? {
            val permissionGranted =
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
            val minBuffer =
                AudioRecord.getMinBufferSize(
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                )
            val chunkBytes = rate / CHUNKS_PER_SECOND * BYTES_PER_SAMPLE
            val bufferSize = maxOf(minBuffer, chunkBytes * 2)
            val record =
                if (permissionGranted && minBuffer > 0) {
                    try {
                        AudioRecord(
                            source,
                            rate,
                            AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                            bufferSize,
                        )
                    } catch (_: RuntimeException) {
                        null
                    }
                } else {
                    null
                }
            return when {
                record == null -> null
                record.state != AudioRecord.STATE_INITIALIZED -> {
                    record.release()
                    null
                }
                else -> {
                    val resampler =
                        if (rate == PolyphaseResampler.OUTPUT_RATE) null else PolyphaseResampler(rate)
                    Session(record, rate, resampler)
                }
            }
        }

        private suspend fun ProducerScope<FloatArray>.readLoop(session: Session) {
            val record = session.record
            val chunkSamples = session.sampleRate / CHUNKS_PER_SECOND
            val shorts = ShortArray(chunkSamples)
            try {
                record.startRecording()
            } catch (_: IllegalStateException) {
                _state.value = CaptureState.Failed("AudioRecord failed to start")
                close()
                return
            }
            while (isActive) {
                val floats = readChunk(record, shorts) ?: break
                val out = session.resampler?.process(floats) ?: floats
                send(out)
            }
            // The loop only exits on cancel or a dead input; in the latter
            // case close the flow so collectors are not left hanging.
            if (isActive) {
                if (_state.value !is CaptureState.Failed) {
                    _state.value = CaptureState.Failed("audio input stopped")
                }
                close()
            }
        }

        /** Reads one chunk; returns null when capture must stop. */
        private fun readChunk(
            record: AudioRecord,
            shorts: ShortArray,
        ): FloatArray? {
            var result: FloatArray? = null
            var done = false
            while (!done) {
                val read = record.read(shorts, 0, shorts.size)
                when {
                    read >= 0 -> {
                        result = FloatArray(read) { shorts[it] / PCM_FULL_SCALE }
                        done = true
                    }
                    read == AudioRecord.ERROR_DEAD_OBJECT -> {
                        _state.value = CaptureState.Failed("audio input died")
                        done = true
                    }
                    read == AudioRecord.ERROR_INVALID_OPERATION ||
                        read == AudioRecord.ERROR_BAD_VALUE -> done = true
                    // Other negative codes are transient; keep reading.
                }
            }
            return result
        }

        private companion object {
            val SAMPLE_RATE_CANDIDATES = intArrayOf(32_000, 48_000, 44_100)
            const val CHUNKS_PER_SECOND = 10
            const val BYTES_PER_SAMPLE = 2
            const val PCM_FULL_SCALE = 32768f
        }
    }
