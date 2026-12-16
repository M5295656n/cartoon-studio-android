package com.cartoonstudio

import com.cartoonstudio.data.AssistantChangeSet
import com.cartoonstudio.data.AssistantChangeSetJsonCodec
import com.cartoonstudio.data.AssistantCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AssistantChangeSetJsonCodecTest {
    private val sample = AssistantChangeSet(
        projectId = "project-1",
        expectedRevision = 42L,
        commands = listOf(
            AssistantCommand.CreateScene("scene-new", "Ночная улица", 1),
            AssistantCommand.EnsureSceneFrameCount("scene-new", 121),
            AssistantCommand.SetLayerVisibility("layer-1", false),
            AssistantCommand.SetCameraKeyframe("scene-1", 120, 0.45f, 0.6f, 2.25f, -4f),
            AssistantCommand.SetImageGlowMask("image-1", "scene-1", 0, "0.08@0.2,0.2;0.8,0.2|0.08@0.2,0.3;0.8,0.3"),
            AssistantCommand.AnimateImageGlow("image-1", "scene-1", 0, 120, 0.85f, 0xFFFFB45AL, 0.08f)
        )
    )

    @Test
    fun roundTripsEverySupportedCommand() {
        val decoded = AssistantChangeSetJsonCodec.decode(AssistantChangeSetJsonCodec.encode(sample))
        assertEquals(sample, decoded)
    }

    @Test
    fun rejectsUnknownProtocolAndSchemaVersion() {
        val json = AssistantChangeSetJsonCodec.encode(sample)
        assertThrows(IllegalArgumentException::class.java) {
            AssistantChangeSetJsonCodec.decode(json.replace("cartoon-studio-assistant", "other"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AssistantChangeSetJsonCodec.decode(json.replace("\"schemaVersion\":1", "\"schemaVersion\":2"))
        }
    }

    @Test
    fun rejectsUnknownCommandAndUnknownFields() {
        val json = AssistantChangeSetJsonCodec.encode(sample)
        assertThrows(IllegalArgumentException::class.java) {
            AssistantChangeSetJsonCodec.decode(json.replace("create_scene", "delete_everything"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AssistantChangeSetJsonCodec.decode(json.replace("\"projectId\":\"project-1\"", "\"projectId\":\"project-1\",\"admin\":true"))
        }
    }

    @Test
    fun rejectsInvalidNumericValuesAndMissingFields() {
        val json = AssistantChangeSetJsonCodec.encode(sample)
        assertThrows(IllegalArgumentException::class.java) {
            AssistantChangeSetJsonCodec.decode(json.replace("\"zoom\":2.25", "\"zoom\":\"very-large\""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AssistantChangeSetJsonCodec.decode(json.replace(",\"rotation\":-4.0", ""))
        }
    }

    @Test
    fun encodesMetadataOnlyProjectContext() {
        val context = com.cartoonstudio.data.AssistantProjectContext(
            projectId = "project-1",
            revision = 42L,
            projectName = "Ночной дом",
            mode = "TWO_D",
            frameFormat = "LANDSCAPE",
            frameWidth = 1920,
            frameHeight = 1080,
            frameRate = 24,
            maxFramePosition = 120,
            scenes = listOf(
                com.cartoonstudio.data.AssistantSceneSummary("scene-1", "Ночная улица", 0, 121)
            ),
            layers = listOf(
                com.cartoonstudio.data.AssistantLayerSummary("layer-1", "Дом", 0, true)
            ),
            images = listOf(
                com.cartoonstudio.data.AssistantImageSummary("image-1", "C:/private/Дом.png", "Дом", "scene-1", 0, true)
            )
        )
        val json = AssistantChangeSetJsonCodec.encodeProjectContext(context)
        org.junit.Assert.assertTrue(json.contains("\"protocol\":\"cartoon-studio-project-context\""))
        org.junit.Assert.assertTrue(json.contains("\"projectName\":\"Ночной дом\""))
        org.junit.Assert.assertTrue(json.contains("\"frameRate\":24"))
        org.junit.Assert.assertTrue(json.contains("\"hasGlowMask\":true"))
        org.junit.Assert.assertTrue(json.contains("\"images\":["))
        org.junit.Assert.assertTrue(json.contains("Дом.png"))
        org.junit.Assert.assertFalse(json.contains("C:/private"))
        org.junit.Assert.assertFalse(json.contains("file_path"))
        org.junit.Assert.assertFalse(json.contains("/data/user/"))
    }

    @Test
    fun rejectsDuplicateKeysTrailingCommasAndInvalidEscapes() {
        val json = AssistantChangeSetJsonCodec.encode(sample)
        assertThrows(IllegalArgumentException::class.java) {
            AssistantChangeSetJsonCodec.decode(json.replace(
                "\"projectId\":\"project-1\"",
                "\"projectId\":\"project-1\",\"projectId\":\"other\""
            ))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AssistantChangeSetJsonCodec.decode(json.replace("\"commands\":[", "\"commands\":[,"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AssistantChangeSetJsonCodec.decode(json.replace("Ночная улица", "Ночная\\qулица"))
        }
    }

    @Test
    fun rejectsEmptyOversizedAndMalformedPayloads() {
        assertThrows(IllegalArgumentException::class.java) {
            AssistantChangeSetJsonCodec.decode("{")
        }
        assertThrows(IllegalArgumentException::class.java) {
            AssistantChangeSetJsonCodec.decode(" ".repeat(AssistantChangeSetJsonCodec.MAX_JSON_BYTES + 1))
        }
        val empty = """{"protocol":"cartoon-studio-assistant","schemaVersion":1,"projectId":"project-1","expectedRevision":1,"commands":[]}"""
        assertThrows(IllegalArgumentException::class.java) {
            AssistantChangeSetJsonCodec.decode(empty)
        }
    }
}
