package com.cartoonstudio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cartoonstudio.data.FrameFormat
import com.cartoonstudio.data.ProjectMode
import com.cartoonstudio.data.StudioProject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val StudioBg = Color(0xFF10131B)
private val Panel = Color(0xFF1B2130)
private val Accent = Color(0xFF8B7CFF)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectsScreen(
    projects: List<StudioProject>,
    onCreate: (String, ProjectMode, FrameFormat) -> Unit,
    onOpen: (StudioProject) -> Unit,
    onRename: (StudioProject, String) -> Unit,
    onDuplicate: (StudioProject) -> Unit,
    onExport: (StudioProject) -> Unit,
    onAssistantExport: (StudioProject) -> Unit,
    onAssistantImport: (StudioProject) -> Unit,
    onImport: () -> Unit,
    onDelete: (StudioProject) -> Unit,
    errorMessage: String?,
    onErrorDismiss: () -> Unit
) {
    var showCreate by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<StudioProject?>(null) }
    var deleteTarget by remember { mutableStateOf<StudioProject?>(null) }
    var newName by remember { mutableStateOf("Мой мультфильм") }
    var newMode by remember { mutableStateOf(ProjectMode.TWO_D) }
    var newFormat by remember { mutableStateOf(FrameFormat.LANDSCAPE) }

    Scaffold(
        containerColor = StudioBg,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("CARTOON STUDIO", fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                        Text("Мои мультпроекты", fontSize = 12.sp, color = Color.LightGray)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = StudioBg,
                    titleContentColor = Color.White
                )
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    newName = "Мой мультфильм"
                    newMode = ProjectMode.TWO_D
                    newFormat = FrameFormat.LANDSCAPE
                    showCreate = true
                },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text("Новый проект") },
                containerColor = Accent,
                contentColor = Color.White
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("ПРОЕКТЫ", color = Color.LightGray, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onImport) { Text("Импорт проекта") }
                Text("${projects.size}", color = Accent, fontSize = 12.sp)
            }
            Spacer(Modifier.height(10.dp))
            if (projects.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.MovieCreation, null, tint = Accent, modifier = Modifier.size(48.dp))
                        Spacer(Modifier.height(12.dp))
                        Text("Пока нет мультпроектов", color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text("Нажми «Новый проект», чтобы начать.", color = Color.LightGray, fontSize = 13.sp)
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 100.dp)
                ) {
                    items(projects, key = { it.id }) { project ->
                        ProjectCard(
                            project = project,
                            onOpen = { onOpen(project) },
                            onRename = { renameTarget = project },
                            onDuplicate = { onDuplicate(project) },
                            onExport = { onExport(project) },
                            onAssistantExport = { onAssistantExport(project) },
                            onAssistantImport = { onAssistantImport(project) },
                            onDelete = { deleteTarget = project }
                        )
                    }
                }
            }
        }
    }

    if (showCreate) {
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("Создать мультпроект") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("Название проекта") },
                        singleLine = true
                    )
                    Text("Тип проекта", fontWeight = FontWeight.SemiBold)
                    ProjectMode.values().forEach { mode ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = newMode == mode, onClick = { newMode = mode })
                            Text(mode.title)
                        }
                    }
                    Text("Формат кадра", fontWeight = FontWeight.SemiBold)
                    FrameFormat.values().forEach { format ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = newFormat == format, onClick = { newFormat = format })
                            Text(format.title, fontSize = 13.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onCreate(newName, newMode, newFormat)
                    showCreate = false
                }, enabled = newName.isNotBlank()) { Text("Создать") }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Отмена") } }
        )
    }

    renameTarget?.let { project ->
        var value by remember(project.id) { mutableStateOf(project.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Переименовать проект") },
            text = {
                OutlinedTextField(value = value, onValueChange = { value = it }, singleLine = true, label = { Text("Новое название") })
            },
            confirmButton = {
                TextButton(onClick = {
                    onRename(project, value)
                    renameTarget = null
                }, enabled = value.isNotBlank()) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Отмена") } }
        )
    }

    deleteTarget?.let { project ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Удалить проект?") },
            text = { Text("«${project.name}» будет удалён с устройства. Это действие нельзя отменить.") },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(project)
                    deleteTarget = null
                }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Отмена") } }
        )
    }

    if (errorMessage != null) {
        AlertDialog(
            onDismissRequest = onErrorDismiss,
            title = { Text("Не удалось выполнить действие") },
            text = { Text(errorMessage) },
            confirmButton = { TextButton(onClick = onErrorDismiss) { Text("Понятно") } }
        )
    }
}

