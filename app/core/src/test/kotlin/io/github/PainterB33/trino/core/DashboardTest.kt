package io.github.PainterB33.trino.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class DashboardTest {
    private val zone = ZoneId.of("UTC")

    private fun listening(
        id: String,
        speciesCode: String?,
        timestamp: Instant,
        deleted: Boolean = false,
    ) = ListeningRecord(
        id = id,
        ownerId = "local",
        outcome = ListeningOutcome.ACCEPTED,
        speciesCode = speciesCode,
        confidence = 0.9,
        origin = ListeningOrigin.MIC,
        timestamp = timestamp,
        modelVersion = "exp-04",
        durationMs = 5000,
        deleted = deleted,
        updatedAt = timestamp,
    )

    private fun discovery(speciesCode: String) =
        Discovery(
            ownerId = "local",
            speciesCode = speciesCode,
            discoveredAt = Instant.parse("2026-12-21T10:00:00Z"),
            listeningId = "l1",
            updatedAt = Instant.parse("2026-12-21T10:00:00Z"),
        )

    @Test
    fun countsDiscoveriesAndAlbumProgress() {
        val stats =
            ComputeDashboard().compute(
                discoveries = listOf(discovery("aaa"), discovery("bbb")),
                listenings = emptyList(),
                albumSize = 62,
                zone = zone,
            )
        assertEquals(2, stats.discoveredCount)
        assertEquals(62, stats.albumSize)
    }

    @Test
    fun ranksTopSpeciesAndSkipsDeletedAndSpeciesless() {
        val t1 = Instant.parse("2026-12-21T08:00:00Z")
        val t2 = Instant.parse("2026-12-21T09:30:00Z")
        val stats =
            ComputeDashboard().compute(
                discoveries = emptyList(),
                listenings =
                    listOf(
                        listening("l1", "aaa", t1),
                        listening("l2", "aaa", t2),
                        listening("l3", "bbb", t2),
                        listening("l4", null, t2),
                        listening("l5", "aaa", t1, deleted = true),
                    ),
                albumSize = 62,
                zone = zone,
            )
        assertEquals(listOf("aaa" to 2, "bbb" to 1), stats.topSpecies.map { it.speciesCode to it.count })
    }

    @Test
    fun bucketsListeningsByLocalHour() {
        val zone = ZoneId.of("America/Bogota") // UTC-5, no DST
        val stats =
            ComputeDashboard().compute(
                discoveries = emptyList(),
                listenings =
                    listOf(
                        listening("l1", "aaa", Instant.parse("2026-12-21T14:00:00Z")), // 09:00 local
                        listening("l2", "bbb", Instant.parse("2026-12-21T14:30:00Z")), // 09:00 local
                        listening("l3", "aaa", Instant.parse("2026-12-21T20:00:00Z")), // 15:00 local
                    ),
                albumSize = 62,
                zone = zone,
            )
        assertEquals(2, stats.listensPerHour[9])
        assertEquals(1, stats.listensPerHour[15])
        assertEquals(3, stats.listensPerHour.values.sum())
    }

    @Test
    fun respectsTopSpeciesLimit() {
        val listenings =
            (1..10).map { i ->
                listening("l$i", "s$i", Instant.parse("2026-12-21T10:00:00Z"))
            }
        val stats =
            ComputeDashboard().compute(
                discoveries = emptyList(),
                listenings = listenings,
                albumSize = 62,
                zone = zone,
                topSpeciesLimit = 3,
            )
        assertEquals(3, stats.topSpecies.size)
    }
}
