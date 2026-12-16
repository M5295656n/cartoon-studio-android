package com.cartoonstudio.data

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.nio.charset.StandardCharsets

/**
 * Strict, versioned JSON boundary for assistant change sets.
 *
 * The codec only converts data. It does not read or modify projects.
 */
object AssistantChangeSetJsonCodec {
    private const val PROTOCOL = "cartoon-studio-assistant"
    const val MAX_JSON_BYTES = 256 * 1024

    fun encode(changeSet: AssistantChangeSet): String {
        require(changeSet.commands.size <= AssistantCommandProtocol.MAX_COMMANDS) {
            "Слишком много команд в одном пакете"
        }
        val root = JsonObject().apply {
            addProperty("protocol", PROTOCOL)
            addProperty("schemaVersion", changeSet.schemaVersion)
            addProperty("projectId", changeSet.projectId)
            addProperty("expectedRevision", changeSet.expectedRevision)
            add("commands", JsonArray().apply {
                changeSet.commands.forEach { command -> add(command.toJson()) }
            })
        }
        val result = root.toString()
        require(result.toByteArray(StandardCharsets.UTF_8).size <= MAX_JSON_BYTES) {
            "JSON-пакет превышает допустимый размер"
        }
        return result
    }

    fun encodeProjectContext(context: AssistantProjectContext): String {
        require(context.schemaVersion == AssistantCommandProtocol.SCHEMA_VERSION) {
            "Неподдерживаемая версия контекста проекта"
        }
        require(context.scenes.size <= 500 && context.layers.size <= 500) {
            "Слишком много сцен или слоёв для передачи"
        }
        val root = JsonObject().apply {
            addProperty("protocol", "cartoon-studio-project-context")
            addProperty("schemaVersion", context.schemaVersion)
            addProperty("projectId", context.projectId)
            addProperty("revision", context.revision)
            addProperty("projectName", context.projectName)
            addProperty("mode", context.mode)
            addProperty("frameFormat", context.frameFormat)
            addProperty("frameWidth", context.frameWidth)
            addProperty("frameHeight", context.frameHeight)
            addProperty("frameRate", context.frameRate)
            addProperty("maxFramePosition", context.maxFramePosition)
            add("scenes", JsonArray().apply {
                context.scenes.forEach { scene ->
                    add(JsonObject().apply {
                        addProperty("id", scene.id)
                        addProperty("name", scene.name)
                        addProperty("position", scene.position)
                        addProperty("frameCount", scene.frameCount)
                    })
                }
            })
            add("layers", JsonArray().apply {
                context.layers.forEach { layer ->
                    add(JsonObject().apply {
                        addProperty("id", layer.id)
                        addProperty("name", layer.name)
                        addProperty("position", layer.position)
                        addProperty("visible", layer.visible)
                    })
                }
            })
        }
        val result = root.toString()
        require(result.toByteArray(StandardCharsets.UTF_8).size <= MAX_JSON_BYTES) {
            "Контекст проекта превышает допустимый размер"
        }
        return result
    }

    fun decode(json: String): AssistantChangeSet {
        require(json.toByteArray(StandardCharsets.UTF_8).size <= MAX_JSON_BYTES) {
            "JSON-пакет превышает допустимый размер"
        }
        val root = try {
            JsonParser.parseString(json)
        } catch (error: RuntimeException) {
            throw IllegalArgumentException("Некорректный JSON-пакет", error)
        }
        require(root.isJsonObject) { "Корневой элемент JSON должен быть объектом" }
        val obj = root.asJsonObject
        requireKeys(obj, setOf("protocol", "schemaVersion", "projectId", "expectedRevision", "commands"))
        require(obj.requiredString("protocol") == PROTOCOL) { "Неизвестный формат командного пакета" }

        val schemaVersion = obj.requiredInt("schemaVersion")
        require(schemaVersion == AssistantCommandProtocol.SCHEMA_VERSION) {
            "Неподдерживаемая версия командного пакета"
        }
        val projectId = obj.requiredString("projectId", 128)
        val revision = obj.requiredLong("expectedRevision")
        require(revision >= 0L) { "Некорректная ревизия проекта" }

        val commandElement = obj.get("commands")
        require(commandElement != null && commandElement.isJsonArray) { "Поле commands должно быть массивом" }
        val array = commandElement.asJsonArray
        require(array.size() in 1..AssistantCommandProtocol.MAX_COMMANDS) {
            "Количество команд должно быть от 1 до ${AssistantCommandProtocol.MAX_COMMANDS}"
        }
        return AssistantChangeSet(
            schemaVersion = schemaVersion,
            projectId = projectId,
            expectedRevision = revision,
            commands = array.mapIndexed { index, element ->
                try {
                    decodeCommand(element)
                } catch (error: IllegalArgumentException) {
                    throw IllegalArgumentException("Команда ${index + 1}: ${error.message}", error)
                }
            }
        )
    }

