package io.github.PainterB33.trino.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.PainterB33.trino.core.Discovery
import io.github.PainterB33.trino.core.ListeningOrigin
import io.github.PainterB33.trino.core.ListeningOutcome
import io.github.PainterB33.trino.core.ListeningRecord
import io.github.PainterB33.trino.core.SyncState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomAlbumRepositoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private var database: TrinoDatabase? = null

    @After
    fun tearDown() {
        database?.close()
    }

    private fun openDatabase(name: String): TrinoDatabase {
        database?.close()
        val db =
            Room.databaseBuilder(context, TrinoDatabase::class.java, name).build()
        database = db
        return db
    }

    private fun listening(
        id: String,
        ownerId: String = OWNER,
        speciesCode: String? = "roahaw",
    ) = ListeningRecord(
        id = id,
        ownerId = ownerId,
        outcome = ListeningOutcome.ACCEPTED,
        speciesCode = speciesCode,
        confidence = 0.9,
        origin = ListeningOrigin.MIC,
        timestamp = T0,
        modelVersion = "exp-04",
        durationMs = 5000,
        updatedAt = T0,
    )

    private fun discovery(
        ownerId: String = OWNER,
        speciesCode: String = "roahaw",
        listeningId: String = "l-1",
    ) = Discovery(
        ownerId = ownerId,
        speciesCode = speciesCode,
        discoveredAt = T0,
        listeningId = listeningId,
        updatedAt = T0,
        syncState = SyncState.PENDING,
    )

    @Test
    fun recordPersistsListeningAndDiscoveryAtomically() =
        runBlocking {
            val repository = RoomAlbumRepository(openDatabase("atomic.db"))

            repository.record(listening("l-1"), discovery(listeningId = "l-1"))

            val listenings = repository.observeListenings(OWNER).first()
            assertEquals(1, listenings.size)
            assertEquals("l-1", listenings[0].id)
            assertTrue(repository.existsDiscovery(OWNER, "roahaw"))
        }

    @Test
    fun recordWithoutDiscoveryOnlyWritesListening() =
        runBlocking {
            val repository = RoomAlbumRepository(openDatabase("nodescovery.db"))

            repository.record(listening("l-1"), null)

            assertEquals(1, repository.observeListenings(OWNER).first().size)
            assertFalse(repository.existsDiscovery(OWNER, "roahaw"))
            assertTrue(repository.observeDiscoveries(OWNER).first().isEmpty())
        }

    @Test
    fun discoverySurvivesDatabaseRecreation() =
        runBlocking {
            val name = "recreate.db"
            RoomAlbumRepository(openDatabase(name))
                .record(listening("l-1"), discovery(listeningId = "l-1"))
            database?.close()

            val repository = RoomAlbumRepository(openDatabase(name))
            assertTrue(repository.existsDiscovery(OWNER, "roahaw"))
            assertEquals(1, repository.observeListenings(OWNER).first().size)
        }

    @Test
    fun separateDatabaseInstancesAreFullyIsolated() =
        runBlocking {
            val realDb = openDatabase("real_iso.db")
            val real = RoomAlbumRepository(realDb)
            val demoDb =
                Room.databaseBuilder(context, TrinoDatabase::class.java, "demo_iso.db").build()
            val demo = RoomAlbumRepository(demoDb)

            demo.record(listening("demo-l", speciesCode = "roahaw"), discovery(listeningId = "demo-l"))

            assertTrue(demo.existsDiscovery(OWNER, "roahaw"))
            assertFalse(real.existsDiscovery(OWNER, "roahaw"))
            assertTrue(real.observeListenings(OWNER).first().isEmpty())
            assertEquals(1, demo.observeListenings(OWNER).first().size)
            demoDb.close()
        }

    @Test
    fun addDiscoveryInsertsOnceAndRejectsDuplicates() =
        runBlocking {
            val repository = RoomAlbumRepository(openDatabase("adddisc.db"))

            assertTrue(repository.addDiscovery(discovery(listeningId = "l-1")))
            assertFalse(repository.addDiscovery(discovery(listeningId = "l-2")))

            val discoveries = repository.observeDiscoveries(OWNER).first()
            assertEquals(1, discoveries.size)
            assertEquals("l-1", discoveries[0].listeningId)
        }

    @Test
    fun markListeningDeletedUpdatesTheRow() =
        runBlocking {
            val repository = RoomAlbumRepository(openDatabase("deleted.db"))
            repository.record(listening("l-1"), null)

            repository.markListeningDeleted("l-1", T1)

            val row = repository.observeListenings(OWNER).first().single()
            assertTrue(row.deleted)
            assertEquals(T1, row.updatedAt)
        }

    @Test
    fun duplicateDiscoveryIsRejectedByPrimaryKey() =
        runBlocking {
            val repository = RoomAlbumRepository(openDatabase("dup.db"))
            repository.record(listening("l-1"), discovery(listeningId = "l-1"))
            repository.record(listening("l-2"), discovery(listeningId = "l-2"))

            val discoveries = repository.observeDiscoveries(OWNER).first()
            assertEquals(1, discoveries.size)
            assertEquals("l-2", discoveries[0].listeningId)
        }

    private companion object {
        const val OWNER = "owner-1"
        val T0: Instant = Instant.parse("2026-01-01T10:00:00Z")
        val T1: Instant = Instant.parse("2026-01-02T10:00:00Z")
    }
}
