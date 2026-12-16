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
            AssistantCommand.SetLayerVisibility("layer-1", false),
            AssistantCommand.SetCameraKeyframe("scene-1", 120, 0.45f, 0.6f, 2.25f, -4f)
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
