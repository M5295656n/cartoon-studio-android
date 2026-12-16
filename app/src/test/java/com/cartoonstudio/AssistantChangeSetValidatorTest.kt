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
        sceneFrameCounts = mapOf("scene-1" to 241),
        imageSceneIds = mapOf("image-1" to "scene-1"),
        imageFramePositions = mapOf("image-1" to 0),
        imageIdsWithMasks = setOf("image-1")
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
    fun acceptsAssistantGeneratedMaskBeforeGlowAnimation() {
        val changeSet = AssistantChangeSet(
            projectId = "project-1",
            expectedRevision = 7L,
            commands = listOf(
                AssistantCommand.SetImageGlowMask(
                    "image-1", "scene-1", 0,
                    "0.08@0.2,0.2;0.8,0.2|0.08@0.2,0.3;0.8,0.3"
                ),
                AssistantCommand.AnimateImageGlow(
                    "image-1", "scene-1", 0, 120, 0.9f, 0xFFFFB45AL, 0.08f
                )
            )
        )
        val withoutExistingMask = snapshot.copy(imageIdsWithMasks = emptySet())
        assertTrue(AssistantChangeSetValidator.validate(changeSet, withoutExistingMask).isValid)
    }

    @Test
    fun rejectsMalformedAssistantMaskGeometry() {
        val changeSet = AssistantChangeSet(
            projectId = "project-1",
            expectedRevision = 7L,
            commands = listOf(
                AssistantCommand.SetImageGlowMask(
                    "image-1", "scene-1", 0, "0.5@-0.2,0.2;1.4,0.3"
                )
            )
        )
        val result = AssistantChangeSetValidator.validate(changeSet, snapshot)
        assertFalse(result.isValid)
        assertTrue(result.errors.any { it.contains("маска повреждена") })
    }

    @Test
    fun acceptsMaskedImageGlowAnimationWithinSceneDuration() {
        val changeSet = AssistantChangeSet(
            projectId = "project-1",
            expectedRevision = 7L,
            commands = listOf(
                AssistantCommand.AnimateImageGlow(
                    imageId = "image-1",
                    sceneId = "scene-1",
                    startFramePosition = 0,
                    endFramePosition = 120,
                    targetIntensity = 0.9f,
                    glowColor = 0xFFFFB45AL,
                    glowRadius = 0.08f
                )
            )
        )
        assertTrue(AssistantChangeSetValidator.validate(changeSet, snapshot).isValid)
    }

    @Test
    fun rejectsGlowAnimationWithoutMaskOrOutsideScene() {
        val changeSet = AssistantChangeSet(
            projectId = "project-1",
            expectedRevision = 7L,
            commands = listOf(
                AssistantCommand.AnimateImageGlow(
                    imageId = "foreign-image",
                    sceneId = "scene-1",
                    startFramePosition = 0,
                    endFramePosition = 999,
                    targetIntensity = 1.5f,
                    glowColor = 0x1FFFFFFFFL,
                    glowRadius = 0.5f
                )
            )
        )
        val result = AssistantChangeSetValidator.validate(changeSet, snapshot)
        assertFalse(result.isValid)
        assertTrue(result.errors.any { it.contains("изображение") })
        assertTrue(result.errors.any { it.contains("маска") })
        assertTrue(result.errors.any { it.contains("диапазон кадров") })
        assertTrue(result.errors.any { it.contains("интенсивность") })
        assertTrue(result.errors.any { it.contains("цвет") })
        assertTrue(result.errors.any { it.contains("радиус") })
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
