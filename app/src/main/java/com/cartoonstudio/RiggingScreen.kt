package com.cartoonstudio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cartoonstudio.data.ProjectRepository
import com.cartoonstudio.data.RigJoint
import com.cartoonstudio.data.RigSkeletonDefaults
import com.cartoonstudio.data.StudioProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun RiggingScreen(project: StudioProject, repository: ProjectRepository, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var joints by remember { mutableStateOf<List<RigJoint>>(emptyList()) }
    var selectedId by remember { mutableStateOf("head") }
    var notice by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }

    suspend fun save(updated: List<RigJoint>) {
        withContext(Dispatchers.IO) { repository.saveRigJoints(project.id, updated) }
        joints = updated
        notice = "Положение суставов сохранено"
    }

    LaunchedEffect(project.id) {
        try {
            val stored = withContext(Dispatchers.IO) { repository.getRigJoints(project.id) }
            if (stored.isEmpty()) {
                val defaults = RigSkeletonDefaults.forProject(project.id)
                withContext(Dispatchers.IO) { repository.saveRigJoints(project.id, defaults) }
                joints = defaults
            } else joints = stored
        } catch (e: Exception) { notice = e.message ?: "Не удалось загрузить риг" }
        loading = false
    }

    val selected = joints.firstOrNull { it.id == selectedId }
    Column(
        Modifier.fillMaxSize().background(Color(0xFF10131B)).verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("РИГГИНГ · Михаил", color = Color.White, fontSize = 17.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("К редактору") }
        }
        Text("Перетаскивай точки суставов прямо на схеме. Связи между ними сохраняются автоматически.", color = Color.LightGray, fontSize = 12.sp)
        Canvas(
            Modifier.fillMaxWidth().height(390.dp).background(Color(0xFF242A38), RoundedCornerShape(12.dp))
                .pointerInput(joints) {
                    detectTapGestures { point ->
                        val hit = joints.minByOrNull {
                            val dx = it.x * size.width - point.x
                            val dy = it.y * size.height - point.y
                            dx * dx + dy * dy
                        }
                        if (hit != null) selectedId = hit.id
                    }
                }
                .pointerInput(joints) {
                    var activeId: String? = null
                    detectDragGestures(
                        onDragStart = { point ->
                            activeId = joints.minByOrNull {
                                val dx = it.x * size.width - point.x
                                val dy = it.y * size.height - point.y
                                dx * dx + dy * dy
                            }?.id
                            activeId?.let { selectedId = it }
                        },
                        onDrag = { change, amount ->
                            val id = activeId ?: return@detectDragGestures
                            change.consume()
                            joints = joints.map { joint ->
                                if (joint.id == id) joint.copy(
                                    x = (joint.x + amount.x / size.width).coerceIn(0.02f, 0.98f),
                                    y = (joint.y + amount.y / size.height).coerceIn(0.02f, 0.98f)
                                ) else joint
                            }
                        },
                        onDragEnd = {
                            val updated = joints
                            scope.launch {
                                try { save(updated) } catch (e: Exception) { notice = e.message ?: "Не удалось сохранить риг" }
                            }
                            activeId = null
                        }
                    )
                }
        ) {
            val byId = joints.associateBy { it.id }
            joints.forEach { joint ->
                val parent = joint.parentId?.let { byId[it] }
                if (parent != null) drawLine(
                    color = Color(0xFF8B7CFF),
                    start = Offset(parent.x * size.width, parent.y * size.height),
                    end = Offset(joint.x * size.width, joint.y * size.height),
                    strokeWidth = 5f
                )
            }
            joints.forEach { joint ->
                val point = Offset(joint.x * size.width, joint.y * size.height)
                drawCircle(if (joint.id == selectedId) Color(0xFFFFC857) else Color.White, radius = if (joint.id == selectedId) 11f else 7f, center = point)
                drawCircle(Color(0xFF30284F), radius = 3f, center = point)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Сустав: ", color = Color.LightGray)
            Text(selected?.name ?: "не выбран", color = Color(0xFFFFC857))
            Spacer(Modifier.weight(1f))
            Text("${joints.size} точек", color = Color.LightGray, fontSize = 11.sp)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            joints.forEach { joint ->
                TextButton(
                    onClick = { selectedId = joint.id },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColors(
                        containerColor = if (joint.id == selectedId) Color(0xFF34304F) else Color(0xFF1B2130)
                    )
                ) {
                    Text(joint.name, color = if (joint.id == selectedId) Color(0xFFFFC857) else Color.White, modifier = Modifier.weight(1f))
                    Text("${(joint.x * 100).toInt()}%, ${(joint.y * 100).toInt()}%", color = Color.LightGray, fontSize = 11.sp)
                }
            }
        }
        OutlinedButton(
            onClick = {
                scope.launch {
                    try { save(RigSkeletonDefaults.forProject(project.id)); selectedId = "head" }
                    catch (e: Exception) { notice = e.message ?: "Не удалось восстановить скелет" }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Refresh, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Сбросить к базовому скелету")
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        notice?.let { Text(it, color = Color(0xFFB7AFFF), fontSize = 12.sp) }
    }
}
