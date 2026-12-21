package io.github.PainterB33.trino.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.PainterB33.trino.core.AlbumRepository
import io.github.PainterB33.trino.core.Discovery
import io.github.PainterB33.trino.core.ListeningOrigin
import io.github.PainterB33.trino.core.ListeningOutcome
import io.github.PainterB33.trino.core.ListeningRecord
import io.github.PainterB33.trino.core.SyncState
import io.github.PainterB33.trino.data.local.RoomAlbumRepository
import io.github.PainterB33.trino.data.local.TrinoDatabase
import io.github.PainterB33.trino.data.preferences.SettingsStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoutedAlbumRepositoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val settings = SettingsStore(context)
    private var realDb: TrinoDatabase? = null
    private var demoDb: TrinoDatabase? = null
    private var repository: RoutedAlbumRepository? = null

    @Before
    fun setUp() =
        runBlocking {
            settings.setDemoMode(false)
            realDb = openDb("routed_real.db")
            demoDb = openDb("routed_demo.db")
            repository =
                RoutedAlbumRepository(
                    real = RoomAlbumRepository(realDb!!),
                    demo = RoomAlbumRepository(demoDb!!),
                    settings = settings,
                )
        }

    @After
    fun tearDown() {
        realDb?.close()
        demoDb?.close()
    }

    private fun openDb(name: String): TrinoDatabase =
        Room.databaseBuilder(context, TrinoDatabase::class.java, name).build()

    private suspend fun recordFor(
        repo: AlbumRepository,
        id: String,
        ownerId: String = OWNER,
    ) = repo.record(
        ListeningRecord(
            id = id,
            ownerId = ownerId,
            outcome = ListeningOutcome.ACCEPTED,
            speciesCode = "roahaw",
            confidence = 0.9,
            origin = ListeningOrigin.MIC,
            timestamp = T0,
            modelVersion = "exp-04",
            durationMs = 5000,
            updatedAt = T0,
        ),
        Discovery(
            ownerId = ownerId,
            speciesCode = "roahaw",
            discoveredAt = T0,
            listeningId = id,
            updatedAt = T0,
            syncState = SyncState.PENDING,
        ),
    )

    @Test
    fun writesGoToRealDatabaseByDefault() =
        runBlocking {
            recordFor(repository!!, "real-1")

            assertEquals(1, RoomAlbumRepository(realDb!!).observeListenings(OWNER).first().size)
            assertTrue(RoomAlbumRepository(demoDb!!).observeListenings(OWNER).first().isEmpty())
        }

    @Test
    fun demoModeWritesToDemoDatabaseOnly() =
        runBlocking {
            settings.setDemoMode(true)
            recordFor(repository!!, "demo-1")

            assertEquals(1, RoomAlbumRepository(demoDb!!).observeListenings(OWNER).first().size)
            assertTrue(RoomAlbumRepository(realDb!!).observeListenings(OWNER).first().isEmpty())
        }

    @Test
    fun observeFlowsFollowTheCurrentMode() =
        runBlocking {
            recordFor(RoomAlbumRepository(realDb!!), "real-seed")
            recordFor(RoomAlbumRepository(demoDb!!), "demo-seed")

            assertEquals(
                "real-seed",
                repository!!
                    .observeListenings(OWNER)
                    .first()
                    .single()
                    .id,
            )

            settings.setDemoMode(true)
            assertEquals(
                "demo-seed",
                repository!!
                    .observeListenings(OWNER)
                    .first()
                    .single()
                    .id,
            )

            settings.setDemoMode(false)
            assertEquals(
                "real-seed",
                repository!!
                    .observeListenings(OWNER)
                    .first()
                    .single()
                    .id,
            )
        }

    @Test
    fun existsDiscoveryAndDeleteFollowTheCurrentMode() =
        runBlocking {
            recordFor(RoomAlbumRepository(realDb!!), "real-1")
            recordFor(RoomAlbumRepository(demoDb!!), "demo-1")

            settings.setDemoMode(true)
            assertTrue(repository!!.existsDiscovery(OWNER, "roahaw"))
            repository!!.markListeningDeleted("demo-1", T1)

            val demoRow = RoomAlbumRepository(demoDb!!).observeListenings(OWNER).first().single()
            assertTrue(demoRow.deleted)
            assertFalse(
                RoomAlbumRepository(realDb!!)
                    .observeListenings(OWNER)
                    .first()
                    .single()
                    .deleted,
            )
        }

    private companion object {
        const val OWNER = "owner-1"
        val T0: Instant = Instant.parse("2026-01-01T10:00:00Z")
        val T1: Instant = Instant.parse("2026-01-02T10:00:00Z")
    }
}
