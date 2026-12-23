package io.github.PainterB33.trino.data.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.PainterB33.trino.core.Discovery
import io.github.PainterB33.trino.core.ListeningOrigin
import io.github.PainterB33.trino.core.ListeningOutcome
import io.github.PainterB33.trino.core.ListeningRecord
import io.github.PainterB33.trino.core.SyncState
import io.github.PainterB33.trino.data.local.RoomAlbumRepository
import io.github.PainterB33.trino.data.local.TrinoDatabase
import io.github.PainterB33.trino.data.local.toEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncEngineTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var database: TrinoDatabase
    private lateinit var repository: RoomAlbumRepository
    private lateinit var cloudStore: FakeCloudStore
    private lateinit var engine: SyncEngine

    @Before
    fun setUp() {
        database =
            Room
                .inMemoryDatabaseBuilder(context, TrinoDatabase::class.java)
                .build()
        repository = RoomAlbumRepository(database)
        cloudStore = FakeCloudStore()
        engine = SyncEngine(database, cloudStore)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Suppress("LongParameterList") // test fixture mirrors the domain record
    private fun listening(
        id: String,
        ownerId: String = UID,
        speciesCode: String? = "roahaw",
        outcome: ListeningOutcome = ListeningOutcome.ACCEPTED,
        updatedAt: Instant = T0,
        deleted: Boolean = false,
        syncState: SyncState = SyncState.PENDING,
    ) = ListeningRecord(
        id = id,
        ownerId = ownerId,
        outcome = outcome,
        speciesCode = speciesCode,
        confidence = if (outcome == ListeningOutcome.ACCEPTED) 0.9 else null,
        origin = ListeningOrigin.MIC,
        timestamp = updatedAt,
        modelVersion = "exp-04",
        durationMs = 5000,
        deleted = deleted,
        updatedAt = updatedAt,
        syncState = syncState,
    )

    @Suppress("LongParameterList") // test fixture mirrors the domain record
    private fun discovery(
        ownerId: String = UID,
        speciesCode: String = "roahaw",
        discoveredAt: Instant = T0,
        listeningId: String = "l-1",
        updatedAt: Instant = T0,
        syncState: SyncState = SyncState.PENDING,
    ) = Discovery(
        ownerId = ownerId,
        speciesCode = speciesCode,
        discoveredAt = discoveredAt,
        listeningId = listeningId,
        updatedAt = updatedAt,
        syncState = syncState,
    )

    private fun remoteListening(
        id: String,
        updatedAt: Instant,
        deleted: Boolean = false,
    ) = listening(id = id, updatedAt = updatedAt, deleted = deleted, syncState = SyncState.SYNCED)

    @Test
    fun pendingRowsUploadOnceAndStayIdempotent() =
        runBlocking {
            repository.record(listening("l-1"), discovery(listeningId = "l-1"))

            val first = engine.syncNow(UID)
            assertEquals(1, first.uploadedListenings)
            assertEquals(1, first.uploadedDiscoveries)
            val uploaded = cloudStore.uploadedListenings.single()
            assertEquals(UID, uploaded.first)
            assertEquals("l-1", uploaded.second.id)
            val uploadedDiscovery = cloudStore.uploadedDiscoveries.single()
            assertEquals(UID, uploadedDiscovery.first)
            assertEquals("roahaw", uploadedDiscovery.second.speciesCode)

            val rows = database.albumDao().pendingListenings(UID)
            assertTrue(rows.isEmpty())
            assertTrue(database.albumDao().pendingDiscoveries(UID).isEmpty())

            val second = engine.syncNow(UID)
            assertEquals(0, second.uploadedListenings)
            assertEquals(0, second.uploadedDiscoveries)
            assertEquals(1, cloudStore.uploadedListenings.size)
        }

    @Test
    fun downloadInsertsRemoteRowsAndKeepsLocalOnTie() =
        runBlocking {
            repository.record(listening("local-1", updatedAt = T1), null)
            cloudStore.remoteListenings =
                listOf(
                    remoteListening("remote-1", updatedAt = T0),
                    remoteListening("local-1", updatedAt = T0), // older than local T1
                    remoteListening("local-1", updatedAt = T1), // tie: local wins
                )

            val report = engine.syncNow(UID)

            assertEquals(1, report.downloadedListenings)
            val stored = repository.observeListenings(UID).first().associateBy { it.id }
            assertEquals(setOf("local-1", "remote-1"), stored.keys)
            assertEquals(T1, stored.getValue("local-1").updatedAt)
            assertEquals(SyncState.SYNCED, stored.getValue("remote-1").syncState)
        }

    @Test
    fun remoteNewerRowReplacesLocalIncludingDelete() =
        runBlocking {
            repository.record(listening("l-1", updatedAt = T0), null)
            cloudStore.remoteListenings =
                listOf(remoteListening("l-1", updatedAt = T2, deleted = true))

            engine.syncNow(UID)

            val row = repository.observeListenings(UID).first().single()
            assertTrue(row.deleted)
            assertEquals(T2, row.updatedAt)
            assertEquals(SyncState.SYNCED, row.syncState)
        }

    @Test
    fun discoveryMergeKeepsOldestDiscoveredAtAndNewestUpdatedAt() =
        runBlocking {
            // Local discovery is newer; remote has the older discoveredAt.
            repository.record(
                listening("l-local", updatedAt = T2),
                discovery(discoveredAt = T2, listeningId = "l-local", updatedAt = T2),
            )
            cloudStore.remoteDiscoveries =
                listOf(discovery(discoveredAt = T0, listeningId = "l-remote", updatedAt = T1))

            engine.syncNow(UID)

            val merged = repository.observeDiscoveries(UID).first().single()
            assertEquals(T0, merged.discoveredAt)
            assertEquals("l-remote", merged.listeningId)
            assertEquals(T2, merged.updatedAt)
            assertEquals(SyncState.SYNCED, merged.syncState)
        }

    @Test
    fun pendingDiscoveryUploadsTheUnionValueNotTheLocalOne() =
        runBlocking {
            // Local pending discovery is newer; remote already has an
            // older discoveredAt for the same species. The upload must
            // carry the union (oldest) value — the rules reject a
            // discoveredAt newer than the remote one.
            repository.record(
                listening("l-local", updatedAt = T2),
                discovery(discoveredAt = T2, listeningId = "l-local", updatedAt = T2),
            )
            cloudStore.remoteDiscoveries =
                listOf(discovery(discoveredAt = T0, listeningId = "l-remote", updatedAt = T1))

            engine.syncNow(UID)

            val uploaded = cloudStore.uploadedDiscoveries.single().second
            assertEquals(T0, uploaded.discoveredAt)
            assertEquals("l-remote", uploaded.listeningId)
        }

    @Test
    fun failedUploadKeepsRowsPendingAndRetriesCleanly() =
        runBlocking {
            repository.record(listening("l-1"), discovery(listeningId = "l-1"))
            cloudStore.failWith = IOException("offline")

            var threw = false
            try {
                engine.syncNow(UID)
            } catch (expected: IOException) {
                threw = true
            }
            assertTrue(threw)
            assertEquals(1, database.albumDao().pendingListenings(UID).size)

            cloudStore.failWith = null
            val retry = engine.syncNow(UID)
            assertEquals(1, retry.uploadedListenings)
            assertTrue(database.albumDao().pendingListenings(UID).isEmpty())
        }

    @Test
    fun adoptOwnerDataMovesLocalRowsAndMergesDiscoveries() =
        runBlocking {
            val dao = database.albumDao()
            dao.upsertListening(listening("l-1", ownerId = "local").toEntity())
            dao.upsertDiscovery(discovery(ownerId = "local", discoveredAt = T0).toEntity())
            dao.upsertDiscovery(
                discovery(ownerId = UID, speciesCode = "roahaw", discoveredAt = T1, listeningId = "l-uid").toEntity(),
            )

            dao.adoptOwnerData("local", UID)

            val discoveries = dao.discoveriesOf(UID)
            assertEquals(1, discoveries.size)
            // Oldest discoveredAt (local T0) wins; listeningId follows it.
            assertEquals(T0, java.time.Instant.ofEpochMilli(discoveries.single().discoveredAt))
            assertEquals("l-1", discoveries.single().listeningId)
            assertEquals(UID, dao.listeningById("l-1")?.ownerId)
            assertTrue(dao.discoveriesOf("local").isEmpty())
        }

    @Test
    fun deleteOwnerDataRemovesOnlyThatOwner() =
        runBlocking {
            val dao = database.albumDao()
            dao.upsertListening(listening("l-1", ownerId = UID).toEntity())
            dao.upsertListening(listening("l-2", ownerId = "other").toEntity())
            dao.upsertDiscovery(discovery(ownerId = UID).toEntity())

            dao.deleteOwnerData(UID)

            assertNull(dao.listeningById("l-1"))
            assertEquals("other", dao.listeningById("l-2")?.ownerId)
            assertTrue(dao.discoveriesOf(UID).isEmpty())
        }

    private class FakeCloudStore : CloudStore {
        val uploadedListenings = mutableListOf<Pair<String, ListeningRecord>>()
        val uploadedDiscoveries = mutableListOf<Pair<String, Discovery>>()
        var remoteListenings: List<ListeningRecord> = emptyList()
        var remoteDiscoveries: List<Discovery> = emptyList()
        var failWith: Exception? = null

        override suspend fun uploadListening(
            ownerId: String,
            record: ListeningRecord,
        ) {
            failWith?.let { throw it }
            uploadedListenings += ownerId to record
        }

        override suspend fun uploadDiscovery(
            ownerId: String,
            discovery: Discovery,
        ) {
            failWith?.let { throw it }
            uploadedDiscoveries += ownerId to discovery
        }

        override suspend fun downloadListenings(ownerId: String): List<ListeningRecord> {
            failWith?.let { throw it }
            return remoteListenings
        }

        override suspend fun downloadDiscoveries(ownerId: String): List<Discovery> {
            failWith?.let { throw it }
            return remoteDiscoveries
        }
    }

    private companion object {
        const val UID = "uid-123"
        val T0: Instant = Instant.parse("2026-01-01T10:00:00Z")
        val T1: Instant = Instant.parse("2026-01-02T10:00:00Z")
        val T2: Instant = Instant.parse("2026-01-03T10:00:00Z")
    }
}
