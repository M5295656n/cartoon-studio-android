package com.cartoonstudio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.cartoonstudio.data.FrameFormat
import com.cartoonstudio.data.ProjectMode
import com.cartoonstudio.data.ProjectRepository
import com.cartoonstudio.data.StudioProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { CartoonStudioApp() }
    }
}

@Composable
fun CartoonStudioApp() {
    val context = LocalContext.current
    val repository = remember { ProjectRepository(context) }
    val scope = rememberCoroutineScope()
    var projects by remember { mutableStateOf<List<StudioProject>>(emptyList()) }
    var selectedProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    suspend fun reloadProjects() {
        projects = withContext(Dispatchers.IO) { repository.getAll() }
    }

    LaunchedEffect(Unit) {
        try { reloadProjects() }
        catch (error: Exception) { errorMessage = error.message ?: "Ошибка чтения проектов" }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = Color(0xFF8B7CFF),
        onPrimary = Color.White,
        secondary = Color(0xFFB7AFFF),
        onSecondary = Color(0xFF10131B),
        background = Color(0xFF10131B),
        onBackground = Color(0xFFF4F5FA),
        surface = Color(0xFF1B2130),
        onSurface = Color(0xFFF4F5FA),
        surfaceVariant = Color(0xFF293143),
        onSurfaceVariant = Color(0xFFE0E3EF),
        outline = Color(0xFF697386)
    )) {
        val opened = projects.firstOrNull { it.id == selectedProjectId }
        BackHandler(enabled = selectedProjectId != null) {
            selectedProjectId = null
        }
        if (opened == null) {
            ProjectsScreen(
                projects = projects,
                onCreate = { name, mode, format ->
                    scope.launch {
                        try {
                            val project = StudioProject.create(name, mode, format)
                            withContext(Dispatchers.IO) { repository.create(project) }
                            reloadProjects()
                        } catch (error: Exception) { errorMessage = error.message ?: "Не удалось создать проект" }
                    }
                },
                onOpen = { project ->
                    scope.launch {
                        try {
                            val openedProject = withContext(Dispatchers.IO) { repository.markOpened(project.id) }
                            reloadProjects()
                            selectedProjectId = openedProject.id
                        } catch (error: Exception) { errorMessage = error.message ?: "Не удалось открыть проект" }
                    }
                },
                onRename = { project, name ->
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { repository.rename(project.id, name) }
                            reloadProjects()
                        } catch (error: Exception) { errorMessage = error.message ?: "Не удалось переименовать проект" }
                    }
                },
                onDuplicate = { project ->
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { repository.duplicate(project.id) }
                            reloadProjects()
                        } catch (error: Exception) { errorMessage = error.message ?: "Не удалось скопировать проект" }
                    }
                },
                onDelete = { project ->
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { repository.delete(project.id) }
                            reloadProjects()
                        } catch (error: Exception) { errorMessage = error.message ?: "Не удалось удалить проект" }
                    }
                },
                errorMessage = errorMessage,
                onErrorDismiss = { errorMessage = null }
            )
        } else {
            ProjectEditorScreen(project = opened, repository = repository, onBack = { selectedProjectId = null })
        }
    }
}
