package com.cartoonstudio.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Exports one isolated project. No database file or absolute device path is included.
 * The caller owns the destination URI; this class only writes the package stream.
 */
class ProjectPackageExporter(context: Context) {
    private val appContext = context.applicationContext
    private val database = ProjectDatabase(appContext)

    fun export(projectId: String, destination: OutputStream) {
        require(projectId.isNotBlank()) { "Не указан проект для экспорта" }
        val db = database.readableDatabase
        val project = readSingleProject(db, projectId)
        val assetFiles = collectAssetFiles(db, projectId)
        val uniqueAssets = linkedMapOf<String, AssetRecord>()
        val assetByOriginalPath = assetFiles.mapValues { (_, file) ->
            val digest = sha256(file)
            uniqueAssets.getOrPut(digest) {
                val extension = file.extension.lowercase(Locale.ROOT)
                    .filter { it.isLetterOrDigit() }.take(8).ifBlank { "bin" }
                AssetRecord(digest, file, digest, "assets/$digest.$extension", digest, file.length())
            }
        }
        val assetRecords = uniqueAssets.values.toList()

        val animatedIds = readIds(db, "animated_objects", "project_id", projectId)
        val tables = linkedMapOf<String, JSONArray>()
        tables["projects"] = readRows(db, "projects", "id = ?", arrayOf(projectId), emptyMap())
        tables["project_scenes"] = readRows(db, "project_scenes", "project_id = ?", arrayOf(projectId), emptyMap())
        tables["project_layers"] = readRows(db, "project_layers", "project_id = ?", arrayOf(projectId), emptyMap())
        tables["animation_frames"] = readRows(db, "animation_frames", "project_id = ?", arrayOf(projectId), emptyMap())
        tables["canvas_strokes"] = readRows(db, "canvas_strokes", "project_id = ?", arrayOf(projectId), emptyMap())
        tables["project_images"] = readRows(db, "project_images", "project_id = ?", arrayOf(projectId), assetByOriginalPath)
        tables["animated_objects"] = readRows(db, "animated_objects", "project_id = ?", arrayOf(projectId), assetByOriginalPath)
        tables["rig_joints"] = readRows(db, "rig_joints", "project_id = ?", arrayOf(projectId), emptyMap())
        tables["camera_keyframes"] = readRows(db, "camera_keyframes", "project_id = ?", arrayOf(projectId), emptyMap())
        tables["character_library"] = readRows(db, "character_library", "project_id = ?", arrayOf(projectId), emptyMap())
        if (animatedIds.isNotEmpty()) {
            val placeholders = animatedIds.joinToString(",") { "?" }
            tables["image_keyframes"] = readRows(
                db, "image_keyframes", "animated_object_id IN ($placeholders)", animatedIds.toTypedArray(), emptyMap()
            )
            tables["rig_attachments"] = readRows(
                db, "rig_attachments", "animated_object_id IN ($placeholders)", animatedIds.toTypedArray(), emptyMap()
            )
        } else {
            tables["image_keyframes"] = JSONArray()
            tables["rig_attachments"] = JSONArray()
        }

        val data = JSONObject().put("tables", JSONObject(tables))
        val manifestAssets = JSONArray()
        assetRecords.forEach { asset ->
            manifestAssets.put(JSONObject()
                .put("id", asset.id)
                .put("path", asset.packagePath)
                .put("size", asset.size)
                .put("sha256", asset.sha256)
                .put("extension", asset.file.extension.lowercase(Locale.ROOT)))
        }
        val manifest = JSONObject()
            .put("format", "cartoonproject")
            .put("formatVersion", FORMAT_VERSION)
            .put("appSchemaVersion", APP_SCHEMA_VERSION)
            .put("createdAt", System.currentTimeMillis())
            .put("project", project)
            .put("assets", manifestAssets)

        ZipOutputStream(BufferedOutputStream(destination)).use { zip ->
            writeEntry(zip, "manifest.json", manifest.toString(2).toByteArray(Charsets.UTF_8))
            writeEntry(zip, "project-data.json", data.toString().toByteArray(Charsets.UTF_8))
            assetRecords.forEach { asset ->
                zip.putNextEntry(ZipEntry(asset.packagePath))
                BufferedInputStream(FileInputStream(asset.file)).use { input ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        zip.write(buffer, 0, count)
                    }
                }
                zip.closeEntry()
            }
            zip.finish()
        }
    }

    private fun readSingleProject(db: SQLiteDatabase, projectId: String): JSONObject =
        db.query("projects", null, "id = ?", arrayOf(projectId), null, null, null).use { cursor ->
            check(cursor.moveToFirst()) { "Проект не найден" }
            cursorToJson(cursor, emptyMap())
        }

    private fun collectAssetFiles(db: SQLiteDatabase, projectId: String): Map<String, File> {
        val paths = linkedSetOf<String>()
        listOf("project_images", "animated_objects").forEach { table ->
            db.query(table, arrayOf("file_path"), "project_id = ?", arrayOf(projectId), null, null, null).use { cursor ->
                while (cursor.moveToNext()) {
                    val path = cursor.getString(0)?.takeIf { it.isNotBlank() }
                        ?: error("В проекте найден пустой путь к изображению")
                    paths += path
                }
            }
        }
        val root = appContext.filesDir.canonicalFile
        return paths.associateWith { path ->
            val file = File(path).canonicalFile
            require(file.path.startsWith(root.path + File.separator)) {
                "Файл ресурса находится вне защищённой папки приложения"
            }
            require(file.isFile && file.canRead()) { "Не найден файл ресурса проекта: ${file.name}" }
            file
        }
    }

    private fun readIds(db: SQLiteDatabase, table: String, column: String, projectId: String): List<String> {
        val result = mutableListOf<String>()
        db.query(table, arrayOf("id"), "$column = ?", arrayOf(projectId), null, null, null).use { cursor ->
            while (cursor.moveToNext()) result += cursor.getString(0)
        }
        return result
    }

    private fun readRows(
        db: SQLiteDatabase,
        table: String,
        selection: String,
        selectionArgs: Array<String>,
        assets: Map<String, AssetRecord>
    ): JSONArray {
        val rows = JSONArray()
        db.query(table, null, selection, selectionArgs, null, null, null).use { cursor ->
            while (cursor.moveToNext()) rows.put(cursorToJson(cursor, assets))
        }
        return rows
    }

    private fun cursorToJson(cursor: Cursor, assets: Map<String, AssetRecord>): JSONObject {
        val row = JSONObject()
        for (index in 0 until cursor.columnCount) {
            val name = cursor.getColumnName(index)
            if (cursor.isNull(index)) {
                row.put(name, JSONObject.NULL)
                continue
            }
            val value: Any = when (cursor.getType(index)) {
                Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(index)
                Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(index)
                Cursor.FIELD_TYPE_BLOB -> JSONObject().put("__blobBase64", Base64.encodeToString(cursor.getBlob(index), Base64.NO_WRAP))
                else -> {
                    val text = cursor.getString(index)
                    if (name == "file_path") {
                        val asset = assets[text] ?: error("Не удалось сопоставить файл ресурса")
                        "asset://${asset.id}"
                    } else text
                }
            }
            row.put(name, value)
        }
        return row
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        BufferedInputStream(FileInputStream(file)).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun writeEntry(zip: ZipOutputStream, name: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }

    private data class AssetRecord(
        val file: File,
        val id: String,
        val packagePath: String,
        val sha256: String,
        val size: Long
    )

    companion object {
        const val FORMAT_VERSION = 1
        const val APP_SCHEMA_VERSION = 18
    }
}
