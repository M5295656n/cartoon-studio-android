package com.cartoonstudio

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cartoonstudio.data.ProjectImage
import com.cartoonstudio.data.ProjectLayer
import com.cartoonstudio.data.ProjectRepository
import com.cartoonstudio.data.RigAttachmentTransform
import com.cartoonstudio.data.RigJoint
import com.cartoonstudio.data.RigSkeletonDefaults
import com.cartoonstudio.data.StudioProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.sqrt

private val BuilderBackground = Color(0xFF10131B)
private val BuilderPanel = Color(0xFF1B2130)
private val BuilderAccent = Color(0xFFFFC857)

@Composable
fun CharacterBuilderScreen(
    project: StudioProject,
    repository: ProjectRepository,
    onBack: () -> Unit
) {
    var showRigging by remember { mutableStateOf(false) }
    if (showRigging) {
        RiggingScreen(project, repository) { showRigging = false }
    } else {
        CharacterBuilderContent(project, repository, onBack) { showRigging = true }
    }
}

@Composable
private fun CharacterBuilderContent(
    project: StudioProject,
    repository: ProjectRepository,
    onBack: () -> Unit,
    onOpenRigging: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var layers by remember { mutableStateOf<List<ProjectLayer>>(emptyList()) }
    var selectedLayerId by remember { mutableStateOf<String?>(null) }
    var frameId by remember { mutableStateOf<String?>(null) }
    var joints by remember { mutableStateOf<List<RigJoint>>(emptyList()) }
    var parts by remember { mutableStateOf<List<ProjectImage>>(emptyList()) }
    var bitmaps by remember { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    var hitBitmaps by remember { mutableStateOf<Map<String, android.graphics.Bitmap>>(emptyMap()) }
    var selectedPartId by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var layerMenuOpen by remember { mutableStateOf(false) }
    var layerPartMenuOpen by remember { mutableStateOf(false) }
    var bindingDialogOpen by remember { mutableStateOf(false) }
    var jointMenuOpen by remember { mutableStateOf(false) }
    var selectedJointId by remember { mutableStateOf("left_shoulder") }
    var pivotPreset by remember { mutableStateOf("top") }
    var canvasZoom by remember { mutableFloatStateOf(1f) }
    var canvasPan by remember { mutableStateOf(Offset.Zero) }
    var characterName by remember { mutableStateOf("") }
    var nameDialogOpen by remember { mutableStateOf(false) }
    var nameDraft by remember { mutableStateOf("") }
    var partNameDialogOpen by remember { mutableStateOf(false) }
    var partNameDraft by remember { mutableStateOf("") }
    var layerNameDialogOpen by remember { mutableStateOf(false) }
    var layerNameDraft by remember { mutableStateOf("") }
    var editingLayerId by remember { mutableStateOf<String?>(null) }
    val canvasRatio = project.format.width.toFloat() / project.format.height.toFloat()
    val layerPositions = layers.associate { it.id to it.position }
    val orderedParts = parts.sortedWith(compareBy<ProjectImage>({ layerPositions[it.layerId] ?: 0 }, { parts.indexOf(it) }))
    val visibleParts = orderedParts.filter { part -> layers.firstOrNull { it.id == part.layerId }?.visible != false }
    val latestParts = rememberUpdatedState(visibleParts)
    val latestAllParts = rememberUpdatedState(parts)
    val latestHitBitmaps = rememberUpdatedState(hitBitmaps)

    fun findHitPart(point: Offset, canvasWidth: Float, canvasHeight: Float): ProjectImage? {
        return latestParts.value.asReversed().firstOrNull { part ->
            val pose = part.rigAttachment?.let {
                RigAttachmentTransform.evaluate(part, it, joints, canvasWidth, canvasHeight)
            }
            val local = CharacterPartHitTest.mapToImage(
                point.x, point.y, part, canvasWidth, canvasHeight, pose
            ) ?: return@firstOrNull false
            val bitmap = latestHitBitmaps.value[part.id] ?: return@firstOrNull false
            val pixelX = (local.x * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
            val pixelY = (local.y * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
            (bitmap.getPixel(pixelX, pixelY) ushr 24) > 12
        }
    }

    suspend fun reload() {
        withContext(Dispatchers.IO) { repository.normalizeDefaultLayerNames(project.id) }
        layers = withContext(Dispatchers.IO) { repository.getLayers(project.id) }
        if (selectedLayerId !in layers.map { it.id }) {
            selectedLayerId = layers.firstOrNull { it.visible && !it.locked }?.id
                ?: layers.firstOrNull { !it.locked }?.id
        }
        val frames = withContext(Dispatchers.IO) { repository.getFrames(project.id) }
        frameId = frames.firstOrNull()?.id
        characterName = withContext(Dispatchers.IO) { repository.getCharacterName(project.id).orEmpty() }
        joints = withContext(Dispatchers.IO) { repository.getRigJoints(project.id) }
        if (joints.isEmpty()) {
            val defaults = RigSkeletonDefaults.forProject(project.id)
            withContext(Dispatchers.IO) { repository.saveRigJoints(project.id, defaults) }
            joints = defaults
        }
        val activeFrame = frameId ?: return
        parts = withContext(Dispatchers.IO) { repository.getImages(project.id, activeFrame) }
        val decodedParts = withContext(Dispatchers.IO) {
            parts.mapNotNull { part ->
                BitmapFactory.decodeFile(part.filePath)?.let { bitmap -> part.id to bitmap }
            }
        }
        bitmaps = decodedParts.associate { (id, bitmap) -> id to bitmap.asImageBitmap() }
        hitBitmaps = decodedParts.toMap()
        if (selectedPartId !in parts.map { it.id }) selectedPartId = parts.lastOrNull()?.id
    }

    LaunchedEffect(project.id) {
        try { reload() }
        catch (e: Exception) { error = e.message ?: "Не удалось открыть сборку персонажа" }
        loading = false
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val targetLayer = selectedLayerId
            val targetFrame = frameId
            if (targetLayer == null || targetFrame == null) {
                error = "Не найден доступный слой или кадр"
            } else {
                scope.launch {
                    var copied: File? = null
                    try {
                        val result = withContext(Dispatchers.IO) {
                            val mime = context.contentResolver.getType(uri).orEmpty()
                            require(mime in setOf("image/png", "image/jpeg", "image/webp")) { "Поддерживаются изображения PNG, JPG и WebP" }
                            val ext = when (mime) { "image/png" -> "png"; "image/jpeg" -> "jpg"; else -> "webp" }
                            val dir = File(context.filesDir, "project-assets/${project.id}")
                            check(dir.exists() || dir.mkdirs()) { "Не удалось создать папку изображений" }
                            val file = File(dir, "${UUID.randomUUID()}.$ext")
                            copied = file
                            context.contentResolver.openInputStream(uri).use { input ->
                                requireNotNull(input) { "Не удалось открыть изображение" }.use { source ->
                                    file.outputStream().use { output -> source.copyTo(output) }
                                }
                            }
                            require(file.length() in 1..(20L * 1024L * 1024L)) { "Изображение должно быть не больше 20 МБ" }
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeFile(file.absolutePath, bounds)
                            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Не удалось прочитать изображение" }
                            Triple(file, bounds.outWidth, bounds.outHeight)
                        }
                        val fittedSize = CharacterPartSizing.fit(result.second, result.third, canvasRatio)
                        val normalizedWidth = fittedSize.width
                        val normalizedHeight = fittedSize.height
                        val image = withContext(Dispatchers.IO) {
                            repository.addImage(
                                project.id, targetLayer, targetFrame, result.first.absolutePath,
                                x = (1f - normalizedWidth) / 2f,
                                y = (1f - normalizedHeight) / 2f,
                                width = normalizedWidth,
                                height = normalizedHeight
                            )
                        }
                        reload()
                        selectedPartId = image.id
                    } catch (e: Exception) {
                        copied?.delete()
                        error = e.message ?: "Не удалось добавить PNG"
                    }
                }
            }
        }
    }

    val selectedPart = parts.firstOrNull { it.id == selectedPartId }
    val selectedJoint = joints.firstOrNull { it.id == selectedJointId }

    Column(
        Modifier.fillMaxSize().background(BuilderBackground).verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("МАСТЕРСКАЯ ПЕРСОНАЖА", color = Color.White, fontSize = 17.sp)
                Text("Собери части тела и подготовь персонажа к анимации", color = Color.LightGray, fontSize = 11.sp)
            }
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = onOpenRigging) { Text("Скелет") }
                TextButton(onClick = onBack) { Text("Назад") }
                Text(characterName.ifBlank { "Без имени" }, color = Color.LightGray, fontSize = 10.sp)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { imagePicker.launch("image/*") },
                enabled = !loading && selectedLayerId != null && frameId != null
            ) {
                Icon(Icons.Default.AddPhotoAlternate, contentDescription = null)
                Spacer(Modifier.width(5.dp))
                Text("Импорт изображения")
            }
            Box {
                OutlinedButton(onClick = { layerMenuOpen = true }) {
                    Text(layers.firstOrNull { it.id == selectedLayerId }?.name ?: "Слой")
                }
                DropdownMenu(expanded = layerMenuOpen, onDismissRequest = { layerMenuOpen = false }) {
                    layers.filter { !it.locked }.forEach { layer ->
                        DropdownMenuItem(
                            text = { Text(layer.name) },
                            onClick = { selectedLayerId = layer.id; layerMenuOpen = false }
                        )
                    }
                }
            }
            OutlinedButton(onClick = {
                scope.launch {
                    try {
                        val created = withContext(Dispatchers.IO) { repository.addLayer(project.id) }
                        reload()
                        selectedLayerId = created.id
                    } catch (e: Exception) { error = e.message ?: "Не удалось добавить слой" }
                }
            }, enabled = !loading) { Text("+ Слой") }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("МАСШТАБ", color = Color.LightGray, fontSize = 11.sp)
            TextButton(onClick = { canvasZoom = (canvasZoom - 0.25f).coerceAtLeast(1f) }) { Text("−") }
            Slider(value = canvasZoom, onValueChange = { canvasZoom = it }, valueRange = 1f..3f, steps = 7, modifier = Modifier.weight(1f))
            Text("${(canvasZoom * 100).toInt()}%", color = BuilderAccent, fontSize = 11.sp)
            TextButton(onClick = { canvasZoom = 1f; canvasPan = Offset.Zero }) { Text("Сброс") }
        }
        Text("Перетаскивай детали по скелету. Увеличь масштаб и двигай холст за пустое место для точной подгонки.", color = Color.LightGray, fontSize = 12.sp)

        BoxWithConstraints(Modifier.fillMaxWidth().clipToBounds()) {
            val canvasWidth = minOf(maxWidth, 440.dp * canvasRatio)
            val canvasHeight = canvasWidth / canvasRatio
            Canvas(
                Modifier.width(canvasWidth).height(canvasHeight).align(Alignment.Center)
                    .background(Color(0xFF242A38), RoundedCornerShape(12.dp))
                    .graphicsLayer { scaleX = canvasZoom; scaleY = canvasZoom; translationX = canvasPan.x; translationY = canvasPan.y }
                    .pointerInput(Unit) {
                        detectTapGestures { point ->
                            selectedPartId = findHitPart(point, size.width.toFloat(), size.height.toFloat())?.id
                        }
                    }
                    .pointerInput(Unit) {
                        var activeId: String? = null
                        detectDragGestures(
                            onDragStart = { point ->
                                activeId = findHitPart(point, size.width.toFloat(), size.height.toFloat())?.id
                                selectedPartId = activeId
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                val id = activeId
                                if (id == null) {
                                    val maxPanX = size.width * (canvasZoom - 1f) / 2f
                                    val maxPanY = size.height * (canvasZoom - 1f) / 2f
                                    canvasPan = Offset(
                                        (canvasPan.x + amount.x).coerceIn(-maxPanX, maxPanX),
                                        (canvasPan.y + amount.y).coerceIn(-maxPanY, maxPanY)
                                    )
                                    return@detectDragGestures
                                }
                                parts = latestAllParts.value.map { part ->
                                    if (part.id == id) {
                                        val nx = (part.x + amount.x / size.width).coerceIn(0f, 1f - part.width)
                                        val ny = (part.y + amount.y / size.height).coerceIn(0f, 1f - part.height)
                                        part.copy(x = nx, y = ny)
                                    } else part
                                }
                            },
                            onDragEnd = {
                                val id = activeId
                                val changed = parts.firstOrNull { it.id == id }
                                if (changed != null) scope.launch {
                                    try { withContext(Dispatchers.IO) { repository.updateImageTransform(project.id, changed) } }
                                    catch (e: Exception) { error = e.message ?: "Не удалось сохранить положение части" }
                                }
                                activeId = null
                            },
                            onDragCancel = { activeId = null }
                        )
                    }
            ) {
                visibleParts.forEach { part ->
                    val bitmap = bitmaps[part.id] ?: return@forEach
                    val left = (part.x * size.width).toInt()
                    val top = (part.y * size.height).toInt()
                    val width = (part.width * size.width).toInt().coerceAtLeast(1)
                    val height = (part.height * size.height).toInt().coerceAtLeast(1)
                    val center = Offset(left + width / 2f, top + height / 2f)
                    val attachmentPose = part.rigAttachment?.let {
                        RigAttachmentTransform.evaluate(part, it, joints, size.width, size.height)
                    }
                    if (attachmentPose != null) {
                        translate(attachmentPose.translateX, attachmentPose.translateY) {
                            rotate(attachmentPose.rotationDegrees, Offset(attachmentPose.pivotX, attachmentPose.pivotY)) {
                                drawImage(bitmap, dstOffset = IntOffset(left, top), dstSize = IntSize(width, height))
                                if (part.id == selectedPartId) drawRect(
                                    color = BuilderAccent,
                                    topLeft = Offset(left.toFloat(), top.toFloat()),
                                    size = androidx.compose.ui.geometry.Size(width.toFloat(), height.toFloat()),
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3f)
                                )
                            }
                        }
                    } else {
                        rotate(part.rotation, center) {
                            drawImage(bitmap, dstOffset = IntOffset(left, top), dstSize = IntSize(width, height))
                            if (part.id == selectedPartId) drawRect(
                                color = BuilderAccent,
                                topLeft = Offset(left.toFloat(), top.toFloat()),
                                size = androidx.compose.ui.geometry.Size(width.toFloat(), height.toFloat()),
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3f)
                            )
                        }
                    }
                }
                val byId = joints.associateBy { it.id }
                joints.forEach { joint ->
                    val parent = joint.parentId?.let { byId[it] }
                    if (parent != null) drawLine(
                        color = if (joint.id == selectedPart?.rigAttachment?.jointId || parent.id == selectedPart?.rigAttachment?.jointId)
                            BuilderAccent else Color(0xFF8B7CFF),
                        start = Offset(parent.x * size.width, parent.y * size.height),
                        end = Offset(joint.x * size.width, joint.y * size.height),
                        strokeWidth = 5f
                    )
                }
                joints.forEach { joint ->
                    val point = Offset(joint.x * size.width, joint.y * size.height)
                    drawCircle(Color.White, radius = 9f, center = point)
                    drawCircle(Color(0xFF30284F), radius = 4f, center = point)
                }
            }
        }

        if (selectedPart != null) {
            Card(colors = CardDefaults.cardColors(containerColor = BuilderPanel)) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(selectedPart.displayName.ifBlank { "Часть без названия" }, color = BuilderAccent, fontSize = 14.sp)
                    OutlinedButton(onClick = {
                        partNameDraft = selectedPart.displayName
                        partNameDialogOpen = true
                    }) { Text("Изменить название части") }
                    Text(
                        if (selectedPart.rigAttachment == null) "Пока не привязана к скелету"
                        else "Привязана к суставу: ${joints.firstOrNull { it.id == selectedPart.rigAttachment.jointId }?.name ?: "неизвестно"}",
                        color = Color.White, fontSize = 12.sp
                    )
                    val selectedBitmap = bitmaps[selectedPart.id]
                    if (selectedBitmap != null) {
                        val maxWidthForAspect = minOf(
                            0.9f,
                            0.9f * selectedBitmap.width.toFloat() /
                                (canvasRatio * selectedBitmap.height.toFloat())
                        )
                        val minWidthForAspect = minOf(0.04f, maxWidthForAspect)
                        Text("Размер детали · ${(selectedPart.width * 100f).toInt()}% ширины холста", color = Color.White, fontSize = 12.sp)
                        Slider(
                            value = selectedPart.width.coerceIn(minWidthForAspect, maxWidthForAspect),
                            onValueChange = { newWidth ->
                                val newHeight = CharacterPartSizing.heightForWidth(
                                    newWidth, selectedBitmap.width, selectedBitmap.height, canvasRatio
                                )
                                val centerX = selectedPart.x + selectedPart.width / 2f
                                val centerY = selectedPart.y + selectedPart.height / 2f
                                parts = parts.map { part ->
                                    if (part.id == selectedPart.id) part.copy(
                                        width = newWidth,
                                        height = newHeight,
                                        x = (centerX - newWidth / 2f).coerceIn(0f, 1f - newWidth),
                                        y = (centerY - newHeight / 2f).coerceIn(0f, 1f - newHeight)
                                    ) else part
                                }
                            },
                            onValueChangeFinished = {
                                parts.firstOrNull { it.id == selectedPart.id }?.let { changed ->
                                    scope.launch {
                                        try { withContext(Dispatchers.IO) { repository.updateImageTransform(project.id, changed) } }
                                        catch (e: Exception) { error = e.message ?: "Не удалось сохранить размер детали" }
                                    }
                                }
                            },
                            valueRange = minWidthForAspect..maxWidthForAspect
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Слой детали", color = Color.White, fontSize = 12.sp)
                        Box {
                            OutlinedButton(onClick = { layerPartMenuOpen = true }) {
                                Text(layers.firstOrNull { it.id == selectedPart.layerId }?.name ?: "Выбрать")
                            }
                            DropdownMenu(expanded = layerPartMenuOpen, onDismissRequest = { layerPartMenuOpen = false }) {
                                layers.filter { !it.locked }.forEach { layer ->
                                    DropdownMenuItem(
                                        text = { Text(layer.name) },
                                        onClick = {
                                            layerPartMenuOpen = false
                                            scope.launch {
                                                try {
                                                    withContext(Dispatchers.IO) {
                                                        repository.moveImageToLayer(project.id, selectedPart.id, layer.id)
                                                    }
                                                    reload()
                                                    selectedPartId = selectedPart.id
                                                } catch (e: Exception) { error = e.message ?: "Не удалось переместить деталь на слой" }
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (selectedPart.rigAttachment == null) {
                            Button(onClick = {
                                selectedJointId = joints.firstOrNull { it.id == "left_shoulder" }?.id ?: joints.firstOrNull()?.id.orEmpty()
                                pivotPreset = "top"
                                bindingDialogOpen = true
                            }, enabled = joints.isNotEmpty()) { Text("Привязать к суставу") }
                        } else {
                            OutlinedButton(onClick = {
                                val objectId = selectedPart.animationObjectId
                                if (objectId != null) scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) { repository.unbindImageFromJoint(project.id, objectId) }
                                        reload()
                                    } catch (e: Exception) { error = e.message ?: "Не удалось отвязать часть" }
                                }
                            }) { Text("Отвязать") }
                        }
                        IconButton(onClick = {
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { repository.deleteImage(project.id, selectedPart.animationObjectId ?: selectedPart.id) }
                                    reload()
                                } catch (e: Exception) { error = e.message ?: "Не удалось удалить часть" }
                            }
                        }) { Icon(Icons.Default.Delete, "Удалить часть", tint = Color(0xFFFF8A80)) }
                    }
                }
            }
        } else {
            Card(colors = CardDefaults.cardColors(containerColor = BuilderPanel)) {
                Column(Modifier.padding(14.dp)) {
                    Text("Начни с первой детали", color = Color.White)
                    Text("Нажми «Добавить PNG». Изображение появится на скелете, после чего его можно будет перетащить на место.", color = Color.LightGray, fontSize = 12.sp)
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("ПЕРСОНАЖ · ${parts.size} ЧАСТЕЙ", color = Color.LightGray, fontSize = 11.sp)
                Text(if (characterName.isBlank()) "Ещё не сохранён под именем" else "Сохранён: $characterName", color = if (characterName.isBlank()) Color(0xFFFFC857) else Color(0xFF9BD6A5), fontSize = 11.sp)
            }
            Button(onClick = { nameDraft = characterName; nameDialogOpen = true }, enabled = parts.isNotEmpty()) {
                Text(if (characterName.isBlank()) "Сохранить персонажа" else "Сохранить имя")
            }
        }
        Text("СЛОИ · снизу вверх", color = Color.LightGray, fontSize = 11.sp)
        layers.forEach { layer ->
            Row(
                modifier = Modifier.fillMaxWidth().background(BuilderPanel, RoundedCornerShape(8.dp)).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { selectedLayerId = layer.id }, modifier = Modifier.weight(1f)) {
                    Text(
                        layer.name + if (layer.id == selectedLayerId) " · выбран" else "",
                        color = if (layer.id == selectedLayerId) BuilderAccent else Color.White
                    )
                }
                TextButton(onClick = {
                    editingLayerId = layer.id
                    layerNameDraft = layer.name
                    layerNameDialogOpen = true
                }) { Text("✎") }
                TextButton(onClick = {
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { repository.setLayerVisibility(layer.id, !layer.visible) }
                            reload()
                        } catch (e: Exception) { error = e.message ?: "Не удалось изменить видимость слоя" }
                    }
                }) { Text(if (layer.visible) "Показан" else "Скрыт", color = if (layer.visible) Color(0xFF9BD6A5) else Color.LightGray, fontSize = 10.sp) }
                TextButton(
                    enabled = layers.indexOfFirst { it.id == layer.id } > 0,
                    onClick = {
                        scope.launch {
                            try { withContext(Dispatchers.IO) { repository.moveLayer(project.id, layer.id, -1) }; reload() }
                            catch (e: Exception) { error = e.message ?: "Не удалось изменить порядок слоёв" }
                        }
                    }
                ) { Text("↓") }
                TextButton(
                    enabled = layers.indexOfFirst { it.id == layer.id } < layers.lastIndex,
                    onClick = {
                        scope.launch {
                            try { withContext(Dispatchers.IO) { repository.moveLayer(project.id, layer.id, 1) }; reload() }
                            catch (e: Exception) { error = e.message ?: "Не удалось изменить порядок слоёв" }
                        }
                    }
                ) { Text("↑") }
            }
        }

        parts.forEach { part ->
            TextButton(
                onClick = { selectedPartId = part.id },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColors(
                    containerColor = if (part.id == selectedPartId) Color(0xFF34304F) else BuilderPanel
                )
            ) {
                Text(
                    part.displayName.ifBlank { "Часть ${parts.indexOf(part) + 1}" } + if (part.rigAttachment != null) " · привязана" else " · не привязана",
                    color = if (part.id == selectedPartId) BuilderAccent else Color.White,
                    modifier = Modifier.weight(1f)
                )
                Text("Выбрать", color = Color.LightGray, fontSize = 11.sp)
            }
        }

        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())

        if (nameDialogOpen) {
            AlertDialog(
                onDismissRequest = { nameDialogOpen = false },
                title = { Text("Сохранить персонажа") },
                text = {
                    OutlinedTextField(value = nameDraft, onValueChange = { nameDraft = it.take(60) }, label = { Text("Имя персонажа") }, placeholder = { Text("Например, Михаил") }, singleLine = true)
                },
                confirmButton = {
                    TextButton(enabled = nameDraft.isNotBlank(), onClick = {
                        val cleanName = nameDraft.trim()
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { repository.saveCharacterName(project.id, cleanName) }
                                characterName = cleanName
                                nameDialogOpen = false
                            } catch (e: Exception) { error = e.message ?: "Не удалось сохранить имя персонажа" }
                        }
                    }) { Text("Сохранить") }
                },
                dismissButton = { TextButton(onClick = { nameDialogOpen = false }) { Text("Отмена") } }
            )
        }
        if (partNameDialogOpen && selectedPart != null) {
            AlertDialog(
                onDismissRequest = { partNameDialogOpen = false },
                title = { Text("Название части персонажа") },
                text = {
                    OutlinedTextField(
                        value = partNameDraft,
                        onValueChange = { partNameDraft = it.take(60) },
                        label = { Text("Например, Голова или Шея") },
                        singleLine = true
                    )
                },
                confirmButton = {
                    TextButton(enabled = partNameDraft.isNotBlank(), onClick = {
                        val partId = selectedPart.id
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { repository.updateImageName(project.id, partId, partNameDraft) }
                                reload()
                                selectedPartId = partId
                                partNameDialogOpen = false
                            } catch (e: Exception) { error = e.message ?: "Не удалось сохранить название части" }
                        }
                    }) { Text("Сохранить") }
                },
                dismissButton = { TextButton(onClick = { partNameDialogOpen = false }) { Text("Отмена") } }
            )
        }
        if (layerNameDialogOpen && editingLayerId != null) {
            AlertDialog(
                onDismissRequest = { layerNameDialogOpen = false; editingLayerId = null },
                title = { Text("Название слоя") },
                text = {
                    OutlinedTextField(
                        value = layerNameDraft,
                        onValueChange = { layerNameDraft = it.take(60) },
                        label = { Text("Например, Голова") },
                        singleLine = true
                    )
                },
                confirmButton = {
                    TextButton(enabled = layerNameDraft.isNotBlank(), onClick = {
                        val layerId = editingLayerId ?: return@TextButton
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { repository.renameLayer(layerId, layerNameDraft) }
                                reload()
                                selectedLayerId = layerId
                                layerNameDialogOpen = false
                                editingLayerId = null
                            } catch (e: Exception) { error = e.message ?: "Не удалось переименовать слой" }
                        }
                    }) { Text("Сохранить") }
                },
                dismissButton = { TextButton(onClick = { layerNameDialogOpen = false; editingLayerId = null }) { Text("Отмена") } }
            )
        }
        if (bindingDialogOpen && selectedPart != null) {
            val pivot = when (pivotPreset) {
                "center" -> 0.5f to 0.5f
                "bottom" -> 0.5f to 1f
                "left" -> 0f to 0.5f
                "right" -> 1f to 0.5f
                else -> 0.5f to 0f
            }
            AlertDialog(
                onDismissRequest = { bindingDialogOpen = false; jointMenuOpen = false },
                title = { Text("Привязать часть персонажа") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Выбери сустав на скелете")
                        Box {
                            OutlinedButton(onClick = { jointMenuOpen = true }) {
                                Text(selectedJoint?.name ?: "Выбрать сустав")
                            }
                            DropdownMenu(expanded = jointMenuOpen, onDismissRequest = { jointMenuOpen = false }) {
                                joints.forEach { joint ->
                                    DropdownMenuItem(
                                        text = { Text(joint.name) },
                                        onClick = { selectedJointId = joint.id; jointMenuOpen = false }
                                    )
                                }
                            }
                        }
                        Text("Точка крепления на PNG")
                        Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                            listOf("top" to "Верх", "center" to "Центр", "bottom" to "Низ", "left" to "Лево", "right" to "Право").forEach { (key, label) ->
                                TextButton(onClick = { pivotPreset = key }) {
                                    Text(if (pivotPreset == key) "• $label" else label, fontSize = 10.sp)
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = selectedJoint != null,
                        onClick = {
                            val part = selectedPart
                            val joint = selectedJoint
                            if (part != null && joint != null) {
                                bindingDialogOpen = false
                                scope.launch {
                                    try {
                                        val objectId = part.animationObjectId ?: withContext(Dispatchers.IO) {
                                            repository.createAnimatedObject(project.id, part.id, part.frameId).id
                                        }
                                        val restAngle = RigAttachmentTransform.boneAngle(
                                            joint.id, joints, project.format.width.toFloat(), project.format.height.toFloat()
                                        )
                                        withContext(Dispatchers.IO) {
                                            repository.bindImageToJoint(project.id, objectId, joint.id, pivot.first, pivot.second, restAngle)
                                            if (part.displayName.isBlank()) {
                                                repository.updateImageName(project.id, objectId, joint.name)
                                            }
                                        }
                                        reload()
                                        selectedPartId = objectId
                                    } catch (e: Exception) { error = e.message ?: "Не удалось привязать PNG" }
                                }
                            }
                        }
                    ) { Text("Привязать") }
                },
                dismissButton = { TextButton(onClick = { bindingDialogOpen = false }) { Text("Отмена") } }
            )
        }

        if (error != null) {
            AlertDialog(
                onDismissRequest = { error = null },
                title = { Text("Не удалось выполнить действие") },
                text = { Text(error.orEmpty()) },
                confirmButton = { TextButton(onClick = { error = null }) { Text("Понятно") } }
            )
        }
    }
}
