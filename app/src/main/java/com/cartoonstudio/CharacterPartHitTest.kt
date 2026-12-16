package com.cartoonstudio

import com.cartoonstudio.data.ProjectImage
import com.cartoonstudio.data.RigAttachmentPose
import kotlin.math.cos
import kotlin.math.sin

data class NormalizedImagePoint(val x: Float, val y: Float)

/** Maps a canvas point back into the untransformed PNG's normalized coordinates. */
object CharacterPartHitTest {
    fun mapToImage(
        pointX: Float,
        pointY: Float,
        part: ProjectImage,
        canvasWidth: Float,
        canvasHeight: Float,
        pose: RigAttachmentPose? = null
    ): NormalizedImagePoint? {
        if (canvasWidth <= 0f || canvasHeight <= 0f) return null
        val left = part.x * canvasWidth
        val top = part.y * canvasHeight
        val width = part.width * canvasWidth
        val height = part.height * canvasHeight
        if (width <= 0f || height <= 0f) return null

        val pivotX = pose?.pivotX ?: (left + width / 2f)
        val pivotY = pose?.pivotY ?: (top + height / 2f)
        val translateX = pose?.translateX ?: 0f
        val translateY = pose?.translateY ?: 0f
        val rotation = pose?.rotationDegrees ?: part.rotation
        val radians = Math.toRadians(-rotation.toDouble())
        val dx = pointX - translateX - pivotX
        val dy = pointY - translateY - pivotY
        val localX = pivotX + dx * cos(radians).toFloat() - dy * sin(radians).toFloat()
        val localY = pivotY + dx * sin(radians).toFloat() + dy * cos(radians).toFloat()
        val normalizedX = (localX - left) / width
        val normalizedY = (localY - top) / height
        return if (normalizedX in 0f..1f && normalizedY in 0f..1f) {
            NormalizedImagePoint(normalizedX, normalizedY)
        } else null
    }
}
