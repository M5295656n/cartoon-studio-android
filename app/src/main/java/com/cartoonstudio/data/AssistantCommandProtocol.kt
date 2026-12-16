package com.cartoonstudio.data

/**
 * Versioned, preview-first command contract for changes prepared by an assistant.
 *
 * This layer deliberately validates commands without touching SQLite. A later
 * application service must show the validated diff and require user approval
 * before applying a whole change set in one transaction.
 */
object AssistantCommandProtocol {
    const val SCHEMA_VERSION = 1
    const val MAX_COMMANDS = 100
    const val MAX_SCENE_NAME_LENGTH = 80
    const val MAX_GLOW_MASK_LENGTH = 64 * 1024
    const val MAX_GLOW_MASK_STROKES = 64
    const val MAX_GLOW_MASK_POINTS_PER_STROKE = 512
}

data class AssistantProjectSnapshot(
    val projectId: String,
    val revision: Long,
    val sceneIds: Set<String>,
    val layerIds: Set<String>,
    val frameRate: Int,
    val maxFramePosition: Int,
    val sceneFrameCounts: Map<String, Int> = emptyMap(),
    val imageSceneIds: Map<String, String> = emptyMap(),
    val imageFramePositions: Map<String, Int> = emptyMap(),
    val imageIdsWithMasks: Set<String> = emptySet()
)

data class AssistantChangeSet(
    val schemaVersion: Int = AssistantCommandProtocol.SCHEMA_VERSION,
    val projectId: String,
    val expectedRevision: Long,
    val commands: List<AssistantCommand>
)

sealed interface AssistantCommand {
    val description: String

    data class CreateScene(
        val sceneId: String,
        val name: String,
        val position: Int
    ) : AssistantCommand {
        override val description: String = "Создать сцену «${name.trim()}»"
    }

    data class SetLayerVisibility(
        val layerId: String,
        val visible: Boolean
    ) : AssistantCommand {
        override val description: String =
            if (visible) "Показать слой" else "Скрыть слой"
    }

    data class EnsureSceneFrameCount(
        val sceneId: String,
        val frameCount: Int
    ) : AssistantCommand {
        override val description: String = "Подготовить ${frameCount} кадров для сцены"
    }

    data class SetCameraKeyframe(
        val sceneId: String,
        val framePosition: Int,
        val centerX: Float,
        val centerY: Float,
        val zoom: Float,
        val rotation: Float = 0f
    ) : AssistantCommand {
        override val description: String =
            "Изменить положение камеры на кадре $framePosition"
    }

    data class SetImageGlowMask(
        val imageId: String,
        val sceneId: String,
        val framePosition: Int,
        val maskStrokes: String
    ) : AssistantCommand {
        override val description: String = "Установить маску свечения для изображения"
    }

    data class AnimateImageGlow(
        val imageId: String,
        val sceneId: String,
        val startFramePosition: Int,
        val endFramePosition: Int,
        val targetIntensity: Float,
        val glowColor: Long,
        val glowRadius: Float
    ) : AssistantCommand {
        override val description: String =
            "Плавно включить свечение изображения на кадре $endFramePosition"
    }
}

data class AssistantValidationResult(
    val errors: List<String>
) {
    val isValid: Boolean get() = errors.isEmpty()
}