    private fun AssistantCommand.toJson(): JsonObject = JsonObject().apply {
        when (this@toJson) {
            is AssistantCommand.CreateScene -> {
                addProperty("type", "create_scene")
                addProperty("sceneId", sceneId)
                addProperty("name", name)
                addProperty("position", position)
            }
            is AssistantCommand.SetLayerVisibility -> {
                addProperty("type", "set_layer_visibility")
                addProperty("layerId", layerId)
                addProperty("visible", visible)
            }
            is AssistantCommand.SetCameraKeyframe -> {
                addProperty("type", "set_camera_keyframe")
                addProperty("sceneId", sceneId)
                addProperty("framePosition", framePosition)
                addProperty("centerX", centerX)
                addProperty("centerY", centerY)
                addProperty("zoom", zoom)
                addProperty("rotation", rotation)
            }
        }
    }

    private fun decodeCommand(element: JsonElement): AssistantCommand {
        require(element.isJsonObject) { "Команда должна быть объектом" }
        val obj = element.asJsonObject
        return when (obj.requiredString("type")) {
            "create_scene" -> {
                requireKeys(obj, setOf("type", "sceneId", "name", "position"))
                AssistantCommand.CreateScene(
                    sceneId = obj.requiredString("sceneId", 128),
                    name = obj.requiredString("name", AssistantCommandProtocol.MAX_SCENE_NAME_LENGTH),
                    position = obj.requiredInt("position")
                )
            }
            "set_layer_visibility" -> {
                requireKeys(obj, setOf("type", "layerId", "visible"))
                AssistantCommand.SetLayerVisibility(
                    layerId = obj.requiredString("layerId", 128),
                    visible = obj.requiredBoolean("visible")
                )
            }
            "set_camera_keyframe" -> {
                requireKeys(obj, setOf("type", "sceneId", "framePosition", "centerX", "centerY", "zoom", "rotation"))
                AssistantCommand.SetCameraKeyframe(
                    sceneId = obj.requiredString("sceneId", 128),
                    framePosition = obj.requiredInt("framePosition"),
                    centerX = obj.requiredFloat("centerX"),
                    centerY = obj.requiredFloat("centerY"),
                    zoom = obj.requiredFloat("zoom"),
                    rotation = obj.requiredFloat("rotation")
                )
            }
            else -> throw IllegalArgumentException("Неизвестный тип команды")
        }
    }

    private fun requireKeys(obj: JsonObject, expected: Set<String>) {
        require(obj.keySet() == expected) { "Набор полей JSON не соответствует схеме" }
    }

    private fun JsonObject.requiredElement(key: String): JsonElement {
        val value = get(key)
        require(value != null && !value.isJsonNull) { "Отсутствует поле $key" }
        return value
    }

    private fun JsonObject.requiredString(key: String, maxLength: Int = 128): String {
        val value = requiredElement(key)
        require(value.isJsonPrimitive && value.asJsonPrimitive.isString) { "Поле $key должно быть строкой" }
        return value.asString.also {
            require(it.isNotBlank() && it.length <= maxLength) { "Некорректное поле $key" }
        }
    }

    private fun JsonObject.requiredInt(key: String): Int {
        val value = requiredElement(key)
        require(value.isJsonPrimitive && value.asJsonPrimitive.isNumber) { "Поле $key должно быть целым числом" }
        val number = value.asBigDecimal
        require(number.stripTrailingZeros().scale() <= 0) { "Поле $key должно быть целым числом" }
        return try { number.intValueExact() } catch (error: ArithmeticException) {
            throw IllegalArgumentException("Поле $key вне допустимого диапазона", error)
        }
    }

    private fun JsonObject.requiredLong(key: String): Long {
        val value = requiredElement(key)
        require(value.isJsonPrimitive && value.asJsonPrimitive.isNumber) { "Поле $key должно быть числом" }
        return try { value.asBigDecimal.longValueExact() } catch (error: ArithmeticException) {
            throw IllegalArgumentException("Поле $key вне допустимого диапазона", error)
        }
    }

    private fun JsonObject.requiredFloat(key: String): Float {
        val value = requiredElement(key)
        require(value.isJsonPrimitive && value.asJsonPrimitive.isNumber) { "Поле $key должно быть числом" }
        val number = value.asFloat
        require(number.isFinite()) { "Поле $key должно быть конечным числом" }
        return number
    }

    private fun JsonObject.requiredBoolean(key: String): Boolean {
        val value = requiredElement(key)
        require(value.isJsonPrimitive && value.asJsonPrimitive.isBoolean) { "Поле $key должно быть логическим значением" }
        return value.asBoolean
    }
}
