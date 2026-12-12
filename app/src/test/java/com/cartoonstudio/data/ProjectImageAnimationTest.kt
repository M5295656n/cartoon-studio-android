package com.cartoonstudio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ProjectImageAnimationTest {
    private fun key(position: Int, x: Float, rotation: Float = 0f) = ImageTransformKeyframe(
        framePosition = position,
        x = x,
        y = 0.2f,
        width = 0.3f,
        height = 0.4f,
        rotation = rotation
    )

    @Test
    fun interpolatesPositionAndSizeBetweenKeyframes() {
        val result = ProjectImageAnimation.evaluate(
            listOf(key(0, 0.1f), key(10, 0.7f).copy(width = 0.5f)),
            5
        )
        assertNotNull(result)
        assertEquals(0.4f, result!!.x, 0.0001f)
        assertEquals(0.4f, result.width, 0.0001f)
    }

    @Test
    fun keepsFirstAndLastTransformsOutsideKeyframeRange() {
        val keys = listOf(key(3, 0.2f), key(8, 0.8f))
        assertEquals(0.2f, ProjectImageAnimation.evaluate(keys, 0)!!.x, 0.0001f)
        assertEquals(0.8f, ProjectImageAnimation.evaluate(keys, 12)!!.x, 0.0001f)
    }

    @Test
    fun easesMotionAtQuarterProgress() {
        val result = ProjectImageAnimation.evaluate(
            listOf(key(0, 0.1f), key(24, 0.7f)),
            6
        )
        // Smoothstep(0.25) = 0.15625; linear interpolation would be 0.25.
        assertEquals(0.19375f, result!!.x, 0.0001f)
    }

    @Test
    fun rotatesAlongShortestPathAcrossZeroDegrees() {
        val result = ProjectImageAnimation.evaluate(
            listOf(key(0, 0.2f, 350f), key(10, 0.2f, 10f)),
            5
        )
        assertEquals(0f, result!!.rotation, 0.0001f)
    }

    @Test
    fun returnsNullWithoutKeyframes() {
        assertNull(ProjectImageAnimation.evaluate(emptyList(), 4))
    }
}
