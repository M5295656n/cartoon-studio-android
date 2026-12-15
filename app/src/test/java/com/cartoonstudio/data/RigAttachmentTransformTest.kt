package com.cartoonstudio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class RigAttachmentTransformTest {
    private val image = ProjectImage(
        id = "part", projectId = "project", layerId = "layer", frameId = "frame",
        filePath = "/arm.png", x = 0.4f, y = 0.4f, width = 0.2f, height = 0.2f
    )

    @Test
    fun attachedPivotFollowsItsJoint() {
        val joints = listOf(
            RigJoint("root", "project", "Root", null, 0.5f, 0.5f),
            RigJoint("elbow", "project", "Elbow", "root", 0.5f, 0.75f)
        )
        val attachment = RigAttachment("part", "elbow", 0.5f, 0.5f, 90f)
        val pose = RigAttachmentTransform.evaluate(image, attachment, joints, 1000f, 1000f)
        assertNotNull(pose)
        assertEquals(0f, pose!!.translateX, 0.001f)
        assertEquals(250f, pose.translateY, 0.001f)
        assertEquals(0f, pose.rotationDegrees, 0.001f)
    }

    @Test
    fun attachedPartRotatesByChangeInBoneAngle() {
        val joints = listOf(
            RigJoint("root", "project", "Root", null, 0.5f, 0.5f),
            RigJoint("elbow", "project", "Elbow", "root", 0.75f, 0.5f)
        )
        val attachment = RigAttachment("part", "elbow", 0.5f, 0.5f, 0f)
        val pose = RigAttachmentTransform.evaluate(image, attachment, joints, 1000f, 1000f)
        assertNotNull(pose)
        assertEquals(0f, pose!!.rotationDegrees, 0.001f)
        val moved = joints.map { if (it.id == "elbow") it.copy(x = 0.5f, y = 0.75f) else it }
        val rotated = RigAttachmentTransform.evaluate(image, attachment, moved, 1000f, 1000f)
        assertNotNull(rotated)
        assertEquals(90f, rotated!!.rotationDegrees, 0.001f)
    }
}
