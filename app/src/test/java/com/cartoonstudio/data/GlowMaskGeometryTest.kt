package com.cartoonstudio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class GlowMaskGeometryTest {
    @Test
    fun fitsWideSourceInsideSquareFrameAndMapsCenter() {
        val bounds = fittedGlowMaskImageBounds(0f, 0f, 100f, 100f, 200, 100)
        assertNotNull(bounds)
        bounds!!
        assertEquals(0f, bounds.left, 0.001f)
        assertEquals(25f, bounds.top, 0.001f)
        assertEquals(100f, bounds.width, 0.001f)
        assertEquals(50f, bounds.height, 0.001f)

        val center = glowMaskPointFromCanvas(50f, 50f, bounds, 0f)
        assertNotNull(center)
        assertEquals(0.5f, center!!.x, 0.001f)
        assertEquals(0.5f, center.y, 0.001f)
    }

    @Test
    fun rejectsTouchesInLetterboxedArea() {
        val bounds = fittedGlowMaskImageBounds(0f, 0f, 100f, 100f, 200, 100)!!
        assertNull(glowMaskPointFromCanvas(50f, 10f, bounds, 0f))
    }

    @Test
    fun mapsTouchCorrectlyAfterImageRotation() {
        val bounds = fittedGlowMaskImageBounds(0f, 0f, 100f, 100f, 2, 1)!!
        val point = glowMaskPointFromCanvas(50f, 75f, bounds, 90f)
        assertNotNull(point)
        assertEquals(0.75f, point!!.x, 0.001f)
        assertEquals(0.5f, point.y, 0.001f)
    }
}
