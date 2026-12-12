package com.cartoonstudio.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteConstraintException

class ProjectRepository(context: Context) {
    private val database = ProjectDatabase(context.applicationContext)

    fun getAll(): List<StudioProject> {
        val result = mutableListOf<StudioProject>()
        val cursor = database.readableDatabase.query(
            "projects", null, null, null, null, null, "updated_at DESC"
        )
        cursor.use {
            while (it.moveToNext()) {
                result += StudioProject(
                    id = it.getString(it.getColumnIndexOrThrow("id")),
                    name = it.getString(it.getColumnIndexOrThrow("name")),
                    mode = ProjectMode.fromStored(it.getString(it.getColumnIndexOrThrow("mode"))),
                    format = FrameFormat.entries.firstOrNull {
                        format -> format.name == cursor.getString(cursor.getColumnIndexOrThrow("frame_format"))
                    } ?: FrameFormat.LANDSCAPE,
                    frameRate = it.getInt(it.getColumnIndexOrThrow("frame_rate")),
                    createdAt = it.getLong(it.getColumnIndexOrThrow("created_at")),
                    updatedAt = it.getLong(it.getColumnIndexOrThrow("updated_at")),
                    lastOpenedAt = it.getColumnIndexOrThrow("last_opened_at").let { index ->
                        if (it.isNull(index)) null else it.getLong(index)
                    }
                )
            }
        }
        return result
    }

    fun create(project: StudioProject) {
        try {
            database.writableDatabase.insertOrThrow("projects", null, project.toValues())
        } catch (error: SQLiteConstraintException) {
            throw IllegalStateException("Проект с таким идентификатором уже существует", error)
        }
    }

    fun rename(id: String, newName: String) {
        val cleanName = newName.trim()
        require(cleanName.isNotEmpty()) { "Название проекта не может быть пустым" }
        val values = ContentValues().apply {
            put("name", cleanName)
            put("updated_at", System.currentTimeMillis())
        }
        check(database.writableDatabase.update("projects", values, "id = ?", arrayOf(id)) == 1) {
            "Проект не найден"
        }
    }

    fun duplicate(id: String): StudioProject {
        val source = getById(id) ?: error("Проект не найден")
        val copy = source.copy(
            id = java.util.UUID.randomUUID().toString(),
            name = "${source.name} — копия",
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
            lastOpenedAt = null
        )
        create(copy)
        return copy
    }

    fun delete(id: String) {
        check(database.writableDatabase.delete("projects", "id = ?", arrayOf(id)) == 1) {
            "Проект не найден"
        }
    }

    fun markOpened(id: String): StudioProject {
        val now = System.currentTimeMillis()
        val values = ContentValues().apply {
            put("last_opened_at", now)
            put("updated_at", now)
        }
        check(database.writableDatabase.update("projects", values, "id = ?", arrayOf(id)) == 1) {
            "Проект не найден"
        }
        return getById(id) ?: error("Не удалось открыть проект")
    }

    private fun getById(id: String): StudioProject? =
        getAll().firstOrNull { it.id == id }

    private fun StudioProject.toValues() = ContentValues().apply {
        put("id", id)
        put("name", name)
        put("mode", mode.name)
        put("frame_format", format.name)
        put("frame_rate", frameRate)
        put("created_at", createdAt)
        put("updated_at", updatedAt)
        if (lastOpenedAt == null) putNull("last_opened_at") else put("last_opened_at", lastOpenedAt)
    }

    fun close() = database.close()
}
