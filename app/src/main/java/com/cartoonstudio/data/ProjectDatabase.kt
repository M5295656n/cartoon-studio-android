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
        createProjectScenesTable(db)
        createCharacterLibraryTable(db)
        createEditorTables(db)
        createAnimationTables(db)
        addSceneReferenceColumn(db)
        addFrameReferenceColumn(db)
        createProjectImagesTable(db)
        createAnimatedObjectTables(db)
        addGlowColumns(db)
        addGlowMaskColumns(db)
        createRigTables(db)
        createRigAttachmentTable(db)
        createCameraKeyframesTable(db)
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
                last_opened_at INTEGER,
                character_name TEXT,
                workspace_type TEXT NOT NULL DEFAULT 'PROJECT'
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
                is_locked INTEGER NOT NULL DEFAULT 0,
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

    private fun createAnimationTables(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE animation_frames (
                id TEXT NOT NULL PRIMARY KEY,
                project_id TEXT NOT NULL,
                name TEXT NOT NULL,
                position INTEGER NOT NULL,
                created_at INTEGER NOT NULL,
                FOREIGN KEY(project_id) REFERENCES projects(id) ON DELETE CASCADE
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX index_frames_project_position ON animation_frames(project_id, position)")
    }

    private fun addSceneReferenceColumn(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE animation_frames ADD COLUMN scene_id TEXT REFERENCES project_scenes(id) ON DELETE CASCADE")
        db.execSQL("CREATE INDEX index_frames_scene_position ON animation_frames(project_id, scene_id, position)")
    }

    private fun addFrameReferenceColumn(db: SQLiteDatabase) {
        db.execSQL(
            "ALTER TABLE canvas_strokes ADD COLUMN frame_id TEXT REFERENCES animation_frames(id) ON DELETE CASCADE"
        )
    }


    private fun createProjectImagesTable(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE project_images (
                id TEXT NOT NULL PRIMARY KEY,
                project_id TEXT NOT NULL,
                layer_id TEXT NOT NULL,
                frame_id TEXT NOT NULL,
                file_path TEXT NOT NULL,
                x REAL NOT NULL,
                y REAL NOT NULL,
                width REAL NOT NULL,
                height REAL NOT NULL,
                rotation REAL NOT NULL DEFAULT 0,
                opacity REAL NOT NULL DEFAULT 1,
                display_name TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL,
                FOREIGN KEY(project_id) REFERENCES projects(id) ON DELETE CASCADE,
                FOREIGN KEY(layer_id) REFERENCES project_layers(id) ON DELETE CASCADE,
                FOREIGN KEY(frame_id) REFERENCES animation_frames(id) ON DELETE CASCADE
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX index_project_images_frame ON project_images(project_id, frame_id, created_at)")
    }


    private fun createAnimatedObjectTables(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE animated_objects (
                id TEXT NOT NULL PRIMARY KEY,
                project_id TEXT NOT NULL,
                layer_id TEXT NOT NULL,
                file_path TEXT NOT NULL,
                display_name TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL,
                FOREIGN KEY(project_id) REFERENCES projects(id) ON DELETE CASCADE,
                FOREIGN KEY(layer_id) REFERENCES project_layers(id) ON DELETE CASCADE
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX index_animated_objects_project ON animated_objects(project_id)")
        db.execSQL(
            """CREATE TABLE image_keyframes (
                id TEXT NOT NULL PRIMARY KEY,
                animated_object_id TEXT NOT NULL,
                frame_id TEXT NOT NULL,
                x REAL NOT NULL,
                y REAL NOT NULL,
                width REAL NOT NULL,
                height REAL NOT NULL,
                rotation REAL NOT NULL DEFAULT 0,
                opacity REAL NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL,
                UNIQUE(animated_object_id, frame_id),
                FOREIGN KEY(animated_object_id) REFERENCES animated_objects(id) ON DELETE CASCADE,
                FOREIGN KEY(frame_id) REFERENCES animation_frames(id) ON DELETE CASCADE
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX index_image_keyframes_object ON image_keyframes(animated_object_id)")
    }

    private fun addGlowColumns(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE project_images ADD COLUMN glow_enabled INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE project_images ADD COLUMN glow_color INTEGER NOT NULL DEFAULT 4294953047")
        db.execSQL("ALTER TABLE project_images ADD COLUMN glow_intensity REAL NOT NULL DEFAULT 0.8")
        db.execSQL("ALTER TABLE project_images ADD COLUMN glow_radius REAL NOT NULL DEFAULT 0.08")
        db.execSQL("ALTER TABLE animated_objects ADD COLUMN glow_enabled INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE animated_objects ADD COLUMN glow_color INTEGER NOT NULL DEFAULT 4294953047")
        db.execSQL("ALTER TABLE animated_objects ADD COLUMN glow_intensity REAL NOT NULL DEFAULT 0.8")
        db.execSQL("ALTER TABLE animated_objects ADD COLUMN glow_radius REAL NOT NULL DEFAULT 0.08")
        db.execSQL("ALTER TABLE image_keyframes ADD COLUMN glow_intensity REAL NOT NULL DEFAULT 0.8")
    }

    private fun addGlowMaskColumns(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE project_images ADD COLUMN glow_mask TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE animated_objects ADD COLUMN glow_mask TEXT NOT NULL DEFAULT ''")
    }

    private fun createRigTables(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE rig_joints (
                id TEXT NOT NULL PRIMARY KEY,
                project_id TEXT NOT NULL,
                name TEXT NOT NULL,
                parent_id TEXT,
                x REAL NOT NULL,
                y REAL NOT NULL,
                FOREIGN KEY(project_id) REFERENCES projects(id) ON DELETE CASCADE,
                FOREIGN KEY(parent_id) REFERENCES rig_joints(id) ON DELETE CASCADE
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX index_rig_joints_project ON rig_joints(project_id)")
    }

    private fun createRigAttachmentTable(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE rig_attachments (
                animated_object_id TEXT NOT NULL PRIMARY KEY,
                joint_id TEXT NOT NULL,
                pivot_x REAL NOT NULL,
                pivot_y REAL NOT NULL,
                rest_angle REAL NOT NULL,
                created_at INTEGER NOT NULL,
                FOREIGN KEY(animated_object_id) REFERENCES animated_objects(id) ON DELETE CASCADE
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX index_rig_attachments_joint ON rig_attachments(joint_id)")
    }

    private fun createProjectScenesTable(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE project_scenes (id TEXT NOT NULL PRIMARY KEY, project_id TEXT NOT NULL, name TEXT NOT NULL, position INTEGER NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, FOREIGN KEY(project_id) REFERENCES projects(id) ON DELETE CASCADE)""".trimIndent())
        db.execSQL("CREATE INDEX index_project_scenes_project_position ON project_scenes(project_id, position)")
    }

    private fun createCharacterLibraryTable(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE character_library (
                id TEXT NOT NULL PRIMARY KEY,
                name TEXT NOT NULL,
                project_id TEXT NOT NULL UNIQUE,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                FOREIGN KEY(project_id) REFERENCES projects(id) ON DELETE CASCADE
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX index_character_library_updated ON character_library(updated_at DESC)")
    }

    private fun createCameraKeyframesTable(db: SQLiteDatabase) {\n        db.execSQL(\n            \"\"\"CREATE TABLE camera_keyframes (\n                id TEXT NOT NULL PRIMARY KEY,\n                project_id TEXT NOT NULL,\n                scene_id TEXT NOT NULL,\n                frame_position INTEGER NOT NULL,\n                center_x REAL NOT NULL,\n                center_y REAL NOT NULL,\n                zoom REAL NOT NULL DEFAULT 1,\n                rotation REAL NOT NULL DEFAULT 0,\n                UNIQUE(scene_id, frame_position),\n                FOREIGN KEY(project_id) REFERENCES projects(id) ON DELETE CASCADE,\n                FOREIGN KEY(scene_id) REFERENCES project_scenes(id) ON DELETE CASCADE\n            )\"\"\".trimIndent()\n        )\n        db.execSQL(\"CREATE INDEX index_camera_keyframes_scene ON camera_keyframes(project_id, scene_id, frame_position)\")\n    }\n\n    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createEditorTables(db)
            db.execSQL(
                """INSERT INTO project_layers
                    (id, project_id, name, position, is_visible, created_at)
                    SELECT lower(hex(randomblob(16))), id, 'Слой 1', 0, 1,
                           CAST(strftime('%s','now') AS INTEGER) * 1000
                    FROM projects""".trimIndent()
            )
        }
        if (oldVersion < 4) {
            createAnimationTables(db)
            addFrameReferenceColumn(db)
            db.execSQL(
                """INSERT INTO animation_frames (id, project_id, name, position, created_at)
                    SELECT lower(hex(randomblob(16))), id, 'Кадр 1', 0,
                           CAST(strftime('%s','now') AS INTEGER) * 1000
                    FROM projects""".trimIndent()
            )
            db.execSQL(
                """UPDATE canvas_strokes
                    SET frame_id = (
                        SELECT animation_frames.id
                        FROM animation_frames
                        WHERE animation_frames.project_id = canvas_strokes.project_id
                        ORDER BY animation_frames.position ASC
                        LIMIT 1
                    )
                    WHERE frame_id IS NULL""".trimIndent()
            )
        }
        if (oldVersion < 5) createProjectImagesTable(db)
        if (oldVersion == 5) db.execSQL("ALTER TABLE project_images ADD COLUMN rotation REAL NOT NULL DEFAULT 0")
        if (oldVersion < 7) createAnimatedObjectTables(db)
        if (oldVersion >= 2 && oldVersion < 8) db.execSQL("ALTER TABLE project_layers ADD COLUMN is_locked INTEGER NOT NULL DEFAULT 0")
        if (oldVersion < 9) createRigTables(db)
        if (oldVersion < 10) createRigAttachmentTable(db)
        if (oldVersion < 11) db.execSQL("ALTER TABLE projects ADD COLUMN character_name TEXT")
        if (oldVersion < 12) {
            if (oldVersion >= 5) db.execSQL("ALTER TABLE project_images ADD COLUMN display_name TEXT NOT NULL DEFAULT ''")
            if (oldVersion >= 7) db.execSQL("ALTER TABLE animated_objects ADD COLUMN display_name TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 13) {
            db.execSQL("ALTER TABLE projects ADD COLUMN workspace_type TEXT NOT NULL DEFAULT 'PROJECT'")
            createCharacterLibraryTable(db)
        }
        if (oldVersion < 14) {
            createProjectScenesTable(db)
            db.execSQL("ALTER TABLE animation_frames ADD COLUMN scene_id TEXT REFERENCES project_scenes(id) ON DELETE CASCADE")
            db.rawQuery("SELECT id FROM projects", null).use { c ->
                while (c.moveToNext()) {
                    val projectId = c.getString(0)
                    val sceneId = java.util.UUID.randomUUID().toString()
                    val now = System.currentTimeMillis()
                    db.execSQL("INSERT INTO project_scenes (id, project_id, name, position, created_at, updated_at) VALUES (?, ?, 'Сцена 1', 0, ?, ?)", arrayOf(sceneId, projectId, now, now))
                    db.execSQL("UPDATE animation_frames SET scene_id = ? WHERE project_id = ? AND scene_id IS NULL", arrayOf(sceneId, projectId))
                }
            }
            db.execSQL("CREATE INDEX index_frames_scene_position ON animation_frames(project_id, scene_id, position)")
        }
        if (oldVersion < 15) {
            db.execSQL("ALTER TABLE project_images ADD COLUMN opacity REAL NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE image_keyframes ADD COLUMN opacity REAL NOT NULL DEFAULT 1")
        }
        if (oldVersion < 16) addGlowColumns(db)
        if (oldVersion < 17) addGlowMaskColumns(db)\n        if (oldVersion < 18) createCameraKeyframesTable(db)\n    }

    companion object {
        private const val DATABASE_NAME = "cartoon_studio_projects.db"
        private const val DATABASE_VERSION = 18
    }
}
