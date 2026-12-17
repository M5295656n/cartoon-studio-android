package com.cartoonstudio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cartoonstudio.data.AnimationFrame
import com.cartoonstudio.data.AnimatedObjectTrack
import com.cartoonstudio.data.CanvasStroke
import com.cartoonstudio.data.NormalizedPoint
import com.cartoonstudio.data.ProjectImage
import com.cartoonstudio.data.fittedGlowMaskImageBounds
import com.cartoonstudio.data.glowMaskPointFromCanvas
import com.cartoonstudio.data.ProjectImageTransform
import com.cartoonstudio.data.ProjectLayer
import com.cartoonstudio.data.ProjectRepository
import com.cartoonstudio.data.SceneVideoExporter
import com.cartoonstudio.data.ProjectScene
import com.cartoonstudio.data.RigJoint
import com.cartoonstudio.data.RigAttachmentTransform
import com.cartoonstudio.data.StudioProject
import com.cartoonstudio.data.StudioCharacter
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID


private fun decodeProjectImage(path: String): android.graphics.Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sampleSize = 1
    while (bounds.outWidth / sampleSize > 2048 || bounds.outHeight / sampleSize > 2048) {
        sampleSize *= 2
    }
    return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    })
}

private fun parseGlowMask(encoded: String): List<Pair<Float, List<NormalizedPoint>>> =
    encoded.split("|").mapNotNull { stroke ->
        val parts = stroke.split("@", limit = 2)
        if (parts.size != 2) return@mapNotNull null
        val brush = parts[0].toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..0.25f } ?: return@mapNotNull null
        val points = parts[1].split(";").mapNotNull { pair ->
            val xy = pair.split(",")
            if (xy.size != 2) null else {
                val x = xy[0].toFloatOrNull()
                val y = xy[1].toFloatOrNull()
                if (x == null || y == null || !x.isFinite() || !y.isFinite()) null
                else NormalizedPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
            }
        }
        if (points.size < if (brush == 0f) 3 else 2) null else brush to points
    }

private fun createGlowPreview(path: String, color: Long, radiusFraction: Float, glowMask: String): Bitmap? {
    var source: Bitmap? = null
    var maskBitmap: Bitmap? = null
    var output: Bitmap? = null
    var alphaMask: Bitmap? = null
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > 512 || bounds.outHeight / sampleSize > 512) {
            sampleSize *= 2
        }
        val decodedSource = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: return null
        source = decodedSource
        if (decodedSource.width <= 0 || decodedSource.height <= 0) return null

        val shortSide = minOf(decodedSource.width, decodedSource.height).toFloat()
        val blurRadius = (shortSide * radiusFraction).coerceIn(1f, 96f)
        val paddingX = (decodedSource.width * 0.55f).toInt().coerceAtLeast(4)
        val paddingY = (decodedSource.height * 0.55f).toInt().coerceAtLeast(4)
        output = Bitmap.createBitmap(
            decodedSource.width + paddingX * 2,
            decodedSource.height + paddingY * 2,
            Bitmap.Config.ARGB_8888
        )
        val outputCanvas = AndroidCanvas(output)
        val maskStrokes = parseGlowMask(glowMask)

        // No full-image glow: an empty mask produces a transparent preview.
        if (maskStrokes.isNotEmpty()) {
            // The hand-painted selection creates an additional local halo over
            // the normal object glow. Intersect it with source alpha first.
            maskBitmap = Bitmap.createBitmap(
                decodedSource.width, decodedSource.height, Bitmap.Config.ARGB_8888
            )
            val maskCanvas = AndroidCanvas(maskBitmap)
            val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = android.graphics.Color.WHITE
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            maskStrokes.forEach { (brushFraction, points) ->
                val maskPath = android.graphics.Path()
                points.forEachIndexed { index, point ->
                    val x = point.x * decodedSource.width
                    val y = point.y * decodedSource.height
                    if (index == 0) maskPath.moveTo(x, y) else maskPath.lineTo(x, y)
                }
                if (brushFraction == 0f) {
                    maskPath.close()
                    maskPaint.style = Paint.Style.FILL
                    maskCanvas.drawPath(maskPath, maskPaint)
                    maskPaint.style = Paint.Style.STROKE
                } else {
                    maskPaint.strokeWidth = (brushFraction * shortSide).coerceAtLeast(1f)
                    maskCanvas.drawPath(maskPath, maskPaint)
                }
            }
            val sourceAlphaPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                xfermode = android.graphics.PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            maskCanvas.drawBitmap(decodedSource, 0f, 0f, sourceAlphaPaint)
            sourceAlphaPaint.xfermode = null

            // Three blur scales create a broad, gradual window-light falloff.
            val haloLayers = listOf(
                (blurRadius * 3.2f).coerceIn(2f, 128f) to 90,
                (blurRadius * 2.2f).coerceIn(2f, 128f) to 135,
                (blurRadius * 1.4f).coerceIn(2f, 112f) to 180,
                (blurRadius * 0.75f).coerceIn(1f, 96f) to 220
            )
            haloLayers.forEach { (layerRadius, layerAlpha) ->
                val layerOffset = IntArray(2)
                val layer = maskBitmap.extractAlpha(
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        maskFilter = BlurMaskFilter(layerRadius, BlurMaskFilter.Blur.NORMAL)
                    }, layerOffset
                )
                try {
                    val layerPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                        this.color = color.toInt()
                        alpha = layerAlpha
                    }
                    outputCanvas.drawBitmap(layer,
                        (paddingX + layerOffset[0]).toFloat(),
                        (paddingY + layerOffset[1]).toFloat(), layerPaint)
                } finally {
                    layer.recycle()
                }
            }
        }
        output
    } catch (_: OutOfMemoryError) {
        output?.takeUnless { it.isRecycled }?.recycle()
        null
    } catch (_: Exception) {
        output?.takeUnless { it.isRecycled }?.recycle()
        null
    } finally {
        alphaMask?.takeUnless { it.isRecycled }?.recycle()
        maskBitmap?.takeUnless { it.isRecycled }?.recycle()
        source?.takeUnless { it.isRecycled }?.recycle()
    }
}
/**
 * Creates the visible, on-top part of a hand-painted glow mask.
 * The halo alone belongs behind the source image; this overlay makes the
 * selected window/area visibly illuminated instead of being hidden by opaque pixels.
 */
private fun createGlowMaskOverlay(path: String, color: Long, radiusFraction: Float, glowMask: String): Bitmap? {
    if (glowMask.isBlank()) return null
    var sourceToRecycle: Bitmap? = null
    var maskToRecycle: Bitmap? = null
    var blurredToRecycle: Bitmap? = null
    var outputToRecycle: Bitmap? = null
    return try {
        val sourceBitmap = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: return null
        sourceToRecycle = sourceBitmap
        val shortSide = minOf(sourceBitmap.width, sourceBitmap.height).toFloat()
        val paddingX = (sourceBitmap.width * 0.55f).toInt().coerceAtLeast(4)
        val paddingY = (sourceBitmap.height * 0.55f).toInt().coerceAtLeast(4)
        val radius = (shortSide * radiusFraction).coerceIn(1f, 96f)
        val maskBitmap = Bitmap.createBitmap(sourceBitmap.width, sourceBitmap.height, Bitmap.Config.ARGB_8888)
        maskToRecycle = maskBitmap
        val maskCanvas = AndroidCanvas(maskBitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = android.graphics.Color.WHITE
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        parseGlowMask(glowMask).forEach { (brush, points) ->
            val pathShape = android.graphics.Path()
            points.forEachIndexed { index, point ->
                val x = point.x * sourceBitmap.width
                val y = point.y * sourceBitmap.height
                if (index == 0) pathShape.moveTo(x, y) else pathShape.lineTo(x, y)
            }
            if (brush == 0f) {
                pathShape.close()
                paint.style = Paint.Style.FILL
                maskCanvas.drawPath(pathShape, paint)
                paint.style = Paint.Style.STROKE
            } else {
                paint.strokeWidth = (brush * shortSide).coerceAtLeast(1f)
                maskCanvas.drawPath(pathShape, paint)
            }
        }
        val alphaPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = android.graphics.PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
        maskCanvas.drawBitmap(sourceBitmap, 0f, 0f, alphaPaint)
        alphaPaint.xfermode = null

        val outputBitmap = Bitmap.createBitmap(
            sourceBitmap.width + paddingX * 2, sourceBitmap.height + paddingY * 2, Bitmap.Config.ARGB_8888
        )
        outputToRecycle = outputBitmap
        val canvas = AndroidCanvas(outputBitmap)
        // Bright selected glass sits above the source so the window reads as a light source.
        listOf(
            (radius * 2.0f).coerceIn(2f, 128f) to 100,
            (radius * 1.2f).coerceIn(2f, 112f) to 160,
            (radius * 0.65f).coerceIn(1f, 96f) to 220
        ).forEach { (layerRadius, layerAlpha) ->
            val layerOffset = IntArray(2)
            val layer = maskBitmap.extractAlpha(Paint(Paint.ANTI_ALIAS_FLAG).apply {
                maskFilter = BlurMaskFilter(layerRadius, BlurMaskFilter.Blur.NORMAL)
            }, layerOffset)
            try {
                val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    this.color = color.toInt()
                    alpha = layerAlpha
                }
                canvas.drawBitmap(layer, (paddingX + layerOffset[0]).toFloat(),
                    (paddingY + layerOffset[1]).toFloat(), glowPaint)
            } finally {
                layer.recycle()
            }
        }
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.color = color.toInt()
            alpha = 150
        }
        canvas.drawBitmap(maskBitmap, paddingX.toFloat(), paddingY.toFloat(), corePaint)
        val hotCorePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.color = android.graphics.Color.WHITE
            alpha = 65
        }
        canvas.drawBitmap(maskBitmap, paddingX.toFloat(), paddingY.toFloat(), hotCorePaint)
        outputToRecycle = null
        outputBitmap
    } catch (_: OutOfMemoryError) {
        null
    } catch (_: Exception) {
        null
    } finally {
        blurredToRecycle?.takeUnless { it.isRecycled }?.recycle()
        maskToRecycle?.takeUnless { it.isRecycled }?.recycle()
        sourceToRecycle?.takeUnless { it.isRecycled }?.recycle()
        outputToRecycle?.takeUnless { it.isRecycled }?.recycle()
    }
}

/**
 * Selects a connected region of similar colors around a tap.
 * The source is reduced to at most 512px on its longest side; the resulting
 * mask is stored as short horizontal strokes in image-normalized coordinates.
 */
private fun createColorSelectionMask(path: String, seed: NormalizedPoint, tolerance: Int = 44): String? {
    var source: Bitmap? = null
    var scaled: Bitmap? = null
    return try {
        source = decodeProjectImage(path) ?: return null
        val factor = minOf(1f, 512f / maxOf(source.width, source.height).toFloat())
        scaled = if (factor < 1f) Bitmap.createScaledBitmap(
            source, (source.width * factor).toInt().coerceAtLeast(1),
            (source.height * factor).toInt().coerceAtLeast(1), true
        ) else source
        val bitmap = scaled ?: return null
        val width = bitmap.width
        val height = bitmap.height
        val total = width * height
        val startX = (seed.x * (width - 1)).toInt().coerceIn(0, width - 1)
        val startY = (seed.y * (height - 1)).toInt().coerceIn(0, height - 1)
        val seedColor = bitmap.getPixel(startX, startY)
        val sr = android.graphics.Color.red(seedColor)
        val sg = android.graphics.Color.green(seedColor)
        val sb = android.graphics.Color.blue(seedColor)
        val threshold = tolerance * tolerance * 3
        val visited = BooleanArray(total)
        val queue = IntArray(total)
        val selected = BooleanArray(total)
        var head = 0
        var tail = 0
        val start = startY * width + startX
        queue[tail++] = start
        visited[start] = true
        while (head < tail) {
            val index = queue[head++]
            val color = bitmap.getPixel(index % width, index / width)
            val dr = android.graphics.Color.red(color) - sr
            val dg = android.graphics.Color.green(color) - sg
            val db = android.graphics.Color.blue(color) - sb
            if (dr * dr + dg * dg + db * db > threshold) continue
            selected[index] = true
            val x = index % width
            val y = index / width
            val neighbors = intArrayOf(
                if (x > 0) index - 1 else -1,
                if (x + 1 < width) index + 1 else -1,
                if (y > 0) index - width else -1,
                if (y + 1 < height) index + width else -1
            )
            neighbors.forEach { next ->
                if (next >= 0 && !visited[next]) {
                    visited[next] = true
                    if (tail < total) queue[tail++] = next
                }
            }
        }
        val count = selected.count { it }
        if (count < (total * 0.001f).toInt().coerceAtLeast(4) || count > total * 0.72f) return null
        val strokes = ArrayList<String>()
        for (y in 0 until height) {
            var x = 0
            while (x < width) {
                while (x < width && !selected[y * width + x]) x++
                if (x >= width) break
                val first = x
                while (x + 1 < width && selected[y * width + x + 1]) x++
                val last = x
                val ny = y.toFloat() / height
                val x1 = first.toFloat() / width
                val x2 = (last + 1).toFloat() / width
                strokes += "0.01@$x1,$ny;$x2,$ny"
                x++
            }
        }
        strokes.joinToString("|").takeIf { it.isNotBlank() }
    } catch (_: OutOfMemoryError) {
        null
    } catch (_: Exception) {
        null
    } finally {
        if (scaled !== source) scaled?.takeUnless { it.isRecycled }?.recycle()
        source?.takeUnless { it.isRecycled }?.recycle()
    }
}

