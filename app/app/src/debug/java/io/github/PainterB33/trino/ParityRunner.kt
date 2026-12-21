package io.github.PainterB33.trino

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Environment
import io.github.PainterB33.trino.audio.FirResampler
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

internal data class ParityReport(
    val clipsTotal: Int,
    val top1Match32: Int,
    val top1Match48: Int,
    val maxDiff32: Float,
    val maxDiff48: Float,
    val meanInferenceMs: Double,
    val p95InferenceMs: Double,
    val inferenceRuns: Int,
    val goldenDir: String,
    val errors: List<String>,
)

/**
 * Device parity check: runs the golden clips shipped in
 * bundle.zip through the app's ONNX Runtime path and compares top-1 and
 * logits with golden_expected.json produced on the PC.
 *
 * Golden files are NOT bundled in the APK: the repo-root
 * golden/ folder is pushed to the device (see docs/evidence/parity_check.md).
 */
internal object ParityRunner {
    private const val MODEL_ASSET = "model/model.onnx"
    private const val INPUT_NAME = "waveform"
    private const val GOLDEN_DIR_NAME = "trino_golden"
    private const val WARMUP_RUNS = 3

    fun run(
        context: Context,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): ParityReport {
        val goldenDir =
            findGoldenDir(context)
                ?: error(
                    "golden set not found. Push it with:\n" +
                        "  adb push golden /sdcard/Android/data/" +
                        "${context.packageName}/files/$GOLDEN_DIR_NAME\n" +
                        "or to /sdcard/Download/$GOLDEN_DIR_NAME (needs all-files access).",
                )
        val expected = JSONObject(File(goldenDir, "golden_expected.json").readText())
        val clips = expected.getJSONArray("clips")
        val windowSamples = expected.getInt("window_samples")

        val modelBytes = context.assets.open(MODEL_ASSET).use { it.readBytes() }
        val env = ai.onnxruntime.OrtEnvironment.getEnvironment()
        ai.onnxruntime.OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(4)
            env.createSession(modelBytes, options).use { session ->
                return runClips(
                    goldenDir = goldenDir,
                    session = session,
                    env = env,
                    clips = clips,
                    windowSamples = windowSamples,
                    onProgress = onProgress,
                )
            }
        }
        error("unreachable")
    }

    private fun findGoldenDir(context: Context): File? {
        val candidates =
            listOf(
                File(context.getExternalFilesDir(null), GOLDEN_DIR_NAME),
                File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    GOLDEN_DIR_NAME,
                ),
            )
        return candidates.firstOrNull { File(it, "golden_expected.json").isFile }
    }

    private fun runClips(
        goldenDir: File,
        session: ai.onnxruntime.OrtSession,
        env: ai.onnxruntime.OrtEnvironment,
        clips: org.json.JSONArray,
        windowSamples: Int,
        onProgress: (Int, Int) -> Unit,
    ): ParityReport {
        val total = clips.length()
        var top1At32k = 0
        var top1At48k = 0
        var maxDiff32 = 0f
        var maxDiff48 = 0f
        val inferenceNanos = ArrayList<Long>(total * 2)
        val errors = ArrayList<String>()
        var warmed = false

        for (i in 0 until total) {
            val clip = clips.getJSONObject(i)
            val id = clip.optString("id", "clip$i")
            try {
                val decoded32 = decodePcm(File(goldenDir, clip.getString("file")).path)
                val samples32 = toModelInput(decoded32.samples, decoded32.sampleRate, windowSamples)
                val logits32 = infer(session, env, samples32, inferenceNanos, warmup = !warmed)
                warmed = true

                if (argmax(logits32) == clip.getInt("top1_idx")) top1At32k++
                maxDiff32 = maxOf(maxDiff32, maxAbsDiff(logits32, clip.getJSONArray("logits")))

                val decoded48 = decodePcm(File(goldenDir, clip.getString("file_48k")).path)
                require(decoded48.sampleRate == FirResampler.INPUT_SAMPLE_RATE) {
                    "${clip.getString("file_48k")} decoded at ${decoded48.sampleRate} Hz, expected 48000"
                }
                val samples48 = toModelInput(decoded48.samples, decoded48.sampleRate, windowSamples)
                val logits48 = infer(session, env, samples48, inferenceNanos)

                if (argmax(logits48) == clip.getInt("top1_idx_48k")) top1At48k++
                maxDiff48 = maxOf(maxDiff48, maxAbsDiff(logits48, clip.getJSONArray("logits_48k")))
            } catch (e: Exception) {
                errors.add("$id: ${e.message ?: e.javaClass.simpleName}")
            }
            onProgress(i + 1, total)
        }

        val times = inferenceNanos.sorted()
        return ParityReport(
            clipsTotal = total,
            top1Match32 = top1At32k,
            top1Match48 = top1At48k,
            maxDiff32 = maxDiff32,
            maxDiff48 = maxDiff48,
            meanInferenceMs = if (times.isEmpty()) 0.0 else times.average() / 1_000_000.0,
            p95InferenceMs =
                if (times.isEmpty()) {
                    0.0
                } else {
                    times[(times.size * 95 / 100).coerceAtMost(times.size - 1)] / 1_000_000.0
                },
            inferenceRuns = times.size,
            goldenDir = goldenDir.absolutePath,
            errors = errors,
        )
    }

    /** Bring decoded PCM to the model window: resample 48 kHz, pad/truncate. */
    private fun toModelInput(
        samples: DoubleArray,
        sampleRate: Int,
        windowSamples: Int,
    ): FloatArray {
        val at32k =
            if (sampleRate == FirResampler.INPUT_SAMPLE_RATE) {
                FirResampler.resample48to32k(samples)
            } else {
                require(sampleRate == FirResampler.OUTPUT_SAMPLE_RATE) {
                    "unexpected sample rate $sampleRate (expected 32000 or 48000)"
                }
                samples
            }
        val out = FloatArray(windowSamples)
        val n = minOf(at32k.size, windowSamples)
        for (i in 0 until n) out[i] = at32k[i].toFloat()
        return out
    }

    private fun infer(
        session: ai.onnxruntime.OrtSession,
        env: ai.onnxruntime.OrtEnvironment,
        samples: FloatArray,
        inferenceNanos: MutableList<Long>,
        warmup: Boolean = false,
    ): FloatArray {
        ai.onnxruntime.OnnxTensor
            .createTensor(env, FloatBuffer.wrap(samples), longArrayOf(1, samples.size.toLong()))
            .use { tensor ->
                val input = mapOf(INPUT_NAME to tensor)
                if (warmup) repeat(WARMUP_RUNS) { session.run(input).use { } }
                val start = System.nanoTime()
                session.run(input).use { result ->
                    inferenceNanos.add(System.nanoTime() - start)
                    val buffer = (result.get(0) as ai.onnxruntime.OnnxTensor).floatBuffer.duplicate()
                    val logits = FloatArray(buffer.remaining())
                    buffer.get(logits)
                    return logits
                }
            }
        error("unreachable")
    }

    private fun maxAbsDiff(
        a: FloatArray,
        expected: org.json.JSONArray,
    ): Float {
        var max = 0f
        for (i in a.indices) {
            max = maxOf(max, kotlin.math.abs(a[i] - expected.getDouble(i).toFloat()))
        }
        return max
    }

    private fun argmax(values: FloatArray): Int {
        var best = 0
        for (i in values.indices) if (values[i] > values[best]) best = i
        return best
    }

    private class Pcm(
        val samples: DoubleArray,
        val sampleRate: Int,
    )

    /** Decode an audio file to mono PCM via MediaExtractor + MediaCodec. */
    private fun decodePcm(path: String): Pcm {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(path)
            var trackIndex = -1
            var mime = ""
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (m.startsWith("audio/")) {
                    trackIndex = i
                    mime = m
                    format = f
                    break
                }
            }
            require(trackIndex >= 0) { "no audio track in $path" }
            extractor.selectTrack(trackIndex)
            val codec = MediaCodec.createDecoderByType(mime)
            try {
                codec.configure(format!!, null, null, 0)
                codec.start()
                return decodeLoop(extractor, codec)
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
        } finally {
            extractor.release()
        }
    }

    private fun decodeLoop(
        extractor: MediaExtractor,
        codec: MediaCodec,
    ): Pcm {
        val out = ByteArrayOutputStream(1 shl 20)
        var inputDone = false
        var outputDone = false
        var sampleRate =
            runCatching {
                codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            }.getOrDefault(0)
        var isFloat =
            runCatching {
                codec.outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING) == PCM_ENCODING_FLOAT
            }.getOrDefault(false)
        val bufferInfo = MediaCodec.BufferInfo()
        val timeoutUs = 10_000L

        while (!outputDone) {
            if (!inputDone) {
                val inIndex = codec.dequeueInputBuffer(timeoutUs)
                if (inIndex >= 0) {
                    val buffer = codec.getInputBuffer(inIndex)!!
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            when (val outIndex = codec.dequeueOutputBuffer(bufferInfo, timeoutUs)) {
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val f = codec.outputFormat
                    sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    isFloat =
                        runCatching {
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) == PCM_ENCODING_FLOAT
                        }.getOrDefault(false)
                }
                else ->
                    if (outIndex >= 0) {
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            val buffer = codec.getOutputBuffer(outIndex)!!
                            val chunk = ByteArray(bufferInfo.size)
                            buffer.position(bufferInfo.offset)
                            buffer.limit(bufferInfo.offset + bufferInfo.size)
                            buffer.get(chunk)
                            out.write(chunk)
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                    }
            }
        }

        val bytes = out.toByteArray()
        val nSamples = if (isFloat) bytes.size / 4 else bytes.size / 2
        val samples = DoubleArray(nSamples)
        val view = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (isFloat) {
            val fb = view.asFloatBuffer()
            for (i in 0 until nSamples) samples[i] = fb.get(i).toDouble()
        } else {
            for (i in 0 until nSamples) samples[i] = view.getShort(i * 2).toDouble() / 32768.0
        }
        return Pcm(samples, sampleRate)
    }

    // MediaFormat.KEY_PCM_ENCODING value for float PCM (API 24+).
    private const val PCM_ENCODING_FLOAT = 4
}
