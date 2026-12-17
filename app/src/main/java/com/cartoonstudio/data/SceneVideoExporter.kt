package com.cartoonstudio.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.ui.graphics.toArgb
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Offline scene renderer. It exports the scene artwork, not the editor UI.
 * Android 10+ is required for saving directly into the public Movies collection.
 */
class SceneVideoExporter(private val context: Context) {
    data class Progress(val completedFrames: Int, val totalFrames: Int)

    fun export(
        repository: ProjectRepository,
        project: StudioProject,
        sceneId: String,
        onProgress: (Progress) -> Unit = {}
    ): Uri {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "Сохранение MP4 в галерею поддерживается на Android 10 и новее"
        }
        val frames = repository.getFrames(project.id, sceneId)
        require(frames.isNotEmpty()) { "В выбранной сцене нет кадров для рендера" }
        val layers = repository.getLayers(project.id).filter { it.visible }.sortedBy { it.position }
        val cameraKeys = repository.getCameraKeyframes(project.id, sceneId)
        val widthScale = min(1f, min(1280f / project.format.width, 1280f / project.format.height))
        val width = (project.format.width * widthScale).toInt().coerceAtLeast(2).let { it - it % 2 }
        val height = (project.format.height * widthScale).toInt().coerceAtLeast(2).let { it - it % 2 }
        val fps = project.frameRate.coerceIn(12, 60)
        val outputUri = createOutputUri(project.name)
        var pfd: android.os.ParcelFileDescriptor? = null
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var trackIndex = -1
        var outputEos = false
        var completed = false
        try {
            val descriptor = context.contentResolver.openFileDescriptor(outputUri, "w")
                ?: error("Не удалось открыть файл для записи")
            pfd = descriptor
            muxer = MediaMuxer(descriptor.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val codecInfo = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { info ->
                info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) } &&
                    info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).colorFormats
                        .contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar)
            } ?: error("На устройстве не найден совместимый MP4-кодек")
            val encoder = MediaCodec.createByCodecName(codecInfo.name)
            codec = encoder
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar)
                setInteger(MediaFormat.KEY_BIT_RATE, 6_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            }
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()

            fun drain(endOfStream: Boolean): Boolean {
                val info = MediaCodec.BufferInfo()
                var sawEos = false
                var idleCount = 0
                while (idleCount < if (endOfStream) 100 else 4) {
                    val outputIndex = encoder.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
                    when {
                        outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> idleCount++
                        outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            check(!muxerStarted) { "Формат кодека изменился повторно" }
                            trackIndex = muxer!!.addTrack(encoder.outputFormat)
                            muxer!!.start()
                            muxerStarted = true
                            idleCount = 0
                        }
                        outputIndex >= 0 -> {
                            val outputBuffer = encoder.getOutputBuffer(outputIndex)
                            if (info.size > 0 && outputBuffer != null && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                check(muxerStarted) { "Кодек выдал данные до готовности MP4-контейнера" }
                                outputBuffer.position(info.offset)
                                outputBuffer.limit(info.offset + info.size)
                                muxer!!.writeSampleData(trackIndex, outputBuffer, info)
                            }
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) sawEos = true
                            encoder.releaseOutputBuffer(outputIndex, false)
                            idleCount = 0
                        }
                    }
                    if (sawEos) break
                }
                return sawEos
            }

            frames.forEachIndexed { index, frame ->
                val bitmap = renderFrame(repository, project, frame, layers, cameraKeys, width, height)
                try {
                    val yuv = argbToNv12(bitmap)
                    var inputIndex = encoder.dequeueInputBuffer(10_000)
                    while (inputIndex < 0) {
                        drain(false)
                        inputIndex = encoder.dequeueInputBuffer(10_000)
                    }
                    val input = encoder.getInputBuffer(inputIndex) ?: error("Не удалось получить входной буфер кодека")
                    input.clear()
                    check(yuv.size <= input.remaining()) { "Буфер кодека слишком мал для кадра" }
                    input.put(yuv)
                    val pts = index.toLong() * 1_000_000L / fps
                    encoder.queueInputBuffer(inputIndex, 0, yuv.size, pts, 0)
                    drain(false)
                } finally {
                    bitmap.recycle()
                }
                onProgress(Progress(index + 1, frames.size))
            }
            val eosIndex = encoder.dequeueInputBuffer(10_000)
            check(eosIndex >= 0) { "Не удалось завершить кодирование видео" }
            encoder.queueInputBuffer(eosIndex, 0, 0, frames.size.toLong() * 1_000_000L / fps,
                MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            outputEos = drain(true)
            check(outputEos && muxerStarted) { "Кодек не завершил MP4-файл" }
            completed = true
            return outputUri
        } catch (failure: Exception) {
            context.contentResolver.delete(outputUri, null, null)
            throw failure
        } finally {
            try { codec?.stop() } catch (_: Exception) { }
            try { codec?.release() } catch (_: Exception) { }
            try { if (muxerStarted) muxer?.stop() } catch (_: Exception) { }
            try { muxer?.release() } catch (_: Exception) { }
            try { pfd?.close() } catch (_: Exception) { }
            if (completed) {
                val published = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                context.contentResolver.update(outputUri, published, null, null)
            }
        }
    }

    private fun createOutputUri(projectName: String): Uri {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val safeName = projectName.replace(Regex("[^\\p{L}\\p{N}_-]+"), "_").take(40).ifBlank { "Cartoon" }
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "${safeName}_$stamp.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Cartoon Studio")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Не удалось создать MP4 в галерее")
        return uri
    }

    private fun renderFrame(
        repository: ProjectRepository,
        project: StudioProject,
        frame: AnimationFrame,
        layers: List<ProjectLayer>,
        cameraKeys: List<CameraKeyframe>,
        width: Int,
        height: Int
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.BLACK)
        val layerOrder = layers.mapIndexed { index, layer -> layer.id to index }.toMap()
        val camera = CameraAnimation.evaluate(cameraKeys, frame.position.toFloat())
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(camera.zoom, camera.zoom)
        canvas.rotate(camera.rotation)
        canvas.translate(-camera.centerX * width, -camera.centerY * height)
        canvas.scale(width.toFloat(), height.toFloat())

        val strokes = repository.getStrokes(project.id, frame.id)
            .filter { it.layerId in layerOrder }
            .sortedBy { layerOrder[it.layerId] }
        strokes.forEach { stroke ->
            if (stroke.points.size >= 2) {
                val path = Path()
                stroke.points.forEachIndexed { index, point ->
                    if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
                }
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = androidx.compose.ui.graphics.Color(stroke.color.toULong()).toArgb()
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                    strokeWidth = (stroke.width * min(width, height)).coerceAtLeast(1f) / min(width, height)
                }
                canvas.drawPath(path, paint)
            }
        }

        val images = repository.getImages(project.id, frame.id)
            .filter { it.layerId in layerOrder }
            .sortedBy { layerOrder[it.layerId] }
        val decoded = mutableMapOf<String, Bitmap>()
        try {
            images.forEach { image ->
                val source = decoded.getOrPut(image.filePath) {
                    BitmapFactory.decodeFile(image.filePath) ?: error("Не удалось открыть изображение: ${image.displayName}")
                }
                val cx = image.x + image.width / 2f
                val cy = image.y + image.height / 2f
                canvas.save()
                canvas.rotate(image.rotation, cx, cy)
                // No mask means no glow. Only explicitly selected pixels emit light.
                if (image.glowEnabled && image.glowIntensity > 0f && image.glowMask.isNotBlank()) {
                    val sourceShortSide = min(source.width, source.height).toFloat()
                    val blurRadius = (sourceShortSide * image.glowRadius).coerceIn(1f, 96f)

                    if (image.glowMask.isNotBlank()) {
                        val maskBitmap = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
                        try {
                            val maskCanvas = Canvas(maskBitmap)
                            val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = android.graphics.Color.WHITE
                                style = Paint.Style.STROKE
                                strokeCap = Paint.Cap.ROUND
                                strokeJoin = Paint.Join.ROUND
                            }
                            image.glowMask.split("|").forEach { encodedStroke ->
                                val parts = encodedStroke.split("@", limit = 2)
                                if (parts.size == 2) {
                                    val brush = parts[0].toFloatOrNull()?.takeIf { it.isFinite() } ?: 0f
                                    val points = parts[1].split(";").mapNotNull { encodedPoint ->
                                        val xy = encodedPoint.split(",")
                                        if (xy.size != 2) null else {
                                            val x = xy[0].toFloatOrNull()
                                            val y = xy[1].toFloatOrNull()
                                            if (x == null || y == null || !x.isFinite() || !y.isFinite()) null
                                            else android.graphics.PointF(
                                                x.coerceIn(0f, 1f) * source.width,
                                                y.coerceIn(0f, 1f) * source.height
                                            )
                                        }
                                    }
                                    if (brush in 0f..0.25f && points.size >= if (brush == 0f) 3 else 2) {
                                        val path = Path().apply {
                                            moveTo(points.first().x, points.first().y)
                                            points.drop(1).forEach { lineTo(it.x, it.y) }
                                        }
                                        if (brush == 0f) {
                                            path.close()
                                            maskPaint.style = Paint.Style.FILL
                                            maskCanvas.drawPath(path, maskPaint)
                                            maskPaint.style = Paint.Style.STROKE
                                        } else {
                                            maskPaint.strokeWidth = brush * sourceShortSide
                                            maskCanvas.drawPath(path, maskPaint)
                                        }
                                    }
                                }
                            }
                            val sourceAlphaPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                                xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
                            }
                            maskCanvas.drawBitmap(source, 0f, 0f, sourceAlphaPaint)
                            sourceAlphaPaint.xfermode = null

                            listOf(
                                (blurRadius * 3.2f).coerceIn(2f, 128f) to 90f,
                                (blurRadius * 2.2f).coerceIn(2f, 128f) to 135f,
                                (blurRadius * 1.4f).coerceIn(2f, 112f) to 180f,
                                (blurRadius * 0.75f).coerceIn(1f, 96f) to 220f
                            ).forEach { (layerRadius, layerAlpha) ->
                                val layerOffset = IntArray(2)
                                val layer = maskBitmap.extractAlpha(Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                    maskFilter = BlurMaskFilter(layerRadius, BlurMaskFilter.Blur.NORMAL)
                                }, layerOffset)
                                try {
                                    val layerPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                                        alpha = (image.glowIntensity.coerceIn(0f, 1f) * layerAlpha).toInt()
                                        color = image.glowColor.toInt()
                                    }
                                    val left = image.x + layerOffset[0].toFloat() / source.width * image.width
                                    val top = image.y + layerOffset[1].toFloat() / source.height * image.height
                                    val right = left + layer.width.toFloat() / source.width * image.width
                                    val bottom = top + layer.height.toFloat() / source.height * image.height
                                    canvas.drawBitmap(layer, null, RectF(left, top, right, bottom), layerPaint)
                                } finally {
                                    layer.recycle()
                                }
                            }
                        } finally {
                            maskBitmap.recycle()
                        }
                    }
                }
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    alpha = (image.opacity.coerceIn(0f, 1f) * 255f).toInt()
                }
                canvas.drawBitmap(source, null, RectF(image.x, image.y, image.x + image.width, image.y + image.height), paint)
                // The selected mask must be composited above the source image;
                // otherwise opaque window glass completely hides its own light.
                if (image.glowEnabled && image.glowIntensity > 0f && image.glowMask.isNotBlank()) {
                    val sourceShortSide = min(source.width, source.height).toFloat()
                    val blurRadius = (sourceShortSide * image.glowRadius).coerceIn(1f, 96f)
                    val maskBitmap = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
                    try {
                        val maskCanvas = Canvas(maskBitmap)
                        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = android.graphics.Color.WHITE
                            style = Paint.Style.STROKE
                            strokeCap = Paint.Cap.ROUND
                            strokeJoin = Paint.Join.ROUND
                        }
                        image.glowMask.split("|").forEach { encodedStroke ->
                            val parts = encodedStroke.split("@", limit = 2)
                            if (parts.size == 2) {
                                val brush = parts[0].toFloatOrNull()?.takeIf { it.isFinite() } ?: 0f
                                val points = parts[1].split(";").mapNotNull { encodedPoint ->
                                    val xy = encodedPoint.split(",")
                                    if (xy.size != 2) null else {
                                        val x = xy[0].toFloatOrNull()
                                        val y = xy[1].toFloatOrNull()
                                        if (x == null || y == null || !x.isFinite() || !y.isFinite()) null
                                        else android.graphics.PointF(
                                            x.coerceIn(0f, 1f) * source.width,
                                            y.coerceIn(0f, 1f) * source.height
                                        )
                                    }
                                }
                                if (brush in 0f..0.25f && points.size >= if (brush == 0f) 3 else 2) {
                                    val path = Path().apply {
                                        moveTo(points.first().x, points.first().y)
                                        points.drop(1).forEach { lineTo(it.x, it.y) }
                                    }
                                    if (brush == 0f) {
                                        path.close()
                                        maskPaint.style = Paint.Style.FILL
                                        maskCanvas.drawPath(path, maskPaint)
                                        maskPaint.style = Paint.Style.STROKE
                                    } else {
                                        maskPaint.strokeWidth = brush * sourceShortSide
                                        maskCanvas.drawPath(path, maskPaint)
                                    }
                                }
                            }
                        }
                        val alphaPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                            xfermode = android.graphics.PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                        }
                        maskCanvas.drawBitmap(source, 0f, 0f, alphaPaint)
                        alphaPaint.xfermode = null
                        listOf(
                            (blurRadius * 2.0f).coerceIn(2f, 128f) to 100f,
                            (blurRadius * 1.2f).coerceIn(2f, 112f) to 160f,
                            (blurRadius * 0.65f).coerceIn(1f, 96f) to 220f
                        ).forEach { (layerRadius, layerAlpha) ->
                            val offset = IntArray(2)
                            val layer = maskBitmap.extractAlpha(Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                maskFilter = BlurMaskFilter(layerRadius, BlurMaskFilter.Blur.NORMAL)
                            }, offset)
                            try {
                                val layerPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                                    alpha = (image.glowIntensity.coerceIn(0f, 1f) * layerAlpha).toInt()
                                    color = image.glowColor.toInt()
                                }
                                val left = image.x + offset[0].toFloat() / source.width * image.width
                                val top = image.y + offset[1].toFloat() / source.height * image.height
                                val right = left + layer.width.toFloat() / source.width * image.width
                                val bottom = top + layer.height.toFloat() / source.height * image.height
                                canvas.drawBitmap(layer, null, RectF(left, top, right, bottom), layerPaint)
                            } finally {
                                layer.recycle()
                            }
                        }
                        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                            alpha = (image.glowIntensity.coerceIn(0f, 1f) * 200f).toInt()
                            color = image.glowColor.toInt()
                        }
                        canvas.drawBitmap(maskBitmap, null,
                            RectF(image.x, image.y, image.x + image.width, image.y + image.height), corePaint)
                        val hotCorePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                            alpha = (image.glowIntensity.coerceIn(0f, 1f) * 105f).toInt()
                            color = android.graphics.Color.WHITE
                        }
                        canvas.drawBitmap(maskBitmap, null,
                            RectF(image.x, image.y, image.x + image.width, image.y + image.height), hotCorePaint)
                    } finally {
                        maskBitmap.recycle()
                    }
                }
                canvas.restore()
            }
        } finally {
            decoded.values.forEach { it.recycle() }
        }
        canvas.restore()
        return bitmap
    }

    internal fun argbToNv12(bitmap: Bitmap): ByteArray {
        require(bitmap.width % 2 == 0 && bitmap.height % 2 == 0) { "Размер кадра должен быть чётным" }
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val ySize = width * height
        val output = ByteArray(ySize + ySize / 2)
        var uvIndex = ySize
        for (row in 0 until height) {
            for (column in 0 until width) {
                val color = pixels[row * width + column]
                val red = (color shr 16) and 0xff
                val green = (color shr 8) and 0xff
                val blue = color and 0xff
                val y = ((66 * red + 129 * green + 25 * blue + 128) shr 8) + 16
                output[row * width + column] = y.coerceIn(0, 255).toByte()
                if (row % 2 == 0 && column % 2 == 0) {
                    val u = ((-38 * red - 74 * green + 112 * blue + 128) shr 8) + 128
                    val v = ((112 * red - 94 * green - 18 * blue + 128) shr 8) + 128
                    output[uvIndex++] = u.coerceIn(0, 255).toByte()
                    output[uvIndex++] = v.coerceIn(0, 255).toByte()
                }
            }
        }
        return output
    }
}
