package com.cartoonstudio.data

data class ImageTransformKeyframe(
    val framePosition: Int,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val rotation: Float,
    val opacity: Float = 1f,
    val glowIntensity: Float = 0.8f
)

object ProjectImageAnimation {
    fun evaluate(keyframes: List<ImageTransformKeyframe>, framePosition: Int): ImageTransformKeyframe? {
        if (keyframes.isEmpty()) return null
        val ordered = keyframes.sortedBy { it.framePosition }
        val first = ordered.first()
        val last = ordered.last()
        if (framePosition <= first.framePosition) return first.copy(framePosition = framePosition)
        if (framePosition >= last.framePosition) return last.copy(framePosition = framePosition)

        val before = ordered.last { it.framePosition <= framePosition }
        val after = ordered.first { it.framePosition >= framePosition }
        if (before.framePosition == after.framePosition) return before.copy(framePosition = framePosition)

        val linearProgress = (framePosition - before.framePosition).toFloat() /
            (after.framePosition - before.framePosition).toFloat()
        // Smoothstep eases motion in and out, avoiding abrupt starts and stops.
        val progress = linearProgress * linearProgress * (3f - 2f * linearProgress)
        val rotationDelta = ((after.rotation - before.rotation + 540f) % 360f) - 180f
        val rotation = ((before.rotation + rotationDelta * progress) % 360f + 360f) % 360f

        return ImageTransformKeyframe(
            framePosition = framePosition,
            x = lerp(before.x, after.x, progress),
            y = lerp(before.y, after.y, progress),
            width = lerp(before.width, after.width, progress),
            height = lerp(before.height, after.height, progress),
            rotation = rotation,
            opacity = lerp(before.opacity, after.opacity, progress).coerceIn(0f, 1f),
            glowIntensity = lerp(before.glowIntensity, after.glowIntensity, progress).coerceIn(0f, 1f)
        )
    }

    private fun lerp(start: Float, end: Float, progress: Float): Float =
        start + (end - start) * progress
}
