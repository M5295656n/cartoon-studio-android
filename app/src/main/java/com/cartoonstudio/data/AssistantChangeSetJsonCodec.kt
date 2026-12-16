package com.cartoonstudio.data

import java.nio.charset.StandardCharsets

/**
 * Strict, dependency-free JSON boundary for assistant data.
 * This codec performs no database or filesystem access.
 */
object AssistantChangeSetJsonCodec {
    const val MAX_JSON_BYTES = 256 * 1024
    private const val COMMAND_PROTOCOL = "cartoon-studio-assistant"
    private const val CONTEXT_PROTOCOL = "cartoon-studio-project-context"

    fun encode(changeSet: AssistantChangeSet): String {
        require(changeSet.commands.size <= AssistantCommandProtocol.MAX_COMMANDS) {
            "Слишком много команд в одном пакете"
        }
        val commands = changeSet.commands.joinToString(",") { command ->
            when (command) {
                is AssistantCommand.CreateScene ->
                    """{"type":"create_scene","sceneId":${quote(command.sceneId)},"name":${quote(command.name)},"position":${command.position}}"""
                is AssistantCommand.SetLayerVisibility ->
                    """{"type":"set_layer_visibility","layerId":${quote(command.layerId)},"visible":${command.visible}}"""
                is AssistantCommand.EnsureSceneFrameCount ->
                    """{"type":"ensure_scene_frame_count","sceneId":${quote(command.sceneId)},"frameCount":${command.frameCount}}"""
                is AssistantCommand.SetCameraKeyframe ->
                    """{"type":"set_camera_keyframe","sceneId":${quote(command.sceneId)},"framePosition":${command.framePosition},"centerX":${command.centerX},"centerY":${command.centerY},"zoom":${command.zoom},"rotation":${command.rotation}}"""
                is AssistantCommand.SetImageGlowMask ->
                    """{"type":"set_image_glow_mask","imageId":${quote(command.imageId)},"sceneId":${quote(command.sceneId)},"framePosition":${command.framePosition},"maskStrokes":${quote(command.maskStrokes)}}"""
                is AssistantCommand.AnimateImageGlow ->
                    """{"type":"animate_image_glow","imageId":${quote(command.imageId)},"sceneId":${quote(command.sceneId)},"startFramePosition":${command.startFramePosition},"endFramePosition":${command.endFramePosition},"targetIntensity":${command.targetIntensity},"glowColor":${command.glowColor},"glowRadius":${command.glowRadius}}"""
            }
        }
        return bounded(
            """{"protocol":${quote(COMMAND_PROTOCOL)},"schemaVersion":${changeSet.schemaVersion},"projectId":${quote(changeSet.projectId)},"expectedRevision":${changeSet.expectedRevision},"commands":[$commands]}"""
        )
    }

    fun encodeProjectContext(context: AssistantProjectContext): String {
        require(context.schemaVersion == AssistantCommandProtocol.SCHEMA_VERSION) {
            "Неподдерживаемая версия контекста проекта"
        }
        require(context.revision >= 0L && context.projectId.isNotBlank()) { "Некорректный контекст проекта" }
        require(context.scenes.size <= 500 && context.layers.size <= 500 && context.images.size <= 500) {
            "Слишком много сцен, слоёв или изображений для передачи"
        }
        val scenes = context.scenes.joinToString(",") {
            """{"id":${quote(it.id)},"name":${quote(it.name)},"position":${it.position},"frameCount":${it.frameCount}}"""
        }
        val layers = context.layers.joinToString(",") {
            """{"id":${quote(it.id)},"name":${quote(it.name)},"position":${it.position},"visible":${it.visible}}"""
        }
        val images = context.images.joinToString(",") {
            val safeName = it.displayName.substringAfterLast('/').substringAfterLast(92.toChar())
            """{"id":${quote(it.id)},"displayName":${quote(safeName)},"layerName":${quote(it.layerName)},"sceneId":${quote(it.sceneId)},"framePosition":${it.framePosition},"hasGlowMask":${it.hasGlowMask}}"""
        }
        return bounded(
            """{"protocol":${quote(CONTEXT_PROTOCOL)},"schemaVersion":${context.schemaVersion},"projectId":${quote(context.projectId)},"revision":${context.revision},"projectName":${quote(context.projectName)},"mode":${quote(context.mode)},"frameFormat":${quote(context.frameFormat)},"frameWidth":${context.frameWidth},"frameHeight":${context.frameHeight},"frameRate":${context.frameRate},"maxFramePosition":${context.maxFramePosition},"scenes":[$scenes],"layers":[$layers],"images":[$images]}"""
        )
    }

