package com.cartoonstudio.data

/**
 * Camera position is the normalized point at the centre of the frame.
 * zoom=1 shows the full project canvas; larger values frame a closer view.
 */
data class CameraKeyframe(
    val id: String,
    val projectId: String,
    val sceneId: String,
    val framePosition: Int,
    val centerX: Float,
    val centerY: Float,
    val zoom: Float,
    val rotation: Float = 0f
) {
    fun validate() {
        require(framePosition >= 0)
        require(centerX.isFinite() && centerY.isFinite())
        require(zoom.isFinite() && zoom in 1f..8f)
        require(rotation.isFinite())
    }
}

data class CameraTransform(
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    val zoom: Float = 1f,
    val rotation: Float = 0f
)

object CameraAnimation {
    fun evaluate(keyframes: List<CameraKeyframe>, framePosition: Float): CameraTransform {
        require(framePosition.isFinite())
        if (keyframes.isEmpty()) return CameraTransform()
        val ordered = keyframes.sortedBy { it.framePosition }
        val first = ordered.first()
        val last = ordered.last()
        if (framePosition <= first.framePosition) return first.toTransform()
        if (framePosition >= last.framePosition) return last.toTransform()

        val before = ordered.last { it.framePosition <= framePosition }
        val after = ordered.first { it.framePosition >= framePosition }
        if (before.framePosition == after.framePosition) return before.toTransform()

        val linear = ((framePosition - before.framePosition) /
            (after.framePosition - before.framePosition)).coerceIn(0f, 1f)
        val eased = linear * linear * (3f - 2f * linear)
        val rotationDelta = ((after.rotation - before.rotation + 540f) % 360f) - 180f
        return CameraTransform(
            centerX = lerp(before.centerX, after.centerX, eased),
            centerY = lerp(before.centerY, after.centerY, eased),
            zoom = lerp(before.zoom, after.zoom, eased).coerceIn(1f, 8f),
            rotation = ((before.rotation + rotationDelta * eased) % 360f + 360f) % 360f
        )
    }

    private fun CameraKeyframe.toTransform() =
        CameraTransform(centerX, centerY, zoom.coerceIn(1f, 8f), ((rotation % 360f) + 360f) % 360f)

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
}
