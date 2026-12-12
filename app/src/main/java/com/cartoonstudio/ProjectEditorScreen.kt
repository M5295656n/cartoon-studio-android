package com.cartoonstudio

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cartoonstudio.data.AnimationFrame
import com.cartoonstudio.data.CanvasStroke
import com.cartoonstudio.data.NormalizedPoint
import com.cartoonstudio.data.ProjectImage
import com.cartoonstudio.data.ProjectLayer
import com.cartoonstudio.data.ProjectRepository
import com.cartoonstudio.data.StudioProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
        inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
    })
}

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
    var layers by remember { mutableStateOf<List<ProjectLayer>>(emptyList()) }
    var frames by remember { mutableStateOf<List<AnimationFrame>>(emptyList()) }
    var framePreviews by remember { mutableStateOf<Map<String, List<CanvasStroke>>>(emptyMap()) }
    var imagePreviews by remember { mutableStateOf<Map<String, List<ProjectImage>>>(emptyMap()) }
    var decodedImages by remember { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    val context = LocalContext.current
    var frameIndex by remember { mutableIntStateOf(0) }
    var frameRate by remember { mutableIntStateOf(project.frameRate) }
    var isPlaying by remember { mutableStateOf(false) }
    var onionSkin by remember { mutableStateOf(false) }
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
        frames = withContext(Dispatchers.IO) { repository.getFrames(project.id) }
        framePreviews = withContext(Dispatchers.IO) {
            frames.associate { frame -> frame.id to repository.getStrokes(project.id, frame.id) }
        }
        imagePreviews = withContext(Dispatchers.IO) {
            frames.associate { frame -> frame.id to repository.getImages(project.id, frame.id) }
        }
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
    LaunchedEffect(currentFrame?.id) { redoStrokes = emptyList() }
    LaunchedEffect(currentFrame?.id, isPlaying) {
        // During playback, use the already loaded frame cache. Reading SQLite for
        // every displayed frame can overwhelm the UI thread at 24–60 FPS.
        if (isPlaying) return@LaunchedEffect
        val frameId = currentFrame?.id ?: return@LaunchedEffect
        try { strokes = withContext(Dispatchers.IO) { repository.getStrokes(project.id, frameId) } }
        catch (e: Exception) { error = e.message ?: "Не удалось загрузить кадр" }
    }
    LaunchedEffect(isPlaying, frames.size, frameRate) {
        if (isPlaying && frames.size > 1) {
            while (true) {
                delay((1000L / frameRate).coerceAtLeast(1L))
                frameIndex = (frameIndex + 1) % frames.size
            }
        }
    }

    val visibleLayerIds = layers.filter { it.visible }.map { it.id }.toSet()
    val previousStrokes = frames.getOrNull(frameIndex - 1)?.let { framePreviews[it.id] }.orEmpty()
    val nextStrokes = frames.getOrNull(frameIndex + 1)?.let { framePreviews[it.id] }.orEmpty()
    // Playback renders from the in-memory cache; manual frame selection uses
    // the freshly loaded current-frame list.
    val visibleFrameStrokes = if (isPlaying) currentFrame?.let { framePreviews[it.id] }.orEmpty() else strokes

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
                colors = TopAppBarDefaults.topAppBarColors(containerColor = EditorBackground, titleContentColor = Color.White)
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("ХОЛСТ", color = Color.LightGray, fontSize = 11.sp)
                Spacer(Modifier.width(6.dp))
                TextButton(
                    onClick = { imagePicker.launch("image/*") },
                    enabled = !isPlaying && selectedLayerId != null && currentFrame != null
                ) {
                    Icon(Icons.Default.AddPhotoAlternate, contentDescription = null)
                    Text("Импорт")
                }
                Spacer(Modifier.weight(1f))
                Text(if (onionSkin) "Луковая кожа включена" else "Рисование пальцем",
                    color = if (onionSkin) Color(0xFFB7AFFF) else Color.LightGray, fontSize = 11.sp)
            }
            Spacer(Modifier.height(8.dp))
            BoxWithConstraints(
                Modifier.fillMaxWidth()
                    .background(Color(0xFF242A38), RoundedCornerShape(12.dp)).padding(8.dp),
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
                        .pointerInput(currentFrame?.id, selectedLayerId, brushColor, canvasSize, isPlaying) {
                            if (!isPlaying) {
                                detectDragGestures(
                                    onDragStart = { start -> drawingPoints = listOf(start) },
                                    onDrag = { change, _ -> drawingPoints = drawingPoints + change.position; change.consume() },
                                    onDragEnd = {
                                        val layerId = selectedLayerId
                                        val frameId = currentFrame?.id
                                        val size = canvasSize
                                        if (layerId != null && frameId != null && size.width > 0 && size.height > 0 && drawingPoints.size > 1) {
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
                ) {
                    if (onionSkin) {
                        drawStrokeSet(previousStrokes, visibleLayerIds, Color(0xFFE53935), 0.22f)
                        drawStrokeSet(nextStrokes, visibleLayerIds, Color(0xFF1565C0), 0.16f)
                    }
                    imagePreviews[currentFrame?.id].orEmpty().filter { it.layerId in visibleLayerIds }.forEach { image ->
                        val bitmap = decodedImages[image.id] ?: return@forEach
                        drawImage(
                            image = bitmap,
                            dstOffset = IntOffset((image.x * size.width).toInt(), (image.y * size.height).toInt()),
                            dstSize = IntSize(
                                (image.width * size.width).toInt().coerceAtLeast(1),
                                (image.height * size.height).toInt().coerceAtLeast(1)
                            )
                        )
                    }
                    drawStrokeSet(visibleFrameStrokes, visibleLayerIds)
                    if (drawingPoints.size > 1) {
                        val path = Path()
                        drawingPoints.forEachIndexed { index, point ->
                            if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
                        }
                        drawPath(path, brushColor, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round))
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("КАДРЫ", color = Color.LightGray, fontSize = 11.sp)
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
                            val added = withContext(Dispatchers.IO) { repository.addFrame(project.id, frame.id) }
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
                            val added = withContext(Dispatchers.IO) { repository.addFrame(project.id) }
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
                            Text((index + 1).toString(), color = Color.White, fontSize = 10.sp)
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
                Text("СКОРОСТЬ", color = Color.LightGray, fontSize = 10.sp)
                Spacer(Modifier.width(8.dp))
                Text("$frameRate кадр/с", color = Color(0xFFB7AFFF), fontSize = 11.sp)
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

    if (error != null) {
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text("Ошибка") },
            text = { Text(error.orEmpty()) },
            confirmButton = { TextButton(onClick = { error = null }) { Text("Понятно") } }
        )
    }
}
