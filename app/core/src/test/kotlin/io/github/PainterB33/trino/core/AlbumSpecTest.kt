package io.github.PainterB33.trino.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AlbumSpecTest {
    private val labels = listOf("alpha", "bravo", "charlie", AlbumSpec.NO_BIRD)

    @Test
    fun derivesSpeciesCountFromLabels() {
        val spec = AlbumSpec.fromLabels(labels)
        assertEquals(3, spec.speciesCount)
        assertEquals(4, spec.classCount)
        assertEquals(3, spec.noBirdIndex)
        assertEquals(listOf("alpha", "bravo", "charlie"), spec.speciesCodes)
    }

    @Test
    fun speciesCountIsNeverHardcoded() {
        val small = AlbumSpec.fromLabels(listOf("only", AlbumSpec.NO_BIRD))
        assertEquals(1, small.speciesCount)
        assertEquals(2, small.classCount)
    }

    @Test
    fun rejectsLabelsWithoutNoBird() {
        assertThrows(IllegalArgumentException::class.java) {
            AlbumSpec.fromLabels(listOf("alpha", "bravo"))
        }
    }

    @Test
    fun rejectsDuplicateSpecies() {
        assertThrows(IllegalArgumentException::class.java) {
            AlbumSpec.fromLabels(listOf("alpha", "alpha", AlbumSpec.NO_BIRD))
        }
    }

    @Test
    fun rejectsTooFewLabels() {
        assertThrows(IllegalArgumentException::class.java) {
            AlbumSpec.fromLabels(listOf(AlbumSpec.NO_BIRD))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AlbumSpec.fromLabels(emptyList())
        }
    }
}
