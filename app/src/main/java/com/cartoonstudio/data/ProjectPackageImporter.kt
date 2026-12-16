package com.cartoonstudio.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * Imports a .cartoonproject archive as a new independent project.
 * All database writes are transactional and extracted files are removed on failure.
 */
class ProjectPackageImporter(context: Context) {
    private val appContext = context.applicationContext
    private val database = ProjectDatabase(appContext)

    fun import(source: InputStream): StudioProject {
        val entries = readArchive(source)
        val manifest = JSONObject(String(entries.getValue("manifest.json"), Charsets.UTF_8))
        require(manifest.optString("format") == "cartoonproject") { "Это не файл Cartoon Studio" }
        require(manifest.optInt("formatVersion", -1) == FORMAT_VERSION) { "Версия формата проекта не поддерживается" }
        require(manifest.optInt("appSchemaVersion", -1) <= APP_SCHEMA_VERSION) {
            "Проект создан в более новой версии Cartoon Studio. Обнови приложение."
        }
        require(manifest.optInt("appSchemaVersion", -1) == APP_SCHEMA_VERSION) {
            "Эта версия проекта не поддерживается. Нужна совместимая версия Cartoon Studio."
        }

        val data = JSONObject(String(entries.getValue("project-data.json"), Charsets.UTF_8))
        val tables = data.getJSONObject("tables")
        val sourceProjectRows = tables.getJSONArray("projects")
        require(sourceProjectRows.length() == 1) { "В архиве должно находиться ровно одно рабочее пространство" }
        val sourceProject = sourceProjectRows.getJSONObject(0)
        val originalProjectId = sourceProject.getString("id")
        require(originalProjectId == manifest.getJSONObject("project").getString("id")) {
            "Идентификатор проекта в архиве не совпадает"
        }

        val newProjectId = UUID.randomUUID().toString()
        val idMaps = buildIdMaps(tables)
        idMaps["projects"] = mapOf(originalProjectId to newProjectId)
        val assetPaths = extractAndVerifyAssets(manifest.getJSONArray("assets"), entries, newProjectId)

        val db = database.writableDatabase
        var transactionStarted = false
        try {
            db.beginTransaction()
            transactionStarted = true
            val importedProject = insertProject(db, sourceProject, newProjectId)
            insertRows(db, tables, "project_scenes", idMaps, newProjectId, assetPaths)
            insertRows(db, tables, "project_layers", idMaps, newProjectId, assetPaths)
            insertRows(db, tables, "animation_frames", idMaps, newProjectId, assetPaths)
            insertRows(db, tables, "rig_joints", idMaps, newProjectId, assetPaths, parentFirst = true)
            insertRows(db, tables, "canvas_strokes", idMaps, newProjectId, assetPaths)
            insertRows(db, tables, "project_images", idMaps, newProjectId, assetPaths)
            insertRows(db, tables, "animated_objects", idMaps, newProjectId, assetPaths)
            insertRows(db, tables, "image_keyframes", idMaps, newProjectId, assetPaths)
            insertRows(db, tables, "rig_attachments", idMaps, newProjectId, assetPaths)
            insertRows(db, tables, "camera_keyframes", idMaps, newProjectId, assetPaths)
            insertRows(db, tables, "character_library", idMaps, newProjectId, assetPaths)
            db.setTransactionSuccessful()
            return importedProject
        } catch (error: Exception) {
            File(appContext.filesDir, "project-assets/$newProjectId").deleteRecursively()
            throw error
        } finally {
            if (transactionStarted) db.endTransaction()
        }
    }

