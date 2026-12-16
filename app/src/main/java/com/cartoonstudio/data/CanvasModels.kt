package com.cartoonstudio.data

data class ProjectLayer(
    val id: String,
    val projectId: String,
    val name: String,
    val position: Int,
    val visible: Boolean,
    val locked: Boolean = false
)

data class NormalizedPoint(val x: Float, val y: Float)

data class CanvasStroke(
    val id: String,
    val layerId: String,
    val points: List<NormalizedPoint>,
    val color: Long,
    val width: Float,
    val frameId: String
)


data class ProjectScene(val id: String, val projectId: String, val name: String, val position: Int, val createdAt: Long, val updatedAt: Long)

data class AnimationFrame(
    val id: String,
    val projectId: String,
    val name: String,
    val position: Int,
    val sceneId: String? = null
)


data class AnimatedObjectTrack(
    val id: String,
    val layerId: String,
    val filePath: String,
    val keyframePositions: Set<Int>
)