private fun glowCacheKey(image: ProjectImage): String =
    image.id + "|" + image.filePath + "|" + image.glowColor + "|" + image.glowRadius + "|" + image.glowMask

private val EditorBackground = Color(0xFF10131B)
private val EditorPanel = Color(0xFF1B2130)
private val BrushColors = listOf(Color(0xFF171717), Color(0xFFE53935), Color(0xFF1565C0), Color(0xFF2E7D32), Color(0xFFFFB300), Color(0xFF8E24AA))

private fun DrawScope.drawStrokeSet(
    strokes: List<CanvasStroke>,
    visibleLayerIds: Set<String>,
    tint: Color? = null,
    alpha: Float = 1f
) {
    strokes.filter { it.layerId in visibleLayerIds }.forEach { stroke ->
        if (stroke.points.size > 1) {
            val path = Path()
            stroke.points.forEachIndexed { index, point ->
                val p = Offset(point.x * size.width, point.y * size.height)
                if (index == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            val color = (tint ?: Color(stroke.color.toULong())).copy(alpha = alpha)
            drawPath(path, color, style = androidx.compose.ui.graphics.drawscope.Stroke(
                width = (stroke.width * size.minDimension).coerceAtLeast(1f), cap = StrokeCap.Round
            ))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectEditorScreen(project: StudioProject, repository: ProjectRepository, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var showRigging by remember { mutableStateOf(false) }
    var rigJoints by remember { mutableStateOf<List<RigJoint>>(emptyList()) }
    var showRigBindingDialog by remember { mutableStateOf(false) }
    var showRigJointMenu by remember { mutableStateOf(false) }
    var rigBindingJointId by remember { mutableStateOf("left_shoulder") }
    var rigPivotPreset by remember { mutableStateOf("top") }
    var layers by remember { mutableStateOf<List<ProjectLayer>>(emptyList()) }
    var libraryCharacters by remember { mutableStateOf<List<StudioCharacter>>(emptyList()) }
    var showCharacterPicker by remember { mutableStateOf(false) }
    var scenes by remember { mutableStateOf<List<ProjectScene>>(emptyList()) }
    var selectedSceneId by rememberSaveable { mutableStateOf<String?>(null) }
    var showSceneMenu by remember { mutableStateOf(false) }
    var showCreateSceneDialog by remember { mutableStateOf(false) }
    var newSceneName by remember { mutableStateOf("") }
    var renameSceneTarget by remember { mutableStateOf<ProjectScene?>(null) }
    var renameSceneValue by remember { mutableStateOf("") }
    var deleteSceneTarget by remember { mutableStateOf<ProjectScene?>(null) }
    var frames by remember { mutableStateOf<List<AnimationFrame>>(emptyList()) }
    var framePreviews by remember { mutableStateOf<Map<String, List<CanvasStroke>>>(emptyMap()) }
    var imagePreviews by remember { mutableStateOf<Map<String, List<ProjectImage>>>(emptyMap()) }
    var keyframeFrameIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var objectTracks by remember { mutableStateOf<List<AnimatedObjectTrack>>(emptyList()) }
    var keyframeNotice by remember { mutableStateOf<String?>(null) }
    var cameraKeyframes by remember { mutableStateOf<List<com.cartoonstudio.data.CameraKeyframe>>(emptyList()) }
    var cameraCenterX by rememberSaveable { mutableFloatStateOf(0.5f) }
    var cameraCenterY by rememberSaveable { mutableFloatStateOf(0.5f) }
    var cameraZoom by rememberSaveable { mutableFloatStateOf(1f) }
    var decodedImages by remember { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    var glowPreviews by remember { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    var glowMaskOverlays by remember { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    var glowMaskMode by rememberSaveable { mutableStateOf(false) }
    var glowContourMode by rememberSaveable { mutableStateOf(false) }
    var glowContourDragPreview by remember { mutableStateOf<List<NormalizedPoint>?>(null) }
    var glowContourDragSegment by remember { mutableIntStateOf(-1) }
    var glowMaskDraft by rememberSaveable(stateSaver = listSaver<List<NormalizedPoint>, Float>(save = { points -> points.flatMap { listOf(it.x, it.y) } }, restore = { values -> values.chunked(2).mapNotNull { pair -> if (pair.size == 2) NormalizedPoint(pair[0], pair[1]) else null } })) { mutableStateOf(emptyList()) }
    var glowMaskUndo by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    var glowMaskRedo by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    var glowMaskBrush by rememberSaveable { mutableFloatStateOf(0.06f) }
    var glowMaskZoom by rememberSaveable { mutableFloatStateOf(1f) }
    var glowMaskPanX by rememberSaveable { mutableFloatStateOf(0f) }
    var glowMaskPanY by rememberSaveable { mutableFloatStateOf(0f) }
    var glowAutoSelectMode by rememberSaveable { mutableStateOf(false) }
    var glowAutoSelectBusy by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var frameIndex by rememberSaveable { mutableIntStateOf(0) }
    var playbackPosition by remember { mutableFloatStateOf(0f) }
    var frameRate by remember { mutableIntStateOf(project.frameRate) }
    var playbackSpeed by remember { mutableFloatStateOf(1f) }
    var isPlaying by remember { mutableStateOf(false) }
    var exportingVideo by remember { mutableStateOf(false) }
    var exportProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var onionSkin by remember { mutableStateOf(false) }
    var objectMode by rememberSaveable { mutableStateOf(false) }
    var selectedImageId by rememberSaveable { mutableStateOf<String?>(null) }
    val currentFrame = frames.getOrNull(frameIndex)
    var strokes by remember { mutableStateOf<List<CanvasStroke>>(emptyList()) }
    var redoStrokes by remember { mutableStateOf<List<CanvasStroke>>(emptyList()) }
    var selectedLayerId by remember { mutableStateOf<String?>(null) }
    var brushColor by remember { mutableStateOf(BrushColors.first()) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var drawingPoints by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var renameLayer by remember { mutableStateOf<ProjectLayer?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var keyframeDialogAction by remember { mutableStateOf<String?>(null) }
    var confirmDeleteKeyframe by remember { mutableStateOf(false) }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val layerId = selectedLayerId
            val frameId = currentFrame?.id
            if (layerId == null || frameId == null) {
                error = "Сначала дождись загрузки холста"
            } else {
                scope.launch {
                    var copiedFile: File? = null
                    try {
                        val decoded = withContext(Dispatchers.IO) {
                            val mime = context.contentResolver.getType(uri).orEmpty()
                            require(mime.startsWith("image/")) { "Выбери файл изображения" }
                            val extension = when (mime.lowercase()) {
                                "image/png" -> "png"
                                "image/webp" -> "webp"
                                "image/gif" -> "gif"
                                else -> "jpg"
                            }
                            val directory = File(context.filesDir, "project-assets/${project.id}")
                            check(directory.exists() || directory.mkdirs()) { "Не удалось создать папку изображений" }
                            val target = File(directory, "${UUID.randomUUID()}.$extension")
                            copiedFile = target
                            context.contentResolver.openInputStream(uri).use { input ->
                                requireNotNull(input) { "Не удалось открыть изображение" }.use { source ->
                                    target.outputStream().use { output -> source.copyTo(output) }
                                }
                            }
                            require(target.length() in 1..(20L * 1024L * 1024L)) {
                                "Изображение должно быть не больше 20 МБ"
                            }
                            val bitmap = decodeProjectImage(target.absolutePath)
                                ?: throw IllegalArgumentException("Не удалось прочитать изображение")
                            bitmap
                        }
                        val heightPerWidth = decoded.height.toFloat() / decoded.width *
                            project.format.width.toFloat() / project.format.height.toFloat()
                        val width = minOf(0.5f, 0.9f / heightPerWidth)
                        val height = width * heightPerWidth
                        val image = withContext(Dispatchers.IO) {
                            repository.addImage(
                                project.id, layerId, frameId, copiedFile!!.absolutePath,
                                x = (1f - width) / 2f, y = (1f - height) / 2f,
                                width = width, height = height
                            )
                        }
                        imagePreviews = imagePreviews + (frameId to (imagePreviews[frameId].orEmpty() + image))
                        decodedImages = decodedImages + (image.id to decoded.asImageBitmap())
                    } catch (e: Exception) {
                        copiedFile?.delete()
                        error = e.message ?: "Не удалось импортировать изображение"
                    }
                }
            }
        }
    }


    suspend fun reload() {
        layers = withContext(Dispatchers.IO) { repository.getLayers(project.id) }
        libraryCharacters = withContext(Dispatchers.IO) { repository.getCharacters() }
        rigJoints = withContext(Dispatchers.IO) { repository.getRigJoints(project.id) }
        scenes = withContext(Dispatchers.IO) { repository.getScenes(project.id) }
        if (selectedSceneId !in scenes.map { it.id }) selectedSceneId = scenes.firstOrNull()?.id
        frames = withContext(Dispatchers.IO) { repository.getFrames(project.id, selectedSceneId) }
        framePreviews = withContext(Dispatchers.IO) {
            frames.associate { frame -> frame.id to repository.getStrokes(project.id, frame.id) }
        }
        imagePreviews = withContext(Dispatchers.IO) {
            frames.associate { frame -> frame.id to repository.getImages(project.id, frame.id) }
        }
        keyframeFrameIds = withContext(Dispatchers.IO) { repository.getKeyframeFrameIds(project.id) }
        objectTracks = withContext(Dispatchers.IO) { repository.getAnimatedObjectTracks(project.id, selectedSceneId) }
        cameraKeyframes = selectedSceneId?.let { sceneId -> withContext(Dispatchers.IO) { repository.getCameraKeyframes(project.id, sceneId) } }.orEmpty()
        decodedImages = withContext(Dispatchers.IO) {
            imagePreviews.values.flatten().distinctBy { it.id }.mapNotNull { image ->
                val bitmap = decodeProjectImage(image.filePath)
                if (bitmap == null) null else image.id to bitmap.asImageBitmap()
            }.toMap()
        }
        if (frameIndex >= frames.size) frameIndex = (frames.size - 1).coerceAtLeast(0)
        if (selectedLayerId !in layers.map { it.id }) selectedLayerId = layers.lastOrNull()?.id
    }

    LaunchedEffect(project.id) {
        try { reload() } catch (e: Exception) { error = e.message ?: "Не удалось загрузить холст" }
    }
    LaunchedEffect(selectedSceneId) {
        if (selectedSceneId != null) {
            isPlaying = false
            frameIndex = 0
            try { reload() } catch (e: Exception) { error = e.message ?: "Не удалось переключить сцену" }
        }
    }
    LaunchedEffect(currentFrame?.id, selectedSceneId) {
        if (!isPlaying && currentFrame != null) {
            val pose = com.cartoonstudio.data.CameraAnimation.evaluate(cameraKeyframes, currentFrame.position.toFloat())
            cameraCenterX = pose.centerX
            cameraCenterY = pose.centerY
            cameraZoom = pose.zoom
        }
    }
    LaunchedEffect(showRigging) {
        if (!showRigging) {
            try { rigJoints = withContext(Dispatchers.IO) { repository.getRigJoints(project.id) } }
            catch (e: Exception) { error = e.message ?: "Не удалось загрузить скелет" }
        }
    }
    // Build glow previews only for the visible frame. Generating glow bitmaps
    // for every frame at once caused unnecessary memory pressure on phones.
    val glowTargets = imagePreviews[currentFrame?.id].orEmpty()
        .filter { it.glowEnabled }
        .distinctBy { glowCacheKey(it) }
    val glowSignature = glowTargets.joinToString(";") { glowCacheKey(it) }
    LaunchedEffect(currentFrame?.id, glowSignature) {
        delay(180)
        // This cache is disposable. Any failure while decoding, blurring, wrapping,
        // or publishing the preview must leave the normal editor canvas available.
        val generated = try {
            withContext(Dispatchers.IO) {
                buildMap {
                    glowTargets.forEach { image ->
                        try {
                            val preview = createGlowPreview(
                                image.filePath, image.glowColor, image.glowRadius, image.glowMask
                            )
                            if (preview != null) put(glowCacheKey(image), preview.asImageBitmap())
                        } catch (_: OutOfMemoryError) {
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        } catch (_: OutOfMemoryError) {
            emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }
        val overlays = try {
            withContext(Dispatchers.IO) {
                buildMap {
                    glowTargets.filter { it.glowMask.isNotBlank() }.forEach { image ->
                        try {
                            val overlay = createGlowMaskOverlay(
                                image.filePath, image.glowColor, image.glowRadius, image.glowMask
                            )
                            if (overlay != null) put(glowCacheKey(image), overlay.asImageBitmap())
                        } catch (_: OutOfMemoryError) {
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        } catch (_: OutOfMemoryError) {
            emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }
        glowPreviews = generated
        glowMaskOverlays = overlays
    }

    LaunchedEffect(currentFrame?.id) { redoStrokes = emptyList() }
    LaunchedEffect(currentFrame?.id, isPlaying) {
        // During playback, use the already loaded frame cache. Reading SQLite for
        // every displayed frame can overwhelm the UI thread at 24–60 FPS.
        if (isPlaying) return@LaunchedEffect
        val frameId = currentFrame?.id ?: return@LaunchedEffect
        try { strokes = withContext(Dispatchers.IO) { repository.getStrokes(project.id, frameId) } }
        catch (e: Exception) { error = e.message ?: "Не удалось загрузить кадр" }
    }
    LaunchedEffect(frameIndex, isPlaying) {
        if (!isPlaying) playbackPosition = frameIndex.toFloat()
    }
    LaunchedEffect(isPlaying, frames.size, frameRate, playbackSpeed) {
        if (isPlaying && frames.size > 1) {
            // Advance a fractional timeline position on every display refresh.
            // This keeps image motion smooth while playback speed remains independent of project FPS.
            var previousFrameTime = 0L
            while (true) {
                val frameTime = withFrameNanos { it }
                if (previousFrameTime != 0L) {
                    val deltaNanos = (frameTime - previousFrameTime).coerceIn(0L, 100_000_000L)
                    val advance = deltaNanos / 1_000_000_000f * frameRate.coerceIn(12, 60) * playbackSpeed
                    val nextPosition = (playbackPosition + advance) % frames.size.toFloat()
                    playbackPosition = nextPosition
                    val nextFrameIndex = nextPosition.toInt().coerceIn(0, frames.lastIndex)
                    if (nextFrameIndex != frameIndex) frameIndex = nextFrameIndex
                }
                previousFrameTime = frameTime
            }
        }
    }

    val visibleLayerIds = layers.filter { it.visible }.map { it.id }.toSet()
    val unlockedLayerIds = layers.filter { it.visible && !it.locked }.map { it.id }.toSet()
    val selectedLayer = layers.firstOrNull { it.id == selectedLayerId }
    val selectedImage = imagePreviews[currentFrame?.id].orEmpty().firstOrNull { it.id == selectedImageId && it.layerId in visibleLayerIds && it.layerId in unlockedLayerIds }
    val selectedObjectTrack = selectedImage?.animationObjectId?.let { id -> objectTracks.firstOrNull { it.id == id } }
    val selectedFrameHasKeyframe = currentFrame?.position?.let { it in selectedObjectTrack?.keyframePositions.orEmpty() } == true

    fun persistGlow(image: ProjectImage) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { repository.updateImageGlow(project.id, image) }
            } catch (e: Exception) {
                error = e.message ?: "Не удалось сохранить настройки свечения"
            }
        }
    }

    fun changeSelectedGlow(transform: (ProjectImage) -> ProjectImage, persist: Boolean = false) {
        val image = selectedImage ?: return
        val updated = transform(image)
        imagePreviews = imagePreviews.mapValues { (_, images) ->
            images.map { if (it.id == updated.id) updated else it }
        }
        if (persist) persistGlow(updated)
    }

    fun updateGlowMask(image: ProjectImage, newMask: String) {
        if (image.glowMask == newMask) return
        glowMaskUndo = glowMaskUndo + (image.id to (glowMaskUndo[image.id].orEmpty() + image.glowMask).takeLast(50))
        glowMaskRedo = glowMaskRedo - image.id
        val updated = image.copy(glowMask = newMask)
        imagePreviews = imagePreviews.mapValues { (_, images) ->
            images.map { if (it.id == updated.id) updated else it }
        }
        persistGlow(updated)
    }

    fun restoreGlowMask(image: ProjectImage, undo: Boolean) {
        val source = if (undo) glowMaskUndo else glowMaskRedo
        val target = if (undo) glowMaskRedo else glowMaskUndo
        val history = source[image.id].orEmpty()
        if (history.isEmpty()) return
        val replacement = history.last()
        val updated = image.copy(glowMask = replacement)
        val current = target[image.id].orEmpty() + image.glowMask
        if (undo) {
            glowMaskUndo = glowMaskUndo + (image.id to history.dropLast(1))
            glowMaskRedo = glowMaskRedo + (image.id to current.takeLast(50))
        } else {
            glowMaskRedo = glowMaskRedo + (image.id to history.dropLast(1))
            glowMaskUndo = glowMaskUndo + (image.id to current.takeLast(50))
        }
        imagePreviews = imagePreviews.mapValues { (_, images) ->
            images.map { if (it.id == updated.id) updated else it }
        }
        persistGlow(updated)
    }

    fun imageContains(image: ProjectImage, point: NormalizedPoint): Boolean {
        val attachment = image.rigAttachment ?: return ProjectImageTransform.contains(image, point)
        val width = canvasSize.width.toFloat()
        val height = canvasSize.height.toFloat()
        if (width <= 0f || height <= 0f) return false
        val pose = RigAttachmentTransform.evaluate(image, attachment, rigJoints, width, height)
            ?: return ProjectImageTransform.contains(image, point)
        val worldX = point.x * width - pose.translateX
        val worldY = point.y * height - pose.translateY
        val dx = worldX - pose.pivotX
        val dy = worldY - pose.pivotY
        val radians = Math.toRadians(-pose.rotationDegrees.toDouble())
        val localX = pose.pivotX + dx * kotlin.math.cos(radians).toFloat() - dy * kotlin.math.sin(radians).toFloat()
        val localY = pose.pivotY + dx * kotlin.math.sin(radians).toFloat() + dy * kotlin.math.cos(radians).toFloat()
        return ProjectImageTransform.contains(
            image.copy(rotation = 0f),
            NormalizedPoint(localX / width, localY / height)
        )
    }

    fun maskLocalPoint(image: ProjectImage, point: Offset): NormalizedPoint? {
        if (image.rigAttachment != null || canvasSize.width <= 0 || canvasSize.height <= 0) return null
        // Match the exact aspect-fit rectangle used when drawing the bitmap.
        // The stored object frame can contain letterboxed space that is not part
        // of the source image; mask coordinates must never include that space.
        val bitmap = decodedImages[image.id] ?: return null
        val bounds = fittedGlowMaskImageBounds(
            boxLeft = image.x * canvasSize.width,
            boxTop = image.y * canvasSize.height,
            boxWidth = image.width * canvasSize.width,
            boxHeight = image.height * canvasSize.height,
            sourceWidth = bitmap.width,
            sourceHeight = bitmap.height
        ) ?: return null
        return glowMaskPointFromCanvas(point.x, point.y, bounds, image.rotation)
    }

    fun changeSelectedImage(transform: (ProjectImage) -> ProjectImage) {
        val frameId = currentFrame?.id ?: return
        val current = imagePreviews[frameId].orEmpty().firstOrNull { it.id == selectedImageId } ?: return
        val updated = transform(current)
        imagePreviews = imagePreviews + (frameId to imagePreviews[frameId].orEmpty().map { if (it.id == updated.id) updated else it })
        // Animated objects are edited as a preview. The user explicitly saves
        // their pose with the Key button so an accidental drag cannot overwrite
        // the previous keyframe.
        if (updated.animationObjectId == null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { repository.updateImageTransform(project.id, updated) }
                } catch (e: Exception) {
                    error = e.message ?: "Не удалось сохранить положение объекта"
                    try {
                        val refreshed = withContext(Dispatchers.IO) { repository.getImages(project.id, frameId) }
                        imagePreviews = imagePreviews + (frameId to refreshed)
                    } catch (_: Exception) { }
                }
            }
        } else {
            keyframeNotice = "Положение изменено. Нажми «Ключ», чтобы сохранить его."
        }
    }
    val previousStrokes = frames.getOrNull(frameIndex - 1)?.let { framePreviews[it.id] }.orEmpty()
    val nextStrokes = frames.getOrNull(frameIndex + 1)?.let { framePreviews[it.id] }.orEmpty()
    // Playback renders from the in-memory cache; manual frame selection uses
    // the freshly loaded current-frame list.
    val visibleFrameStrokes = if (isPlaying) currentFrame?.let { framePreviews[it.id] }.orEmpty() else strokes
    val cameraFramePosition = if (isPlaying) playbackPosition else currentFrame?.position?.toFloat() ?: 0f
    val cameraTransform = if (isPlaying) com.cartoonstudio.data.CameraAnimation.evaluate(cameraKeyframes, cameraFramePosition)
        else com.cartoonstudio.data.CameraTransform(cameraCenterX, cameraCenterY, cameraZoom)
    val imageFrameIndex = if (isPlaying) playbackPosition.toInt().coerceIn(0, frames.lastIndex.coerceAtLeast(0)) else frameIndex
    val imageProgress = if (isPlaying) (playbackPosition - imageFrameIndex).coerceIn(0f, 1f) else 0f
    val imageFrame = frames.getOrNull(imageFrameIndex)
    val nextImageFrame = frames.getOrNull((imageFrameIndex + 1).coerceAtMost(frames.lastIndex))
    val baseImages = imageFrame?.let { imagePreviews[it.id] }.orEmpty()
    val nextAnimatedImages = nextImageFrame?.let { imagePreviews[it.id] }.orEmpty()
        .filter { it.animationObjectId != null }.associateBy { it.id }
    val visibleFrameImages = baseImages.map { image ->
        val next = if (isPlaying && image.animationObjectId != null) nextAnimatedImages[image.id] else null
        if (next == null) image else {
            val rotationDelta = ((next.rotation - image.rotation + 540f) % 360f) - 180f
            image.copy(
                x = image.x + (next.x - image.x) * imageProgress,
                y = image.y + (next.y - image.y) * imageProgress,
                width = image.width + (next.width - image.width) * imageProgress,
                height = image.height + (next.height - image.height) * imageProgress,
                rotation = image.rotation + rotationDelta * imageProgress,
                glowIntensity = image.glowIntensity +
                    (next.glowIntensity - image.glowIntensity) * imageProgress
            )
        }
    }

    Scaffold(
        containerColor = EditorBackground,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(project.name, maxLines = 1, fontSize = 17.sp)
                        Text("2D-редактор · ${project.format.width}×${project.format.height}", color = Color.LightGray, fontSize = 11.sp)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Назад") } },
                actions = {
                    TextButton(
                        enabled = !exportingVideo && !isPlaying && selectedSceneId != null && frames.isNotEmpty(),
                        onClick = {
                            val sceneId = selectedSceneId ?: return@TextButton
                            exportingVideo = true
                            exportProgress = 0 to frames.size
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        SceneVideoExporter(context).export(repository, project, sceneId) { progress ->
                                            scope.launch { exportProgress = progress.completedFrames to progress.totalFrames }
                                        }
                                    }
                                    android.widget.Toast.makeText(context, "MP4 сохранён в галерею", android.widget.Toast.LENGTH_LONG).show()
                                } catch (e: Exception) {
                                    error = e.message ?: "Не удалось создать MP4"
                                } finally {
                                    exportingVideo = false
                                    exportProgress = null
                                }
                            }
                        }
                    ) {
                        if (exportingVideo) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(exportProgress?.let { it.first.toString() + "/" + it.second } ?: "MP4")
                        } else {
                            Icon(Icons.Default.Movie, contentDescription = null)
                            Text("MP4")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = EditorBackground, titleContentColor = Color.White)
            )
        }
    ) { padding ->
        if (showRigging) {
            Box(Modifier.fillMaxSize().padding(padding)) {
                RiggingScreen(project, repository) { showRigging = false }
            }
        } else {
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("СЦЕНА", color = Color.LightGray, fontSize = 11.sp)
                Box {
                    TextButton(onClick = { showSceneMenu = true }, enabled = !isPlaying) {
                        Text(scenes.firstOrNull { it.id == selectedSceneId }?.name ?: "Сцена")
                        Icon(Icons.Default.ArrowDropDown, null)
                    }
                    DropdownMenu(expanded = showSceneMenu, onDismissRequest = { showSceneMenu = false }) {
                        scenes.forEach { scene ->
                            DropdownMenuItem(text = { Text(scene.name) }, onClick = {
                                showSceneMenu = false
                                if (selectedSceneId != scene.id) selectedSceneId = scene.id
                            })
                        }
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text("Переименовать сцену") }, enabled = scenes.isNotEmpty(), onClick = {
                            showSceneMenu = false
                            scenes.firstOrNull { it.id == selectedSceneId }?.let { renameSceneTarget = it; renameSceneValue = it.name }
                        })
                        DropdownMenuItem(text = { Text("Удалить сцену") }, enabled = scenes.size > 1, onClick = {
                            showSceneMenu = false
                            deleteSceneTarget = scenes.firstOrNull { it.id == selectedSceneId }
                        })
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { newSceneName = "Сцена ${scenes.size + 1}"; showCreateSceneDialog = true }, enabled = !isPlaying) {
                    Icon(Icons.Default.Add, null); Text("Новая")
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("ХОЛСТ", color = Color.LightGray, fontSize = 11.sp)
                Spacer(Modifier.width(6.dp))
                TextButton(
                    onClick = { imagePicker.launch("image/*") },
                    enabled = !isPlaying && selectedLayerId != null && selectedLayer?.locked == false && currentFrame != null
                ) {
                    Icon(Icons.Default.AddPhotoAlternate, contentDescription = null)
                    Text("Импорт")
                }
                TextButton(
                    onClick = { showCharacterPicker = true },
                    enabled = !isPlaying && currentFrame != null && libraryCharacters.isNotEmpty()
                ) {
                    Icon(Icons.Default.PersonAdd, contentDescription = null)
                    Text("Персонаж")
                }
                TextButton(
                    onClick = { objectMode = !objectMode; drawingPoints = emptyList(); selectedImageId = null },
                    enabled = !isPlaying
                ) {
                    Icon(if (objectMode) Icons.Default.Brush else Icons.Default.OpenWith, contentDescription = null)
                    Text(if (objectMode) "Рисовать" else "Объекты")
                }
                Spacer(Modifier.weight(1f))
                Text(if (objectMode) "Перемещение" else if (onionSkin) "Луковая кожа" else "Рисование",
                    color = if (objectMode || onionSkin) Color(0xFFB7AFFF) else Color.LightGray, fontSize = 11.sp)
            }
            Spacer(Modifier.height(8.dp))
            BoxWithConstraints(
                Modifier.fillMaxWidth()
                    .background(Color(0xFF242A38), RoundedCornerShape(12.dp)).padding(8.dp)
                    .pointerInput(glowMaskMode) {
                        if (glowMaskMode) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                do {
                                    val event = awaitPointerEvent()
                                    if (event.changes.count { it.pressed } >= 2) {
                                        val zoomChange = event.calculateZoom()
                                        val panChange = event.calculatePan()
                                        glowMaskZoom = (glowMaskZoom * zoomChange).coerceIn(1f, 6f)
                                        // Gesture handling lives on the fixed viewport, not the
                                        // transformed canvas, so panning remains possible at its edges.
                                        glowMaskPanX += panChange.x
                                        glowMaskPanY += panChange.y
                                        event.changes.forEach { change ->
                                            if (change.pressed) change.consume()
                                        }
                                    }
                                } while (event.changes.any { it.pressed })
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                val canvasRatio = project.format.width.toFloat() / project.format.height.toFloat()
                // Keep a small breathing margin around the canvas without
                // changing its aspect ratio or covering editor controls.
                val fittedCanvasHeight = minOf(maxHeight, maxWidth / canvasRatio) * 0.96f
                val fittedCanvasWidth = fittedCanvasHeight * canvasRatio
                Canvas(
                    Modifier.size(fittedCanvasWidth, fittedCanvasHeight)
                        .background(Color.White, RoundedCornerShape(3.dp))
                        .border(1.dp, Color(0xFF596174), RoundedCornerShape(3.dp))
                        .onSizeChanged { canvasSize = it }
                        .graphicsLayer {
                            val zoom = if (glowMaskMode) glowMaskZoom else cameraTransform.zoom
                            scaleX = zoom
                            scaleY = zoom
                            translationX = if (glowMaskMode) glowMaskPanX else (0.5f - cameraTransform.centerX) * canvasSize.width * zoom
                            translationY = if (glowMaskMode) glowMaskPanY else (0.5f - cameraTransform.centerY) * canvasSize.height * zoom
                            rotationZ = if (glowMaskMode) 0f else cameraTransform.rotation
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin.Center
                        }
                        .pointerInput(currentFrame?.id, objectMode, canvasSize, visibleLayerIds, unlockedLayerIds, rigJoints) {
                            if (objectMode && !isPlaying && !glowMaskMode) {
                                detectTapGestures { point ->
                                    val frameId = currentFrame?.id
                                    if (frameId != null && canvasSize.width > 0 && canvasSize.height > 0) {
                                        val normalized = NormalizedPoint(point.x / canvasSize.width, point.y / canvasSize.height)
                                        val hit = imagePreviews[frameId].orEmpty().asReversed().firstOrNull {
                                            it.layerId in unlockedLayerIds && imageContains(it, normalized)
                                        }
                                        selectedImageId = hit?.id
                                    }
                                }
                            }
                        }
                        .pointerInput(currentFrame?.id, selectedLayerId, brushColor, canvasSize, isPlaying, objectMode, glowMaskMode, glowContourMode, selectedImageId, selectedImage?.glowMask, glowMaskBrush, layers, rigJoints) {
                            if (!isPlaying) {
                                if (glowMaskMode && objectMode) {
                                    val maskTarget = selectedImage
                                    if (maskTarget != null && maskTarget.rigAttachment == null) {
                                        if (glowAutoSelectMode) {
                                            detectTapGestures { tap ->
                                                val local = maskLocalPoint(maskTarget, tap) ?: return@detectTapGestures
                                                if (!glowAutoSelectBusy) {
                                                    glowAutoSelectBusy = true
                                                    scope.launch {
                                                        val selectedMask = withContext(Dispatchers.Default) {
                                                            createColorSelectionMask(maskTarget.filePath, local)
                                                        }
                                                        if (selectedMask == null) {
                                                            error = "Не удалось выделить область. Попробуй нажать на более однородный участок или используй ручную кисть."
                                                        } else {
                                                            val newMask = listOf(maskTarget.glowMask, selectedMask)
                                                                .filter { it.isNotBlank() }.joinToString("|")
                                                            updateGlowMask(maskTarget, newMask)
                                                        }
                                                        glowAutoSelectBusy = false
                                                    }
                                                }
                                            }
                                        } else if (glowContourMode) {
                                            awaitEachGesture {
                                                val down = awaitFirstDown(requireUnconsumed = false)
                                                down.consume()
                                                glowContourDragPreview = null
                                                glowContourDragSegment = -1
                                                val start = down.position
                                                val startLocal = maskLocalPoint(maskTarget, start)
                                                val rawSegments = maskTarget.glowMask.split("|").toMutableList()
                                                var nearestSegment = -1
                                                var nearestVertex = -1
                                                var nearestDistance = Float.MAX_VALUE
                                                if (startLocal != null && canvasSize.width > 0 && canvasSize.height > 0) {
                                                    rawSegments.forEachIndexed { segmentIndex, raw ->
                                                        val contour = parseGlowMask(raw).firstOrNull { it.first == 0f } ?: return@forEachIndexed
                                                        contour.second.forEachIndexed { vertexIndex, vertex ->
                                                            val dx = (vertex.x - startLocal.x) * canvasSize.width
                                                            val dy = (vertex.y - startLocal.y) * canvasSize.height
                                                            val distance = kotlin.math.sqrt(dx * dx + dy * dy)
                                                            if (distance < nearestDistance) {
                                                                nearestDistance = distance
                                                                nearestSegment = segmentIndex
                                                                nearestVertex = vertexIndex
                                                            }
                                                        }
                                                    }
                                                }
                                                val hitRadius = minOf(canvasSize.width, canvasSize.height) * 0.065f
                                                if (nearestDistance > hitRadius) {
                                                    nearestSegment = -1
                                                    nearestVertex = -1
                                                }
                                                val originalContour = if (nearestSegment >= 0) {
                                                    parseGlowMask(rawSegments[nearestSegment]).firstOrNull { it.first == 0f }?.second.orEmpty()
                                                } else emptyList()
                                                val editedPoints = originalContour.toMutableList()
                                                if (nearestSegment >= 0) {
                                                    glowContourDragSegment = nearestSegment
                                                    glowContourDragPreview = originalContour
                                                }
                                                var draggingVertex = false
                                                var movedAwayFromTap = false
                                                do {
                                                    val event = awaitPointerEvent()
                                                    val change = event.changes.firstOrNull() ?: break
                                                    if (change.pressed) {
                                                        val dx = change.position.x - start.x
                                                        val dy = change.position.y - start.y
                                                        val moved = kotlin.math.sqrt(dx * dx + dy * dy)
                                                        if (nearestSegment >= 0 && moved > viewConfiguration.touchSlop) draggingVertex = true
                                                        if (nearestSegment < 0 && moved > viewConfiguration.touchSlop) movedAwayFromTap = true
                                                        if (draggingVertex) {
                                                            maskLocalPoint(maskTarget, change.position)?.let { point ->
                                                                if (nearestVertex in editedPoints.indices) {
                                                                    editedPoints[nearestVertex] = point
                                                                    glowContourDragPreview = editedPoints.toList()
                                                                }
                                                            }
                                                            change.consume()
                                                        }
                                                    }
                                                } while (event.changes.any { it.pressed })
                                                if (draggingVertex && nearestSegment in rawSegments.indices && editedPoints.size >= 3) {
                                                    rawSegments[nearestSegment] = "0@" + editedPoints.joinToString(";") {
                                                        it.x.toString() + "," + it.y.toString()
                                                    }
                                                    updateGlowMask(maskTarget, rawSegments.joinToString("|"))
                                                } else if (nearestSegment < 0 && !movedAwayFromTap) {
                                                    startLocal?.let { point -> glowMaskDraft = glowMaskDraft + point }
                                                }
                                                glowContourDragPreview = null
                                                glowContourDragSegment = -1
                                            }
                                        } else detectDragGestures(
                                            onDragStart = { start ->
                                                glowMaskDraft = listOfNotNull(maskLocalPoint(maskTarget, start))
                                            },
                                            onDrag = { change, _ ->
                                                maskLocalPoint(maskTarget, change.position)?.let { glowMaskDraft = glowMaskDraft + it }
                                                change.consume()
                                            },
                                            onDragEnd = {
                                                if (glowMaskDraft.size > 1) {
                                                    val stroke = glowMaskBrush.toString() + "@" +
                                                        glowMaskDraft.joinToString(";") { it.x.toString() + "," + it.y.toString() }
                                                    val newMask = listOf(maskTarget.glowMask, stroke).filter { it.isNotBlank() }.joinToString("|")
                                                    updateGlowMask(maskTarget, newMask)
                                                }
                                                glowMaskDraft = emptyList()
                                            },
                                            onDragCancel = { glowMaskDraft = emptyList() }
                                        )
                                    }
                                } else if (objectMode) {
                                    var activeImageId: String? = null
                                    var moved = false
                                    detectDragGestures(
                                        onDragStart = { start ->
                                            val frameId = currentFrame?.id
                                            if (frameId != null && canvasSize.width > 0 && canvasSize.height > 0) {
                                                val point = NormalizedPoint(start.x / canvasSize.width, start.y / canvasSize.height)
                                                val hit = imagePreviews[frameId].orEmpty().asReversed().firstOrNull {
                                                    it.layerId in unlockedLayerIds && imageContains(it, point)
                                                }
                                                activeImageId = hit?.id
                                                selectedImageId = hit?.id
                                                moved = false
                                            }
                                        },
                                        onDrag = { change, dragAmount ->
                                            val frameId = currentFrame?.id
                                            val id = activeImageId
                                            if (frameId != null && id != null && canvasSize.width > 0 && canvasSize.height > 0) {
                                                val deltaX = dragAmount.x / canvasSize.width
                                                val deltaY = dragAmount.y / canvasSize.height
                                                val updated = imagePreviews[frameId].orEmpty().map { image ->
                                                    if (image.id == id) ProjectImageTransform.move(image, deltaX, deltaY) else image
                                                }
                                                imagePreviews = imagePreviews + (frameId to updated)
                                                moved = true
                                                change.consume()
                                            }
                                        },
                                        onDragEnd = {
                                            val frameId = currentFrame?.id
                                            val id = activeImageId
                                            val image = if (frameId != null && id != null) imagePreviews[frameId].orEmpty().firstOrNull { it.id == id } else null
                                            if (moved && image != null && image.animationObjectId == null) {
                                                scope.launch {
                                                    try {
                                                        withContext(Dispatchers.IO) { repository.updateImageTransform(project.id, image) }
                                                    } catch (e: Exception) {
                                                        error = e.message ?: "Не удалось сохранить перемещение"
                                                    }
                                                }
                                            } else if (moved && image?.animationObjectId != null) {
                                                keyframeNotice = "Положение изменено. Нажми «Ключ», чтобы сохранить его."
                                            }
                                            activeImageId = null
                                        },
                                        onDragCancel = { activeImageId = null }
                                    )
                                } else {
                                    detectDragGestures(
                                        onDragStart = { start -> drawingPoints = listOf(start) },
                                        onDrag = { change, _ -> drawingPoints = drawingPoints + change.position; change.consume() },
                                        onDragEnd = {
                                            val layerId = selectedLayerId
                                            val frameId = currentFrame?.id
                                            val size = canvasSize
                                            if (layerId != null && layers.firstOrNull { it.id == layerId }?.locked == false && frameId != null && size.width > 0 && size.height > 0 && drawingPoints.size > 1) {
                                                val normalized = drawingPoints.map {
                                                    NormalizedPoint((it.x / size.width).coerceIn(0f, 1f), (it.y / size.height).coerceIn(0f, 1f))
                                                }
                                                val colorValue = brushColor.value.toLong()
                                                scope.launch {
                                                    try {
                                                        withContext(Dispatchers.IO) {
                                                            repository.addStroke(project.id, layerId, frameId, normalized, colorValue, 0.006f)
                                                        }
                                                        val refreshed = withContext(Dispatchers.IO) { repository.getStrokes(project.id, frameId) }
                                                        strokes = refreshed
                                                        redoStrokes = emptyList()
                                                        framePreviews = framePreviews + (frameId to refreshed)
                                                    } catch (e: Exception) { error = e.message ?: "Не удалось сохранить рисунок" }
                                                }
                                            }
                                            drawingPoints = emptyList()
                                        },
                                        onDragCancel = { drawingPoints = emptyList() }
                                    )
                                }
                            }
                        }
                ) {
                    if (onionSkin) {
                        drawStrokeSet(previousStrokes, visibleLayerIds, Color(0xFFE53935), 0.22f)
                        drawStrokeSet(nextStrokes, visibleLayerIds, Color(0xFF1565C0), 0.16f)
                    }
                    layers.filter { it.visible }.sortedBy { it.position }.forEach { layer ->
                        visibleFrameImages.filter { it.layerId == layer.id }.forEach imageLoop@{ image ->
                            val bitmap = decodedImages[image.id] ?: return@imageLoop
                            val boxLeft = image.x * size.width
                            val boxTop = image.y * size.height
                            val boxWidth = image.width * size.width
                            val boxHeight = image.height * size.height
                            // Always fit the source inside its stored frame without stretching it.
                            val sourceAspect = bitmap.width.toFloat() / bitmap.height.toFloat()
                            val width = minOf(boxWidth, boxHeight * sourceAspect)
                            val height = minOf(boxHeight, boxWidth / sourceAspect)
                            val left = boxLeft + (boxWidth - width) / 2f
                            val top = boxTop + (boxHeight - height) / 2f
                            val center = Offset(left + width / 2f, top + height / 2f)
                            val attachmentPose = image.rigAttachment?.let {
                                RigAttachmentTransform.evaluate(image, it, rigJoints, size.width, size.height)
                            }
                            val drawPart: DrawScope.() -> Unit = {
                                val glowBitmap = if (image.glowEnabled) glowPreviews[glowCacheKey(image)] else null
                                if (glowBitmap != null) {
                                    // Glow preview has 40% transparent padding on each side.
                                    // Use the display size, not the downsampled bitmap dimensions,
                                    // so the halo stays correctly sized for large source images too.
                                    val padX = width * 0.55f
                                    val padY = height * 0.55f
                                    drawImage(
                                        image = glowBitmap,
                                        dstOffset = IntOffset((left - padX).toInt(), (top - padY).toInt()),
                                        dstSize = IntSize((width + padX * 2f).toInt().coerceAtLeast(1),
                                            (height + padY * 2f).toInt().coerceAtLeast(1)),
                                        alpha = image.glowIntensity.coerceIn(0f, 1f)
                                    )
                                }
                                drawImage(
                                    image = bitmap,
                                    dstOffset = IntOffset(left.toInt(), top.toInt()),
                                    dstSize = IntSize(width.toInt().coerceAtLeast(1), height.toInt().coerceAtLeast(1)),
                                    alpha = image.opacity.coerceIn(0f, 1f)
                                )
                                // Draw the selected-area core and halo above opaque source pixels.
                                val maskOverlay = if (image.glowEnabled) glowMaskOverlays[glowCacheKey(image)] else null
                                if (maskOverlay != null) {
                                    val padX = width * 0.55f
                                    val padY = height * 0.55f
                                    drawImage(
                                        image = maskOverlay,
                                        dstOffset = IntOffset((left - padX).toInt(), (top - padY).toInt()),
                                        dstSize = IntSize((width + padX * 2f).toInt().coerceAtLeast(1),
                                            (height + padY * 2f).toInt().coerceAtLeast(1)),
                                        alpha = image.glowIntensity.coerceIn(0f, 1f)
                                    )
                                }
                                if (image.id == selectedImageId && objectMode && glowMaskMode) {
                                    parseGlowMask(image.glowMask).forEach { (brushFraction, points) ->
                                        val maskPath = Path()
                                        points.forEachIndexed { index, point ->
                                            val px = left + point.x * width
                                            val py = top + point.y * height
                                            if (index == 0) maskPath.moveTo(px, py) else maskPath.lineTo(px, py)
                                        }
                                        if (brushFraction == 0f) maskPath.close()
                                        drawPath(maskPath, Color(0xFFFF4081).copy(alpha = 0.72f),
                                            style = Stroke(width = (minOf(width, height) * brushFraction).coerceAtLeast(2f), cap = StrokeCap.Round))
                                    }
                                    if (glowContourMode) {
                                        parseGlowMask(image.glowMask).forEachIndexed { segmentIndex, segment ->
                                            if (segment.first == 0f) {
                                                val contourPoints = if (glowContourDragSegment == segmentIndex) {
                                                    glowContourDragPreview ?: segment.second
                                                } else segment.second
                                                val contourPath = Path()
                                                contourPoints.forEachIndexed { index, point ->
                                                    val vertex = Offset(left + point.x * width, top + point.y * height)
                                                    if (index == 0) contourPath.moveTo(vertex.x, vertex.y) else contourPath.lineTo(vertex.x, vertex.y)
                                                }
                                                contourPath.close()
                                                drawPath(contourPath, Color(0xFFFF4081).copy(alpha = 0.9f),
                                                    style = Stroke(width = 3.dp.toPx()))
                                                contourPoints.forEachIndexed { vertexIndex, point ->
                                                    val center = Offset(left + point.x * width, top + point.y * height)
                                                    val isMoving = glowContourDragSegment == segmentIndex &&
                                                        glowContourDragPreview != null &&
                                                        glowContourDragPreview?.getOrNull(vertexIndex) != segment.second.getOrNull(vertexIndex)
                                                    if (isMoving) {
                                                        drawCircle(Color(0xFF00E5FF).copy(alpha = 0.25f), radius = 22.dp.toPx(), center = center)
                                                        drawCircle(Color.White, radius = 11.dp.toPx(), center = center)
                                                        drawCircle(Color(0xFF00B8D4), radius = 7.dp.toPx(), center = center)
                                                        drawCircle(Color(0xFF102027), radius = 3.dp.toPx(), center = center)
                                                    } else {
                                                        drawCircle(Color.White, radius = 9.dp.toPx(), center = center)
                                                        drawCircle(Color(0xFFFF4081), radius = 5.dp.toPx(), center = center)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    if (glowMaskDraft.size > 1) {
                                        val draftPath = Path()
                                        glowMaskDraft.forEachIndexed { index, point ->
                                            val px = left + point.x * width
                                            val py = top + point.y * height
                                            if (index == 0) draftPath.moveTo(px, py) else draftPath.lineTo(px, py)
                                        }
                                        if (glowContourMode && glowMaskDraft.size >= 3) draftPath.close()
                                        drawPath(draftPath, Color(0xFFFF4081),
                                            style = Stroke(width = (minOf(width, height) * if (glowContourMode) 0.006f else glowMaskBrush).coerceAtLeast(2f), cap = StrokeCap.Round))
                                    }
                                }
                                if (image.id == selectedImageId && objectMode) {
                                    drawRect(
                                        color = Color(0xFF6D5AE6),
                                        topLeft = Offset(left, top),
                                        size = Size(width, height),
                                        style = Stroke(width = 3.dp.toPx())
                                    )
                                }
                            }
                            if (attachmentPose != null) {
                                translate(attachmentPose.translateX, attachmentPose.translateY) {
                                    rotate(
                                        degrees = attachmentPose.rotationDegrees,
                                        pivot = Offset(attachmentPose.pivotX, attachmentPose.pivotY),
                                        block = drawPart
                                    )
                                }
                            } else {
                                rotate(degrees = image.rotation, pivot = center, block = drawPart)
                            }
                        }
                        drawStrokeSet(visibleFrameStrokes, setOf(layer.id))
                    }
                    if (drawingPoints.size > 1) {
                        val path = Path()
                        drawingPoints.forEachIndexed { index, point ->
                            if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
                        }
                        drawPath(path, brushColor, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round))
                    }
                }
            }
            if (!showRigging) {
                Column(
                    Modifier.fillMaxWidth().background(EditorPanel, RoundedCornerShape(10.dp)).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("КАМЕРА", color = Color(0xFFB7AFFF), fontSize = 11.sp)
                        Spacer(Modifier.weight(1f))
                        Text("Ключи: ${cameraKeyframes.size}", color = Color.LightGray, fontSize = 10.sp)
                        TextButton(
                            onClick = {
                                val sceneId = selectedSceneId
                                val frame = currentFrame
                                if (sceneId == null || frame == null) return@TextButton
                                val key = com.cartoonstudio.data.CameraKeyframe(
                                    id = UUID.randomUUID().toString(), projectId = project.id, sceneId = sceneId,
                                    framePosition = frame.position, centerX = cameraCenterX, centerY = cameraCenterY,
                                    zoom = cameraZoom, rotation = 0f
                                )
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) { repository.saveCameraKeyframe(key) }
                                        cameraKeyframes = withContext(Dispatchers.IO) { repository.getCameraKeyframes(project.id, sceneId) }
                                        keyframeNotice = "Положение камеры сохранено"
                                    } catch (e: Exception) { error = e.message ?: "Не удалось сохранить камеру" }
                                }
                            },
                            enabled = currentFrame != null && !isPlaying
                        ) { Text("＋ Ключ камеры") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Влево / вправо", color = Color.LightGray, fontSize = 10.sp, modifier = Modifier.width(105.dp))
                        Slider(cameraCenterX, { cameraCenterX = it }, valueRange = 0f..1f, enabled = !isPlaying, modifier = Modifier.weight(1f))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Вверх / вниз", color = Color.LightGray, fontSize = 10.sp, modifier = Modifier.width(105.dp))
                        Slider(cameraCenterY, { cameraCenterY = it }, valueRange = 0f..1f, enabled = !isPlaying, modifier = Modifier.weight(1f))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Крупность", color = Color.LightGray, fontSize = 10.sp, modifier = Modifier.width(105.dp))
                        Slider(cameraZoom, { cameraZoom = it }, valueRange = 1f..4f, enabled = !isPlaying, modifier = Modifier.weight(1f))
                        Text(String.format(java.util.Locale.US, "%.1f×", cameraZoom), color = Color.White, fontSize = 10.sp)
                    }
                    Text("Поставь камеру в нужное положение на кадре и сохрани ключ. Между ключами движение плавное.",
                        color = Color(0xFF9CA5B8), fontSize = 10.sp)
                }
            }
            if (objectMode && selectedImage != null) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("ОБЪЕКТ", color = Color.LightGray, fontSize = 10.sp)
                    if (selectedImage.animationObjectId == null) {
                        TextButton(onClick = {
                            val frameId = currentFrame?.id ?: return@TextButton
                            val image = selectedImage
                            scope.launch {
                                try {
                                    val animated = withContext(Dispatchers.IO) {
                                        repository.createAnimatedObject(project.id, image.id, frameId)
                                    }
                                    reload()
                                    selectedImageId = animated.id
                                } catch (e: Exception) {
                                    error = e.message ?: "Не удалось включить анимацию объекта"
                                }
                            }
                        }) { Text("Анимировать") }
                    } else {
                        TextButton(onClick = {
                            val image = selectedImage
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { repository.setImageKeyframe(project.id, image) }
                                    keyframeNotice = "Ключ сохранён · кадр ${(currentFrame?.position ?: 0) + 1}"
                                    reload()
                                } catch (e: Exception) {
                                    error = e.message ?: "Не удалось сохранить ключевой кадр"
                                }
                            }
                        }) { Text("Сохранить ключ") }
                        if (selectedFrameHasKeyframe) {
                            TextButton(onClick = { keyframeDialogAction = "copy" }, enabled = !isPlaying) {
                                Text("Копировать")
                            }
                            TextButton(
                                onClick = { keyframeDialogAction = "move" },
                                enabled = !isPlaying && (selectedObjectTrack?.keyframePositions?.size ?: 0) > 1
                            ) { Text("Перенести") }
                            TextButton(
                                onClick = { confirmDeleteKeyframe = true },
                                enabled = !isPlaying && (selectedObjectTrack?.keyframePositions?.size ?: 0) > 1
                            ) { Text("Удалить ключ", color = Color(0xFFFF8A80)) }
                        }
                    }
                    if (keyframeNotice != null) Text(keyframeNotice!!, color = Color(0xFFB7AFFF), fontSize = 10.sp, maxLines = 1)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { changeSelectedImage { ProjectImageTransform.scale(it, 0.9f) } }) { Text("− Размер") }
                    TextButton(onClick = { changeSelectedImage { ProjectImageTransform.scale(it, 1.1f) } }) { Text("+ Размер") }
                    IconButton(onClick = { changeSelectedImage { ProjectImageTransform.rotate(it, -15f) } }) {
                        Icon(Icons.Default.RotateLeft, "Повернуть влево", tint = Color.LightGray)
                    }
                    IconButton(onClick = { changeSelectedImage { ProjectImageTransform.rotate(it, 15f) } }) {
                        Icon(Icons.Default.RotateRight, "Повернуть вправо", tint = Color.LightGray)
                    }
                    IconButton(onClick = {
                        val frameId = currentFrame?.id
                        val image = selectedImage
                        if (frameId != null) scope.launch {
                            try {
                                withContext(Dispatchers.IO) { repository.deleteImage(project.id, image.id) }
                                imagePreviews = if (image.animationObjectId != null) {
                                    imagePreviews.mapValues { (_, images) -> images.filterNot { it.id == image.id } }
                                } else {
                                    imagePreviews + (frameId to imagePreviews[frameId].orEmpty().filterNot { it.id == image.id })
                                }
                                selectedImageId = null
                            } catch (e: Exception) { error = e.message ?: "Не удалось удалить объект" }
                        }
                    }) { Icon(Icons.Default.Delete, "Удалить объект", tint = Color(0xFFFF8A80)) }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Прозрачность", color = Color.LightGray, fontSize = 12.sp)
                    Slider(
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        value = selectedImage.opacity.coerceIn(0f, 1f),
                        onValueChange = { opacity ->
                            val frameId = currentFrame?.id
                            if (frameId != null) imagePreviews = imagePreviews + (frameId to imagePreviews[frameId].orEmpty().map {
                                if (it.id == selectedImage.id) it.copy(opacity = opacity) else it
                            })
                        },
                        onValueChangeFinished = {
                            val frameId = currentFrame?.id
                            val updated = imagePreviews[frameId].orEmpty().firstOrNull { it.id == selectedImage.id }
                            if (updated != null) {
                                if (updated.animationObjectId == null) {
                                    scope.launch {
                                        try { withContext(Dispatchers.IO) { repository.updateImageTransform(project.id, updated) } }
                                        catch (e: Exception) { error = e.message ?: "Не удалось сохранить прозрачность" }
                                    }
                                } else keyframeNotice = "Прозрачность изменена. Нажми «Сохранить ключ»."
                            }
                        }
                    )
                    Text("${(selectedImage.opacity * 100).toInt()}%", color = Color.White, fontSize = 12.sp)
                }
                Column(
                    Modifier.fillMaxWidth().background(EditorPanel, RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("СВЕЧЕНИЕ", color = Color.White, fontSize = 11.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            changeSelectedGlow({ it.copy(glowEnabled = !it.glowEnabled) }, persist = true)
                        }) {
                            Text(if (selectedImage.glowEnabled) "Включено" else "Выключено")
                        }
                    }
                    if (selectedImage.glowEnabled) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Область свечения · необязательно", color = Color.LightGray, fontSize = 11.sp, modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                if (selectedImage.rigAttachment != null) {
                                    error = "Маска для частей, привязанных к скелету, пока недоступна"
                                } else {
                                    objectMode = true
                                    glowMaskMode = !glowMaskMode
                                    glowMaskDraft = emptyList()
                                    glowMaskZoom = 1f
                                    glowMaskPanX = 0f; glowMaskPanY = 0f
                                }
                            }) { Text(if (glowMaskMode) "Готово" else "Выделить вручную") }
                            TextButton(onClick = { restoreGlowMask(selectedImage, undo = true) },
                                enabled = glowMaskUndo[selectedImage.id].orEmpty().isNotEmpty()) { Text("Отменить") }
                            TextButton(onClick = { restoreGlowMask(selectedImage, undo = false) },
                                enabled = glowMaskRedo[selectedImage.id].orEmpty().isNotEmpty()) { Text("Повторить") }
                            TextButton(onClick = {
                                updateGlowMask(selectedImage, "")
                                glowMaskDraft = emptyList()
                            }, enabled = selectedImage.glowMask.isNotBlank()) { Text("Очистить всё") }
                        }
                        if (glowMaskMode) {
                            Text(if (glowAutoSelectMode) "Нажми на участок изображения — приложение выделит связанную область похожего цвета." else if (glowContourMode) "Отмечай касаниями углы стекла, затем нажми «Замкнуть контур». Для точности увеличь изображение." else "Кистью выделяй область свечения. Двумя пальцами увеличивай и перемещай изображение.",
                                color = Color(0xFFFFB4D2), fontSize = 10.sp)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { glowAutoSelectMode = !glowAutoSelectMode; glowContourMode = false; glowMaskDraft = emptyList() }) {
                                    Text(if (glowAutoSelectMode) "Ручная кисть" else "Выделить касанием")
                                }
                                TextButton(onClick = { glowContourMode = !glowContourMode; glowAutoSelectMode = false; glowMaskDraft = emptyList() }) {
                                    Text(if (glowContourMode) "Кисть" else "Контур")
                                }
                                if (glowContourMode) {
                                    TextButton(onClick = {
                                        val target = selectedImage
                                        if (target != null && glowMaskDraft.size >= 3) {
                                            val polygon = "0@" + glowMaskDraft.joinToString(";") { it.x.toString() + "," + it.y.toString() }
                                            val newMask = listOf(target.glowMask, polygon).filter { it.isNotBlank() }.joinToString("|")
                                            updateGlowMask(target, newMask)
                                            glowMaskDraft = emptyList()
                                        } else error = "Для контура нужно отметить минимум три точки"
                                    }, enabled = glowMaskDraft.size >= 3) { Text("Замкнуть (${glowMaskDraft.size})") }
                                    TextButton(onClick = { glowMaskDraft = glowMaskDraft.dropLast(1) }, enabled = glowMaskDraft.isNotEmpty()) { Text("Отменить точку") }
                                }
                                if (glowAutoSelectBusy) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Text("Выделяю…", color = Color.LightGray, fontSize = 10.sp)
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Масштаб", color = Color.LightGray, fontSize = 11.sp)
                                Slider(
                                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                                    value = glowMaskZoom,
                                    valueRange = 1f..6f,
                                    onValueChange = { glowMaskZoom = it }
                                )
                                Text("${glowMaskZoom.toInt()}×", color = Color.White, fontSize = 11.sp)
                                TextButton(onClick = { glowMaskZoom = 1f; glowMaskPanX = 0f; glowMaskPanY = 0f }) { Text("Сброс") }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Кисть", color = Color.LightGray, fontSize = 11.sp)
                                Slider(
                                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                                    value = glowMaskBrush,
                                    valueRange = 0.02f..0.18f,
                                    onValueChange = { glowMaskBrush = it }
                                )
                                Text((glowMaskBrush * 100).toInt().toString() + "%", color = Color.White, fontSize = 11.sp)
                            }
                        }
                        Text("Цвет", color = Color.LightGray, fontSize = 11.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            listOf(0xFFFFC857L, 0xFFFFFFFFL, 0xFF80DEEA, 0xFFFF80AB, 0xFF90CAF9, 0xFFFF7043L).forEach { color ->
                                Box(
                                    Modifier.size(26.dp)
                                        .background(Color(color.toInt()), RoundedCornerShape(50))
                                        .border(
                                            if (selectedImage.glowColor == color) 2.dp else 1.dp,
                                            if (selectedImage.glowColor == color) Color.White else Color.Gray,
                                            RoundedCornerShape(50)
                                        )
                                        .pointerInput(selectedImage.id, color) {
                                            detectTapGestures { changeSelectedGlow({ it.copy(glowColor = color) }, persist = true) }
                                        }
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Мягкость", color = Color.LightGray, fontSize = 11.sp)
                            Slider(
                                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                                value = selectedImage.glowRadius.coerceIn(0.02f, 0.18f),
                                valueRange = 0.02f..0.18f,
                                onValueChange = { radius -> changeSelectedGlow({ it.copy(glowRadius = radius) }) },
                                onValueChangeFinished = {
                                    imagePreviews.values.flatten().firstOrNull { it.id == selectedImage.id }?.let(::persistGlow)
                                }
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Яркость", color = Color.LightGray, fontSize = 11.sp)
                            Slider(
                                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                                value = selectedImage.glowIntensity.coerceIn(0f, 1f),
                                onValueChange = { intensity -> changeSelectedGlow({ it.copy(glowIntensity = intensity) }) },
                                onValueChangeFinished = {
                                    val updated = imagePreviews.values.flatten().firstOrNull { it.id == selectedImage.id }
                                    if (updated != null) {
                                        if (updated.animationObjectId == null) persistGlow(updated)
                                        else keyframeNotice = "Яркость свечения изменена. Нажми «Сохранить ключ» для анимации."
                                    }
                                }
                            )
                            Text("${(selectedImage.glowIntensity * 100).toInt()}%", color = Color.White, fontSize = 11.sp)
                        }
                    }
                }
            }
            if (showRigBindingDialog && selectedImage != null) {
                val pivot = when (rigPivotPreset) {
                    "center" -> 0.5f to 0.5f
                    "bottom" -> 0.5f to 1f
                    "left" -> 0f to 0.5f
                    "right" -> 1f to 0.5f
                    else -> 0.5f to 0f
                }
                AlertDialog(
                    onDismissRequest = { showRigBindingDialog = false; showRigJointMenu = false },
                    title = { Text("Привязать часть персонажа") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("К какому суставу прикрепить изображение?")
                            Box {
                                TextButton(onClick = { showRigJointMenu = true }) {
                                    Text(rigJoints.firstOrNull { it.id == rigBindingJointId }?.name ?: "Выбрать сустав")
                                }
                                DropdownMenu(
                                    expanded = showRigJointMenu,
                                    onDismissRequest = { showRigJointMenu = false }
                                ) {
                                    rigJoints.forEach { joint ->
                                        DropdownMenuItem(
                                            text = { Text(joint.name) },
                                            onClick = { rigBindingJointId = joint.id; showRigJointMenu = false }
                                        )
                                    }
                                }
                            }
                            Text("Точка крепления на изображении")
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                listOf("top" to "Верх", "center" to "Центр", "bottom" to "Низ", "left" to "Лево", "right" to "Право").forEach { (key, label) ->
                                    TextButton(onClick = { rigPivotPreset = key }) {
                                        Text(if (rigPivotPreset == key) "● $label" else label)
                                    }
                                }
                            }
                            Text(
                                "Например: верх плеча, верх бедра, низ шеи. Для каждой части используй отдельное изображение с прозрачным фоном.",
                                color = Color.LightGray,
                                fontSize = 11.sp
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(
                            enabled = rigJoints.any { it.id == rigBindingJointId },
                            onClick = {
                                val image = selectedImage
                                val frameId = currentFrame?.id
                                val joint = rigJoints.firstOrNull { it.id == rigBindingJointId }
                                if (image != null && frameId != null && joint != null) {
                                    showRigBindingDialog = false
                                    scope.launch {
                                        try {
                                            val objectId = image.animationObjectId ?: withContext(Dispatchers.IO) {
                                                repository.createAnimatedObject(project.id, image.id, frameId).id
                                            }
                                            val restAngle = RigAttachmentTransform.boneAngle(
                                                joint.id, rigJoints,
                                                project.format.width.toFloat(), project.format.height.toFloat()
                                            )
                                            withContext(Dispatchers.IO) {
                                                repository.bindImageToJoint(
                                                    project.id, objectId, joint.id, pivot.first, pivot.second, restAngle
                                                )
                                            }
                                            reload()
                                            selectedImageId = objectId
                                            keyframeNotice = "Изображение привязано к суставу " + joint.name
                                        } catch (e: Exception) {
                                            error = e.message ?: "Не удалось привязать изображение"
                                        }
                                    }
                                }
                            }
                        ) { Text("Привязать") }
                    },
                    dismissButton = {
                        TextButton(onClick = { showRigBindingDialog = false; showRigJointMenu = false }) {
                            Text("Отмена")
                        }
                    }
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("КАДРЫ", color = Color.LightGray, fontSize = 11.sp)
                if (selectedImage?.animationObjectId != null) {
                    TextButton(onClick = {
                        val frame = currentFrame ?: return@TextButton
                        scope.launch {
                            try {
                                val last = withContext(Dispatchers.IO) {
                                    repository.addFramesAfter(project.id, frame.id, 24)
                                }
                                reload()
                                frameIndex = frames.indexOfFirst { it.id == last.id }.coerceAtLeast(0)
                                keyframeNotice = "Добавлены 24 промежуточных кадра"
                            } catch (e: Exception) {
                                error = e.message ?: "Не удалось добавить интервал"
                            }
                        }
                    }, enabled = !isPlaying) { Text("Интервал +24") }
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { onionSkin = !onionSkin }, enabled = !isPlaying) {
                    Icon(Icons.Default.Layers, "Луковая кожа", tint = if (onionSkin) Color(0xFFB7AFFF) else Color.LightGray)
                }
                IconButton(onClick = { isPlaying = !isPlaying }, enabled = frames.size > 1) {
                    Icon(if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                        if (isPlaying) "Остановить" else "Воспроизвести", tint = Color(0xFFB7AFFF))
                }
                IconButton(onClick = {
                    val frame = currentFrame ?: return@IconButton
                    scope.launch {
                        try {
                            val added = withContext(Dispatchers.IO) { repository.addFrame(project.id, frame.id, selectedSceneId) }
                            reload()
                            frameIndex = frames.indexOfFirst { it.id == added.id }.coerceAtLeast(0)
                        } catch (e: Exception) { error = e.message ?: "Не удалось дублировать кадр" }
                    }
                }, enabled = currentFrame != null && !isPlaying) {
                    Icon(Icons.Default.ContentCopy, "Дублировать кадр", tint = Color.LightGray)
                }
                IconButton(onClick = {
                    val frame = currentFrame ?: return@IconButton
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { repository.deleteFrame(project.id, frame.id) }
                            reload()
                        } catch (e: Exception) { error = e.message ?: "Не удалось удалить кадр" }
                    }
                }, enabled = frames.size > 1 && !isPlaying) {
                    Icon(Icons.Default.Delete, "Удалить кадр", tint = Color(0xFFFF8A80))
                }
                TextButton(onClick = {
                    scope.launch {
                        try {
                            val added = withContext(Dispatchers.IO) { repository.addFrame(project.id, sceneId = selectedSceneId) }
                            reload()
                            frameIndex = frames.indexOfFirst { it.id == added.id }.coerceAtLeast(0)
                        } catch (e: Exception) { error = e.message ?: "Не удалось добавить кадр" }
                    }
                }, enabled = !isPlaying) { Icon(Icons.Default.Add, null); Text("Кадр") }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                frames.forEachIndexed { index, frame ->
                    Surface(
                        onClick = { isPlaying = false; frameIndex = index },
                        color = if (index == frameIndex) Color(0xFF393354) else EditorPanel,
                        shape = RoundedCornerShape(8.dp),
                        border = if (index == frameIndex) androidx.compose.foundation.BorderStroke(2.dp, Color(0xFFB7AFFF)) else null
                    ) {
                        Column(Modifier.padding(5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Canvas(Modifier.size(width = 58.dp, height = 38.dp).background(Color.White, RoundedCornerShape(3.dp))) {
                                drawStrokeSet(framePreviews[frame.id].orEmpty(), visibleLayerIds)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text((index + 1).toString(), color = Color.White, fontSize = 10.sp)
                                if (frame.id in keyframeFrameIds) Text("◆", color = Color(0xFFFFC857), fontSize = 9.sp)
                            }
                        }
                    }
                }
            }
            if (objectTracks.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("ДОРОЖКИ ОБЪЕКТОВ", color = Color.LightGray, fontSize = 11.sp)
                Text("У каждого объекта своя линия ключевых кадров. Нажми на объект или ромб, чтобы перейти к его позе.",
                    color = Color(0xFF9CA5B8), fontSize = 10.sp)
                objectTracks.forEachIndexed { trackIndex, track ->
                    Column(
                        Modifier.fillMaxWidth().background(
                            if (selectedImageId == track.id) Color(0xFF34304F) else EditorPanel,
                            RoundedCornerShape(8.dp)
                        ).padding(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        TextButton(
                            onClick = { objectMode = true; selectedImageId = track.id },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                        ) {
                            Text("Объект ${trackIndex + 1} · ${track.filePath.substringAfterLast('/')}",
                                color = if (selectedImageId == track.id) Color(0xFFB7AFFF) else Color.White,
                                fontSize = 11.sp, maxLines = 1)
                        }
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            frames.forEachIndexed { index, frame ->
                                Surface(
                                    onClick = {
                                        isPlaying = false
                                        frameIndex = index
                                        objectMode = true
                                        selectedImageId = track.id
                                    },
                                    modifier = Modifier.size(width = 23.dp, height = 22.dp),
                                    color = if (index == frameIndex && selectedImageId == track.id)
                                        Color(0xFF554B83) else Color(0xFF252C3A),
                                    shape = RoundedCornerShape(4.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            if (index in track.keyframePositions) "◆" else "·",
                                            color = if (index in track.keyframePositions) Color(0xFFFFC857) else Color(0xFF596174),
                                            fontSize = if (index in track.keyframePositions) 11.sp else 13.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("ПОРЯДОК", color = Color.LightGray, fontSize = 10.sp)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = {
                    val frame = currentFrame ?: return@IconButton
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { repository.moveFrame(project.id, frame.id, -1) }
                            reload()
                            frameIndex = (frameIndex - 1).coerceAtLeast(0)
                        } catch (e: Exception) { error = e.message ?: "Не удалось переместить кадр" }
                    }
                }, enabled = frameIndex > 0 && !isPlaying, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.KeyboardArrowUp, "Переместить кадр раньше", tint = Color.LightGray)
                }
                IconButton(onClick = {
                    val frame = currentFrame ?: return@IconButton
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { repository.moveFrame(project.id, frame.id, 1) }
                            reload()
                            frameIndex = (frameIndex + 1).coerceAtMost(frames.lastIndex)
                        } catch (e: Exception) { error = e.message ?: "Не удалось переместить кадр" }
                    }
                }, enabled = frameIndex < frames.lastIndex && !isPlaying, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.KeyboardArrowDown, "Переместить кадр позже", tint = Color.LightGray)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("ЧАСТОТА", color = Color.LightGray, fontSize = 10.sp)
                Spacer(Modifier.width(8.dp))
                Text("$frameRate FPS", color = Color(0xFFB7AFFF), fontSize = 11.sp)
                Slider(
                    value = frameRate.toFloat(),
                    onValueChange = { frameRate = it.toInt().coerceIn(12, 60) },
                    onValueChangeFinished = {
                        scope.launch {
                            try { withContext(Dispatchers.IO) { repository.updateFrameRate(project.id, frameRate) } }
                            catch (e: Exception) { error = e.message ?: "Не удалось сохранить скорость" }
                        }
                    },
                    valueRange = 12f..60f,
                    steps = 47,
                    enabled = !isPlaying,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("ТЕМП", color = Color.LightGray, fontSize = 10.sp)
                Spacer(Modifier.width(8.dp))
                Text("${String.format(java.util.Locale.US, "%.2f", playbackSpeed)}×", color = Color(0xFFB7AFFF), fontSize = 11.sp)
                Slider(
                    value = playbackSpeed,
                    onValueChange = { playbackSpeed = it.coerceIn(0.25f, 2f) },
                    valueRange = 0.25f..2f,
                    steps = 6,
                    enabled = !isPlaying,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("КИСТЬ", color = Color.LightGray, fontSize = 11.sp)
                Spacer(Modifier.width(10.dp))
                BrushColors.forEach { color ->
                    val selected = brushColor == color
                    IconButton(onClick = { brushColor = color }, modifier = Modifier.size(34.dp)) {
                        Box(Modifier.size(if (selected) 23.dp else 19.dp).background(color, RoundedCornerShape(50))
                            .then(if (selected) Modifier.border(2.dp, Color.White, RoundedCornerShape(50)) else Modifier))
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("ДЕЙСТВИЯ", color = Color.LightGray, fontSize = 11.sp)
                Spacer(Modifier.weight(1f))
                IconButton(
                    onClick = {
                        val stroke = strokes.lastOrNull() ?: return@IconButton
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { repository.deleteStroke(project.id, stroke.id) }
                                val refreshed = withContext(Dispatchers.IO) {
                                    repository.getStrokes(project.id, stroke.frameId)
                                }
                                strokes = refreshed
                                framePreviews = framePreviews + (stroke.frameId to refreshed)
                                redoStrokes = redoStrokes + stroke
                            } catch (e: Exception) {
                                error = e.message ?: "Не удалось отменить действие"
                            }
                        }
                    },
                    enabled = strokes.isNotEmpty() && !isPlaying
                ) { Icon(Icons.Default.Undo, "Отменить", tint = Color.LightGray) }
                IconButton(
                    onClick = {
                        val stroke = redoStrokes.lastOrNull() ?: return@IconButton
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { repository.restoreStroke(project.id, stroke) }
                                val refreshed = withContext(Dispatchers.IO) {
                                    repository.getStrokes(project.id, stroke.frameId)
                                }
                                strokes = refreshed
                                framePreviews = framePreviews + (stroke.frameId to refreshed)
                                redoStrokes = redoStrokes.dropLast(1)
                            } catch (e: Exception) {
                                error = e.message ?: "Не удалось повторить действие"
                            }
                        }
                    },
                    enabled = redoStrokes.isNotEmpty() && !isPlaying
                ) { Icon(Icons.Default.Redo, "Повторить", tint = Color.LightGray) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("СЛОИ", color = Color.LightGray, fontSize = 11.sp)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    scope.launch {
                        try {
                            val layer = withContext(Dispatchers.IO) { repository.addLayer(project.id) }
                            reload()
                            selectedLayerId = layer.id
                        } catch (e: Exception) { error = e.message ?: "Не удалось добавить слой" }
                    }
                }) { Icon(Icons.Default.Add, null); Text("Добавить слой") }
            }
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                layers.reversed().forEach { layer ->
                    Row(
                        Modifier.fillMaxWidth().background(
                            if (layer.id == selectedLayerId) Color(0xFF34304F) else EditorPanel,
                            RoundedCornerShape(10.dp)
                        ).padding(horizontal = 8.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { selectedLayerId = layer.id }, modifier = Modifier.size(36.dp)) {
                            Icon(if (layer.id == selectedLayerId) Icons.Default.RadioButtonChecked else Icons.Default.Layers,
                                "Выбрать слой", tint = if (layer.id == selectedLayerId) Color(0xFFB7AFFF) else Color.LightGray)
                        }
                        Text(layer.name, color = Color.White, modifier = Modifier.weight(1f), fontSize = 13.sp)
                        IconButton(onClick = {
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { repository.setLayerVisibility(layer.id, !layer.visible) }
                                    reload()
                                } catch (e: Exception) { error = e.message }
                            }
                        }, modifier = Modifier.size(36.dp)) {
                            Icon(if (layer.visible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                "Показать или скрыть слой", tint = Color.LightGray)
                        }
                        IconButton(onClick = {
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { repository.setLayerLocked(layer.id, !layer.locked) }
                                    reload()
                                } catch (e: Exception) { error = e.message }
                            }
                        }, modifier = Modifier.size(36.dp)) {
                            Icon(if (layer.locked) Icons.Default.Lock else Icons.Default.LockOpen,
                                if (layer.locked) "Разблокировать слой" else "Заблокировать слой",
                                tint = if (layer.locked) Color(0xFFFFC857) else Color.LightGray)
                        }
                        IconButton(onClick = {
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { repository.moveLayer(project.id, layer.id, 1); reload() }
                                } catch (e: Exception) { error = e.message ?: "Не удалось поднять слой" }
                            }
                        }, enabled = layer.position < (layers.maxOfOrNull { it.position } ?: 0), modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Default.KeyboardArrowUp, "Поднять слой", tint = Color.LightGray)
                        }
                        IconButton(onClick = {
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { repository.moveLayer(project.id, layer.id, -1); reload() }
                                } catch (e: Exception) { error = e.message ?: "Не удалось опустить слой" }
                            }
                        }, enabled = layer.position > 0, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Default.KeyboardArrowDown, "Опустить слой", tint = Color.LightGray)
                        }
                        IconButton(onClick = { renameLayer = layer; renameValue = layer.name }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.Edit, "Переименовать слой", tint = Color.LightGray)
                        }
                        IconButton(onClick = {
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { repository.deleteLayer(layer.id, project.id); reload() }
                                } catch (e: Exception) { error = e.message ?: "Не удалось удалить слой" }
                            }
                        }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.Delete, "Удалить слой", tint = Color(0xFFFF8A80))
                        }
                    }
                }
            }
        }
        }
    }

    keyframeDialogAction?.let { action ->
        val objectId = selectedImage?.animationObjectId
        val sourceFrameId = currentFrame?.id
        AlertDialog(
            onDismissRequest = { keyframeDialogAction = null },
            title = { Text(if (action == "copy") "Копировать ключевой кадр" else "Переместить ключевой кадр") },
            text = {
                Column(
                    Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text("Выбери кадр назначения:", color = Color.LightGray, fontSize = 12.sp)
                    frames.filter { it.id != sourceFrameId }.forEach { target ->
                        val alreadyHasKey = target.position in selectedObjectTrack?.keyframePositions.orEmpty()
                        TextButton(
                            onClick = {
                                if (objectId == null || sourceFrameId == null) return@TextButton
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            if (action == "copy") {
                                                repository.copyImageKeyframe(project.id, objectId, sourceFrameId, target.id)
                                            } else {
                                                repository.moveImageKeyframe(project.id, objectId, sourceFrameId, target.id)
                                            }
                                        }
                                        reload()
                                        if (action == "move") frameIndex = frames.indexOfFirst { it.id == target.id }.coerceAtLeast(0)
                                        keyframeNotice = if (action == "copy") "Ключ скопирован в кадр ${target.position + 1}"
                                            else "Ключ перемещён в кадр ${target.position + 1}"
                                        keyframeDialogAction = null
                                    } catch (e: Exception) {
                                        keyframeDialogAction = null
                                        error = e.message ?: "Не удалось изменить ключевой кадр"
                                    }
                                }
                            },
                            enabled = !alreadyHasKey && !isPlaying,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                "Кадр ${target.position + 1}${if (alreadyHasKey) " · ключ уже есть" else ""}",
                                color = if (alreadyHasKey) Color.Gray else Color.White
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { keyframeDialogAction = null }) { Text("Закрыть") } }
        )
    }

    if (confirmDeleteKeyframe) {
        AlertDialog(
            onDismissRequest = { confirmDeleteKeyframe = false },
            title = { Text("Удалить ключевой кадр?") },
            text = { Text("Будет удалена только сохранённая поза объекта на текущем кадре. Сам объект и остальные ключи останутся.") },
            confirmButton = {
                TextButton(onClick = {
                    val objectId = selectedImage?.animationObjectId
                    val frameId = currentFrame?.id
                    confirmDeleteKeyframe = false
                    if (objectId != null && frameId != null) scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                repository.deleteImageKeyframe(project.id, objectId, frameId)
                            }
                            reload()
                            keyframeNotice = "Ключевой кадр удалён"
                        } catch (e: Exception) {
                            error = e.message ?: "Не удалось удалить ключевой кадр"
                        }
                    }
                }) { Text("Удалить", color = Color(0xFFFF8A80)) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteKeyframe = false }) { Text("Отмена") } }
        )
    }

    renameLayer?.let { layer ->
        AlertDialog(
            onDismissRequest = { renameLayer = null },
            title = { Text("Переименовать слой") },
            text = { OutlinedTextField(value = renameValue, onValueChange = { renameValue = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { repository.renameLayer(layer.id, renameValue) }
                            reload()
                            renameLayer = null
                        } catch (e: Exception) { error = e.message }
                    }
                }, enabled = renameValue.isNotBlank()) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { renameLayer = null }) { Text("Отмена") } }
        )
    }

    if (showCharacterPicker) {
        AlertDialog(
            onDismissRequest = { showCharacterPicker = false },
            title = { Text("Добавить персонажа в сцену") },
            text = {
                Column(
                    Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (libraryCharacters.isEmpty()) {
                        Text("Сначала создай персонажа во вкладке «Персонажи».")
                    } else {
                        Text("Будут добавлены подготовленные части тела и привязки к скелету.")
                        libraryCharacters.forEach { character ->
                            TextButton(
                                onClick = {
                                    val frameId = currentFrame?.id
                                    showCharacterPicker = false
                                    if (frameId != null) scope.launch {
                                        try {
                                            val count = withContext(Dispatchers.IO) {
                                                repository.importCharacterIntoProject(character.id, project.id, frameId)
                                            }
                                            reload()
                                            objectMode = true
                                            selectedImageId = imagePreviews[frameId].orEmpty().lastOrNull()?.id
                                            keyframeNotice = "Персонаж «${character.name}» добавлен. Частей: $count"
                                        } catch (e: Exception) {
                                            error = e.message ?: "Не удалось добавить персонажа"
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Face, contentDescription = null)
                                    Spacer(Modifier.width(10.dp))
                                    Text(character.name)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showCharacterPicker = false }) { Text("Закрыть") } }
        )
    }

    if (showCreateSceneDialog) {
        AlertDialog(onDismissRequest = { showCreateSceneDialog = false }, title = { Text("Новая сцена") },
            text = { OutlinedTextField(value = newSceneName, onValueChange = { newSceneName = it }, singleLine = true, label = { Text("Название сцены") }) },
            confirmButton = { TextButton(enabled = newSceneName.isNotBlank(), onClick = {
                val name = newSceneName; showCreateSceneDialog = false
                scope.launch { try {
                    val created = withContext(Dispatchers.IO) { repository.createScene(project.id, name) }
                    scenes = withContext(Dispatchers.IO) { repository.getScenes(project.id) }
                    selectedSceneId = created.id
                    reload()
                } catch (e: Exception) { error = e.message ?: "Не удалось создать сцену" } }
            }) { Text("Создать") } },
            dismissButton = { TextButton(onClick = { showCreateSceneDialog = false }) { Text("Отмена") } }
        )
    }
    renameSceneTarget?.let { scene ->
        AlertDialog(onDismissRequest = { renameSceneTarget = null }, title = { Text("Переименовать сцену") },
            text = { OutlinedTextField(value = renameSceneValue, onValueChange = { renameSceneValue = it }, singleLine = true) },
            confirmButton = { TextButton(enabled = renameSceneValue.isNotBlank(), onClick = {
                val name = renameSceneValue; renameSceneTarget = null
                scope.launch { try {
                    withContext(Dispatchers.IO) { repository.renameScene(project.id, scene.id, name) }
                    scenes = withContext(Dispatchers.IO) { repository.getScenes(project.id) }
                } catch (e: Exception) { error = e.message ?: "Не удалось переименовать сцену" } }
            }) { Text("Сохранить") } },
            dismissButton = { TextButton(onClick = { renameSceneTarget = null }) { Text("Отмена") } }
        )
    }
    deleteSceneTarget?.let { scene ->
        AlertDialog(onDismissRequest = { deleteSceneTarget = null }, title = { Text("Удалить сцену?") },
            text = { Text("Сцена «${scene.name}» и её кадры будут удалены. Это действие нельзя отменить.") },
            confirmButton = { TextButton(onClick = {
                deleteSceneTarget = null
                scope.launch { try {
                    withContext(Dispatchers.IO) { repository.deleteScene(project.id, scene.id) }
                    scenes = withContext(Dispatchers.IO) { repository.getScenes(project.id) }
                    selectedSceneId = scenes.firstOrNull()?.id
                    reload()
                } catch (e: Exception) { error = e.message ?: "Не удалось удалить сцену" } }
            }) { Text("Удалить", color = Color(0xFFFF8A80)) } },
            dismissButton = { TextButton(onClick = { deleteSceneTarget = null }) { Text("Отмена") } }
        )
    }

    if (error != null) {
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text("Ошибка") },
            text = { Text(error.orEmpty()) },
            confirmButton = { TextButton(onClick = { error = null }) { Text("Понятно") } }
        )
    }
}
