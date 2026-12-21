package io.github.PainterB33.trino.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

/**
 * Decodes a user-picked audio file (RF-004) into a stream of mono
 * FloatArray chunks at 32 kHz, ready for
 * [io.github.PainterB33.trino.inference.ListeningPipeline].
 *
 * Uses `MediaExtractor` + `MediaCodec` so compressed formats (m4a, mp3,
 * ogg…) work without any storage permission — the `OpenDocument` picker
 * grants a per-URI read grant. Channels are downmixed by averaging and
 * non-32 kHz sources go through [PolyphaseResampler]. Files longer than
 * [MAX_OUTPUT_SAMPLES] fail with [FileTooLongException].
 */
@Singleton
class FileAudioDecoder
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
    ) {
        /** Thrown when the decoded audio exceeds [MAX_OUTPUT_SAMPLES]. */
        class FileTooLongException : IOException("audio file too long")

        /**
         * Emits resampled 32 kHz mono chunks as they are decoded; the flow
         * completes at end of stream and fails on decode errors.
         */
        @Suppress("TooGenericExceptionCaught", "SwallowedException")
        fun decode(uri: Uri): Flow<FloatArray> =
            callbackFlow {
                val producer = this
                launch(Dispatchers.IO) {
                    try {
                        decodeBlocking(uri) { chunk -> producer.send(chunk) }
                        producer.close()
                    } catch (e: CancellationException) {
                        producer.close()
                    } catch (e: Exception) {
                        producer.close(e)
                    }
                }
                awaitClose { }
            }

        private suspend fun decodeBlocking(
            uri: Uri,
            emit: suspend (FloatArray) -> Unit,
        ) {
            var extractor: MediaExtractor? = null
            var codec: MediaCodec? = null
            try {
                extractor = MediaExtractor()
                extractor.setDataSource(context, uri, null)
                val track = firstAudioTrack(extractor)
                if (track < 0) throw IOException("no audio track")
                for (i in 0 until extractor.trackCount) extractor.unselectTrack(i)
                extractor.selectTrack(track)

                val mime =
                    extractor
                        .getTrackFormat(track)
                        .getString(MediaFormat.KEY_MIME)
                        ?: throw IOException("audio track has no mime type")
                codec = MediaCodec.createDecoderByType(mime)
                codec.configure(extractor.getTrackFormat(track), null, null, 0)
                codec.start()

                decodeLoop(extractor, codec, emit)
            } finally {
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                runCatching { extractor?.release() }
            }
        }

        private fun firstAudioTrack(extractor: MediaExtractor): Int {
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
                if (mime?.startsWith("audio/") == true) return i
            }
            return -1
        }

        private class DecodeState {
            var pcm: PcmFormat? = null
            var resampler: PolyphaseResampler? = null
            var emittedSamples = 0L
        }

        private suspend fun decodeLoop(
            extractor: MediaExtractor,
            codec: MediaCodec,
            emit: suspend (FloatArray) -> Unit,
        ) {
            val bufferInfo = MediaCodec.BufferInfo()
            val state = DecodeState()
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                if (!inputDone) inputDone = queueInput(extractor, codec)
                when (val outIndex = codec.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED,
                    MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED,
                    MediaCodec.INFO_TRY_AGAIN_LATER,
                    -> Unit
                    else ->
                        if (outIndex >= 0) {
                            outputDone = drainOutput(codec, outIndex, bufferInfo, state, emit)
                        }
                }
            }
            state.resampler?.flush()?.let { push(state, it, emit) }
        }

        /** Queues one compressed sample; returns true once EOS is queued. */
        private fun queueInput(
            extractor: MediaExtractor,
            codec: MediaCodec,
        ): Boolean {
            val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
            if (inIndex < 0) return false
            val input = codec.getInputBuffer(inIndex)!!
            val size = extractor.readSampleData(input, 0)
            val eos = size < 0
            if (eos) {
                codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            } else {
                codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                extractor.advance()
            }
            return eos
        }

        /** Converts one decoded output buffer to 32 kHz mono and emits it. */
        private suspend fun drainOutput(
            codec: MediaCodec,
            outIndex: Int,
            bufferInfo: MediaCodec.BufferInfo,
            state: DecodeState,
            emit: suspend (FloatArray) -> Unit,
        ): Boolean {
            val out = codec.getOutputBuffer(outIndex)!!
            if (state.pcm == null) {
                state.pcm = PcmFormat.of(codec.outputFormat)
                state.resampler =
                    if (state.pcm!!.sampleRate != TARGET_RATE) {
                        PolyphaseResampler(state.pcm!!.sampleRate)
                    } else {
                        null
                    }
            }
            val mono = state.pcm!!.toMono(out, bufferInfo.size)
            // Codecs can emit sub-frame or empty buffers; the resampler
            // rejects empty input, so skip them entirely.
            if (mono.isNotEmpty()) {
                push(state, state.resampler?.process(mono) ?: mono, emit)
            }
            codec.releaseOutputBuffer(outIndex, false)
            return bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
        }

        private suspend fun push(
            state: DecodeState,
            chunk: FloatArray,
            emit: suspend (FloatArray) -> Unit,
        ) {
            if (chunk.isEmpty()) return
            state.emittedSamples += chunk.size
            if (state.emittedSamples > MAX_OUTPUT_SAMPLES) throw FileTooLongException()
            emit(chunk)
        }

        /** PCM encoding + channel layout of the decoder output. */
        private class PcmFormat(
            val encoding: Int,
            val channelCount: Int,
            val sampleRate: Int,
        ) {
            /** Reads `size` bytes of interleaved PCM and returns mono floats. */
            fun toMono(
                buffer: ByteBuffer,
                size: Int,
            ): FloatArray {
                buffer.order(ByteOrder.LITTLE_ENDIAN)
                val end = min(buffer.position() + size, buffer.limit())
                val bytesPerFrame = bytesPerSample() * channelCount
                val frames = (end - buffer.position()) / bytesPerFrame
                val out = FloatArray(frames)
                repeat(frames) { f ->
                    var sum = 0f
                    repeat(channelCount) {
                        sum +=
                            if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
                                buffer.float
                            } else {
                                buffer.short / PCM_FULL_SCALE
                            }
                    }
                    out[f] = sum / channelCount
                }
                return out
            }

            private fun bytesPerSample(): Int =
                if (encoding == AudioFormat.ENCODING_PCM_FLOAT) BYTES_FLOAT else BYTES_SHORT

            companion object {
                fun of(format: MediaFormat): PcmFormat =
                    PcmFormat(
                        encoding =
                            if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                                format.getInteger(MediaFormat.KEY_PCM_ENCODING)
                            } else {
                                AudioFormat.ENCODING_PCM_16BIT
                            },
                        channelCount = intOr(format, MediaFormat.KEY_CHANNEL_COUNT, 1),
                        sampleRate = intOr(format, MediaFormat.KEY_SAMPLE_RATE, TARGET_RATE),
                    )

                /** `getInteger(key, default)` needs API 29; minSdk is 26. */
                private fun intOr(
                    format: MediaFormat,
                    key: String,
                    default: Int,
                ): Int = if (format.containsKey(key)) format.getInteger(key) else default

                private const val PCM_FULL_SCALE = 32768f
                private const val BYTES_SHORT = 2
                private const val BYTES_FLOAT = 4
            }
        }

        private companion object {
            const val TARGET_RATE = 32_000
            const val TIMEOUT_US = 10_000L

            /** ~10 minutes at 32 kHz mono — generous for a portfolio clip. */
            const val MAX_OUTPUT_SAMPLES = TARGET_RATE * 600
        }
    }
