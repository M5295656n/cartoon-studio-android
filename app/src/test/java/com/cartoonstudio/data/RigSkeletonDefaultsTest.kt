package com.cartoonstudio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RigSkeletonDefaultsTest {
    @Test
    fun createsConnectedHumanoidSkeletonWithNormalizedCoordinates() {
        val joints = RigSkeletonDefaults.forProject("project")
        assertEquals(17, joints.size)
        assertTrue(joints.all { it.x in 0f..1f && it.y in 0f..1f })
        val ids = joints.map { it.id }.toSet()
        assertTrue(joints.all { it.parentId == null || it.parentId in ids })
        assertEquals(1, joints.count { it.parentId == null })
    }
}
