package com.cartoonstudio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cartoonstudio.data.StudioCharacter

private val CharacterBg = Color(0xFF10131B)
private val CharacterPanel = Color(0xFF1B2130)
private val CharacterAccent = Color(0xFFFFC857)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CharacterLibraryScreen(
    characters: List<StudioCharacter>,
    onCreate: (String) -> Unit,
    onOpen: (StudioCharacter) -> Unit,
    onRename: (StudioCharacter, String) -> Unit,
    onDelete: (StudioCharacter) -> Unit,
    errorMessage: String?,
    onErrorDismiss: () -> Unit
) {
    var createOpen by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<StudioCharacter?>(null) }
    var deleteTarget by remember { mutableStateOf<StudioCharacter?>(null) }

    Scaffold(
        containerColor = CharacterBg,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("ПЕРСОНАЖИ", fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                        Text("Библиотека персонажей", fontSize = 12.sp, color = Color.LightGray)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CharacterBg, titleContentColor = Color.White)
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { name = ""; createOpen = true },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text("Новый персонаж") },
                containerColor = CharacterAccent,
                contentColor = Color(0xFF171923)
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("МОЯ БИБЛИОТЕКА", color = Color.LightGray, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text("${characters.size}", color = CharacterAccent, fontSize = 12.sp)
            }
            Spacer(Modifier.height(12.dp))
            if (characters.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.Face, null, tint = CharacterAccent, modifier = Modifier.size(52.dp))
                        Spacer(Modifier.height(12.dp))
                        Text("Пока нет персонажей", color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text("Создай персонажа отдельно от мультпроекта.", color = Color.LightGray, fontSize = 13.sp)
                    }
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 100.dp)) {
                    items(characters, key = { it.id }) { character ->
                        CharacterCard(
                            character = character,
                            onOpen = { onOpen(character) },
                            onRename = { renameTarget = character },
                            onDelete = { deleteTarget = character }
                        )
                    }
                }
            }
        }
    }

    if (createOpen) {
        AlertDialog(
            onDismissRequest = { createOpen = false },
            title = { Text("Новый персонаж") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it.take(60) }, label = { Text("Имя персонажа") }, placeholder = { Text("Например, Михаил") }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = { onCreate(name); createOpen = false }, enabled = name.isNotBlank()) { Text("Создать") }
            },
            dismissButton = { TextButton(onClick = { createOpen = false }) { Text("Отмена") } }
        )
    }
    renameTarget?.let { target ->
        var draft by remember(target.id) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Переименовать персонажа") },
            text = { OutlinedTextField(value = draft, onValueChange = { draft = it.take(60) }, singleLine = true, label = { Text("Имя") }) },
            confirmButton = { TextButton(onClick = { onRename(target, draft); renameTarget = null }, enabled = draft.isNotBlank()) { Text("Сохранить") } },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Отмена") } }
        )
    }
    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Удалить персонажа?") },
            text = { Text("«${target.name}» и его рабочая область будут удалены.") },
            confirmButton = { TextButton(onClick = { onDelete(target); deleteTarget = null }) { Text("Удалить", color = MaterialTheme.colorScheme.error) } },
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
private fun CharacterCard(
    character: StudioCharacter,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    Card(onClick = onOpen, colors = CardDefaults.cardColors(containerColor = CharacterPanel), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = RoundedCornerShape(14.dp), color = CharacterAccent.copy(alpha = 0.15f)) {
                Icon(Icons.Default.Face, null, tint = CharacterAccent, modifier = Modifier.padding(12.dp).size(28.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(character.name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text("Отдельная модель персонажа", color = Color.LightGray, fontSize = 11.sp)
            }
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, "Действия", tint = Color.LightGray) }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("Переименовать") }, leadingIcon = { Icon(Icons.Default.Edit, null) }, onClick = { menuOpen = false; onRename() })
                    DropdownMenuItem(text = { Text("Удалить") }, leadingIcon = { Icon(Icons.Default.Delete, null) }, onClick = { menuOpen = false; onDelete() })
                }
            }
        }
    }
}
