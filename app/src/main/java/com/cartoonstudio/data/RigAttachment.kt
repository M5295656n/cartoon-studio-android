package com.cartoonstudio.data

data class RigAttachment(
    val animatedObjectId: String,
    val jointId: String,
    val pivotX: Float,
    val pivotY: Float,
    val restAngle: Float
)
