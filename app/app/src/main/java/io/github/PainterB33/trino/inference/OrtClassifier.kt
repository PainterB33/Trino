package io.github.PainterB33.trino.inference

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.PainterB33.trino.core.Classifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.FloatBuffer
import javax.inject.Inject
import javax.inject.Singleton

/**
 * ONNX Runtime CPU implementation of the core [Classifier].
 *
 * Loads `model.onnx` from assets on first use, opens a session with a
 * small intra-op thread pool and runs a warmup inference so the first
 * real call does not pay initialization cost. [infer] returns raw
 * logits (no temperature); `:core`'s RecognitionPolicy applies T and
 * softmax downstream.
 */
@Singleton
class OrtClassifier
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val modelMeta: ModelMeta,
    ) : Classifier {
        override val modelVersion: String
            get() = modelMeta.modelVersion

        override val classCount: Int
            get() = modelMeta.albumSpec.classCount

        private val ortEnvironment = OrtEnvironment.getEnvironment()
        private val initLock = Mutex()

        @Volatile
        private var session: OrtSession? = null

        override suspend fun infer(waveform: FloatArray): FloatArray {
            require(waveform.size == modelMeta.windowSamples) {
                "waveform has ${waveform.size} samples, expected ${modelMeta.windowSamples}"
            }
            val activeSession = session ?: initialize()
            return withContext(Dispatchers.Default) {
                OnnxTensor
                    .createTensor(
                        ortEnvironment,
                        FloatBuffer.wrap(waveform),
                        longArrayOf(1, waveform.size.toLong()),
                    ).use { input ->
                        activeSession.run(mapOf(INPUT_NAME to input)).use { output ->
                            val buffer = (output.get(0) as OnnxTensor).floatBuffer
                            buffer.rewind()
                            FloatArray(buffer.remaining()).also { buffer.get(it) }
                        }
                    }
            }
        }

        private suspend fun initialize(): OrtSession =
            initLock.withLock {
                session ?: createSession().also { session = it }
            }

        private suspend fun createSession(): OrtSession =
            withContext(Dispatchers.IO) {
                val bytes = context.assets.open(MODEL_ASSET).use { it.readBytes() }
                val options =
                    OrtSession.SessionOptions().apply {
                        setIntraOpNumThreads(INTRA_OP_THREADS)
                    }
                val created = ortEnvironment.createSession(bytes, options)
                warmup(created)
                created
            }

        private fun warmup(session: OrtSession) {
            val warmupInput = FloatArray(modelMeta.windowSamples)
            OnnxTensor
                .createTensor(
                    ortEnvironment,
                    FloatBuffer.wrap(warmupInput),
                    longArrayOf(1, warmupInput.size.toLong()),
                ).use { input ->
                    session.run(mapOf(INPUT_NAME to input)).use { }
                }
        }

        private companion object {
            const val MODEL_ASSET = "model/model.onnx"
            const val INPUT_NAME = "waveform"
            const val INTRA_OP_THREADS = 4
        }
    }
