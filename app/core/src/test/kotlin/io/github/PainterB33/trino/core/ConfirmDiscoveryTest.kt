package io.github.PainterB33.trino.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ConfirmDiscoveryTest {
    private val fixedTime = Instant.parse("2026-12-21T12:00:00Z")

    private fun accepted(): RecognitionResult =
        RecognitionResult.Accepted(
            listOf(SpeciesCandidate("aaa", 0.9), SpeciesCandidate("bbb", 0.07)),
        )

    private fun request(
        ownerId: String = "local",
        result: RecognitionResult = accepted(),
        origin: ListeningOrigin = ListeningOrigin.MIC,
    ) = ConfirmationRequest(
        ownerId = ownerId,
        result = result,
        origin = origin,
        modelVersion = "exp-04",
        durationMs = 5000,
    )

    private fun useCase(repository: FakeAlbumRepository): ConfirmDiscovery {
        var nextId = 0
        return ConfirmDiscovery(
            repository = repository,
            clock = Clock { fixedTime },
            idGenerator = IdGenerator { "listening-${++nextId}" },
        )
    }

    @Test
    fun micAcceptedCreatesDiscoveryAndListening() =
        runBlocking {
            val repository = FakeAlbumRepository()
            val confirmation = useCase(repository).confirm(request())

            assertNotNull(confirmation.discovery)
            assertEquals("aaa", confirmation.discovery!!.speciesCode)
            assertEquals(fixedTime, confirmation.discovery!!.discoveredAt)
            assertEquals(confirmation.listening.id, confirmation.discovery!!.listeningId)
            assertEquals(1, repository.listenings.size)
            assertEquals(1, repository.discoveries.size)
            assertEquals(ListeningOutcome.ACCEPTED, repository.listenings[0].outcome)
            assertEquals("aaa", repository.listenings[0].speciesCode)
        }

    @Test
    fun sameSpeciesIsNeverDiscoveredTwice() =
        runBlocking {
            val repository = FakeAlbumRepository()
            val useCase = useCase(repository)

            useCase.confirm(request())
            val second = useCase.confirm(request())

            assertNull(second.discovery)
            assertTrue(second.alreadyDiscovered)
            assertEquals(2, repository.listenings.size)
            assertEquals(1, repository.discoveries.size)
        }

    @Test
    fun differentSpeciesCreatesItsOwnDiscovery() =
        runBlocking {
            val repository = FakeAlbumRepository()
            val useCase = useCase(repository)

            useCase.confirm(request())
            val other =
                RecognitionResult.Accepted(
                    listOf(SpeciesCandidate("bbb", 0.8), SpeciesCandidate("aaa", 0.1)),
                )
            val second = useCase.confirm(request(result = other))

            assertNotNull(second.discovery)
            assertEquals("bbb", second.discovery!!.speciesCode)
            assertEquals(2, repository.discoveries.size)
        }

    @Test
    fun fileOriginNeverCreatesDiscovery() =
        runBlocking {
            val repository = FakeAlbumRepository()
            val confirmation = useCase(repository).confirm(request(origin = ListeningOrigin.FILE))

            assertNull(confirmation.discovery)
            assertEquals(ListeningOrigin.FILE, confirmation.listening.origin)
            assertEquals(1, repository.listenings.size)
            assertEquals(0, repository.discoveries.size)
        }

    @Test
    fun demoOriginNeverCreatesDiscovery() =
        runBlocking {
            val repository = FakeAlbumRepository()
            val confirmation =
                useCase(repository).confirm(
                    request(ownerId = "demo", origin = ListeningOrigin.DEMO),
                )

            assertNull(confirmation.discovery)
            assertEquals(ListeningOrigin.DEMO, confirmation.listening.origin)
            assertEquals(0, repository.discoveries.size)
        }

    @Test
    fun uncertainAndNotBirdAreLoggedWithoutDiscovery() =
        runBlocking {
            val repository = FakeAlbumRepository()
            val useCase = useCase(repository)

            useCase.confirm(request(result = RecognitionResult.Uncertain))
            useCase.confirm(request(result = RecognitionResult.NotBird))

            assertEquals(2, repository.listenings.size)
            assertEquals(0, repository.discoveries.size)
            assertEquals(ListeningOutcome.UNCERTAIN, repository.listenings[0].outcome)
            assertEquals(ListeningOutcome.NOT_BIRD, repository.listenings[1].outcome)
            assertNull(repository.listenings[0].speciesCode)
        }

    @Test
    fun discoveriesAreScopedByOwner() =
        runBlocking {
            val repository = FakeAlbumRepository()
            val useCase = useCase(repository)

            useCase.confirm(request(ownerId = "alice"))
            val other = useCase.confirm(request(ownerId = "bob"))

            assertNotNull(other.discovery)
            assertEquals(2, repository.discoveries.size)
        }
}