    private fun readArchive(source: InputStream): Map<String, ByteArray> {
        val result = linkedMapOf<String, ByteArray>()
        var totalBytes = 0L
        ZipInputStream(BufferedInputStream(source)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(!entry.isDirectory) { "В архиве обнаружена недопустимая папка" }
                val name = entry.name
                require(!name.startsWith("/") && !name.contains("\\\\") &&
                    name.split('/').none { it == ".." || it == "." || it.isBlank() }) {
                    "В архиве обнаружен небезопасный путь"
                }
                require(name == "manifest.json" || name == "project-data.json" ||
                    name.matches(Regex("assets/[0-9a-f]{64}\\.[A-Za-z0-9]{1,8}"))) {
                    "В архиве обнаружен неизвестный файл"
                }
                require(!result.containsKey(name)) { "В архиве есть повторяющиеся файлы" }
                val maxEntry = if (name.startsWith("assets/")) MAX_ASSET_BYTES else MAX_METADATA_BYTES
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var entryBytes = 0L
                while (true) {
                    val count = zip.read(buffer)
                    if (count < 0) break
                    entryBytes += count
                    totalBytes += count
                    require(entryBytes <= maxEntry && totalBytes <= MAX_TOTAL_BYTES) {
                        "Архив слишком большой"
                    }
                    output.write(buffer, 0, count)
                }
                result[name] = output.toByteArray()
                require(result.size <= MAX_ENTRIES) { "В архиве слишком много файлов" }
                zip.closeEntry()
            }
        }
        require(result.containsKey("manifest.json") && result.containsKey("project-data.json")) {
            "Архив проекта неполный"
        }
        return result
    }

    private fun extractAndVerifyAssets(
        manifestAssets: JSONArray,
        entries: Map<String, ByteArray>,
        projectId: String
    ): Map<String, String> {
        val directory = File(appContext.filesDir, "project-assets/$projectId")
        require(directory.mkdirs() || directory.isDirectory) { "Не удалось подготовить папку ресурсов" }
        val result = mutableMapOf<String, String>()
        try {
            for (index in 0 until manifestAssets.length()) {
                val item = manifestAssets.getJSONObject(index)
                val id = item.getString("id")
                val path = item.getString("path")
                val expectedHash = item.getString("sha256")
                require(id.matches(Regex("[0-9a-f]{64}")) && expectedHash == id) { "Некорректный идентификатор ресурса" }
                require(path.matches(Regex("assets/[0-9a-f]{64}\\.[A-Za-z0-9]{1,8}"))) { "Некорректный путь ресурса" }
                require(path.substringAfter('/').substringBefore('.') == id) { "Ресурс не совпадает с манифестом" }
                require(!result.containsKey("asset://$id")) { "Повторяющийся ресурс в манифесте" }
                val bytes = entries[path] ?: error("В архиве отсутствует ресурс проекта")
                require(bytes.size.toLong() == item.getLong("size")) { "Размер ресурса не совпадает" }
                require(sha256(bytes) == expectedHash) { "Не пройдена проверка целостности ресурса" }
                val extension = path.substringAfterLast('.')
                val file = File(directory, "$id.$extension")
                file.writeBytes(bytes)
                result["asset://$id"] = file.absolutePath
            }
            val referenced = entries.keys.filter { it.startsWith("assets/") }.toSet()
            val declared = (0 until manifestAssets.length()).map {
                manifestAssets.getJSONObject(it).getString("path")
            }.toSet()
            require(referenced == declared) { "Список ресурсов архива не совпадает с манифестом" }
            return result
        } catch (error: Exception) {
            directory.deleteRecursively()
            throw error
        }
    }

    private fun buildIdMaps(tables: JSONObject): MutableMap<String, Map<String, String>> {
        val maps = mutableMapOf<String, Map<String, String>>()
        val idTables = listOf(
            "projects", "project_scenes", "project_layers", "animation_frames",
            "canvas_strokes", "project_images", "animated_objects", "image_keyframes",
            "rig_joints", "camera_keyframes", "character_library"
        )
        idTables.forEach { table ->
            val rows = tables.optJSONArray(table) ?: JSONArray()
            val map = linkedMapOf<String, String>()
            for (i in 0 until rows.length()) {
                val oldId = rows.getJSONObject(i).optString("id")
                require(oldId.isNotBlank() && !map.containsKey(oldId)) { "В архиве обнаружены повторяющиеся идентификаторы" }
                map[oldId] = UUID.randomUUID().toString()
            }
            maps[table] = map
        }
        val attachments = tables.optJSONArray("rig_attachments") ?: JSONArray()
        val attachmentMap = linkedMapOf<String, String>()
        for (i in 0 until attachments.length()) {
            val objectId = attachments.getJSONObject(i).optString("animated_object_id")
            require(objectId.isNotBlank() && !attachmentMap.containsKey(objectId)) { "Повторяющаяся привязка скелета" }
            attachmentMap[objectId] = maps.getValue("animated_objects")[objectId]
                ?: error("Привязка ссылается на неизвестную часть персонажа")
        }
        maps["rig_attachments"] = attachmentMap
        return maps
    }

    private fun insertProject(db: SQLiteDatabase, source: JSONObject, newId: String): StudioProject {
        val values = jsonToValues(source, emptyMap(), emptyMap()).apply {
            put("id", newId)
            put("name", source.getString("name") + " (импорт)")
            put("created_at", System.currentTimeMillis())
            put("updated_at", System.currentTimeMillis())
            putNull("last_opened_at")
        }
        db.insertOrThrow("projects", null, values)
        return StudioProject(
            id = newId,
            name = values.getAsString("name"),
            mode = ProjectMode.fromStored(source.getString("mode")),
            format = FrameFormat.valueOf(source.getString("frame_format")),
            frameRate = source.getInt("frame_rate"),
            createdAt = values.getAsLong("created_at") ?: System.currentTimeMillis(),
            updatedAt = values.getAsLong("updated_at") ?: System.currentTimeMillis(),
            lastOpenedAt = null
        )
    }

    private fun insertRows(
        db: SQLiteDatabase,
        tables: JSONObject,
        table: String,
        maps: Map<String, Map<String, String>>,
        newProjectId: String,
        assets: Map<String, String>,
        parentFirst: Boolean = false
    ) {
        val rows = tables.optJSONArray(table) ?: JSONArray()
        val pending = (0 until rows.length()).map { rows.getJSONObject(it) }.toMutableList()
        var attempts = 0
        while (pending.isNotEmpty()) {
            val iterator = pending.iterator()
            var inserted = 0
            while (iterator.hasNext()) {
                val row = iterator.next()
                val values = jsonToValues(row, maps, assets)
                remapForeignKeys(table, values, maps, newProjectId, assets)
                try {
                    db.insertOrThrow(table, null, values)
                    iterator.remove()
                    inserted++
                } catch (error: android.database.sqlite.SQLiteConstraintException) {
                    if (!parentFirst || table != "rig_joints") throw error
                }
            }
            if (pending.isNotEmpty()) {
                attempts++
                check(inserted > 0 && attempts <= pending.size + 1) {
                    "Не удалось восстановить связи скелета персонажа"
                }
            }
        }
    }

    private fun remapForeignKeys(
        table: String,
        values: ContentValues,
        maps: Map<String, Map<String, String>>,
        projectId: String,
        assets: Map<String, String>
    ) {
        if (table in setOf(
                "project_scenes", "project_layers", "animation_frames", "canvas_strokes",
                "project_images", "animated_objects", "rig_joints", "camera_keyframes",
                "character_library"
            )
        ) values.put("project_id", projectId)
        fun remap(column: String, tableName: String) {
            val old = values.getAsString(column) ?: return
            val new = maps[tableName]?.get(old)
                ?: error("В проекте найдена ссылка на отсутствующий объект")
            values.put(column, new)
        }
        when (table) {
            "project_scenes" -> remap("id", "project_scenes")
            "project_layers" -> remap("id", "project_layers")
            "animation_frames" -> {
                remap("id", "animation_frames")
                remap("scene_id", "project_scenes")
            }
            "canvas_strokes" -> {
                remap("id", "canvas_strokes")
                remap("layer_id", "project_layers")
                remap("frame_id", "animation_frames")
            }
            "project_images" -> {
                remap("id", "project_images")
                remap("layer_id", "project_layers")
                remap("frame_id", "animation_frames")
            }
            "animated_objects" -> {
                remap("id", "animated_objects")
                remap("layer_id", "project_layers")
            }
            "image_keyframes" -> {
                remap("id", "image_keyframes")
                remap("animated_object_id", "animated_objects")
                remap("frame_id", "animation_frames")
            }
            "rig_joints" -> {
                remap("id", "rig_joints")
                val parent = values.getAsString("parent_id")
                if (parent != null) remap("parent_id", "rig_joints")
            }
            "rig_attachments" -> {
                remap("animated_object_id", "animated_objects")
                remap("joint_id", "rig_joints")
            }
            "camera_keyframes" -> {
                remap("id", "camera_keyframes")
                remap("scene_id", "project_scenes")
            }
            "character_library" -> {
                remap("id", "character_library")
            }
        }
        if (table == "project_images" || table == "animated_objects") {
            val path = values.getAsString("file_path") ?: error("В архиве отсутствует ссылка на ресурс")
            values.put("file_path", assets[path] ?: error("Не найден ресурс, используемый проектом"))
        }
    }

    private fun jsonToValues(
        row: JSONObject,
        maps: Map<String, Map<String, String>>,
        assets: Map<String, String>
    ): ContentValues {
        val values = ContentValues()
        val keys = row.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (row.isNull(key)) {
                values.putNull(key)
                continue
            }
            val value = row.get(key)
            when (value) {
                is JSONObject -> {
                    if (value.has("__blobBase64")) {
                        values.put(key, Base64.decode(value.getString("__blobBase64"), Base64.DEFAULT))
                    } else error("Неизвестный тип данных в проекте")
                }
                is Boolean -> values.put(key, if (value) 1 else 0)
                is Int -> values.put(key, value)
                is Long -> values.put(key, value)
                is Double -> values.put(key, value)
                is String -> values.put(key, value)
                else -> error("Неподдерживаемое поле проекта: $key")
            }
        }
        return values
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    companion object {
        const val FORMAT_VERSION = 1
        const val APP_SCHEMA_VERSION = 18
        private const val MAX_ENTRIES = 512
        private const val MAX_METADATA_BYTES = 20L * 1024 * 1024
        private const val MAX_ASSET_BYTES = 40L * 1024 * 1024
        private const val MAX_TOTAL_BYTES = 80L * 1024 * 1024
    }
}
