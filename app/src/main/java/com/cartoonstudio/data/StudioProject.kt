package com.cartoonstudio.data

import java.util.UUID

enum class ProjectMode(val title: String) {
    TWO_D("2D"),
    THREE_D("3D"),
    HYBRID("2D + 3D");

    companion object {
        fun fromStored(value: String): ProjectMode =
            entries.firstOrNull { it.name == value } ?: TWO_D
    }
}

enum class FrameFormat(val title: String, val width: Int, val height: Int) {
    LANDSCAPE("16:9 · альбомная", 1920, 1080),
    PORTRAIT("9:16 · вертикальная", 1080, 1920),
    SQUARE("1:1 · квадрат", 1080, 1080)
}

data class StudioProject(
    val id: String,
    val name: String,
    val mode: ProjectMode,
    val format: FrameFormat,
    val frameRate: Int,
    val createdAt: Long,
    val updatedAt: Long,
    val lastOpenedAt: Long?
) {
    companion object {
        fun create(
            name: String,
            mode: ProjectMode,
            format: FrameFormat = FrameFormat.LANDSCAPE,
            frameRate: Int = 24,
            now: Long = System.currentTimeMillis()
        ): StudioProject {
            require(name.isNotBlank()) { "Укажи название проекта" }
            require(frameRate in 12..60) { "Частота кадров должна быть от 12 до 60" }
            return StudioProject(
                id = UUID.randomUUID().toString(),
                name = name.trim(),
                mode = mode,
                format = format,
                frameRate = frameRate,
                createdAt = now,
                updatedAt = now,
                lastOpenedAt = null
            )
        }
    }
}
