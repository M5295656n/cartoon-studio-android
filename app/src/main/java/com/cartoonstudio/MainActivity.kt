package com.cartoonstudio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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

private val StudioBg = Color(0xFF10131B)
private val Panel = Color(0xFF1B2130)
private val Accent = Color(0xFF8B7CFF)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { CartoonStudioApp() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CartoonStudioApp() {
    var showNewProject by remember { mutableStateOf(false) }
    var projectName by remember { mutableStateOf("Мой мультфильм") }
    var projectMode by remember { mutableStateOf("2D") }
    val sections = listOf(
        Triple("Мои проекты", Icons.Default.Movie, "Создание и монтаж мультфильмов"),
        Triple("Персонажи", Icons.Default.Face, "Импорт и настройка героев"),
        Triple("Фоны и объекты", Icons.Default.Landscape, "Сцены и декорации"),
        Triple("Анимация", Icons.Default.Animation, "Движения и ключевые кадры"),
        Triple("Звук", Icons.Default.GraphicEq, "Голос и звуковые эффекты"),
        Triple("3D-модели", Icons.Default.ViewInAr, "Библиотека моделей")
    )

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            background = StudioBg,
            surface = Panel
        )
    ) {
        Scaffold(
            containerColor = StudioBg,
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("CARTOON STUDIO", fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                            Text("Твоя мультстудия", fontSize = 12.sp, color = Color.LightGray)
                        }
                    },
                    actions = {
                        IconButton(onClick = {}) { Icon(Icons.Default.Settings, "Настройки") }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = StudioBg,
                        titleContentColor = Color.White
                    )
                )
            },
            floatingActionButton = {
                ExtendedFloatingActionButton(
                    onClick = { showNewProject = true },
                    icon = { Icon(Icons.Default.Add, null) },
                    text = { Text("Новый мультфильм") },
                    containerColor = Accent,
                    contentColor = Color.White
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)
            ) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Panel),
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 18.dp)
                ) {
                    Column(Modifier.padding(20.dp)) {
                        Text("СОЗДАВАЙ СВОИ ИСТОРИИ", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Text("От первой сцены до готового мультфильма", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Text("Работай офлайн. Импортируй персонажей, оживляй их и добавляй звук.", color = Color.LightGray, fontSize = 13.sp)
                    }
                }
                Text("РАЗДЕЛЫ СТУДИИ", color = Color.LightGray, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 100.dp)
                ) {
                    items(sections) { item ->
                        Card(
                            onClick = { if (item.first == "Мои проекты") showNewProject = true },
                            colors = CardDefaults.cardColors(containerColor = Panel),
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.height(132.dp)
                        ) {
                            Column(
                                Modifier.fillMaxSize().padding(14.dp),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Icon(item.second, null, tint = Accent, modifier = Modifier.size(28.dp))
                                Column {
                                    Text(item.first, color = Color.White, fontWeight = FontWeight.SemiBold)
                                    Text(item.third, color = Color.LightGray, fontSize = 10.sp, lineHeight = 13.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showNewProject) {
            AlertDialog(
                onDismissRequest = { showNewProject = false },
                title = { Text("Новый мультфильм") },
                text = {
                    Column {
                        OutlinedTextField(
                            value = projectName,
                            onValueChange = { projectName = it },
                            label = { Text("Название проекта") },
                            singleLine = true
                        )
                        Spacer(Modifier.height(12.dp))
                        Text("Тип проекта")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            listOf("2D", "3D", "2D + 3D").forEach { mode ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(selected = projectMode == mode, onClick = { projectMode = mode })
                                    Text(mode, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showNewProject = false }) { Text("Создать") }
                },
                dismissButton = {
                    TextButton(onClick = { showNewProject = false }) { Text("Отмена") }
                }
            )
        }
    }
}