    fun decode(json: String): AssistantChangeSet {
        checkSize(json)
        val root = JsonReader(json).readDocument().asObject("Корневой элемент JSON должен быть объектом")
        root.requireKeys(setOf("protocol", "schemaVersion", "projectId", "expectedRevision", "commands"))
        require(root.string("protocol") == COMMAND_PROTOCOL) { "Неизвестный формат командного пакета" }
        val schema = root.int("schemaVersion")
        require(schema == AssistantCommandProtocol.SCHEMA_VERSION) { "Неподдерживаемая версия командного пакета" }
        val projectId = root.string("projectId", 128)
        val revision = root.long("expectedRevision")
        require(revision >= 0L) { "Некорректная ревизия проекта" }
        val commands = root.array("commands")
        require(commands.values.size in 1..AssistantCommandProtocol.MAX_COMMANDS) {
            "Количество команд должно быть от 1 до ${AssistantCommandProtocol.MAX_COMMANDS}"
        }
        return AssistantChangeSet(
            schemaVersion = schema,
            projectId = projectId,
            expectedRevision = revision,
            commands = commands.values.mapIndexed { index, value ->
                try {
                    decodeCommand(value.asObject("Команда должна быть объектом"))
                } catch (error: IllegalArgumentException) {
                    throw IllegalArgumentException("Команда ${index + 1}: ${error.message}", error)
                }
            }
        )
    }

    private fun decodeCommand(obj: JsonValue.ObjectValue): AssistantCommand =
        when (obj.string("type")) {
            "create_scene" -> {
                obj.requireKeys(setOf("type", "sceneId", "name", "position"))
                AssistantCommand.CreateScene(
                    sceneId = obj.string("sceneId", 128),
                    name = obj.string("name", AssistantCommandProtocol.MAX_SCENE_NAME_LENGTH),
                    position = obj.int("position")
                )
            }
            "set_layer_visibility" -> {
                obj.requireKeys(setOf("type", "layerId", "visible"))
                AssistantCommand.SetLayerVisibility(
                    layerId = obj.string("layerId", 128),
                    visible = obj.boolean("visible")
                )
            }
            "ensure_scene_frame_count" -> {
                obj.requireKeys(setOf("type", "sceneId", "frameCount"))
                AssistantCommand.EnsureSceneFrameCount(
                    sceneId = obj.string("sceneId", 128),
                    frameCount = obj.int("frameCount")
                )
            }
            "set_camera_keyframe" -> {
                obj.requireKeys(setOf("type", "sceneId", "framePosition", "centerX", "centerY", "zoom", "rotation"))
                AssistantCommand.SetCameraKeyframe(
                    sceneId = obj.string("sceneId", 128),
                    framePosition = obj.int("framePosition"),
                    centerX = obj.float("centerX"),
                    centerY = obj.float("centerY"),
                    zoom = obj.float("zoom"),
                    rotation = obj.float("rotation")
                )
            }
            "set_image_glow_mask" -> {
                obj.requireKeys(setOf("type", "imageId", "sceneId", "framePosition", "maskStrokes"))
                AssistantCommand.SetImageGlowMask(
                    imageId = obj.string("imageId", 128),
                    sceneId = obj.string("sceneId", 128),
                    framePosition = obj.int("framePosition"),
                    maskStrokes = obj.string("maskStrokes", AssistantCommandProtocol.MAX_GLOW_MASK_LENGTH)
                )
            }
            "animate_image_glow" -> {
                obj.requireKeys(setOf("type", "imageId", "sceneId", "startFramePosition", "endFramePosition", "targetIntensity", "glowColor", "glowRadius"))
                AssistantCommand.AnimateImageGlow(
                    imageId = obj.string("imageId", 128),
                    sceneId = obj.string("sceneId", 128),
                    startFramePosition = obj.int("startFramePosition"),
                    endFramePosition = obj.int("endFramePosition"),
                    targetIntensity = obj.float("targetIntensity"),
                    glowColor = obj.long("glowColor"),
                    glowRadius = obj.float("glowRadius")
                )
            }
            else -> throw IllegalArgumentException("Неизвестный тип команды")
        }

