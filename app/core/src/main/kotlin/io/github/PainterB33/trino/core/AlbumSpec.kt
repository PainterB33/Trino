package io.github.PainterB33.trino.core

/**
 * Describes the set of species the app can recognize, derived from the
 * labels shipped in `model_meta.json`. The last label is always [NO_BIRD];
 * every other label is a species code in alphabetical order.
 *
 * The album size N is always `labels.size - 1`; it is never hardcoded.
 */
class AlbumSpec private constructor(
    val labels: List<String>,
) {
    val speciesCodes: List<String> = labels.dropLast(1)
    val speciesCount: Int = speciesCodes.size
    val classCount: Int = labels.size
    val noBirdIndex: Int = labels.lastIndex

    fun speciesCodeAt(index: Int): String = speciesCodes[index]

    fun isNoBirdIndex(index: Int): Boolean = index == noBirdIndex

    companion object {
        const val NO_BIRD = "no_bird"

        fun fromLabels(labels: List<String>): AlbumSpec {
            require(labels.size >= 2) { "labels must contain at least one species plus $NO_BIRD" }
            require(labels.last() == NO_BIRD) { "the last label must be $NO_BIRD" }
            val species = labels.dropLast(1)
            require(species.all { it.isNotBlank() && it != NO_BIRD }) {
                "species labels must be non-blank and differ from $NO_BIRD"
            }
            require(species.toSet().size == species.size) { "species labels must be unique" }
            return AlbumSpec(labels.toList())
        }
    }
}
