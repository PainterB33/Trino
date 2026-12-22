package io.github.PainterB33.trino.data.species

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpeciesCatalogTest {
    private val catalog =
        SpeciesCatalog.load(ApplicationProvider.getApplicationContext())

    @Test
    fun loadsAllAlbumSpecies() {
        assertEquals(61, catalog.size)
        assertEquals("acowoo", catalog.species.first().code)
        assertEquals("yetvir", catalog.species.last().code)
    }

    @Test
    fun everySpeciesHasPhotoAndSampleCredits() {
        catalog.species.forEach { info ->
            assertTrue(info.photo.file.isNotBlank())
            assertTrue(info.photo.author.isNotBlank())
            assertTrue(info.photo.license.isNotBlank())
            assertTrue(info.photo.url.isNotBlank())
            assertTrue(info.sample.file.isNotBlank())
            assertTrue(info.sample.author.isNotBlank())
            assertTrue(info.sample.license.isNotBlank())
            assertTrue(info.sample.url.isNotBlank())
        }
    }

    @Test
    fun lookupByCode() {
        val info = catalog["ducfly"]
        assertNotNull(info)
        assertEquals("Myiarchus tuberculifer", info!!.scientificName)
        assertEquals("photos/ducfly.webp", info.photo.file)
    }

    @Test
    fun unknownCodeReturnsNull() {
        assertNull(catalog["not_a_species"])
    }

    @Test
    fun displayNameFollowsLocale() {
        val info = catalog["ducfly"]!!
        assertEquals(info.nameEs, info.displayName(Locale("es")))
        assertEquals(info.nameEn, info.displayName(Locale.ENGLISH))
    }
}
