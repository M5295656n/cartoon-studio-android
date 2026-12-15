package com.cartoonstudio

data class NormalizedPartSize(
    val width: Float,
    val height: Float
)

/**
 * Calculates normalized canvas bounds while preserving the source image's pixel aspect ratio.
 * canvasAspectRatio is canvas pixel width / canvas pixel height.
 */
object CharacterPartSizing {
    fun fit(
        sourceWidth: Int,
        sourceHeight: Int,
        canvasAspectRatio: Float,
        preferredWidth: Float = 0.28f,
        maxDimension: Float = 0.9f
    ): NormalizedPartSize {
        require(sourceWidth > 0 && sourceHeight > 0) { "Размер изображения должен быть положительным" }
        require(canvasAspectRatio.isFinite() && canvasAspectRatio > 0f) { "Неверное соотношение сторон холста" }
        require(preferredWidth.isFinite() && preferredWidth > 0f) { "Неверная ширина изображения" }
        require(maxDimension.isFinite() && maxDimension > 0f) { "Неверный максимальный размер" }

        val desiredHeight = preferredWidth * canvasAspectRatio * sourceHeight.toFloat() / sourceWidth.toFloat()
        val fitScale = minOf(1f, maxDimension / preferredWidth, maxDimension / desiredHeight)
        return NormalizedPartSize(preferredWidth * fitScale, desiredHeight * fitScale)
    }

    fun heightForWidth(
        normalizedWidth: Float,
        sourceWidth: Int,
        sourceHeight: Int,
        canvasAspectRatio: Float
    ): Float {
        require(sourceWidth > 0 && sourceHeight > 0) { "Размер изображения должен быть положительным" }
        require(normalizedWidth.isFinite() && normalizedWidth > 0f) { "Неверная ширина изображения" }
        require(canvasAspectRatio.isFinite() && canvasAspectRatio > 0f) { "Неверное соотношение сторон холста" }
        return normalizedWidth * canvasAspectRatio * sourceHeight.toFloat() / sourceWidth.toFloat()
    }
}
