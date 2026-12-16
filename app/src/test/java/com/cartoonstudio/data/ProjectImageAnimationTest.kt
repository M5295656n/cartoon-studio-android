package com.cartoonstudio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ProjectImageAnimationTest {
    private fun key(position: Int, x: Float, rotation: Float = 0f, opacity: Float = 1f) = ImageTransformKeyframe(
        framePosition = position,
        x = x,
        y = 0.2f,
        width = 0.3f,
        height = 0.4f,
        rotation = rotation,
        opacity = opacity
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
    fun interpolatesOpacityBetweenInvisibleAndVisibleKeyframes() {
        val result = ProjectImageAnimation.evaluate(
            listOf(key(0, 0.2f, opacity = 0f), key(10, 0.2f, opacity = 1f)),
            5
        )
        assertEquals(0.5f, result!!.opacity, 0.0001f)
    }

    @Test
    fun preservesOpacityBeforeAndAfterKeyframeRange() {
        val keys = listOf(key(3, 0.2f, opacity = 0.25f), key(8, 0.8f, opacity = 0.75f))
        assertEquals(0.25f, ProjectImageAnimation.evaluate(keys, 0)!!.opacity, 0.0001f)
        assertEquals(0.75f, ProjectImageAnimation.evaluate(keys, 12)!!.opacity, 0.0001f)
    }

    @Test
    fun interpolatesGlowIntensityBetweenKeyframes() {
        val result = ProjectImageAnimation.evaluate(
            listOf(key(0, 0.2f).copy(glowIntensity = 0f), key(10, 0.2f).copy(glowIntensity = 1f)),
            5
        )
        assertEquals(0.5f, result!!.glowIntensity, 0.0001f)
    }

    @Test
    fun preservesGlowIntensityOutsideKeyframeRange() {
        val keys = listOf(key(3, 0.2f).copy(glowIntensity = 0.2f), key(8, 0.8f).copy(glowIntensity = 0.9f))
        assertEquals(0.2f, ProjectImageAnimation.evaluate(keys, 0)!!.glowIntensity, 0.0001f)
        assertEquals(0.9f, ProjectImageAnimation.evaluate(keys, 12)!!.glowIntensity, 0.0001f)
    }

    @Test
    fun existingKeyframesUseDefaultGlowIntensity() {
        val result = ProjectImageAnimation.evaluate(listOf(key(0, 0.2f)), 4)
        assertEquals(0.8f, result!!.glowIntensity, 0.0001f)
    }

    @Test
    fun returnsNullWithoutKeyframes() {
        assertNull(ProjectImageAnimation.evaluate(emptyList(), 4))
    }
}
