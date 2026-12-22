package io.github.PainterB33.trino.inference

import io.github.PainterB33.trino.audio.AudioSource
import io.github.PainterB33.trino.core.AlbumRepository
import io.github.PainterB33.trino.core.AlbumSpec
import io.github.PainterB33.trino.core.Classifier
import io.github.PainterB33.trino.core.ConfirmDiscovery
import io.github.PainterB33.trino.core.Discovery
import io.github.PainterB33.trino.core.ListeningOrigin
import io.github.PainterB33.trino.core.ListeningOutcome
import io.github.PainterB33.trino.core.ListeningRecord
import io.github.PainterB33.trino.core.RecognitionResult
import io.github.PainterB33.trino.core.SystemClock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ListeningSessionTest {
    private val meta =
        ModelMeta(
            albumSpec =
                AlbumSpec.fromLabels(
                    listOf("birdone", "birdtwo", AlbumSpec.NO_BIRD),
                ),
            temperature = 1.0,
            tau = 0.5,
            modelVersion = "test-model",
            // Small window keeps the test fast; the buffer only needs the
            // last windowSamples of audio.
            windowSamples = 320,
        )

    private class FakeClassifier(
        private val logits: FloatArray,
    ) : Classifier {
        override val modelVersion = "test-model"
        override val classCount = logits.size
        var calls = 0
        var lastWaveformSize = -1

        override suspend fun infer(waveform: FloatArray): FloatArray {
            calls++
            lastWaveformSize = waveform.size
            return logits
        }
    }

    private class FakeRepository : AlbumRepository {
        val listenings = mutableListOf<ListeningRecord>()
        val discoveries = mutableListOf<Discovery>()

        override suspend fun record(
            listening: ListeningRecord,
            discovery: Discovery?,
        ) {
            listenings += listening
            if (discovery != null) discoveries += discovery
        }

        override suspend fun addDiscovery(discovery: Discovery): Boolean {
            val exists =
                discoveries.any { it.ownerId == discovery.ownerId && it.speciesCode == discovery.speciesCode }
            if (exists) return false
            discoveries += discovery
            return true
        }

        override suspend fun existsDiscovery(
            ownerId: String,
            speciesCode: String,
        ): Boolean = discoveries.any { it.ownerId == ownerId && it.speciesCode == speciesCode }

        override fun observeListenings(ownerId: String): Flow<List<ListeningRecord>> =
            MutableStateFlow(listenings.filter { it.ownerId == ownerId })

        override fun observeDiscoveries(ownerId: String): Flow<List<Discovery>> =
            MutableStateFlow(discoveries.filter { it.ownerId == ownerId })

        override suspend fun markListeningDeleted(
            id: String,
            deletedAt: Instant,
        ) {
            val index = listenings.indexOfFirst { it.id == id }
            if (index >= 0) {
                listenings[index] = listenings[index].copy(deleted = true, updatedAt = deletedAt)
            }
        }
    }

    private fun session(
        classifier: Classifier,
        chunks: Flow<FloatArray>,
        repository: AlbumRepository,
    ): ListeningSession =
        ListeningSession(
            audioSource = AudioSource { chunks },
            classifier = classifier,
            modelMeta = meta,
            confirmDiscovery = ConfirmDiscovery(repository, SystemClock()),
        )

    private fun chunkFlow(
        chunks: Int,
        samplesPerChunk: Int = 1_000,
        amplitude: Float = SIGNAL_AMPLITUDE,
    ): Flow<FloatArray> =
        flow {
            repeat(chunks) { emit(FloatArray(samplesPerChunk) { amplitude }) }
        }

    @Test
    fun infersEverySecondOnceWindowIsFullAndRecordsLatency() =
        runBlocking {
            // 70 chunks of 1000 samples: first inference at sample 32000
            // (buffer already full), second at 64000 -> 2 ticks.
            val classifier = FakeClassifier(FloatArray(3) { if (it == 0) 10f else 0f })
            val repository = FakeRepository()
            val ticks =
                session(classifier, chunkFlow(chunks = 70), repository)
                    .listen("owner")
                    .toList()

            assertEquals(2, ticks.size)
            assertEquals(2, classifier.calls)
            assertEquals(meta.windowSamples, classifier.lastWaveformSize)

            val first = ticks.first().result as RecognitionResult.Accepted
            assertEquals("birdone", first.candidates.first().speciesCode)

            assertEquals(2, repository.listenings.size)
            for (listening in repository.listenings) {
                assertEquals("owner", listening.ownerId)
                assertEquals(ListeningOutcome.ACCEPTED, listening.outcome)
                assertEquals("birdone", listening.speciesCode)
                assertEquals(ListeningOrigin.MIC, listening.origin)
                assertEquals("test-model", listening.modelVersion)
                assertNotNull(listening.inferenceMs)
                assertTrue(listening.inferenceMs!! >= 0.0)
            }
            // windowSamples=320 @32kHz -> 10 ms windows.
            assertEquals(10L, repository.listenings.first().durationMs)

            // Accepted windows produce pending discoveries that are only
            // persisted when the user confirms them.
            assertTrue(ticks[0].confirmation.pendingDiscovery != null)
            assertTrue(ticks[1].confirmation.pendingDiscovery != null)
            assertTrue(repository.discoveries.isEmpty())

            val useCase = ConfirmDiscovery(repository, SystemClock())
            val stored = useCase.persistDiscovery(ticks[0].confirmation.pendingDiscovery!!)
            assertNotNull(stored)
            assertEquals(1, repository.discoveries.size)
            assertEquals("birdone", repository.discoveries.first().speciesCode)

            // A second pending for the same species can no longer confirm.
            assertNull(
                useCase.persistDiscovery(ticks[1].confirmation.pendingDiscovery!!),
            )
            assertEquals(1, repository.discoveries.size)
        }

    @Test
    fun noBirdWindowsRecordButNeverDiscover() =
        runBlocking {
            val classifier = FakeClassifier(FloatArray(3) { if (it == 2) 10f else 0f })
            val repository = FakeRepository()
            val ticks =
                session(classifier, chunkFlow(chunks = 70), repository)
                    .listen("owner")
                    .toList()

            assertEquals(2, ticks.size)
            assertTrue(ticks.all { it.result is RecognitionResult.NotBird })
            assertEquals(2, repository.listenings.size)
            assertEquals(ListeningOutcome.NOT_BIRD, repository.listenings.first().outcome)
            assertTrue(repository.discoveries.isEmpty())
        }

    @Test
    fun silentWindowsNeverReachTheModel() =
        runBlocking {
            val classifier = FakeClassifier(FloatArray(3) { if (it == 0) 10f else 0f })
            val repository = FakeRepository()
            val ticks =
                session(classifier, chunkFlow(chunks = 70, amplitude = 0f), repository)
                    .listen("owner")
                    .toList()

            assertTrue(ticks.isEmpty())
            assertEquals(0, classifier.calls)
            assertTrue(repository.listenings.isEmpty())
        }

    private companion object {
        /** Above ListeningPipeline.MIN_WINDOW_RMS so windows are "heard". */
        const val SIGNAL_AMPLITUDE = 0.05f
    }
}
