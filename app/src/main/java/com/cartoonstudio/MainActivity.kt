package com.cartoonstudio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.cartoonstudio.data.FrameFormat
import com.cartoonstudio.data.ProjectMode
import com.cartoonstudio.data.ProjectRepository
import com.cartoonstudio.data.StudioCharacter
import com.cartoonstudio.data.StudioProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class HomeTab { PROJECTS, CHARACTERS }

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
    var characters by remember { mutableStateOf<List<StudioCharacter>>(emptyList()) }
    var selectedProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedCharacterProject by remember { mutableStateOf<StudioProject?>(null) }
    var selectedTab by rememberSaveable { mutableStateOf(HomeTab.PROJECTS) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    suspend fun reloadProjects() {
        projects = withContext(Dispatchers.IO) { repository.getAll() }
    }
    suspend fun reloadCharacters() {
        characters = withContext(Dispatchers.IO) { repository.getCharacters() }
    }

    LaunchedEffect(Unit) {
        try {
            reloadProjects()
            reloadCharacters()
        } catch (error: Exception) { errorMessage = error.message ?: "Ошибка чтения данных студии" }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = Color(0xFF8B7CFF), onPrimary = Color.White,
        secondary = Color(0xFFB7AFFF), onSecondary = Color(0xFF10131B),
        background = Color(0xFF10131B), onBackground = Color(0xFFF4F5FA),
        surface = Color(0xFF1B2130), onSurface = Color(0xFFF4F5FA),
        surfaceVariant = Color(0xFF293143), onSurfaceVariant = Color(0xFFE0E3EF),
        outline = Color(0xFF697386)
    )) {
        val opened = projects.firstOrNull { it.id == selectedProjectId }
        val isHome = opened == null && selectedCharacterProject == null
        BackHandler(enabled = !isHome) {
            selectedProjectId = null
            selectedCharacterProject = null
        }
        Scaffold(
            containerColor = Color(0xFF10131B),
            bottomBar = {
                if (isHome) {
                    NavigationBar(containerColor = Color(0xFF1B2130)) {
                        NavigationBarItem(
                            selected = selectedTab == HomeTab.PROJECTS,
                            onClick = { selectedTab = HomeTab.PROJECTS },
                            icon = { Icon(Icons.Default.Movie, contentDescription = null) },
                            label = { Text("Проекты") }
                        )
                        NavigationBarItem(
                            selected = selectedTab == HomeTab.CHARACTERS,
                            onClick = { selectedTab = HomeTab.CHARACTERS },
                            icon = { Icon(Icons.Default.Face, contentDescription = null) },
                            label = { Text("Персонажи") }
                        )
                    }
                }
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when {
                    opened != null -> ProjectEditorScreen(project = opened, repository = repository, onBack = { selectedProjectId = null })
                    selectedCharacterProject != null -> CharacterBuilderScreen(
                        project = selectedCharacterProject!!,
                        repository = repository,
                        onBack = { selectedCharacterProject = null; scope.launch { reloadCharacters() } }
                    )
                    selectedTab == HomeTab.CHARACTERS -> CharacterLibraryScreen(
                        characters = characters,
                        onCreate = { name ->
                            scope.launch {
                                try {
                                    val character = withContext(Dispatchers.IO) { repository.createCharacter(name) }
                                    reloadCharacters()
                                    selectedCharacterProject = withContext(Dispatchers.IO) { repository.getCharacterProject(character.id) }
                                } catch (error: Exception) { errorMessage = error.message ?: "Не удалось создать персонажа" }
                            }
                        },
                        onOpen = { character ->
                            scope.launch {
                                try { selectedCharacterProject = withContext(Dispatchers.IO) { repository.getCharacterProject(character.id) } }
                                catch (error: Exception) { errorMessage = error.message ?: "Не удалось открыть персонажа" }
                            }
                        },
                        onRename = { character, name ->
                            scope.launch {
                                try { withContext(Dispatchers.IO) { repository.renameCharacter(character.id, name) }; reloadCharacters() }
                                catch (error: Exception) { errorMessage = error.message ?: "Не удалось переименовать персонажа" }
                            }
                        },
                        onDelete = { character ->
                            scope.launch {
                                try { withContext(Dispatchers.IO) { repository.deleteCharacter(character.id) }; reloadCharacters() }
                                catch (error: Exception) { errorMessage = error.message ?: "Не удалось удалить персонажа" }
                            }
                        },
                        errorMessage = errorMessage,
                        onErrorDismiss = { errorMessage = null }
                    )
                    else -> ProjectsScreen(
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
                                try { withContext(Dispatchers.IO) { repository.rename(project.id, name) }; reloadProjects() }
                                catch (error: Exception) { errorMessage = error.message ?: "Не удалось переименовать проект" }
                            }
                        },
                        onDuplicate = { project ->
                            scope.launch {
                                try { withContext(Dispatchers.IO) { repository.duplicate(project.id) }; reloadProjects() }
                                catch (error: Exception) { errorMessage = error.message ?: "Не удалось скопировать проект" }
                            }
                        },
                        onDelete = { project ->
                            scope.launch {
                                try { withContext(Dispatchers.IO) { repository.delete(project.id) }; reloadProjects() }
                                catch (error: Exception) { errorMessage = error.message ?: "Не удалось удалить проект" }
                            }
                        },
                        errorMessage = errorMessage,
                        onErrorDismiss = { errorMessage = null }
                    )
                }
            }
        }
    }
}