    private fun bounded(value: String): String {
        checkSize(value)
        return value
    }

    private fun checkSize(value: String) {
        require(value.toByteArray(StandardCharsets.UTF_8).size <= MAX_JSON_BYTES) {
            "JSON-пакет превышает допустимый размер"
        }
    }

    private fun quote(value: String): String = buildString {
        append('"')
        value.forEach { char ->
            when (char) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (char.code < 0x20) append("\\u%04x".format(char.code)) else append(char)
            }
        }
        append('"')
    }

    private sealed interface JsonValue {
        data class ObjectValue(val values: Map<String, JsonValue>) : JsonValue
        data class ArrayValue(val values: List<JsonValue>) : JsonValue
        data class StringValue(val value: String) : JsonValue
        data class NumberValue(val value: String) : JsonValue
        data class BooleanValue(val value: Boolean) : JsonValue
        data object NullValue : JsonValue

        fun asObject(message: String): ObjectValue =
            this as? ObjectValue ?: throw IllegalArgumentException(message)
    }

    private class JsonReader(private val source: String) {
        private var index = 0

        fun readDocument(): JsonValue {
            val result = readValue(0)
            whitespace()
            require(index == source.length) { "После JSON найдены лишние символы" }
            return result
        }

        private fun readValue(depth: Int): JsonValue {
            require(depth <= 32) { "Слишком глубокая структура JSON" }
            whitespace()
            require(index < source.length) { "Неожиданный конец JSON" }
            return when (source[index]) {
                '{' -> readObject(depth + 1)
                '[' -> readArray(depth + 1)
                '"' -> JsonValue.StringValue(readString())
                't' -> { literal("true"); JsonValue.BooleanValue(true) }
                'f' -> { literal("false"); JsonValue.BooleanValue(false) }
                'n' -> { literal("null"); JsonValue.NullValue }
                '-', in '0'..'9' -> readNumber()
                else -> throw IllegalArgumentException("Некорректное значение JSON")
            }
        }

        private fun readObject(depth: Int): JsonValue.ObjectValue {
            expect('{')
            whitespace()
            val values = linkedMapOf<String, JsonValue>()
            if (consume('}')) return JsonValue.ObjectValue(values)
            while (true) {
                whitespace()
                require(index < source.length && source[index] == '"') { "Ожидалось имя поля JSON" }
                val key = readString()
                whitespace()
                expect(':')
                val value = readValue(depth)
                require(!values.containsKey(key)) { "Повторяющееся поле JSON: $key" }
                values[key] = value
                whitespace()
                if (consume('}')) break
                expect(',')
            }
            return JsonValue.ObjectValue(values)
        }

        private fun readArray(depth: Int): JsonValue.ArrayValue {
            expect('[')
            whitespace()
            val values = mutableListOf<JsonValue>()
            if (consume(']')) return JsonValue.ArrayValue(values)
            while (true) {
                require(values.size < 1000) { "Слишком много элементов JSON" }
                values += readValue(depth)
                whitespace()
                if (consume(']')) break
                expect(',')
            }
            return JsonValue.ArrayValue(values)
        }

        private fun readString(): String {
            expect('"')
            val result = StringBuilder()
            while (index < source.length) {
                val char = source[index++]
                when {
                    char == '"' -> return result.toString()
                    char == '\\' -> {
                        require(index < source.length) { "Незавершённая escape-последовательность" }
                        when (val escaped = source[index++]) {
                            '"' -> result.append('"')
                            '\\' -> result.append('\\')
                            '/' -> result.append('/')
                            'b' -> result.append('\b')
                            'f' -> result.append('\u000C')
                            'n' -> result.append('\n')
                            'r' -> result.append('\r')
                            't' -> result.append('\t')
                            'u' -> {
                                require(index + 4 <= source.length) { "Неполный Unicode escape" }
                                val code = source.substring(index, index + 4).toIntOrNull(16)
                                    ?: throw IllegalArgumentException("Некорректный Unicode escape")
                                result.append(code.toChar())
                                index += 4
                            }
                            else -> throw IllegalArgumentException("Некорректная escape-последовательность: $escaped")
                        }
                    }
                    char.code < 0x20 -> throw IllegalArgumentException("Управляющий символ внутри JSON-строки")
                    else -> result.append(char)
                }
            }
            throw IllegalArgumentException("Незакрытая строка JSON")
        }

        private fun readNumber(): JsonValue.NumberValue {
            val start = index
            consume('-')
            if (!consume('0')) {
                require(index < source.length && source[index] in '1'..'9') { "Некорректное число JSON" }
                while (index < source.length && source[index].isDigit()) index++
            }
            if (consume('.')) {
                require(index < source.length && source[index].isDigit()) { "Некорректная дробная часть" }
                while (index < source.length && source[index].isDigit()) index++
            }
            if (index < source.length && source[index] in "eE") {
                index++
                if (index < source.length && source[index] in "+-") index++
                require(index < source.length && source[index].isDigit()) { "Некорректная экспонента" }
                while (index < source.length && source[index].isDigit()) index++
            }
            return JsonValue.NumberValue(source.substring(start, index))
        }

        private fun literal(value: String) {
            require(source.regionMatches(index, value, 0, value.length)) { "Некорректное значение JSON" }
            index += value.length
        }

        private fun whitespace() {
            while (index < source.length && source[index].isWhitespace()) index++
        }

        private fun consume(char: Char): Boolean {
            if (index < source.length && source[index] == char) { index++; return true }
            return false
        }

        private fun expect(char: Char) {
            require(consume(char)) { "Ожидался символ $char в JSON" }
        }
    }

    private fun JsonValue.ObjectValue.requireKeys(expected: Set<String>) {
        require(values.keys == expected) { "Набор полей JSON не соответствует схеме" }
    }

    private fun JsonValue.ObjectValue.required(key: String): JsonValue =
        values[key]?.takeUnless { it == JsonValue.NullValue }
            ?: throw IllegalArgumentException("Отсутствует поле $key")

    private fun JsonValue.ObjectValue.string(key: String, maxLength: Int = 128): String {
        val value = required(key) as? JsonValue.StringValue
            ?: throw IllegalArgumentException("Поле $key должно быть строкой")
        require(value.value.isNotBlank() && value.value.length <= maxLength) { "Некорректное поле $key" }
        return value.value
    }

    private fun JsonValue.ObjectValue.int(key: String): Int {
        val number = (required(key) as? JsonValue.NumberValue)?.value
            ?: throw IllegalArgumentException("Поле $key должно быть целым числом")
        return try {
            number.toBigDecimal().intValueExact()
        } catch (error: ArithmeticException) {
            throw IllegalArgumentException("Поле $key вне допустимого диапазона", error)
        } catch (error: NumberFormatException) {
            throw IllegalArgumentException("Поле $key должно быть целым числом", error)
        }
    }

    private fun JsonValue.ObjectValue.long(key: String): Long {
        val number = (required(key) as? JsonValue.NumberValue)?.value
            ?: throw IllegalArgumentException("Поле $key должно быть числом")
        return try { number.toBigDecimal().longValueExact() }
        catch (error: Exception) { throw IllegalArgumentException("Некорректное поле $key", error) }
    }

    private fun JsonValue.ObjectValue.float(key: String): Float {
        val number = (required(key) as? JsonValue.NumberValue)?.value
            ?: throw IllegalArgumentException("Поле $key должно быть числом")
        val parsed = number.toFloatOrNull()
            ?: throw IllegalArgumentException("Некорректное поле $key")
        require(parsed.isFinite()) { "Поле $key должно быть конечным числом" }
        return parsed
    }

    private fun JsonValue.ObjectValue.boolean(key: String): Boolean =
        (required(key) as? JsonValue.BooleanValue)?.value
            ?: throw IllegalArgumentException("Поле $key должно быть логическим значением")

    private fun JsonValue.ObjectValue.array(key: String): JsonValue.ArrayValue =
        required(key) as? JsonValue.ArrayValue
            ?: throw IllegalArgumentException("Поле $key должно быть массивом")
}
