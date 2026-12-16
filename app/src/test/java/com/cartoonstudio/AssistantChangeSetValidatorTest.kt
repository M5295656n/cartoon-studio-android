package com.cartoonstudio

import com.cartoonstudio.data.AssistantChangeSet
import com.cartoonstudio.data.AssistantChangeSetValidator
import com.cartoonstudio.data.AssistantCommand
import com.cartoonstudio.data.AssistantProjectSnapshot
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantChangeSetValidatorTest {
    private val snapshot = AssistantProjectSnapshot(
        projectId = "project-1",
        revision = 7L,
        sceneIds = setOf("scene-1"),
        layerIds = setOf("layer-1"),
        frameRate = 24,
        maxFramePosition = 240,
        sceneFrameCounts = mapOf("scene-1" to 241)
    )

    @Test
    fun acceptsValidCameraAndLayerCommands() {
        val changeSet = AssistantChangeSet(
            projectId = "project-1",
            expectedRevision = 7L,
            commands = listOf(
                AssistantCommand.SetLayerVisibility("layer-1", false),
                AssistantCommand.SetCameraKeyframe("scene-1", 120, 0.6f, 0.5f, 2.5f)
            )
        )
        assertTrue(AssistantChangeSetValidator.validate(changeSet, snapshot).isValid)
    }

    @Test
    fun rejectsCommandsForAnotherProjectOrStaleRevision() {
        val changeSet = AssistantChangeSet(
            projectId = "another-project",
            expectedRevision = 6L,
            commands = listOf(AssistantCommand.SetLayerVisibility("layer-1", true))
        )
        assertFalse(AssistantChangeSetValidator.validate(changeSet, snapshot).isValid)
    }

    @Test
    fun rejectsForeignLayerAndOutOfRangeCameraValues() {
        val changeSet = AssistantChangeSet(
            projectId = "project-1",
            expectedRevision = 7L,
            commands = listOf(
                AssistantCommand.SetLayerVisibility("foreign-layer", true),
                AssistantCommand.SetCameraKeyframe("scene-1", 999, 1.5f, 0.5f, 9f)
            )
        )
        val result = AssistantChangeSetValidator.validate(changeSet, snapshot)
        assertFalse(result.isValid)
        assertTrue(result.errors.any { it.contains("слой") })
        assertTrue(result.errors.any { it.contains("кадр") })
        assertTrue(result.errors.any { it.contains("координаты") })
        assertTrue(result.errors.any { it.contains("масштаб") })
    }

    @Test
    fun rejectsDuplicateCameraKeyframesForSameSceneAndFrame() {
        val changeSet = AssistantChangeSet(
            projectId = "project-1",
            expectedRevision = 7L,
            commands = listOf(
                AssistantCommand.SetCameraKeyframe("scene-1", 30, 0.5f, 0.5f, 1f),
                AssistantCommand.SetCameraKeyframe("scene-1", 30, 0.7f, 0.5f, 2f)
            )
        )
        assertTrue(
            AssistantChangeSetValidator.validate(changeSet, snapshot)
                .errors.any { it.contains("уже задан") }
        )
    }


    @Test
    fun acceptsNewSceneDurationBeforeCameraKeyframes() {
        val changeSet = AssistantChangeSet(
            projectId = "project-1",
            expectedRevision = 7L,
            commands = listOf(
                AssistantCommand.CreateScene("scene-new", "Ночной дом", 1),
                AssistantCommand.EnsureSceneFrameCount("scene-new", 121),
                AssistantCommand.SetCameraKeyframe("scene-new", 120, 0.5f, 0.5f, 2f)
            )
        )
        assertTrue(AssistantChangeSetValidator.validate(changeSet, snapshot).isValid)
    }

    @Test
    fun rejectsCameraKeysOutsideSceneAndAttemptsToShortenExistingScene() {
        val changeSet = AssistantChangeSet(
            projectId = "project-1",
            expectedRevision = 7L,
            commands = listOf(
                AssistantCommand.SetCameraKeyframe("scene-1", 300, 0.5f, 0.5f, 2f),
                AssistantCommand.EnsureSceneFrameCount("scene-1", 100)
            )
        )
        val result = AssistantChangeSetValidator.validate(changeSet, snapshot)
        assertFalse(result.isValid)
        assertTrue(result.errors.any { it.contains("длительности выбранной сцены") })
        assertTrue(result.errors.any { it.contains("сокращать") })
    }

    @Test
    fun rejectsUnsupportedSchemaAndEmptyChangeSet() {
        val changeSet = AssistantChangeSet(
            schemaVersion = 99,
            projectId = "project-1",
            expectedRevision = 7L,
            commands = emptyList()
        )
        assertFalse(AssistantChangeSetValidator.validate(changeSet, snapshot).isValid)
    }
}
