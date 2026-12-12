package com.cartoonstudio.data

import kotlin.math.cos
import kotlin.math.sin

object ProjectImageTransform {
    fun move(image: ProjectImage, deltaX: Float, deltaY: Float): ProjectImage {
        require(deltaX.isFinite() && deltaY.isFinite())
        return image.copy(
            x = (image.x + deltaX).coerceIn(0f, 1f - image.width),
            y = (image.y + deltaY).coerceIn(0f, 1f - image.height)
        )
    }

    fun scale(image: ProjectImage, factor: Float): ProjectImage {
        require(factor.isFinite() && factor > 0f)
        val width = (image.width * factor).coerceIn(0.02f, 1f)
        val height = (image.height * factor).coerceIn(0.02f, 1f)
        val centerX = image.x + image.width / 2f
        val centerY = image.y + image.height / 2f
        return image.copy(
            x = (centerX - width / 2f).coerceIn(0f, 1f - width),
            y = (centerY - height / 2f).coerceIn(0f, 1f - height),
            width = width,
            height = height
        )
    }

    fun rotate(image: ProjectImage, degrees: Float): ProjectImage {
        require(degrees.isFinite())
        return image.copy(rotation = ((image.rotation + degrees) % 360f + 360f) % 360f)
    }

    fun contains(image: ProjectImage, point: NormalizedPoint): Boolean {
        val centerX = image.x + image.width / 2f
        val centerY = image.y + image.height / 2f
        val radians = Math.toRadians(-image.rotation.toDouble())
        val dx = point.x - centerX
        val dy = point.y - centerY
        val localX = dx * cos(radians).toFloat() - dy * sin(radians).toFloat()
        val localY = dx * sin(radians).toFloat() + dy * cos(radians).toFloat()
        return kotlin.math.abs(localX) <= image.width / 2f &&
            kotlin.math.abs(localY) <= image.height / 2f
    }
}
