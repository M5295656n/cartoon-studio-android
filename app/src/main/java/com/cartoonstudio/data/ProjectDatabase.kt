package com.cartoonstudio.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

internal class ProjectDatabase(context: Context) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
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

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Future schema changes must use explicit migrations; never erase user projects.
    }

    companion object {
        private const val DATABASE_NAME = "cartoon_studio_projects.db"
        private const val DATABASE_VERSION = 1
    }
}
