package com.cartoonstudio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectImageTransformTest {
    private fun image() = ProjectImage(
        id = "image-1", projectId = "project-1", layerId = "layer-1", frameId = "frame-1",
        filePath = "/image.png", x = 0.25f, y = 0.25f, width = 0.5f, height = 0.5f
    )

    @Test
    fun moveAllowsImageToExtendBeyondCanvas() {
        val moved = ProjectImageTransform.move(image(), 0.4f, -0.4f)
        assertEquals(0.65f, moved.x, 0.0001f)
        assertEquals(-0.15f, moved.y, 0.0001f)
    }

    @Test
    fun scaleKeepsCenterAndAspectWhileAllowingImageLargerThanCanvas() {
        val original = image()
        val scaled = ProjectImageTransform.scale(original, 1.5f)
        assertEquals(0.75f, scaled.width, 0.0001f)
        assertEquals(0.75f, scaled.height, 0.0001f)
        assertEquals(0.5f, scaled.x + scaled.width / 2f, 0.0001f)
        assertEquals(0.5f, scaled.y + scaled.height / 2f, 0.0001f)
        val maximum = ProjectImageTransform.scale(original, 5f)
        assertEquals(2.5f, maximum.width, 0.0001f)
        assertEquals(2.5f, maximum.height, 0.0001f)
        assertEquals(-0.75f, maximum.x, 0.0001f)
        assertEquals(-0.75f, maximum.y, 0.0001f)
        assertEquals(original.width / original.height, maximum.width / maximum.height, 0.0001f)
    }

    @Test
    fun rotationWrapsAroundFullCircle() {
        val rotated = ProjectImageTransform.rotate(image().copy(rotation = 350f), 25f)
        assertEquals(15f, rotated.rotation, 0.0001f)
    }

    @Test
    fun hitTestingAccountsForRotation() {
        val rotated = image().copy(rotation = 45f)
        assertTrue(ProjectImageTransform.contains(rotated, NormalizedPoint(0.5f, 0.5f)))
        assertFalse(ProjectImageTransform.contains(rotated, NormalizedPoint(0.25f, 0.25f)))
    }
}
