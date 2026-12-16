package com.cartoonstudio

import com.cartoonstudio.data.ProjectImage
import com.cartoonstudio.data.RigAttachmentPose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CharacterPartHitTestTest {
    private val part = ProjectImage(
        id = "part", projectId = "project", layerId = "layer", frameId = "frame",
        filePath = "part.png", x = 0.2f, y = 0.2f, width = 0.4f, height = 0.2f
    )

    @Test
    fun mapsPointThroughAttachmentTranslationAndRotation() {
        val pose = RigAttachmentPose(
            translateX = 100f, translateY = 20f, rotationDegrees = 90f,
            pivotX = 400f, pivotY = 150f
        )
        val mapped = CharacterPartHitTest.mapToImage(500f, 170f, part, 1000f, 500f, pose)
        assertNotNull(mapped)
        assertEquals(0.5f, mapped!!.x, 0.0001f)
        assertEquals(0.5f, mapped.y, 0.0001f)
    }

    @Test
    fun mapsOffsetPointThroughRotatedAndTranslatedAttachment() {
        val pose = RigAttachmentPose(
            translateX = 100f, translateY = 20f, rotationDegrees = 90f,
            pivotX = 400f, pivotY = 150f
        )
        val mapped = CharacterPartHitTest.mapToImage(525f, 70f, part, 1000f, 500f, pose)
        assertNotNull(mapped)
        assertEquals(0.25f, mapped!!.x, 0.0001f)
        assertEquals(0.25f, mapped.y, 0.0001f)
    }

    @Test
    fun rejectsPointsOutsideTransformedPart() {
        val pose = RigAttachmentPose(100f, 20f, 90f, 400f, 150f)
        assertNull(CharacterPartHitTest.mapToImage(900f, 450f, part, 1000f, 500f, pose))
    }

    @Test
    fun mapsRotatedUnboundPartBackToItsSourceBounds() {
        val rotated = part.copy(rotation = 90f)
        val mapped = CharacterPartHitTest.mapToImage(400f, 150f, rotated, 1000f, 500f)
        assertNotNull(mapped)
        assertEquals(0.5f, mapped!!.x, 0.0001f)
        assertEquals(0.5f, mapped.y, 0.0001f)
    }
}