/** Pure validation only: this function never writes to the project database. */
object AssistantChangeSetValidator {
    fun validate(
        changeSet: AssistantChangeSet,
        snapshot: AssistantProjectSnapshot
    ): AssistantValidationResult {
        val errors = mutableListOf<String>()

        if (changeSet.schemaVersion != AssistantCommandProtocol.SCHEMA_VERSION) {
            errors += "Неподдерживаемая версия командного пакета"
        }
        if (changeSet.projectId.isBlank() || changeSet.projectId != snapshot.projectId) {
            errors += "Пакет предназначен для другого проекта"
        }
        if (changeSet.expectedRevision != snapshot.revision) {
            errors += "Проект изменился после подготовки команд. Нужно обновить пакет"
        }
        if (changeSet.commands.isEmpty()) errors += "Пакет не содержит изменений"
        if (changeSet.commands.size > AssistantCommandProtocol.MAX_COMMANDS) {
            errors += "Слишком много команд в одном пакете"
        }
        if (snapshot.frameRate !in 12..60) errors += "Некорректная частота кадров проекта"
        if (snapshot.maxFramePosition < 0) errors += "Некорректная длительность проекта"

        val createdSceneIds = mutableSetOf<String>()
        val effectiveFrameCounts = snapshot.sceneFrameCounts.toMutableMap()
        snapshot.sceneIds.forEach { sceneId ->
            if (!effectiveFrameCounts.containsKey(sceneId)) {
                effectiveFrameCounts[sceneId] = snapshot.maxFramePosition + 1
            }
        }
        val cameraKeys = mutableSetOf<Pair<String, Int>>()
        val frameCountCommands = mutableSetOf<String>()
        val glowAnimations = mutableSetOf<String>()
        val effectiveMaskedImages = snapshot.imageIdsWithMasks.toMutableSet()
        val maskCommands = mutableSetOf<String>()

        changeSet.commands.forEachIndexed { index, command ->
            val prefix = "Команда ${index + 1}: "
            when (command) {
                is AssistantCommand.CreateScene -> {
                    if (command.sceneId.isBlank()) errors += prefix + "не указан ID новой сцены"
                    if (command.sceneId in snapshot.sceneIds || !createdSceneIds.add(command.sceneId)) {
                        errors += prefix + "ID сцены уже используется"
                    }
                    if (command.name.isBlank() || command.name.trim().length > AssistantCommandProtocol.MAX_SCENE_NAME_LENGTH) {
                        errors += prefix + "название сцены должно содержать от 1 до 80 символов"
                    }
                    if (command.position !in 0..(snapshot.sceneIds.size + createdSceneIds.size - 1).coerceAtLeast(0)) {
                        errors += prefix + "недопустимая позиция сцены"
                    }
                    effectiveFrameCounts[command.sceneId] = 1
                }
                is AssistantCommand.SetLayerVisibility -> {
                    if (command.layerId !in snapshot.layerIds) {
                        errors += prefix + "слой не принадлежит выбранному проекту"
                    }
                }
                is AssistantCommand.EnsureSceneFrameCount -> {
                    if (command.sceneId !in snapshot.sceneIds && command.sceneId !in createdSceneIds) {
                        errors += prefix + "сцена не принадлежит выбранному проекту"
                    }
                    if (command.frameCount !in 1..3600) {
                        errors += prefix + "длительность сцены должна быть от 1 до 3600 кадров"
                    }
                    val currentCount = effectiveFrameCounts[command.sceneId] ?: 0
                    if (command.frameCount < currentCount) {
                        errors += prefix + "команда не может сокращать существующую сцену"
                    }
                    if (!frameCountCommands.add(command.sceneId)) {
                        errors += prefix + "длительность этой сцены уже задана в пакете"
                    }
                    effectiveFrameCounts[command.sceneId] = maxOf(currentCount, command.frameCount)
                }
                is AssistantCommand.SetImageGlowMask -> {
                    val imageSceneId = snapshot.imageSceneIds[command.imageId]
                    if (imageSceneId == null) {
                        errors += prefix + "изображение не принадлежит выбранному проекту"
                    } else if (imageSceneId != command.sceneId) {
                        errors += prefix + "изображение находится в другой сцене"
                    }
                    if (command.framePosition != snapshot.imageFramePositions[command.imageId]) {
                        errors += prefix + "кадр изображения не совпадает с кадром маски"
                    }
                    if (!isValidGlowMask(command.maskStrokes)) {
                        errors += prefix + "маска повреждена или содержит недопустимые координаты"
                    }
                    if (!maskCommands.add(command.imageId)) {
                        errors += prefix + "для изображения уже задана маска в этом пакете"
                    }
                    if (command.maskStrokes.isNotBlank()) effectiveMaskedImages += command.imageId
                }
                is AssistantCommand.AnimateImageGlow -> {
                    val imageSceneId = snapshot.imageSceneIds[command.imageId]
                    if (imageSceneId == null) {
                        errors += prefix + "изображение не принадлежит выбранному проекту"
                    } else if (imageSceneId != command.sceneId) {
                        errors += prefix + "изображение находится в другой сцене"
                    }
                    if (command.imageId !in effectiveMaskedImages) {
                        errors += prefix + "для свечения изображения сначала нужна маска"
                    }
                    if (command.startFramePosition != snapshot.imageFramePositions[command.imageId]) {
                        errors += prefix + "начальный кадр не совпадает с кадром изображения"
                    }
                    val availableFrames = effectiveFrameCounts[command.sceneId] ?: 0
                    if (command.startFramePosition < 0 ||
                        command.endFramePosition !in 1 until availableFrames ||
                        command.endFramePosition <= command.startFramePosition) {
                        errors += prefix + "неверный диапазон кадров свечения"
                    }
                    if (!command.targetIntensity.isFinite() || command.targetIntensity !in 0f..1f) {
                        errors += prefix + "интенсивность свечения должна быть от 0 до 1"
                    }
                    if (command.glowColor !in 0L..0xFFFFFFFFL) {
                        errors += prefix + "неверный цвет свечения"
                    }
                    if (!command.glowRadius.isFinite() || command.glowRadius !in 0.02f..0.18f) {
                        errors += prefix + "радиус свечения должен быть от 0.02 до 0.18"
                    }
                    if (!glowAnimations.add(command.imageId)) {
                        errors += prefix + "для этого изображения уже задана анимация свечения"
                    }
                }
                is AssistantCommand.SetCameraKeyframe -> {
                    if (command.sceneId !in snapshot.sceneIds && command.sceneId !in createdSceneIds) {
                        errors += prefix + "сцена не принадлежит выбранному проекту"
                    }
                    val availableFrames = effectiveFrameCounts[command.sceneId] ?: 0
                    if (command.framePosition !in 0 until availableFrames) {
                        errors += prefix + "кадр находится за пределами длительности выбранной сцены"
                    }
                    if (!command.centerX.isFinite() || command.centerX !in 0f..1f ||
                        !command.centerY.isFinite() || command.centerY !in 0f..1f) {
                        errors += prefix + "координаты камеры должны быть в диапазоне от 0 до 1"
                    }
                    if (!command.zoom.isFinite() || command.zoom !in 1f..8f) {
                        errors += prefix + "масштаб камеры должен быть от 1 до 8"
                    }
                    if (!command.rotation.isFinite() || command.rotation !in -360f..360f) {
                        errors += prefix + "поворот камеры должен быть от -360 до 360 градусов"
                    }
                    if (!cameraKeys.add(command.sceneId to command.framePosition)) {
                        errors += prefix + "для этой сцены уже задан ключ камеры на этом кадре"
                    }
                }
            }
        }

        return AssistantValidationResult(errors.distinct())
    }


