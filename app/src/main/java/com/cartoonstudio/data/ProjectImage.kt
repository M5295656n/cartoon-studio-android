package com.cartoonstudio.data

data class ProjectImage(
    val id: String,
    val projectId: String,
    val layerId: String,
    val frameId: String,
    val filePath: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val rotation: Float = 0f,
    val animationObjectId: String? = null,
    val rigAttachment: RigAttachment? = null,
    val displayName: String = "",
    val opacity: Float = 1f
)
