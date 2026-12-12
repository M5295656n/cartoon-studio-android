package com.cartoonstudio.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

internal class ProjectDatabase(context: Context) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        createProjects(db)
        createEditorTables(db)
    }

    private fun createProjects(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE projects (
                id TEXT NOT NULL PRIMARY KEY,
                name TEXT NOT NULL,
                mode TEXT NOT NULL,
                frame_format TEXT NOT NULL,
                frame_rate INTEGER NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                last_opened_at INTEGER
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX index_projects_updated_at ON projects(updated_at DESC)")
    }

    private fun createEditorTables(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE project_layers (
                id TEXT NOT NULL PRIMARY KEY,
                project_id TEXT NOT NULL,
                name TEXT NOT NULL,
                position INTEGER NOT NULL,
                is_visible INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL,
                FOREIGN KEY(project_id) REFERENCES projects(id) ON DELETE CASCADE
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX index_layers_project_position ON project_layers(project_id, position)")
        db.execSQL(
            """CREATE TABLE canvas_strokes (
                id TEXT NOT NULL PRIMARY KEY,
                project_id TEXT NOT NULL,
                layer_id TEXT NOT NULL,
                points TEXT NOT NULL,
                color INTEGER NOT NULL,
                stroke_width REAL NOT NULL,
                created_at INTEGER NOT NULL,
                FOREIGN KEY(project_id) REFERENCES projects(id) ON DELETE CASCADE,
                FOREIGN KEY(layer_id) REFERENCES project_layers(id) ON DELETE CASCADE
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX index_strokes_layer ON canvas_strokes(layer_id, created_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createEditorTables(db)
            // Preserve existing projects and give each one its first editable layer.
            db.execSQL(
                """INSERT INTO project_layers
                    (id, project_id, name, position, is_visible, created_at)
                    SELECT lower(hex(randomblob(16))), id, 'Слой 1', 0, 1,
                           CAST(strftime('%s','now') AS INTEGER) * 1000
                    FROM projects""".trimIndent()
            )
        }
    }

    companion object {
        private const val DATABASE_NAME = "cartoon_studio_projects.db"
        private const val DATABASE_VERSION = 3
    }
}
