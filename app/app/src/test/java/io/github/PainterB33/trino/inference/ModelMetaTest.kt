package io.github.PainterB33.trino.inference

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelMetaTest {
    @Test
    fun loadsRealModelMeta() {
        val meta = ModelMeta.load(ApplicationProvider.getApplicationContext())

        assertEquals(62, meta.albumSpec.classCount)
        assertEquals(61, meta.albumSpec.noBirdIndex)
        assertEquals("exp-04", meta.modelVersion)
        assertEquals(160_000, meta.windowSamples)
        assertEquals(0.45818173763594855, meta.tau, 1e-9)
        assertEquals(0.7530555806754863, meta.temperature, 1e-9)
    }
}
