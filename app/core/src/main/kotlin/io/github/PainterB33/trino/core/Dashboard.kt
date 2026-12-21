package io.github.PainterB33.trino.core

import java.time.ZoneId

/** Number of times each species was heard, for the dashboard ranking. */
data class SpeciesListenCount(
    val speciesCode: String,
    val count: Int,
)

/** Aggregated stats shown on the history/dashboard screen. */
data class DashboardStats(
    val discoveredCount: Int,
    val albumSize: Int,
    val topSpecies: List<SpeciesListenCount>,
    /** Listenings per local hour of day, keys 0..23. */
    val listensPerHour: Map<Int, Int>,
)

/**
 * Computes dashboard figures from the owner's discoveries and listenings.
 * Deleted listenings and listenings without a species do not count.
 */
class ComputeDashboard {
    fun compute(
        discoveries: List<Discovery>,
        listenings: List<ListeningRecord>,
        albumSize: Int,
        zone: ZoneId = ZoneId.systemDefault(),
        topSpeciesLimit: Int = DEFAULT_TOP_SPECIES,
    ): DashboardStats {
        val active = listenings.filter { !it.deleted }
        val perHour = HashMap<Int, Int>()
        val perSpecies = HashMap<String, Int>()
        for (listening in active) {
            val hour = listening.timestamp.atZone(zone).hour
            perHour[hour] = (perHour[hour] ?: 0) + 1
            listening.speciesCode?.let { code ->
                perSpecies[code] = (perSpecies[code] ?: 0) + 1
            }
        }
        val topSpecies =
            perSpecies.entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .take(topSpeciesLimit)
                .map { SpeciesListenCount(it.key, it.value) }
        return DashboardStats(
            discoveredCount = discoveries.size,
            albumSize = albumSize,
            topSpecies = topSpecies,
            listensPerHour = perHour,
        )
    }

    companion object {
        const val DEFAULT_TOP_SPECIES = 5
    }
}
