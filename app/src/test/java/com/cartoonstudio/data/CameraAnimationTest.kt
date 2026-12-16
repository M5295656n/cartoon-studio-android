package com.cartoonstudio.data

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraAnimationTest {
    private fun key(frame: Int, x: Float, y: Float = 0.5f, zoom: Float = 1f, rotation: Float = 0f) =
        CameraKeyframe("k$frame", "p", "s", frame, x, y, zoom, rotation)

    @Test fun defaultsToFullCanvasWithoutCameraKeys() {
        assertEquals(CameraTransform(), CameraAnimation.evaluate(emptyList(), 12f))
    }

    @Test fun interpolatesCameraPanAndZoom() {
        val result = CameraAnimation.evaluate(
            listOf(key(0, 0.25f, zoom = 1f), key(24, 0.75f, zoom = 3f)), 12f
        )
        assertEquals(0.5f, result.centerX, 0.0001f)
        assertEquals(2f, result.zoom, 0.0001f)
    }

    @Test fun easesCameraMovementAtQuarterProgress() {
        val result = CameraAnimation.evaluate(listOf(key(0, 0.2f), key(20, 0.6f)), 5f)
        assertEquals(0.2625f, result.centerX, 0.0001f)
    }

    @Test fun rotatesUsingShortestDirection() {
        val result = CameraAnimation.evaluate(
            listOf(key(0, 0.5f, rotation = 350f), key(10, 0.5f, rotation = 10f)), 5f
        )
        assertEquals(0f, result.rotation, 0.0001f)
    }

    @Test fun clampsZoomAndKeepsEndPoseOutsideTrack() {
        val result = CameraAnimation.evaluate(listOf(key(4, 0.3f, zoom = 2f), key(8, 0.8f, zoom = 9f)), 20f)
        assertEquals(8f, result.zoom, 0.0001f)
        assertEquals(0.8f, result.centerX, 0.0001f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidZoom() {
        key(0, 0.5f, zoom = 0.5f).validate()
    }
}
