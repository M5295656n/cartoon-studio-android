package com.cartoonstudio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StudioProjectTest {
    @Test
    fun createTrimsNameAndStoresSelectedProjectSettings() {
        val project = StudioProject.create(
            name = "  Мой мультфильм  ",
            mode = ProjectMode.HYBRID,
            format = FrameFormat.PORTRAIT,
            frameRate = 30,
            now = 1234L
        )

        assertEquals("Мой мультфильм", project.name)
        assertEquals(ProjectMode.HYBRID, project.mode)
        assertEquals(FrameFormat.PORTRAIT, project.format)
        assertEquals(30, project.frameRate)
        assertEquals(1234L, project.createdAt)
        assertEquals(project.createdAt, project.updatedAt)
    }

    @Test
    fun everyNewProjectGetsUniqueId() {
        val first = StudioProject.create("Первый", ProjectMode.TWO_D)
        val second = StudioProject.create("Второй", ProjectMode.TWO_D)
        assertNotEquals(first.id, second.id)
    }

    @Test
    fun blankNameIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            StudioProject.create("   ", ProjectMode.TWO_D)
        }
    }

    @Test
    fun unsupportedFrameRateIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            StudioProject.create("Тест", ProjectMode.TWO_D, frameRate = 120)
        }
    }
}
