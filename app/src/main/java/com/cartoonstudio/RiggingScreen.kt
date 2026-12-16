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
import kotlin.math.sqrt

private enum class RigEditMode { POSE, PROPORTIONS }

@Composable
fun RiggingScreen(project: StudioProject, repository: ProjectRepository, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var joints by remember { mutableStateOf<List<RigJoint>>(emptyList()) }
    var selectedId by remember { mutableStateOf("head") }
    var notice by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var editMode by remember { mutableStateOf(RigEditMode.POSE) }

    suspend fun save(updated: List<RigJoint>) {
        withContext(Dispatchers.IO) { repository.saveRigJoints(project.id, updated) }
        joints = updated
        notice = "Изменения сохранены"
    }

    fun descendantsOf(sourceId: String, all: List<RigJoint>): Set<String> {
        val result = mutableSetOf<String>()
        var frontier = setOf(sourceId)
        while (frontier.isNotEmpty()) {
            val next = all.filter { it.parentId != null && it.parentId in frontier && it.id !in result }.map { it.id }.toSet()
            result.addAll(next)
            frontier = next
        }
        return result
    }

    fun moveJoint(all: List<RigJoint>, id: String, dxPx: Float, dyPx: Float,
                  width: Float, height: Float, fixedLength: Float?): List<RigJoint> {
        val moving = all.firstOrNull { it.id == id } ?: return all
        val parent = moving.parentId?.let { parentId -> all.firstOrNull { it.id == parentId } }
        var targetX = moving.x * width + dxPx
        var targetY = moving.y * height + dyPx
        if (fixedLength != null && parent != null) {
            val parentX = parent.x * width
            val parentY = parent.y * height
            val vx = targetX - parentX
            val vy = targetY - parentY
            val distance = sqrt(vx * vx + vy * vy).coerceAtLeast(0.001f)
            targetX = parentX + vx / distance * fixedLength
            targetY = parentY + vy / distance * fixedLength
        }
        targetX = targetX.coerceIn(8f, width - 8f)
        targetY = targetY.coerceIn(8f, height - 8f)
        val actualDx = targetX - moving.x * width
        val actualDy = targetY - moving.y * height
        val subtree = descendantsOf(id, all)
        return all.map { joint ->
            when {
                joint.id == id -> joint.copy(x = targetX / width, y = targetY / height)
                joint.id in subtree -> joint.copy(
                    x = (joint.x * width + actualDx).coerceIn(2f, width - 2f) / width,
                    y = (joint.y * height + actualDy).coerceIn(2f, height - 2f) / height
                )
                else -> joint
            }
        }
    }

    fun scaleGroup(all: List<RigJoint>, anchorId: String, ids: Set<String>, factor: Float): List<RigJoint> {
        val anchor = all.firstOrNull { it.id == anchorId } ?: return all
        return all.map { joint ->
            if (joint.id in ids) joint.copy(
                x = (anchor.x + (joint.x - anchor.x) * factor).coerceIn(0.02f, 0.98f),
                y = (anchor.y + (joint.y - anchor.y) * factor).coerceIn(0.02f, 0.98f)
            ) else joint
        }
    }

    fun saveChange(updated: List<RigJoint>, message: String = "Изменения сохранены") {
        scope.launch {
            try { save(updated); notice = message }
            catch (e: Exception) { notice = e.message ?: "Не удалось сохранить риг" }
        }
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

    val latestJoints = rememberUpdatedState(joints)
    val latestEditMode = rememberUpdatedState(editMode)
    val selected = joints.firstOrNull { it.id == selectedId }
    Column(
        Modifier.fillMaxSize().background(Color(0xFF10131B)).verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("СКЕЛЕТ И СУСТАВЫ", color = Color.White, fontSize = 17.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("К сборке персонажа") }
        }
        Text(
            if (editMode == RigEditMode.POSE)
                "Режим позы: двигай суставы — длина костей сохраняется."
            else "Режим пропорций: меняй длину костей и форму скелета.",
            color = Color.LightGray, fontSize = 12.sp
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = editMode == RigEditMode.POSE,
                onClick = { editMode = RigEditMode.POSE },
                shape = SegmentedButtonDefaults.itemShape(0, 2)
            ) { Text("Поза") }
            SegmentedButton(
                selected = editMode == RigEditMode.PROPORTIONS,
                onClick = { editMode = RigEditMode.PROPORTIONS },
                shape = SegmentedButtonDefaults.itemShape(1, 2)
            ) { Text("Пропорции") }
        }
        Canvas(
            Modifier.fillMaxWidth().height(420.dp)
                .background(Color(0xFF242A38), RoundedCornerShape(12.dp))
                .pointerInput(Unit) {
                    detectTapGestures { point ->
                        val hitRadius = 44.dp.toPx()
                        val current = latestJoints.value
                            val hit = current.map { joint ->
                            joint to sqrt((joint.x * size.width - point.x) * (joint.x * size.width - point.x) + (joint.y * size.height - point.y) * (joint.y * size.height - point.y))
                        }.filter { it.second <= hitRadius }.minByOrNull { it.second }?.first
                        if (hit != null) selectedId = hit.id
                    }
                }
                .pointerInput(Unit) {
                    var activeId: String? = null
                    var fixedBoneLength: Float? = null
                    detectDragGestures(
                        onDragStart = { point ->
                            val hitRadius = 48.dp.toPx()
                            val hit = latestJoints.value.map { joint ->
                                joint to sqrt((joint.x * size.width - point.x) * (joint.x * size.width - point.x) + (joint.y * size.height - point.y) * (joint.y * size.height - point.y))
                            }.filter { it.second <= hitRadius }.minByOrNull { it.second }?.first
                            activeId = hit?.id
                            if (hit != null) {
                                selectedId = hit.id
                                val parent = hit.parentId?.let { pid -> latestJoints.value.firstOrNull { it.id == pid } }
                                fixedBoneLength = if (latestEditMode.value == RigEditMode.POSE && parent != null)
                                    sqrt(((hit.x - parent.x) * size.width) * ((hit.x - parent.x) * size.width) + ((hit.y - parent.y) * size.height) * ((hit.y - parent.y) * size.height))
                                else null
                            }
                        },
                        onDrag = { change, amount ->
                            val id = activeId ?: return@detectDragGestures
                            change.consume()
                            joints = moveJoint(latestJoints.value, id, amount.x, amount.y, size.width.toFloat(), size.height.toFloat(), fixedBoneLength)
                        },
                        onDragEnd = {
                            if (activeId != null) saveChange(latestJoints.value)
                            activeId = null
                            fixedBoneLength = null
                        },
                        onDragCancel = { activeId = null; fixedBoneLength = null }
                    )
                }
        ) {
            val byId = joints.associateBy { it.id }
            joints.forEach { joint ->
                val parent = joint.parentId?.let { byId[it] }
                if (parent != null) drawLine(
                    color = if (joint.id == selectedId || parent.id == selectedId) Color(0xFFFFC857) else Color(0xFF8B7CFF),
                    start = Offset(parent.x * size.width, parent.y * size.height),
                    end = Offset(joint.x * size.width, joint.y * size.height),
                    strokeWidth = if (joint.id == selectedId || parent.id == selectedId) 7f else 5f
                )
            }
            joints.forEach { joint ->
                val point = Offset(joint.x * size.width, joint.y * size.height)
                drawCircle(if (joint.id == selectedId) Color(0xFFFFC857) else Color.White, radius = if (joint.id == selectedId) 13f else 9f, center = point)
                drawCircle(Color(0xFF30284F), radius = 4f, center = point)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Сустав: ", color = Color.LightGray)
            Text(selected?.name ?: "не выбран", color = Color(0xFFFFC857))
            Spacer(Modifier.weight(1f))
            Text("${joints.size} точек", color = Color.LightGray, fontSize = 11.sp)
        }
        if (editMode == RigEditMode.PROPORTIONS && joints.isNotEmpty()) {
            Text("Быстрая настройка пропорций", color = Color.White, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = {
                    val root = joints.first { it.id == "root" }
                    val updated = joints.map { j ->
                        if (j.id != "root") j.copy(y = (root.y + (j.y - root.y) * 0.95f).coerceIn(0.02f, 0.98f)) else j
                    }
                    joints = updated; saveChange(updated, "Рост скелета уменьшен")
                }, modifier = Modifier.weight(1f)) { Text("Рост −") }
                OutlinedButton(onClick = {
                    val root = joints.first { it.id == "root" }
                    val updated = joints.map { j ->
                        if (j.id != "root") j.copy(y = (root.y + (j.y - root.y) * 1.05f).coerceIn(0.02f, 0.98f)) else j
                    }
                    joints = updated; saveChange(updated, "Рост скелета увеличен")
                }, modifier = Modifier.weight(1f)) { Text("Рост +") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = {
                    val updated = scaleGroup(joints, "left_shoulder", setOf("left_elbow", "left_wrist"), 0.95f)
                        .let { scaleGroup(it, "right_shoulder", setOf("right_elbow", "right_wrist"), 0.95f) }
                    joints = updated; saveChange(updated, "Руки укорочены")
                }, modifier = Modifier.weight(1f)) { Text("Руки −") }
                OutlinedButton(onClick = {
                    val updated = scaleGroup(joints, "left_shoulder", setOf("left_elbow", "left_wrist"), 1.05f)
                        .let { scaleGroup(it, "right_shoulder", setOf("right_elbow", "right_wrist"), 1.05f) }
                    joints = updated; saveChange(updated, "Руки удлинены")
                }, modifier = Modifier.weight(1f)) { Text("Руки +") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = {
                    val updated = scaleGroup(joints, "left_hip", setOf("left_knee", "left_ankle"), 0.95f)
                        .let { scaleGroup(it, "right_hip", setOf("right_knee", "right_ankle"), 0.95f) }
                    joints = updated; saveChange(updated, "Ноги укорочены")
                }, modifier = Modifier.weight(1f)) { Text("Ноги −") }
                OutlinedButton(onClick = {
                    val updated = scaleGroup(joints, "left_hip", setOf("left_knee", "left_ankle"), 1.05f)
                        .let { scaleGroup(it, "right_hip", setOf("right_knee", "right_ankle"), 1.05f) }
                    joints = updated; saveChange(updated, "Ноги удлинены")
                }, modifier = Modifier.weight(1f)) { Text("Ноги +") }
            }
            Text("Можно также перетаскивать отдельные суставы в режиме пропорций.", color = Color.LightGray, fontSize = 11.sp)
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
                val defaults = RigSkeletonDefaults.forProject(project.id)
                joints = defaults
                selectedId = "head"
                saveChange(defaults, "Базовый скелет восстановлен")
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