    private fun isValidGlowMask(encoded: String): Boolean {
        if (encoded.isBlank() || encoded.length > AssistantCommandProtocol.MAX_GLOW_MASK_LENGTH) return false
        val strokes = encoded.split('|')
        if (strokes.isEmpty() || strokes.size > AssistantCommandProtocol.MAX_GLOW_MASK_STROKES) return false
        return strokes.all { stroke ->
            val parts = stroke.split('@', limit = 2)
            if (parts.size != 2) return@all false
            val brush = parts[0].toFloatOrNull() ?: return@all false
            if (!brush.isFinite() || brush !in 0.01f..0.25f) return@all false
            val points = parts[1].split(';')
            if (points.size !in 2..AssistantCommandProtocol.MAX_GLOW_MASK_POINTS_PER_STROKE) return@all false
            points.all { point ->
                val xy = point.split(',')
                if (xy.size != 2) return@all false
                val x = xy[0].toFloatOrNull() ?: return@all false
                val y = xy[1].toFloatOrNull() ?: return@all false
                x.isFinite() && y.isFinite() && x in 0f..1f && y in 0f..1f
            }
        }
    }

}

data class AssistantSceneSummary(
    val id: String,
    val name: String,
    val position: Int,
    val frameCount: Int
)

data class AssistantLayerSummary(
    val id: String,
    val name: String,
    val position: Int,
    val visible: Boolean
)

data class AssistantImageSummary(
    val id: String,
    val displayName: String,
    val layerName: String,
    val sceneId: String,
    val framePosition: Int,
    val hasGlowMask: Boolean
)

/**
 * Shareable, metadata-only project description. Artwork files and local paths
 * are intentionally excluded from the assistant context.
 */
data class AssistantProjectContext(
    val schemaVersion: Int = AssistantCommandProtocol.SCHEMA_VERSION,
    val projectId: String,
    val revision: Long,
    val projectName: String,
    val mode: String,
    val frameFormat: String,
    val frameWidth: Int,
    val frameHeight: Int,
    val frameRate: Int,
    val maxFramePosition: Int,
    val scenes: List<AssistantSceneSummary>,
    val layers: List<AssistantLayerSummary>,
    val images: List<AssistantImageSummary> = emptyList()
)


/** In-memory, single-use undo receipt returned after an approved command batch. */
data class AssistantUndoToken(
    val projectId: String,
    val appliedRevision: Long,
    val createdSceneIds: List<String>,
    val createdFrameIds: List<String>,
    val convertedImages: List<ProjectImage>,
    val previousImageGlowMasks: Map<String, String>,
    val previousLayerVisibility: Map<String, Boolean>,
    val changedCameraKeys: List<Pair<String, Int>>,
    val previousCameraKeyframes: List<CameraKeyframe>
)
