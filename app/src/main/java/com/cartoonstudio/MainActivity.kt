package com.cartoonstudio

import android.os.Bundle
import android.net.Uri
import android.widget.Toast
import android.content.Intent
import android.os.Build
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.FileOutputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStreamWriter
import java.io.PrintWriter
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.unit.dp
import com.cartoonstudio.data.AssistantChangeSet
import com.cartoonstudio.data.AssistantChangeSetJsonCodec
import com.cartoonstudio.data.AssistantUndoToken
import com.cartoonstudio.data.FrameFormat
import com.cartoonstudio.data.ProjectMode
import com.cartoonstudio.data.ProjectRepository
import com.cartoonstudio.data.ProjectPackageExporter
import com.cartoonstudio.data.ProjectPackageImporter
import com.cartoonstudio.data.StudioCharacter
import com.cartoonstudio.data.StudioProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class HomeTab { PROJECTS, CHARACTERS }

class MainActivity : ComponentActivity() {
    companion object {
        @Volatile private var crashHandlerInstalled = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashReportHandler()
        setContent { CartoonStudioApp() }
        showPreviousCrashReportIfPresent()
    }

    private fun crashReportFile(): File = File(filesDir, "last_crash_report.txt")

    private fun installCrashReportHandler() {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                OutputStreamWriter(FileOutputStream(crashReportFile(), false), Charsets.UTF_8).use { output ->
                    PrintWriter(output).use { writer ->
                        writer.println("Cartoon Studio crash report")
                        writer.println("App version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                        writer.println("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                        writer.println("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
                        writer.println("Thread: ${thread.name}")
                        writer.println()
                        throwable.printStackTrace(writer)
                        writer.flush()
                    }
                }
            } catch (_: Throwable) {
                // Preserve the original crash even if writing the diagnostic report fails.
            }
            if (previousHandler != null) {
                previousHandler.uncaughtException(thread, throwable)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
                System.exit(10)
            }
        }
    }

