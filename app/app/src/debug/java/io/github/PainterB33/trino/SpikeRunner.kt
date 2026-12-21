package io.github.PainterB33.trino

import android.content.res.AssetManager
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

internal data class SpikeResult(
    val maxAbsDiff: Float,
    val top1Match: Boolean,
    val meanInferenceMs: Double,
    val warmupRuns: Int,
    val timedRuns: Int,
    val onnxBytes: Int,
)

internal object SpikeRunner {
    private const val MODEL_ASSET = "spike/spike_model.onnx"
    private const val WAV_ASSET = "spike/spike_input.wav"
    private const val JSON_ASSET = "spike/spike_expected.json"
    private const val INPUT_NAME = "waveform"
    private const val WARMUP_RUNS = 3
    private const val TIMED_RUNS = 30

    fun run(assets: AssetManager): SpikeResult {
        val modelBytes = assets.open(MODEL_ASSET).use { it.readBytes() }
        val samples = parseWavFloat32(assets.open(WAV_ASSET).use { it.readBytes() })
        val expected =
            parseExpectedLogits(
                assets.open(JSON_ASSET).bufferedReader().use { it.readText() },
            )

        val env = ai.onnxruntime.OrtEnvironment.getEnvironment()
        ai.onnxruntime.OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(4)
            env.createSession(modelBytes, options).use { session ->
                val shape = longArrayOf(1, samples.size.toLong())
                ai.onnxruntime.OnnxTensor
                    .createTensor(env, FloatBuffer.wrap(samples), shape)
                    .use { tensor ->
                        val input = mapOf(INPUT_NAME to tensor)
                        repeat(WARMUP_RUNS) {
                            session.run(input).use { }
                        }
                        val elapsed = LongArray(TIMED_RUNS)
                        repeat(TIMED_RUNS) { i ->
                            val start = System.nanoTime()
                            session.run(input).use { }
                            elapsed[i] = System.nanoTime() - start
                        }
                        session.run(input).use { result ->
                            val buffer =
                                (result.get(0) as ai.onnxruntime.OnnxTensor)
                                    .floatBuffer
                                    .duplicate()
                            val logits = FloatArray(buffer.remaining())
                            buffer.get(logits)
                            return SpikeResult(
                                maxAbsDiff = maxAbsDiff(logits, expected),
                                top1Match = argmax(logits) == argmax(expected),
                                meanInferenceMs =
                                    elapsed.average() / 1_000_000.0,
                                warmupRuns = WARMUP_RUNS,
                                timedRuns = TIMED_RUNS,
                                onnxBytes = modelBytes.size,
                            )
                        }
                    }
            }
        }
        error("unreachable")
    }

    private fun parseExpectedLogits(json: String): FloatArray {
        val array = JSONObject(json).getJSONArray("logits")
        return FloatArray(array.length()) { array.getDouble(it).toFloat() }
    }

    private fun maxAbsDiff(
        a: FloatArray,
        b: FloatArray,
    ): Float {
        require(a.size == b.size) { "logits size mismatch" }
        var max = 0f
        for (i in a.indices) {
            max = maxOf(max, kotlin.math.abs(a[i] - b[i]))
        }
        return max
    }

    private fun argmax(values: FloatArray): Int {
        var best = 0
        for (i in values.indices) {
            if (values[i] > values[best]) best = i
        }
        return best
    }

    private fun parseWavFloat32(bytes: ByteArray): FloatArray {
        fun tag(offset: Int) = String(bytes, offset, 4, Charsets.US_ASCII)
        require(tag(0) == "RIFF" && tag(8) == "WAVE") { "not a RIFF/WAVE file" }
        val view = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var data: ByteArray? = null
        while (pos + 8 <= bytes.size) {
            val id = tag(pos)
            val size = view.getInt(pos + 4)
            val body = pos + 8
            if (id == "fmt ") {
                val format = view.getShort(body).toInt() and 0xFFFF
                val channels = view.getShort(body + 2).toInt() and 0xFFFF
                val bits = view.getShort(body + 14).toInt() and 0xFFFF
                require(format == 3 && bits == 32 && channels == 1) {
                    "expected float32 mono WAV (format=$format bits=$bits ch=$channels)"
                }
            } else if (id == "data") {
                data = bytes.copyOfRange(body, body + size)
            }
            pos = body + size + (size and 1)
        }
        val chunk = data ?: error("WAV has no data chunk")
        val floats = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val out = FloatArray(floats.remaining())
        floats.get(out)
        return out
    }
}
