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
    fun micAcceptedReturnsPendingDiscoveryWithoutPersistingIt() =
        runBlocking {
            val repository = FakeAlbumRepository()
            val confirmation = useCase(repository).confirm(request())

            assertNotNull(confirmation.pendingDiscovery)
            assertEquals("aaa", confirmation.pendingDiscovery!!.speciesCode)
            assertEquals(confirmation.listening.id, confirmation.pendingDiscovery!!.listeningId)
            assertEquals(1, repository.listenings.size)
            assertEquals(0, repository.discoveries.size)
            assertEquals(ListeningOutcome.ACCEPTED, repository.listenings[0].outcome)
            assertEquals("aaa", repository.listenings[0].speciesCode)
        }

    @Test
    fun confirmingPendingDiscoveryPersistsItOnce() =
        runBlocking {
            val repository = FakeAlbumRepository()
            val useCase = useCase(repository)

            val first = useCase.confirm(request())
            val stored = useCase.persistDiscovery(first.pendingDiscovery!!)

            assertNotNull(stored)
            assertEquals("aaa", stored!!.speciesCode)
            assertEquals(fixedTime, stored.discoveredAt)
            assertEquals(1, repository.discoveries.size)
        }

    @Test
    fun confirmingTheSamePendingDiscoveryTwiceKeepsOneRow() =
        runBlocking {
            val repository = FakeAlbumRepository()
            val useCase = useCase(repository)

            val pending = useCase.confirm(request()).pendingDiscovery!!
            assertNotNull(useCase.persistDiscovery(pending))
            assertNull(useCase.persistDiscovery(pending))

            assertEquals(1, repository.discoveries.size)
        }

    @Test
    fun alreadyDiscoveredSpeciesOnlyAddsToHistory() =
        runBlocking {
            val repository = FakeAlbumRepository()
            val useCase = useCase(repository)

            val pending = useCase.confirm(request()).pendingDiscovery!!
            useCase.persistDiscovery(pending)
            val second = useCase.confirm(request())

            assertNull(second.pendingDiscovery)
            assertTrue(second.alreadyDiscovered)
            assertEquals(2, repository.listenings.size)
            assertEquals(1, repository.discoveries.size)
        }

    @Test
    fun pendingDiscoveryFromTwoListeningsConfirmsOnlyOnce() =
        runBlocking {
            val repository = FakeAlbumRepository()
            val useCase = useCase(repository)

            val first = useCase.confirm(request()).pendingDiscovery!!
            val second = useCase.confirm(request()).pendingDiscovery!!

            assertNotNull(useCase.persistDiscovery(first))
            assertNull(useCase.persistDiscovery(second))
            assertEquals(1, repository.discoveries.size)
        }

    @Test
    fun differentSpeciesCreatesItsOwnPendingDiscovery() =
        runBlocking {
            val repository = FakeAlbumRepository()
            val useCase = useCase(repository)

            useCase.confirm(request()).pendingDiscovery?.let { useCase.persistDiscovery(it) }
            val other =
                RecognitionResult.Accepted(
                    listOf(SpeciesCandidate("bbb", 0.8), SpeciesCandidate("aaa", 0.1)),
                )
            val second = useCase.confirm(request(result = other))

            assertNotNull(second.pendingDiscovery)
            assertEquals("bbb", second.pendingDiscovery!!.speciesCode)
        }

    @Test
    fun fileOriginCreatesPendingDiscoveryLikeMic() =
        runBlocking {
            val repository = FakeAlbumRepository()
            val confirmation = useCase(repository).confirm(request(origin = ListeningOrigin.FILE))

            assertNotNull(confirmation.pendingDiscovery)
            assertEquals("aaa", confirmation.pendingDiscovery!!.speciesCode)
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

            assertNull(confirmation.pendingDiscovery)
            assertEquals(ListeningOrigin.DEMO, confirmation.listening.origin)
            assertEquals(0, repository.discoveries.size)
        }

    @Test
    fun uncertainAndNotBirdAreLoggedWithoutPendingDiscovery() =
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

            useCase.confirm(request(ownerId = "alice")).pendingDiscovery?.let {
                useCase.persistDiscovery(it)
            }
            val other = useCase.confirm(request(ownerId = "bob"))

            assertNotNull(other.pendingDiscovery)
            other.pendingDiscovery?.let { useCase.persistDiscovery(it) }
            assertEquals(2, repository.discoveries.size)
        }
}
