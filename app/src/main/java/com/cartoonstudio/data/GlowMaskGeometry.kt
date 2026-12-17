package com.cartoonstudio.data

data class GlowMaskImageBounds(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
)

/** Calculates the actual image rectangle when the source is fitted inside its editor frame. */
fun fittedGlowMaskImageBounds(
    boxLeft: Float,
    boxTop: Float,
    boxWidth: Float,
    boxHeight: Float,
    sourceWidth: Int,
    sourceHeight: Int
): GlowMaskImageBounds? {
    if (!boxLeft.isFinite() || !boxTop.isFinite() ||
        !boxWidth.isFinite() || !boxHeight.isFinite() ||
        boxWidth <= 0f || boxHeight <= 0f || sourceWidth <= 0 || sourceHeight <= 0
    ) return null

    val sourceAspect = sourceWidth.toFloat() / sourceHeight.toFloat()
    val width = minOf(boxWidth, boxHeight * sourceAspect)
    val height = minOf(boxHeight, boxWidth / sourceAspect)
    if (width <= 0f || height <= 0f) return null
    return GlowMaskImageBounds(
        left = boxLeft + (boxWidth - width) / 2f,
        top = boxTop + (boxHeight - height) / 2f,
        width = width,
        height = height
    )
}

/** Converts a canvas touch to source-image normalized coordinates, undoing image rotation. */
fun glowMaskPointFromCanvas(
    pointX: Float,
    pointY: Float,
    bounds: GlowMaskImageBounds,
    rotationDegrees: Float
): NormalizedPoint? {
    if (!pointX.isFinite() || !pointY.isFinite() || !rotationDegrees.isFinite() ||
        bounds.width <= 0f || bounds.height <= 0f
    ) return null

    val centerX = bounds.left + bounds.width / 2f
    val centerY = bounds.top + bounds.height / 2f
    val dx = pointX - centerX
    val dy = pointY - centerY
    val radians = Math.toRadians(-rotationDegrees.toDouble())
    val localX = centerX + dx * kotlin.math.cos(radians).toFloat() -
        dy * kotlin.math.sin(radians).toFloat()
    val localY = centerY + dx * kotlin.math.sin(radians).toFloat() +
        dy * kotlin.math.cos(radians).toFloat()
    val x = (localX - bounds.left) / bounds.width
    val y = (localY - bounds.top) / bounds.height
    if (x !in 0f..1f || y !in 0f..1f) return null
    return NormalizedPoint(x, y)
}