@Composable
private fun ProjectCard(
    project: StudioProject,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onExport: () -> Unit,
    onAssistantExport: () -> Unit,
    onAssistantImport: () -> Unit,
    onDelete: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    Card(
        onClick = onOpen,
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = RoundedCornerShape(14.dp), color = Accent.copy(alpha = 0.16f)) {
                Icon(Icons.Default.Movie, null, tint = Accent, modifier = Modifier.padding(12.dp).size(28.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(project.name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Spacer(Modifier.height(3.dp))
                Text("${project.mode.title}  •  ${project.format.width}×${project.format.height}  •  ${project.frameRate} FPS", color = Color.LightGray, fontSize = 11.sp)
                Text("Изменён: ${formatDate(project.updatedAt)}", color = Color.Gray, fontSize = 10.sp)
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Default.MoreVert, "Действия проекта", tint = Color.LightGray)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("Переименовать") }, leadingIcon = { Icon(Icons.Default.Edit, null) }, onClick = { menuOpen = false; onRename() })
                    DropdownMenuItem(text = { Text("Создать копию") }, leadingIcon = { Icon(Icons.Default.ContentCopy, null) }, onClick = { menuOpen = false; onDuplicate() })
                    DropdownMenuItem(text = { Text("Экспортировать проект") }, leadingIcon = { Icon(Icons.Default.Archive, null) }, onClick = { menuOpen = false; onExport() })
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Передать контекст ChatGPT") }, leadingIcon = { Icon(Icons.Default.UploadFile, null) }, onClick = { menuOpen = false; onAssistantExport() })
                    DropdownMenuItem(text = { Text("Импорт команд ChatGPT") }, leadingIcon = { Icon(Icons.Default.Download, null) }, onClick = { menuOpen = false; onAssistantImport() })
                    DropdownMenuItem(text = { Text("Удалить") }, leadingIcon = { Icon(Icons.Default.Delete, null) }, onClick = { menuOpen = false; onDelete() })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectDetailsScreen(project: StudioProject, onBack: () -> Unit) {
    Scaffold(
        containerColor = StudioBg,
        topBar = {
            TopAppBar(
                title = { Text(project.name, maxLines = 1) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Назад") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = StudioBg, titleContentColor = Color.White)
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(20.dp)) {
            Text("ПАРАМЕТРЫ МУЛЬТПРОЕКТА", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(14.dp))
            DetailLine("Название", project.name)
            DetailLine("Тип", project.mode.title)
            DetailLine("Формат", "${project.format.title} (${project.format.width}×${project.format.height})")
            DetailLine("Частота кадров", "${project.frameRate} FPS")
            DetailLine("Создан", formatDate(project.createdAt))
            DetailLine("Последнее открытие", project.lastOpenedAt?.let(::formatDate) ?: "Ещё не открывался")
            Spacer(Modifier.height(24.dp))
            Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Следующий шаг", color = Accent, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text("На этапе 2 здесь появится рабочий 2D-холст: импорт изображений, слои и управление объектами. Пока параметры проекта уже сохранены локально.", color = Color.LightGray, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(label, color = Color.Gray, fontSize = 11.sp)
        Text(value, color = Color.White, fontSize = 15.sp)
    }
    HorizontalDivider(color = Panel)
}

private fun formatDate(value: Long): String =
    SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(value))