    private fun showPreviousCrashReportIfPresent() {
        val report = crashReportFile()
        if (!report.isFile || report.length() == 0L) return
        Handler(Looper.getMainLooper()).post {
            if (isFinishing || isDestroyed) return@post
            AlertDialog.Builder(this)
                .setTitle("Найден отчёт о сбое")
                .setMessage("В прошлый раз Cartoon Studio завершилось с ошибкой. Отправь технический отчёт, чтобы определить причину вылета. В отчёте содержатся сведения о версии приложения, устройстве и стек ошибки.")
                .setPositiveButton("Отправить отчёт") { _, _ ->
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "Сбой Cartoon Studio ${BuildConfig.VERSION_NAME}")
                        putExtra(Intent.EXTRA_TEXT, runCatching { report.readText(Charsets.UTF_8) }
                            .getOrElse { "Не удалось прочитать отчёт: ${it.message}" })
                    }
                    startActivity(Intent.createChooser(shareIntent, "Отправить отчёт"))
                }
                .setNegativeButton("Позже", null)
                .show()
        }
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
    var exportTarget by remember { mutableStateOf<StudioProject?>(null) }
    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }
    var assistantContextTarget by remember { mutableStateOf<StudioProject?>(null) }
    var assistantCommandTargetId by remember { mutableStateOf<String?>(null) }
    var assistantChangeSet by remember { mutableStateOf<AssistantChangeSet?>(null) }
    var assistantValidation by remember { mutableStateOf<com.cartoonstudio.data.AssistantValidationResult?>(null) }
    var assistantUndoToken by remember { mutableStateOf<AssistantUndoToken?>(null) }
    var showAssistantUndo by remember { mutableStateOf(false) }
    val assistantCommandLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val targetId = assistantCommandTargetId
        assistantCommandTargetId = null
        if (uri != null && targetId != null) {
            scope.launch {
                try {
                    val json = withContext(Dispatchers.IO) {
                        val input = context.contentResolver.openInputStream(uri)
                            ?: error("Не удалось открыть файл команд")
                        input.use { stream ->
                            val output = ByteArrayOutputStream()
                            val buffer = ByteArray(8192)
                            var total = 0
                            while (true) {
                                val count = stream.read(buffer)
                                if (count < 0) break
                                total += count
                                require(total <= AssistantChangeSetJsonCodec.MAX_JSON_BYTES) {
                                    "Файл команд превышает допустимый размер 256 КБ"
                                }
                                output.write(buffer, 0, count)
                            }
                            output.toString(Charsets.UTF_8.name())
                        }
                    }
                    val decoded = AssistantChangeSetJsonCodec.decode(json)
                    require(decoded.projectId == targetId) {
                        "Командный файл относится к другому проекту"
                    }
                    val validation = withContext(Dispatchers.IO) {
                        repository.validateAssistantChangeSet(decoded)
                    }
                    assistantChangeSet = decoded
                    assistantValidation = validation
                } catch (error: Exception) {
                    errorMessage = error.message ?: "Не удалось прочитать команды ChatGPT"
                }
            }
        }
    }
    val assistantContextExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val target = assistantContextTarget
        assistantContextTarget = null
        if (uri != null && target != null) {
            scope.launch {
                try {
                    val json = withContext(Dispatchers.IO) {
                        AssistantChangeSetJsonCodec.encodeProjectContext(
                            repository.getAssistantProjectContext(target.id)
                        )
                    }
                    withContext(Dispatchers.IO) {
                        val output = context.contentResolver.openOutputStream(uri)
                            ?: error("Не удалось открыть файл для сохранения")
                        output.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                    }
                    Toast.makeText(context, "Контекст проекта сохранён. Прикрепи JSON-файл к чату ChatGPT.", Toast.LENGTH_LONG).show()
                } catch (error: Exception) {
                    errorMessage = error.message ?: "Не удалось подготовить контекст ChatGPT"
                }
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> pendingImportUri = uri }
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val target = exportTarget
        exportTarget = null
        if (uri != null && target != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val output = context.contentResolver.openOutputStream(uri)
                            ?: error("Не удалось открыть файл для сохранения")
                        output.use { ProjectPackageExporter(context).export(target.id, it) }
                    }
                    Toast.makeText(context, "Проект сохранён в файл", Toast.LENGTH_LONG).show()
                } catch (error: Exception) {
                    errorMessage = error.message ?: "Не удалось экспортировать проект"
                }
            }
        }
    }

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
                        onExport = { project ->
                            exportTarget = project
                            val safeName = project.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(60)
                            exportLauncher.launch("${safeName.ifBlank { "project" }}.cartoonproject")
                        },
                        onAssistantExport = { project ->
                            assistantContextTarget = project
                            val safeName = project.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(60)
                            assistantContextExportLauncher.launch("${safeName.ifBlank { "project" }}-chatgpt-context.json")
                        },
                        onAssistantImport = { project ->
                            assistantCommandTargetId = project.id
                            assistantCommandLauncher.launch(arrayOf("application/json", "text/*"))
                        },
                        onImport = { importLauncher.launch(arrayOf("application/zip", "application/octet-stream")) },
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
        assistantChangeSet?.let { changeSet ->
            val validation = assistantValidation
            val targetName = projects.firstOrNull { it.id == changeSet.projectId }?.name ?: "Неизвестный проект"
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { assistantChangeSet = null; assistantValidation = null },
                title = { Text("Проверка команд ChatGPT") },
                text = {
                    androidx.compose.foundation.layout.Column(
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Проект: $targetName")
                        Text("Будет выполнено: ${changeSet.commands.size} команд")
                        changeSet.commands.forEachIndexed { index, command ->
                            Text("${index + 1}. ${command.description}", color = Color.LightGray)
                        }
                        if (validation != null && !validation.isValid) {
                            Text("Применение запрещено:", color = MaterialTheme.colorScheme.error)
                            validation.errors.forEach { Text("• $it", color = MaterialTheme.colorScheme.error) }
                        } else {
                            Text("Команды проверены. Изменения будут внесены одной транзакцией; при ошибке база откатит весь пакет.", color = Color(0xFF9ED9B0))
                        }
                    }
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(
                        enabled = validation?.isValid == true,
                        onClick = {
                            val approved = changeSet
                            assistantChangeSet = null
                            assistantValidation = null
                            scope.launch {
                                try {
                                    val token = withContext(Dispatchers.IO) {
                                        repository.applyAssistantChangeSet(approved)
                                    }
                                    assistantUndoToken = token
                                    showAssistantUndo = true
                                    reloadProjects()
                                    Toast.makeText(context, "Команды ChatGPT применены", Toast.LENGTH_LONG).show()
                                } catch (error: Exception) {
                                    errorMessage = error.message ?: "Не удалось применить команды"
                                }
                            }
                        }
                    ) { Text("Применить изменения") }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        assistantChangeSet = null
                        assistantValidation = null
                    }) { Text("Отмена") }
                }
            )
        }
        if (showAssistantUndo) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showAssistantUndo = false; assistantUndoToken = null },
                title = { Text("Изменения применены") },
                text = { Text("Пакет применён. Можно сразу отменить его, если после применения проект ещё не редактировался.") },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        val token = assistantUndoToken
                        showAssistantUndo = false
                        assistantUndoToken = null
                        if (token != null) scope.launch {
                            try {
                                withContext(Dispatchers.IO) { repository.undoAssistantChangeSet(token) }
                                reloadProjects()
                                Toast.makeText(context, "Изменения отменены", Toast.LENGTH_LONG).show()
                            } catch (error: Exception) {
                                errorMessage = error.message ?: "Не удалось отменить изменения"
                            }
                        }
                    }) { Text("Отменить изменения") }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        showAssistantUndo = false
                        assistantUndoToken = null
                    }) { Text("Оставить") }
                }
            )
        }
        pendingImportUri?.let { uri ->
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { pendingImportUri = null },
                title = { Text("Импортировать проект?") },
                text = { Text("Будет создана отдельная копия проекта. Существующие проекты и их файлы не изменятся.") },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        pendingImportUri = null
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    val input = context.contentResolver.openInputStream(uri)
                                        ?: error("Не удалось открыть выбранный файл")
                                    input.use { ProjectPackageImporter(context).import(it) }
                                }
                                reloadProjects()
                                reloadCharacters()
                                Toast.makeText(context, "Проект успешно импортирован", Toast.LENGTH_LONG).show()
                            } catch (error: Exception) {
                                errorMessage = error.message ?: "Не удалось импортировать проект"
                            }
                        }
                    }) { Text("Импортировать") }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { pendingImportUri = null }) { Text("Отмена") }
                }
            )
        }
    }
}
