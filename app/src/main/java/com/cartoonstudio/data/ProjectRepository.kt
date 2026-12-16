package com.cartoonstudio.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import java.util.UUID

class ProjectRepository(context: Context) {
    private val database = ProjectDatabase(context.applicationContext)

    fun getCharacters(): List<StudioCharacter> {
        val result = mutableListOf<StudioCharacter>()
        database.readableDatabase.query(
            "character_library", arrayOf("id", "name", "project_id", "created_at", "updated_at"),
            null, null, null, null, "updated_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += StudioCharacter(cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getLong(3), cursor.getLong(4))
            }
        }
        return result
    }

    fun createCharacter(name: String): StudioCharacter {
        val clean = name.trim()
        require(clean.isNotEmpty()) { "Укажи имя персонажа" }
        require(clean.length <= 60) { "Имя персонажа не должно быть длиннее 60 символов" }
        val now = System.currentTimeMillis()
        val project = StudioProject.create("Персонаж · $clean", ProjectMode.TWO_D, FrameFormat.LANDSCAPE, 24, now)
        val character = StudioCharacter(UUID.randomUUID().toString(), clean, project.id, now, now)
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            val projectValues = project.toValues().apply {
                put("workspace_type", "CHARACTER")
                put("character_name", clean)
            }
            db.insertOrThrow("projects", null, projectValues)
            val layer = ProjectLayer(UUID.randomUUID().toString(), project.id, "Слой 1", 0, true)
            db.insertOrThrow("project_layers", null, layer.toValues())
            val scene = ProjectScene(UUID.randomUUID().toString(), project.id, "Сцена 1", 0, now, now)
            db.insertOrThrow("project_scenes", null, scene.toValues())
            val frame = AnimationFrame(UUID.randomUUID().toString(), project.id, "Кадр 1", 0, scene.id)
            db.insertOrThrow("animation_frames", null, frame.toValues())
            db.insertOrThrow("character_library", null, ContentValues().apply {
                put("id", character.id); put("name", character.name); put("project_id", character.projectId)
                put("created_at", now); put("updated_at", now)
            })
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return character
    }

    fun importCharacterIntoProject(characterId: String, targetProjectId: String, targetFrameId: String): Int {
        val db = database.writableDatabase
        val character = db.query(
            "character_library", arrayOf("name", "project_id"), "id = ?",
            arrayOf(characterId), null, null, null
        ).use { cursor ->
            check(cursor.moveToFirst()) { "Персонаж не найден в библиотеке" }
            cursor.getString(0) to cursor.getString(1)
        }
        val characterName = character.first
        val sourceProjectId = character.second
        require(sourceProjectId != targetProjectId) { "Нельзя импортировать персонажа в его собственную рабочую область" }
        val targetType = db.query(
            "projects", arrayOf("workspace_type"), "id = ?", arrayOf(targetProjectId), null, null, null
        ).use { cursor ->
            check(cursor.moveToFirst()) { "Проект не найден" }
            cursor.getString(0)
        }
        require(targetType == "PROJECT") { "Персонажа можно добавлять только в мультпроект" }
        val sourceFrameId = getFrames(sourceProjectId).firstOrNull()?.id
            ?: error("У персонажа нет исходного кадра")
        check(getFrames(targetProjectId).any { it.id == targetFrameId }) { "Кадр назначения не найден" }
        val sourceLayers = getLayers(sourceProjectId)
        val sourceParts = getImages(sourceProjectId, sourceFrameId)
        require(sourceParts.isNotEmpty()) { "В персонаже пока нет подготовленных частей тела" }
        val sourceJoints = getRigJoints(sourceProjectId)
        val targetLayers = getLayers(targetProjectId)
        var nextLayerPosition = (targetLayers.maxOfOrNull { it.position } ?: -1) + 1
        val layerIds = sourceLayers.associate { it.id to UUID.randomUUID().toString() }
        val objectIds = sourceParts.filter { it.animationObjectId != null }
            .associate { it.animationObjectId!! to UUID.randomUUID().toString() }
        val jointIds = sourceJoints.associate { it.id to UUID.randomUUID().toString() }
        val now = System.currentTimeMillis()

        db.beginTransaction()
        try {
            sourceLayers.forEach { layer ->
                val newId = layerIds.getValue(layer.id)
                val label = layer.name.ifBlank { "Слой" }
                db.insertOrThrow("project_layers", null, ContentValues().apply {
                    put("id", newId)
                    put("project_id", targetProjectId)
                    put("name", "$characterName · $label")
                    put("position", nextLayerPosition++)
                    put("is_visible", if (layer.visible) 1 else 0)
                    put("is_locked", 0)
                    put("created_at", now)
                })
            }
            if (sourceLayers.isEmpty()) {
                val newId = UUID.randomUUID().toString()
                db.insertOrThrow("project_layers", null, ContentValues().apply {
                    put("id", newId); put("project_id", targetProjectId)
                    put("name", characterName); put("position", nextLayerPosition)
                    put("is_visible", 1); put("is_locked", 0); put("created_at", now)
                })
            }

            // Insert every joint first without a parent; assign the hierarchy in a second pass.
            sourceJoints.forEach { joint ->
                db.insertOrThrow("rig_joints", null, ContentValues().apply {
                    put("id", jointIds.getValue(joint.id))
                    put("project_id", targetProjectId)
                    put("name", "$characterName · ${joint.name}")
                    putNull("parent_id")
                    put("x", joint.x); put("y", joint.y)
                })
            }
            sourceJoints.forEach { joint ->
                val parent = joint.parentId?.let { jointIds[it] }
                if (parent != null) {
                    db.update("rig_joints", ContentValues().apply { put("parent_id", parent) },
                        "id = ?", arrayOf(jointIds.getValue(joint.id)))
                }
            }

            sourceParts.forEach { part ->
                val targetLayerId = layerIds[part.layerId]
                    ?: targetLayers.firstOrNull()?.id
                    ?: error("Не найден слой для части персонажа")
                val newObjectId = part.animationObjectId?.let { objectIds[it] }
                if (newObjectId != null) {
                    db.insertOrThrow("animated_objects", null, ContentValues().apply {
                        put("id", newObjectId); put("project_id", targetProjectId)
                        put("layer_id", targetLayerId); put("file_path", part.filePath)
                        put("display_name", part.displayName.ifBlank { part.filePath.substringAfterLast('/') })
                        put("glow_enabled", if (part.glowEnabled) 1 else 0)
                        put("glow_color", part.glowColor)
                        put("glow_intensity", part.glowIntensity)
                        put("glow_radius", part.glowRadius)
                        put("glow_mask", part.glowMask)
                        put("created_at", now)
                    })
                    db.insertOrThrow("image_keyframes", null, ContentValues().apply {
                        put("id", UUID.randomUUID().toString())
                        put("animated_object_id", newObjectId); put("frame_id", targetFrameId)
                        put("x", part.x); put("y", part.y); put("width", part.width)
                        put("height", part.height); put("rotation", part.rotation)
                        put("glow_intensity", part.glowIntensity)
                        put("created_at", now)
                    })
                    val attachment = part.rigAttachment
                    if (attachment != null) {
                        val targetJointId = jointIds[attachment.jointId]
                        if (targetJointId != null) {
                            db.insertOrThrow("rig_attachments", null, ContentValues().apply {
                                put("animated_object_id", newObjectId); put("joint_id", targetJointId)
                                put("pivot_x", attachment.pivotX); put("pivot_y", attachment.pivotY)
                                put("rest_angle", attachment.restAngle); put("created_at", now)
                            })
                        }
                    }
                } else {
                    db.insertOrThrow("project_images", null, ContentValues().apply {
                        put("id", UUID.randomUUID().toString())
                        put("project_id", targetProjectId); put("layer_id", targetLayerId)
                        put("frame_id", targetFrameId); put("file_path", part.filePath)
                        put("x", part.x); put("y", part.y); put("width", part.width)
                        put("height", part.height); put("rotation", part.rotation)
                        put("display_name", part.displayName)
                        put("opacity", part.opacity)
                        put("glow_enabled", if (part.glowEnabled) 1 else 0)
                        put("glow_color", part.glowColor)
                        put("glow_intensity", part.glowIntensity)
                        put("glow_radius", part.glowRadius)
                        put("glow_mask", part.glowMask)
                        put("created_at", now)
                    })
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        touchProject(targetProjectId)
        return sourceParts.size
    }

    fun getCharacterProject(characterId: String): StudioProject {
        val projectId = database.readableDatabase.query(
            "character_library", arrayOf("project_id"), "id = ?", arrayOf(characterId), null, null, null
        ).use { cursor ->
            check(cursor.moveToFirst()) { "Персонаж не найден" }
            cursor.getString(0)
        }
        return getById(projectId) ?: error("Рабочая область персонажа не найдена")
    }

    fun renameCharacter(characterId: String, name: String) {
        val clean = name.trim()
        require(clean.isNotEmpty()) { "Имя персонажа не может быть пустым" }
        require(clean.length <= 60) { "Имя персонажа не должно быть длиннее 60 символов" }
        val db = database.writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            val projectId = db.query("character_library", arrayOf("project_id"), "id = ?", arrayOf(characterId), null, null, null).use {
                check(it.moveToFirst()) { "Персонаж не найден" }
                it.getString(0)
            }
            check(db.update("character_library", ContentValues().apply {
                put("name", clean); put("updated_at", now)
            }, "id = ?", arrayOf(characterId)) == 1) { "Персонаж не найден" }
            db.update("projects", ContentValues().apply {
                put("name", "Персонаж · $clean"); put("character_name", clean); put("updated_at", now)
            }, "id = ?", arrayOf(projectId))
            touchProject(projectId)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun deleteCharacter(characterId: String) {
        val db = database.writableDatabase
        val projectId = db.query("character_library", arrayOf("project_id"), "id = ?", arrayOf(characterId), null, null, null).use {
            check(it.moveToFirst()) { "Персонаж не найден" }
            it.getString(0)
        }
        db.delete("character_library", "id = ?", arrayOf(characterId))
        check(db.delete("projects", "id = ? AND workspace_type = 'CHARACTER'", arrayOf(projectId)) == 1) {
            "Рабочая область персонажа не найдена"
        }
    }

    /**
     * Exports only editable project metadata needed for assistant planning.
     * No artwork, filesystem paths, strokes, or private asset contents are included.
     */
    fun getAssistantProjectContext(projectId: String): AssistantProjectContext {
        val project = getById(projectId) ?: error("Проект не найден")
        val snapshot = getAssistantSnapshot(projectId)
        val scenes = getScenes(projectId).map { scene ->
            AssistantSceneSummary(
                id = scene.id,
                name = scene.name,
                position = scene.position,
                frameCount = getFrames(projectId, scene.id).size
            )
        }
        val layers = getLayers(projectId).map { layer ->
            AssistantLayerSummary(
                id = layer.id,
                name = layer.name,
                position = layer.position,
                visible = layer.visible
            )
        }
        val images = mutableListOf<AssistantImageSummary>()
        database.readableDatabase.rawQuery(
            """SELECT i.id, i.display_name, l.name, s.id, f.position, i.glow_mask
               FROM project_images i
               INNER JOIN project_layers l ON l.id = i.layer_id
               INNER JOIN animation_frames f ON f.id = i.frame_id
               INNER JOIN project_scenes s ON s.id = f.scene_id
               WHERE i.project_id = ?
               ORDER BY s.position ASC, f.position ASC, i.created_at ASC""".trimIndent(),
            arrayOf(projectId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                images += AssistantImageSummary(
                    id = cursor.getString(0),
                    displayName = cursor.getString(1)
                        .substringAfterLast('/')
                        .substringAfterLast('\\')
                        .ifBlank { "Изображение ${images.size + 1}" },
                    layerName = cursor.getString(2),
                    sceneId = cursor.getString(3),
                    framePosition = cursor.getInt(4),
                    hasGlowMask = !cursor.getString(5).isNullOrBlank()
                )
            }
        }
        return AssistantProjectContext(
            projectId = project.id,
            revision = snapshot.revision,
            projectName = project.name,
            mode = project.mode.name,
            frameFormat = project.format.name,
            frameWidth = project.format.width,
            frameHeight = project.format.height,
            frameRate = project.frameRate,
            maxFramePosition = snapshot.maxFramePosition,
            scenes = scenes,
            layers = layers,
            images = images
        )
    }

    /**
     * Builds a read-only, minimal project snapshot for assistant command validation.
     * The project updated_at value is used as the revision token; all repository
     * mutations update this value through touchProject().
     */
    fun getAssistantSnapshot(projectId: String): AssistantProjectSnapshot {
        val db = database.readableDatabase
        val project = db.query(
            "projects",
            arrayOf("id", "updated_at", "frame_rate"),
            "id = ? AND workspace_type = 'PROJECT'",
            arrayOf(projectId),
            null,
            null,
            null
        ).use { cursor ->
            check(cursor.moveToFirst()) { "Проект не найден" }
            Triple(cursor.getString(0), cursor.getLong(1), cursor.getInt(2))
        }

        val sceneIds = linkedSetOf<String>()
        db.query(
            "project_scenes",
            arrayOf("id"),
            "project_id = ?",
            arrayOf(projectId),
            null,
            null,
            "position ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) sceneIds += cursor.getString(0)
        }

        val layerIds = linkedSetOf<String>()
        db.query(
            "project_layers",
            arrayOf("id"),
            "project_id = ?",
            arrayOf(projectId),
            null,
            null,
            "position ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) layerIds += cursor.getString(0)
        }

        val maxFramePosition = db.rawQuery(
            "SELECT MAX(position) FROM animation_frames WHERE project_id = ?",
            arrayOf(projectId)
        ).use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getInt(0) else 0
        }
        val sceneFrameCounts = linkedMapOf<String, Int>()
        sceneIds.forEach { sceneFrameCounts[it] = 0 }
        val imageSceneIds = linkedMapOf<String, String>()
        val imageFramePositions = linkedMapOf<String, Int>()
        val imageIdsWithMasks = linkedSetOf<String>()
        db.rawQuery(
            """SELECT i.id, f.scene_id, f.position, i.glow_mask
               FROM project_images i
               INNER JOIN animation_frames f ON f.id = i.frame_id
               WHERE i.project_id = ?""".trimIndent(),
            arrayOf(projectId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val imageId = cursor.getString(0)
                imageSceneIds[imageId] = cursor.getString(1)
                imageFramePositions[imageId] = cursor.getInt(2)
                if (!cursor.getString(3).isNullOrBlank()) imageIdsWithMasks += imageId
            }
        }
        db.rawQuery(
            "SELECT scene_id, MAX(position) FROM animation_frames WHERE project_id = ? AND scene_id IS NOT NULL GROUP BY scene_id",
            arrayOf(projectId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                sceneFrameCounts[cursor.getString(0)] = if (cursor.isNull(1)) 0 else cursor.getInt(1) + 1
            }
        }

        return AssistantProjectSnapshot(
            projectId = project.first,
            revision = project.second,
            sceneIds = sceneIds,
            layerIds = layerIds,
            frameRate = project.third,
            maxFramePosition = maxFramePosition,
            sceneFrameCounts = sceneFrameCounts,
            imageSceneIds = imageSceneIds,
            imageFramePositions = imageFramePositions,
            imageIdsWithMasks = imageIdsWithMasks
        )
    }

    fun validateAssistantChangeSet(changeSet: AssistantChangeSet): AssistantValidationResult {
        return AssistantChangeSetValidator.validate(changeSet, getAssistantSnapshot(changeSet.projectId))
    }

    /**
     * Applies one approved batch atomically. Validation is repeated inside the
     * write transaction so a stale preview can never be applied.
     */
    fun applyAssistantChangeSet(changeSet: AssistantChangeSet): AssistantUndoToken {
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            val snapshot = getAssistantSnapshot(changeSet.projectId)
            val validation = AssistantChangeSetValidator.validate(changeSet, snapshot)
            require(validation.isValid) { validation.errors.joinToString("\\n") }

            val createdSceneIds = mutableListOf<String>()
            val createdFrameIds = mutableListOf<String>()
            val convertedImages = mutableListOf<ProjectImage>()
            val previousImageGlowMasks = linkedMapOf<String, String>()
            val previousLayerVisibility = linkedMapOf<String, Boolean>()
            val previousCameraKeyframes = mutableListOf<CameraKeyframe>()
            val changedCameraKeys = mutableListOf<Pair<String, Int>>()

            changeSet.commands.forEach { command ->
                when (command) {
                    is AssistantCommand.CreateScene -> {
                        db.execSQL(
                            "UPDATE project_scenes SET position = position + 1 WHERE project_id = ? AND position >= ?",
                            arrayOf(changeSet.projectId, command.position)
                        )
                        val now = System.currentTimeMillis()
                        val scene = ProjectScene(
                            command.sceneId, changeSet.projectId, command.name.trim(),
                            command.position, now, now
                        )
                        db.insertOrThrow("project_scenes", null, scene.toValues())
                        db.insertOrThrow(
                            "animation_frames", null,
                            AnimationFrame(UUID.randomUUID().toString(), changeSet.projectId, "Кадр 1", 0, scene.id).toValues()
                        )
                        createdSceneIds += scene.id
                    }
                    is AssistantCommand.EnsureSceneFrameCount -> {
                        val lastPosition = db.rawQuery(
                            "SELECT MAX(position) FROM animation_frames WHERE project_id = ? AND scene_id = ?",
                            arrayOf(changeSet.projectId, command.sceneId)
                        ).use { cursor ->
                            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getInt(0) else -1
                        }
                        for (position in (lastPosition + 1) until command.frameCount) {
                            val frameId = UUID.randomUUID().toString()
                            db.insertOrThrow(
                                "animation_frames", null,
                                AnimationFrame(
                                    frameId, changeSet.projectId, "Кадр ${position + 1}", position, command.sceneId
                                ).toValues()
                            )
                            createdFrameIds += frameId
                        }
                    }
                    is AssistantCommand.SetImageGlowMask -> {
                        val frameId = db.query(
                            "animation_frames", arrayOf("id"),
                            "project_id = ? AND scene_id = ? AND position = ?",
                            arrayOf(changeSet.projectId, command.sceneId, command.framePosition.toString()),
                            null, null, null
                        ).use { cursor ->
                            check(cursor.moveToFirst()) { "Кадр изображения для маски не найден" }
                            cursor.getString(0)
                        }
                        val image = getImages(changeSet.projectId, frameId)
                            .firstOrNull { it.id == command.imageId }
                            ?: error("Изображение для маски больше не найдено")
                        if (!previousImageGlowMasks.containsKey(image.id)) {
                            previousImageGlowMasks[image.id] = image.glowMask
                        }
                        check(db.update(
                            "project_images",
                            ContentValues().apply { put("glow_mask", command.maskStrokes) },
                            "id = ? AND project_id = ?", arrayOf(image.id, changeSet.projectId)
                        ) == 1) { "Не удалось сохранить маску свечения" }
                    }
                    is AssistantCommand.AnimateImageGlow -> {
                        fun frameIdAt(position: Int): String = db.query(
                            "animation_frames", arrayOf("id"),
                            "project_id = ? AND scene_id = ? AND position = ?",
                            arrayOf(changeSet.projectId, command.sceneId, position.toString()),
                            null, null, null
                        ).use { cursor ->
                            check(cursor.moveToFirst()) { "Кадр для анимации свечения не найден" }
                            cursor.getString(0)
                        }
                        val startFrameId = frameIdAt(command.startFramePosition)
                        val endFrameId = frameIdAt(command.endFramePosition)
                        val image = getImages(changeSet.projectId, startFrameId)
                            .firstOrNull { it.id == command.imageId }
                            ?: error("Изображение для свечения больше не найдено")
                        require(image.glowMask.isNotBlank()) { "Для свечения окна сначала создай маску изображения" }
                        check(db.query(
                            "animated_objects", arrayOf("id"), "id = ? AND project_id = ?",
                            arrayOf(image.id, changeSet.projectId), null, null, null
                        ).use { !it.moveToFirst() }) { "ID изображения уже используется анимируемым объектом" }
                        db.insertOrThrow("animated_objects", null, ContentValues().apply {
                            put("id", image.id); put("project_id", changeSet.projectId)
                            put("layer_id", image.layerId); put("file_path", image.filePath)
                            put("display_name", image.displayName)
                            put("glow_enabled", 1); put("glow_color", command.glowColor)
                            put("glow_intensity", command.targetIntensity)
                            put("glow_radius", command.glowRadius); put("glow_mask", image.glowMask)
                            put("created_at", System.currentTimeMillis())
                        })
                        fun insertGlowKeyframe(frameId: String, intensity: Float) {
                            db.insertOrThrow("image_keyframes", null, ContentValues().apply {
                                put("id", UUID.randomUUID().toString())
                                put("animated_object_id", image.id); put("frame_id", frameId)
                                put("x", image.x); put("y", image.y); put("width", image.width)
                                put("height", image.height); put("rotation", image.rotation)
                                put("opacity", image.opacity); put("glow_intensity", intensity)
                                put("created_at", System.currentTimeMillis())
                            })
                        }
                        insertGlowKeyframe(startFrameId, 0f)
                        insertGlowKeyframe(endFrameId, command.targetIntensity)
                        check(db.delete(
                            "project_images", "id = ? AND project_id = ?",
                            arrayOf(image.id, changeSet.projectId)
                        ) == 1) { "Не удалось преобразовать изображение в анимируемый объект" }
                        convertedImages += image.copy(
                            glowMask = previousImageGlowMasks[image.id] ?: image.glowMask
                        )
                    }
                    is AssistantCommand.SetLayerVisibility -> {
                        val current = db.query(
                            "project_layers", arrayOf("is_visible"),
                            "id = ? AND project_id = ?",
                            arrayOf(command.layerId, changeSet.projectId), null, null, null
                        ).use { cursor ->
                            check(cursor.moveToFirst()) { "Слой больше не принадлежит проекту" }
                            cursor.getInt(0) == 1
                        }
                        if (!previousLayerVisibility.containsKey(command.layerId)) {
                            previousLayerVisibility[command.layerId] = current
                        }
                        check(db.update(
                            "project_layers",
                            ContentValues().apply { put("is_visible", if (command.visible) 1 else 0) },
                            "id = ? AND project_id = ?", arrayOf(command.layerId, changeSet.projectId)
                        ) == 1) { "Не удалось изменить видимость слоя" }
                    }
                    is AssistantCommand.SetCameraKeyframe -> {
                        changedCameraKeys += command.sceneId to command.framePosition
                        val previous = getCameraKeyframes(changeSet.projectId, command.sceneId)
                            .firstOrNull { it.framePosition == command.framePosition }
                        if (previous != null) previousCameraKeyframes += previous
                        val keyframe = CameraKeyframe(
                            id = previous?.id ?: UUID.randomUUID().toString(),
                            projectId = changeSet.projectId,
                            sceneId = command.sceneId,
                            framePosition = command.framePosition,
                            centerX = command.centerX,
                            centerY = command.centerY,
                            zoom = command.zoom,
                            rotation = command.rotation
                        )
                        keyframe.validate()
                        db.insertWithOnConflict(
                            "camera_keyframes", null,
                            ContentValues().apply {
                                put("id", keyframe.id); put("project_id", keyframe.projectId)
                                put("scene_id", keyframe.sceneId); put("frame_position", keyframe.framePosition)
                                put("center_x", keyframe.centerX); put("center_y", keyframe.centerY)
                                put("zoom", keyframe.zoom); put("rotation", keyframe.rotation)
                            }, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE
                        )
                    }
                }
            }
            touchProject(changeSet.projectId)
            db.setTransactionSuccessful()
            val appliedRevision = getAssistantSnapshot(changeSet.projectId).revision
            return AssistantUndoToken(
                projectId = changeSet.projectId,
                appliedRevision = appliedRevision,
                createdSceneIds = createdSceneIds,
                createdFrameIds = createdFrameIds,
                convertedImages = convertedImages,
                previousImageGlowMasks = previousImageGlowMasks,
                previousLayerVisibility = previousLayerVisibility,
                changedCameraKeys = changedCameraKeys,
                previousCameraKeyframes = previousCameraKeyframes
            )
        } finally {
            db.endTransaction()
        }
    }

    /** Reverts the last assistant batch only while no later project edit exists. */
    fun undoAssistantChangeSet(token: AssistantUndoToken) {
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            val current = getAssistantSnapshot(token.projectId)
            check(current.revision == token.appliedRevision) {
                "После применения команд проект уже изменился. Отмена небезопасна."
            }
            val convertedImageIds = token.convertedImages.map { it.id }.toSet()
            token.convertedImages.asReversed().forEach { image ->
                db.delete("animated_objects", "id = ? AND project_id = ?", arrayOf(image.id, token.projectId))
                db.insertOrThrow("project_images", null, ContentValues().apply {
                    put("id", image.id); put("project_id", image.projectId); put("layer_id", image.layerId)
                    put("frame_id", image.frameId); put("file_path", image.filePath)
                    put("x", image.x); put("y", image.y); put("width", image.width); put("height", image.height)
                    put("rotation", image.rotation); put("opacity", image.opacity)
                    put("display_name", image.displayName)
                    put("glow_enabled", if (image.glowEnabled) 1 else 0)
                    put("glow_color", image.glowColor); put("glow_intensity", image.glowIntensity)
                    put("glow_radius", image.glowRadius); put("glow_mask", image.glowMask)
                    put("created_at", System.currentTimeMillis())
                })
            }
            token.previousImageGlowMasks.forEach { (imageId, mask) ->
                if (imageId !in convertedImageIds) {
                    check(db.update(
                        "project_images",
                        ContentValues().apply { put("glow_mask", mask) },
                        "id = ? AND project_id = ?", arrayOf(imageId, token.projectId)
                    ) == 1) { "Изображение для отмены маски больше не найдено" }
                }
            }
            token.createdFrameIds.asReversed().forEach { frameId ->
                db.delete("animation_frames", "id = ? AND project_id = ?", arrayOf(frameId, token.projectId))
            }
            token.createdSceneIds.asReversed().forEach { sceneId ->
                db.delete("project_scenes", "id = ? AND project_id = ?", arrayOf(sceneId, token.projectId))
            }
            token.previousLayerVisibility.forEach { (layerId, visible) ->
                check(db.update(
                    "project_layers",
                    ContentValues().apply { put("is_visible", if (visible) 1 else 0) },
                    "id = ? AND project_id = ?", arrayOf(layerId, token.projectId)
                ) == 1) { "Слой для отмены больше не найден" }
            }
            token.changedCameraKeys.forEach { (sceneId, framePosition) ->
                db.delete(
                    "camera_keyframes",
                    "project_id = ? AND scene_id = ? AND frame_position = ?",
                    arrayOf(token.projectId, sceneId, framePosition.toString())
                )
            }
            token.previousCameraKeyframes.forEach { keyframe ->
                db.insertWithOnConflict(
                    "camera_keyframes", null,
                    ContentValues().apply {
                        put("id", keyframe.id); put("project_id", keyframe.projectId)
                        put("scene_id", keyframe.sceneId); put("frame_position", keyframe.framePosition)
                        put("center_x", keyframe.centerX); put("center_y", keyframe.centerY)
                        put("zoom", keyframe.zoom); put("rotation", keyframe.rotation)
                    }, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            db.execSQL(
                "UPDATE project_scenes SET position = (SELECT COUNT(*) FROM project_scenes s2 WHERE s2.project_id = project_scenes.project_id AND s2.position < project_scenes.position) WHERE project_id = ?",
                arrayOf(token.projectId)
            )
            touchProject(token.projectId)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getAll(): List<StudioProject> {
        val result = mutableListOf<StudioProject>()
        val cursor = database.readableDatabase.query("projects", null, "workspace_type = 'PROJECT'", null, null, null, "updated_at DESC")
        cursor.use { c ->
            while (c.moveToNext()) {
                val formatName = c.getString(c.getColumnIndexOrThrow("frame_format"))
                result += StudioProject(
                    id = c.getString(c.getColumnIndexOrThrow("id")),
                    name = c.getString(c.getColumnIndexOrThrow("name")),
                    mode = ProjectMode.fromStored(c.getString(c.getColumnIndexOrThrow("mode"))),
                    format = FrameFormat.entries.firstOrNull { it.name == formatName } ?: FrameFormat.LANDSCAPE,
                    frameRate = c.getInt(c.getColumnIndexOrThrow("frame_rate")),
                    createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
                    updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at")),
                    lastOpenedAt = c.getColumnIndexOrThrow("last_opened_at").let { if (c.isNull(it)) null else c.getLong(it) }
                )
            }
        }
        return result
    }

    fun create(project: StudioProject) {
        try {
            val db = database.writableDatabase
            db.beginTransaction()
            try {
                db.insertOrThrow("projects", null, project.toValues())
                val layer = ProjectLayer(UUID.randomUUID().toString(), project.id, "Слой 1", 0, true)
                db.insertOrThrow("project_layers", null, layer.toValues())
                val now = System.currentTimeMillis()
                val scene = ProjectScene(UUID.randomUUID().toString(), project.id, "Сцена 1", 0, now, now)
                db.insertOrThrow("project_scenes", null, scene.toValues())
                val frame = AnimationFrame(UUID.randomUUID().toString(), project.id, "Кадр 1", 0, scene.id)
                db.insertOrThrow("animation_frames", null, frame.toValues())
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        } catch (error: SQLiteConstraintException) {
            throw IllegalStateException("Проект с таким идентификатором уже существует", error)
        }
    }

    fun getCharacterName(projectId: String): String? {
        database.readableDatabase.query("projects", arrayOf("character_name"), "id = ?", arrayOf(projectId), null, null, null).use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(0)) return null
            return cursor.getString(0)
        }
    }

    fun saveCharacterName(projectId: String, name: String) {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Укажи имя персонажа" }
        require(cleanName.length <= 60) { "Имя персонажа не должно быть длиннее 60 символов" }
        val values = ContentValues().apply { put("character_name", cleanName); put("updated_at", System.currentTimeMillis()) }
        check(database.writableDatabase.update("projects", values, "id = ?", arrayOf(projectId)) == 1) { "Проект не найден" }
        database.writableDatabase.update(
            "character_library", ContentValues().apply { put("name", cleanName); put("updated_at", System.currentTimeMillis()) },
            "project_id = ?", arrayOf(projectId)
        )
        touchProject(projectId)
    }

    fun rename(id: String, newName: String) {
        val cleanName = newName.trim()
        require(cleanName.isNotEmpty()) { "Название проекта не может быть пустым" }
        val values = ContentValues().apply { put("name", cleanName) }
        check(database.writableDatabase.update("projects", values, "id = ?", arrayOf(id)) == 1) { "Проект не найден" }
        touchProject(id)
    }

    fun duplicate(id: String): StudioProject {
        val source = getById(id) ?: error("Проект не найден")
        val copy = source.copy(id = UUID.randomUUID().toString(), name = "${source.name} — копия",
            createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis(), lastOpenedAt = null)
        create(copy)
        return copy
    }

    fun delete(id: String) {
        check(database.writableDatabase.delete("projects", "id = ?", arrayOf(id)) == 1) { "Проект не найден" }
    }

    fun markOpened(id: String): StudioProject {
        val now = System.currentTimeMillis()
        val values = ContentValues().apply { put("last_opened_at", now) }
        check(database.writableDatabase.update("projects", values, "id = ?", arrayOf(id)) == 1) { "Проект не найден" }
        return getById(id) ?: error("Не удалось открыть проект")
    }

    fun getLayers(projectId: String): List<ProjectLayer> {
        val result = mutableListOf<ProjectLayer>()
        val cursor = database.readableDatabase.query("project_layers", null, "project_id = ?", arrayOf(projectId), null, null, "position ASC")
        cursor.use { c ->
            while (c.moveToNext()) result += ProjectLayer(
                c.getString(c.getColumnIndexOrThrow("id")), projectId,
                c.getString(c.getColumnIndexOrThrow("name")),
                c.getInt(c.getColumnIndexOrThrow("position")),
                c.getInt(c.getColumnIndexOrThrow("is_visible")) == 1,
                c.getInt(c.getColumnIndexOrThrow("is_locked")) == 1
            )
        }
        return result
    }

    fun normalizeDefaultLayerNames(projectId: String) {
        val layers = getLayers(projectId)
        val genericName = Regex("^слой \\d+$")
        val usedCustomNames = layers
            .filterNot { genericName.matches(it.name.trim().lowercase()) }
            .map { it.name.trim().lowercase() }
            .toMutableSet()
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            var number = 1
            layers.forEach { layer ->
                if (genericName.matches(layer.name.trim().lowercase())) {
                    var candidate = "Слой $number"
                    while (candidate.lowercase() in usedCustomNames) {
                        number++
                        candidate = "Слой $number"
                    }
                    if (layer.name != candidate) {
                        db.update("project_layers", ContentValues().apply { put("name", candidate) },
                            "id = ? AND project_id = ?", arrayOf(layer.id, projectId))
                    }
                    usedCustomNames += candidate.lowercase()
                    number++
                }
            }
            layers.forEachIndexed { index, layer ->
                db.update("project_layers", ContentValues().apply { put("position", index) },
                    "id = ? AND project_id = ?", arrayOf(layer.id, projectId))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun addLayer(projectId: String): ProjectLayer {
        normalizeDefaultLayerNames(projectId)
        val layers = getLayers(projectId)
        val used = layers.map { it.name.trim().lowercase() }.toSet()
        var number = 1
        var name = "Слой $number"
        while (name.lowercase() in used) {
            number++
            name = "Слой $number"
        }
        val position = (layers.maxOfOrNull { it.position } ?: -1) + 1
        val layer = ProjectLayer(UUID.randomUUID().toString(), projectId, name, position, true)
        database.writableDatabase.insertOrThrow("project_layers", null, layer.toValues())
        touchProject(projectId)
        return layer
    }

    fun renameLayer(layerId: String, name: String) {
        val clean = name.trim()
        require(clean.isNotEmpty()) { "Название слоя не может быть пустым" }
        val values = ContentValues().apply { put("name", clean) }
        check(database.writableDatabase.update("project_layers", values, "id = ?", arrayOf(layerId)) == 1) { "Слой не найден" }
        touchProjectForLayer(layerId)
    }

    fun setLayerVisibility(layerId: String, visible: Boolean) {
        val values = ContentValues().apply { put("is_visible", if (visible) 1 else 0) }
        check(database.writableDatabase.update("project_layers", values, "id = ?", arrayOf(layerId)) == 1) { "Слой не найден" }
        touchProjectForLayer(layerId)
    }

    fun setLayerLocked(layerId: String, locked: Boolean) {
        val values = ContentValues().apply { put("is_locked", if (locked) 1 else 0) }
        check(database.writableDatabase.update("project_layers", values, "id = ?", arrayOf(layerId)) == 1) { "Слой не найден" }
        touchProjectForLayer(layerId)
    }

    fun moveImageToLayer(projectId: String, imageId: String, layerId: String) {
        val db = database.writableDatabase
        check(db.query(
            "project_layers", arrayOf("id"), "id = ? AND project_id = ?",
            arrayOf(layerId, projectId), null, null, null
        ).use { it.moveToFirst() }) { "Слой не найден" }
        val values = ContentValues().apply { put("layer_id", layerId) }
        val imageUpdated = db.update(
            "project_images", values, "id = ? AND project_id = ?", arrayOf(imageId, projectId)
        )
        val objectUpdated = if (imageUpdated == 1) 0 else db.update(
            "animated_objects", values, "id = ? AND project_id = ?", arrayOf(imageId, projectId)
        )
        check(imageUpdated == 1 || objectUpdated == 1) { "Часть персонажа не найдена" }
        touchProject(projectId)
    }

    fun moveLayer(projectId: String, layerId: String, direction: Int) {
        require(direction == -1 || direction == 1)
        val layers = getLayers(projectId).toMutableList()
        val from = layers.indexOfFirst { it.id == layerId }
        if (from < 0) error("Слой не найден")
        val to = from + direction
        if (to !in layers.indices) return
        val moved = layers.removeAt(from)
        layers.add(to, moved)
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("UPDATE project_layers SET position = -position - 1 WHERE project_id = ?", arrayOf(projectId))
            layers.forEachIndexed { index, layer ->
                check(db.update(
                    "project_layers",
                    ContentValues().apply { put("position", index) },
                    "id = ? AND project_id = ?",
                    arrayOf(layer.id, projectId)
                ) == 1) { "Не удалось изменить порядок слоёв" }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        touchProject(projectId)
    }

    fun deleteLayer(layerId: String, projectId: String) {
        require(getLayers(projectId).size > 1) { "В проекте должен остаться хотя бы один слой" }
        check(database.writableDatabase.delete("project_layers", "id = ?", arrayOf(layerId)) == 1) { "Слой не найден" }
        val db = database.writableDatabase
        getLayers(projectId).forEachIndexed { index, layer ->
            db.update("project_layers", ContentValues().apply { put("position", index) }, "id = ?", arrayOf(layer.id))
        }
        touchProject(projectId)
    }

    fun getScenes(projectId: String): List<ProjectScene> {
        val result = mutableListOf<ProjectScene>()
        database.readableDatabase.query("project_scenes", null, "project_id = ?", arrayOf(projectId), null, null, "position ASC").use { c ->
            while (c.moveToNext()) result += ProjectScene(c.getString(c.getColumnIndexOrThrow("id")), projectId,
                c.getString(c.getColumnIndexOrThrow("name")), c.getInt(c.getColumnIndexOrThrow("position")),
                c.getLong(c.getColumnIndexOrThrow("created_at")), c.getLong(c.getColumnIndexOrThrow("updated_at")))
        }
        return result
    }

    fun createScene(projectId: String, name: String): ProjectScene {
        val clean = name.trim()
        require(clean.isNotEmpty()) { "Название сцены не может быть пустым" }
        require(clean.length <= 80) { "Название сцены не должно быть длиннее 80 символов" }
        val now = System.currentTimeMillis()
        val scene = ProjectScene(UUID.randomUUID().toString(), projectId, clean, getScenes(projectId).size, now, now)
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            db.insertOrThrow("project_scenes", null, scene.toValues())
            db.insertOrThrow("animation_frames", null, AnimationFrame(UUID.randomUUID().toString(), projectId, "Кадр 1", 0, scene.id).toValues())
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        touchProject(projectId)
        return scene
    }

    fun renameScene(projectId: String, sceneId: String, name: String) {
        val clean = name.trim()
        require(clean.isNotEmpty()) { "Название сцены не может быть пустым" }
        require(clean.length <= 80) { "Название сцены не должно быть длиннее 80 символов" }
        check(database.writableDatabase.update("project_scenes", ContentValues().apply {
            put("name", clean); put("updated_at", System.currentTimeMillis())
        }, "id = ? AND project_id = ?", arrayOf(sceneId, projectId)) == 1) { "Сцена не найдена" }
        touchProject(projectId)
    }

    fun deleteScene(projectId: String, sceneId: String) {
        require(getScenes(projectId).size > 1) { "В проекте должна остаться хотя бы одна сцена" }
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            check(db.delete("project_scenes", "id = ? AND project_id = ?", arrayOf(sceneId, projectId)) == 1) { "Сцена не найдена" }
            db.execSQL("DELETE FROM animated_objects WHERE project_id = ? AND id NOT IN (SELECT DISTINCT animated_object_id FROM image_keyframes)", arrayOf(projectId))
            getScenes(projectId).forEachIndexed { index, scene -> db.update("project_scenes", ContentValues().apply { put("position", index) }, "id = ?", arrayOf(scene.id)) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        touchProject(projectId)
    }

    fun getFrames(projectId: String, sceneId: String? = null): List<AnimationFrame> {
        val selection = if (sceneId == null) "project_id = ?" else "project_id = ? AND scene_id = ?"
        val args = if (sceneId == null) arrayOf(projectId) else arrayOf(projectId, sceneId)
        val result = mutableListOf<AnimationFrame>()
        database.readableDatabase.query("animation_frames", null, selection, args, null, null, "position ASC").use { c ->
            while (c.moveToNext()) result += AnimationFrame(c.getString(c.getColumnIndexOrThrow("id")), projectId,
                c.getString(c.getColumnIndexOrThrow("name")), c.getInt(c.getColumnIndexOrThrow("position")),
                c.getColumnIndexOrThrow("scene_id").let { if (c.isNull(it)) null else c.getString(it) })
        }
        return result
    }

    fun addFrame(projectId: String, copyFromFrameId: String? = null, sceneId: String? = null): AnimationFrame {
        val db = database.writableDatabase
        val targetSceneId = sceneId ?: copyFromFrameId?.let { id -> getFrames(projectId).firstOrNull { it.id == id }?.sceneId } ?: getScenes(projectId).firstOrNull()?.id ?: error("В проекте нет сцены")
        val frames = getFrames(projectId, targetSceneId)
        val frame = AnimationFrame(UUID.randomUUID().toString(), projectId, "Кадр ${frames.size + 1}", frames.size, targetSceneId)
        db.beginTransaction()
        try {
            db.insertOrThrow("animation_frames", null, frame.toValues())
            if (copyFromFrameId != null) {
                db.execSQL(
                    """INSERT INTO canvas_strokes
                        (id, project_id, layer_id, points, color, stroke_width, created_at, frame_id)
                        SELECT lower(hex(randomblob(16))), project_id, layer_id, points, color,
                               stroke_width, ?, ?
                        FROM canvas_strokes WHERE frame_id = ?""".trimIndent(),
                    arrayOf(System.currentTimeMillis(), frame.id, copyFromFrameId)
                )
                db.execSQL(
                    """INSERT INTO project_images
                        (id, project_id, layer_id, frame_id, file_path, x, y, width, height, rotation,
                         opacity, display_name, glow_enabled, glow_color, glow_intensity, glow_radius, created_at)
                        SELECT lower(hex(randomblob(16))), project_id, layer_id, ?, file_path,
                               x, y, width, height, rotation, opacity, display_name, glow_enabled,
                               glow_color, glow_intensity, glow_radius, ?
                        FROM project_images WHERE frame_id = ?""".trimIndent(),
                    arrayOf(frame.id, System.currentTimeMillis(), copyFromFrameId)
                )
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        touchProject(projectId)
        return frame
    }

    fun addFramesAfter(projectId: String, frameId: String, count: Int): AnimationFrame {
        require(count in 1..120) { "Можно добавить от 1 до 120 кадров за раз" }
        val db = database.writableDatabase
        val sceneId = getFrames(projectId).firstOrNull { it.id == frameId }?.sceneId ?: error("Кадр не найден")
        val frames = getFrames(projectId, sceneId).toMutableList()
        val insertAt = frames.indexOfFirst { it.id == frameId }
        require(insertAt >= 0) { "Кадр не найден" }
        val inserted = (1..count).map { offset ->
            AnimationFrame(
                id = UUID.randomUUID().toString(),
                projectId = projectId,
                name = "Кадр ${frames.size + offset}",
                position = insertAt + offset,
                sceneId = sceneId
            )
        }
        val ordered = frames.toMutableList().apply { addAll(insertAt + 1, inserted) }
        db.beginTransaction()
        try {
            db.execSQL("UPDATE animation_frames SET position = -position - 1 WHERE project_id = ? AND scene_id = ?", arrayOf(projectId, sceneId))
            ordered.forEachIndexed { index, frame ->
                if (frame.id in inserted.map { it.id }) {
                    db.insertOrThrow("animation_frames", null, frame.copy(position = index).toValues())
                } else {
                    check(db.update(
                        "animation_frames",
                        ContentValues().apply { put("position", index) },
                        "id = ? AND project_id = ?",
                        arrayOf(frame.id, projectId)
                    ) == 1) { "Не удалось изменить порядок кадров" }
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        touchProject(projectId)
        return inserted.last().copy(position = insertAt + count)
    }

    fun getAnimatedObjectTracks(projectId: String, sceneId: String? = null): List<AnimatedObjectTrack> {
        val db = database.readableDatabase
        val tracks = mutableListOf<AnimatedObjectTrack>()
        db.query(
            "animated_objects",
            arrayOf("id", "layer_id", "file_path"),
            "project_id = ?",
            arrayOf(projectId),
            null, null, "created_at ASC"
        ).use { objects ->
            while (objects.moveToNext()) {
                val objectId = objects.getString(0)
                val keyPositions = linkedSetOf<Int>()
                db.rawQuery(
                    """SELECT f.position
                       FROM image_keyframes k
                       INNER JOIN animation_frames f ON f.id = k.frame_id
                       WHERE k.animated_object_id = ?
                         AND (? IS NULL OR f.scene_id = ?)
                       ORDER BY f.position ASC""".trimIndent(),
                    arrayOf(objectId, sceneId, sceneId)
                ).use { keys ->
                    while (keys.moveToNext()) keyPositions += keys.getInt(0)
                }
                tracks += AnimatedObjectTrack(
                    id = objectId,
                    layerId = objects.getString(1),
                    filePath = objects.getString(2),
                    keyframePositions = keyPositions
                )
            }
        }
        return tracks
    }

    fun getKeyframeFrameIds(projectId: String): Set<String> {
        val result = linkedSetOf<String>()
        database.readableDatabase.rawQuery(
            """SELECT DISTINCT k.frame_id
               FROM image_keyframes k
               INNER JOIN animated_objects a ON a.id = k.animated_object_id
               WHERE a.project_id = ?""".trimIndent(),
            arrayOf(projectId)
        ).use { cursor ->
            while (cursor.moveToNext()) result += cursor.getString(0)
        }
        return result
    }

    fun deleteFrame(projectId: String, frameId: String) {
        val sceneId = getFrames(projectId).firstOrNull { it.id == frameId }?.sceneId ?: error("Кадр не найден")
        val frames = getFrames(projectId, sceneId)
        require(frames.size > 1) { "В сцене должен остаться хотя бы один кадр" }
        check(database.writableDatabase.delete("animation_frames", "id = ? AND project_id = ?", arrayOf(frameId, projectId)) == 1) {
            "Кадр не найден"
        }
        database.writableDatabase.execSQL(
            "DELETE FROM animated_objects WHERE id NOT IN (SELECT DISTINCT animated_object_id FROM image_keyframes)"
        )
        getFrames(projectId, sceneId).forEachIndexed { index, frame ->
            database.writableDatabase.update(
                "animation_frames", ContentValues().apply { put("position", index) },
                "id = ?", arrayOf(frame.id)
            )
        }
        touchProject(projectId)
    }

    fun updateFrameRate(projectId: String, frameRate: Int) {
        require(frameRate in 12..60) { "Частота кадров должна быть от 12 до 60" }
        val values = ContentValues().apply {
            put("frame_rate", frameRate)
            put("updated_at", System.currentTimeMillis())
        }
        check(database.writableDatabase.update("projects", values, "id = ?", arrayOf(projectId)) == 1) {
            "Проект не найден"
        }
        touchProject(projectId)
    }

    fun moveFrame(projectId: String, frameId: String, direction: Int) {
        require(direction == -1 || direction == 1)
        val sceneId = getFrames(projectId).firstOrNull { it.id == frameId }?.sceneId ?: error("Кадр не найден")
        val frames = getFrames(projectId, sceneId).toMutableList()
        val from = frames.indexOfFirst { it.id == frameId }
        if (from < 0) error("Кадр не найден")
        val to = from + direction
        if (to !in frames.indices) return
        val moved = frames.removeAt(from)
        frames.add(to, moved)
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            // Temporary negative positions avoid collisions while rewriting the order.
            db.execSQL("UPDATE animation_frames SET position = -position - 1 WHERE project_id = ? AND scene_id = ?", arrayOf(projectId, sceneId))
            frames.forEachIndexed { index, frame ->
                db.update(
                    "animation_frames",
                    ContentValues().apply { put("position", index) },
                    "id = ? AND project_id = ?",
                    arrayOf(frame.id, projectId)
                )
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        touchProject(projectId)
    }

    fun addImage(
        projectId: String,
        layerId: String,
        frameId: String,
        filePath: String,
        x: Float = 0.25f,
        y: Float = 0.25f,
        width: Float = 0.5f,
        height: Float = 0.5f,
        displayName: String = ""
    ): ProjectImage {
        require(filePath.isNotBlank()) { "Файл изображения не указан" }
        require(width > 0f && height > 0f && x >= 0f && y >= 0f && x + width <= 1f && y + height <= 1f) {
            "Неверные размеры или положение изображения"
        }
        val image = ProjectImage(UUID.randomUUID().toString(), projectId, layerId, frameId, filePath, x, y, width, height, displayName = displayName)
        val values = ContentValues().apply {
            put("id", image.id); put("project_id", projectId); put("layer_id", layerId)
            put("frame_id", frameId); put("file_path", filePath)
            put("x", x); put("y", y); put("width", width); put("height", height)
            put("display_name", displayName)
            put("created_at", System.currentTimeMillis())
        }
        database.writableDatabase.insertOrThrow("project_images", null, values)
        touchProject(projectId)
        return image
    }


    fun createAnimatedObject(projectId: String, imageId: String, frameId: String): ProjectImage {
        val source = getImages(projectId, frameId).firstOrNull {
            it.id == imageId && it.animationObjectId == null
        } ?: error("Изображение не найдено или уже анимируется")
        check(getFrames(projectId).any { it.id == frameId }) { "Кадр не найден" }
        val objectId = UUID.randomUUID().toString()
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            db.insertOrThrow("animated_objects", null, ContentValues().apply {
                put("id", objectId)
                put("project_id", projectId)
                put("layer_id", source.layerId)
                put("file_path", source.filePath)
                put("display_name", source.displayName)
                put("glow_enabled", if (source.glowEnabled) 1 else 0)
                put("glow_color", source.glowColor)
                put("glow_intensity", source.glowIntensity)
                put("glow_radius", source.glowRadius)
                put("glow_mask", source.glowMask)
                put("created_at", System.currentTimeMillis())
            })
            db.insertOrThrow("image_keyframes", null, keyframeValues(objectId, frameId, source))
            check(db.delete("project_images", "id = ? AND project_id = ?", arrayOf(imageId, projectId)) == 1) {
                "Не удалось преобразовать изображение в анимируемый объект"
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        touchProject(projectId)
        return source.copy(id = objectId, animationObjectId = objectId)
    }

    fun setImageKeyframe(projectId: String, image: ProjectImage) {
        val objectId = image.animationObjectId ?: error("Сначала включи анимацию объекта")
        require(image.projectId == projectId) { "Объект относится к другому проекту" }
        check(database.readableDatabase.query(
            "animated_objects", arrayOf("id"), "id = ? AND project_id = ?",
            arrayOf(objectId, projectId), null, null, null
        ).use { it.moveToFirst() }) { "Анимируемый объект не найден" }
        check(database.readableDatabase.query(
            "animation_frames", arrayOf("id"), "id = ? AND project_id = ?",
            arrayOf(image.frameId, projectId), null, null, null
        ).use { it.moveToFirst() }) { "Кадр не найден" }
        require(
            image.x.isFinite() && image.y.isFinite() &&
                image.width.isFinite() && image.height.isFinite() && image.rotation.isFinite() &&
                image.opacity.isFinite() && image.opacity in 0f..1f &&
                image.glowIntensity.isFinite() && image.glowIntensity in 0f..1f &&
                image.width in 0.0001f..5f && image.height in 0.0001f..5f &&
                image.x in -5f..5f && image.y in -5f..5f
        ) { "Неверное положение или размер изображения" }
        database.writableDatabase.insertWithOnConflict(
            "image_keyframes", null, keyframeValues(objectId, image.frameId, image),
            android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE
        )
        touchProject(projectId)
    }

    fun copyImageKeyframe(projectId: String, objectId: String, sourceFrameId: String, targetFrameId: String) {
        require(sourceFrameId != targetFrameId) { "Выбери другой кадр для копирования" }
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            check(db.rawQuery(
                "SELECT id FROM animated_objects WHERE id = ? AND project_id = ?",
                arrayOf(objectId, projectId)
            ).use { it.moveToFirst() }) { "Анимируемый объект не найден" }
            check(db.rawQuery(
                "SELECT id FROM animation_frames WHERE id = ? AND project_id = ?",
                arrayOf(targetFrameId, projectId)
            ).use { it.moveToFirst() }) { "Кадр назначения не найден" }
            val source = db.rawQuery(
                """SELECT x, y, width, height, rotation, opacity, glow_intensity
                   FROM image_keyframes
                   WHERE animated_object_id = ? AND frame_id = ?""".trimIndent(),
                arrayOf(objectId, sourceFrameId)
            ).use { cursor ->
                check(cursor.moveToFirst()) { "На выбранном кадре нет ключевого кадра" }
                floatArrayOf(cursor.getFloat(0), cursor.getFloat(1), cursor.getFloat(2),
                    cursor.getFloat(3), cursor.getFloat(4), cursor.getFloat(5), cursor.getFloat(6))
            }
            check(db.rawQuery(
                "SELECT id FROM image_keyframes WHERE animated_object_id = ? AND frame_id = ?",
                arrayOf(objectId, targetFrameId)
            ).use { !it.moveToFirst() }) { "На кадре назначения уже есть ключевой кадр" }
            db.insertOrThrow("image_keyframes", null, ContentValues().apply {
                put("id", UUID.randomUUID().toString())
                put("animated_object_id", objectId)
                put("frame_id", targetFrameId)
                put("x", source[0]); put("y", source[1])
                put("width", source[2]); put("height", source[3])
                put("rotation", source[4])
                put("opacity", source[5])
                put("glow_intensity", source[6])
                put("created_at", System.currentTimeMillis())
            })
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        touchProject(projectId)
    }

    fun moveImageKeyframe(projectId: String, objectId: String, sourceFrameId: String, targetFrameId: String) {
        require(sourceFrameId != targetFrameId) { "Выбери другой кадр для перемещения" }
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            check(db.rawQuery(
                "SELECT id FROM animated_objects WHERE id = ? AND project_id = ?",
                arrayOf(objectId, projectId)
            ).use { it.moveToFirst() }) { "Анимируемый объект не найден" }
            check(db.rawQuery(
                "SELECT id FROM animation_frames WHERE id = ? AND project_id = ?",
                arrayOf(targetFrameId, projectId)
            ).use { it.moveToFirst() }) { "Кадр назначения не найден" }
            val keyCount = db.rawQuery(
                "SELECT COUNT(*) FROM image_keyframes WHERE animated_object_id = ?",
                arrayOf(objectId)
            ).use { it.moveToFirst(); it.getInt(0) }
            require(keyCount > 1) { "У объекта должен остаться хотя бы один ключевой кадр" }
            check(db.rawQuery(
                "SELECT id FROM image_keyframes WHERE animated_object_id = ? AND frame_id = ?",
                arrayOf(objectId, sourceFrameId)
            ).use { it.moveToFirst() }) { "На выбранном кадре нет ключевого кадра" }
            check(db.rawQuery(
                "SELECT id FROM image_keyframes WHERE animated_object_id = ? AND frame_id = ?",
                arrayOf(objectId, targetFrameId)
            ).use { !it.moveToFirst() }) { "На кадре назначения уже есть ключевой кадр" }
            check(db.update(
                "image_keyframes",
                ContentValues().apply { put("frame_id", targetFrameId); put("created_at", System.currentTimeMillis()) },
                "animated_object_id = ? AND frame_id = ?",
                arrayOf(objectId, sourceFrameId)
            ) == 1) { "Не удалось переместить ключевой кадр" }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        touchProject(projectId)
    }

    fun deleteImageKeyframe(projectId: String, objectId: String, frameId: String) {
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            check(db.rawQuery(
                "SELECT id FROM animated_objects WHERE id = ? AND project_id = ?",
                arrayOf(objectId, projectId)
            ).use { it.moveToFirst() }) { "Анимируемый объект не найден" }
            val keyCount = db.rawQuery(
                "SELECT COUNT(*) FROM image_keyframes WHERE animated_object_id = ?",
                arrayOf(objectId)
            ).use { it.moveToFirst(); it.getInt(0) }
            require(keyCount > 1) { "Нельзя удалить последний ключевой кадр объекта" }
            check(db.delete(
                "image_keyframes",
                "animated_object_id = ? AND frame_id = ?",
                arrayOf(objectId, frameId)
            ) == 1) { "На выбранном кадре нет ключевого кадра" }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        touchProject(projectId)
    }

    private fun keyframeValues(objectId: String, frameId: String, image: ProjectImage) =
        ContentValues().apply {
            put("id", UUID.randomUUID().toString())
            put("animated_object_id", objectId)
            put("frame_id", frameId)
            put("x", image.x)
            put("y", image.y)
            put("width", image.width)
            put("height", image.height)
            put("rotation", image.rotation)
            put("opacity", image.opacity)
            put("glow_intensity", image.glowIntensity.coerceIn(0f, 1f))
            put("created_at", System.currentTimeMillis())
        }

    fun updateImageGlow(projectId: String, image: ProjectImage) {
        require(image.projectId == projectId) { "Объект относится к другому проекту" }
        require(image.glowIntensity.isFinite() && image.glowIntensity in 0f..1f) { "Неверная интенсивность свечения" }
        require(image.glowRadius.isFinite() && image.glowRadius in 0.02f..0.18f) { "Неверный радиус свечения" }
        val values = ContentValues().apply {
            put("glow_enabled", if (image.glowEnabled) 1 else 0)
            put("glow_color", image.glowColor)
            put("glow_intensity", image.glowIntensity)
            put("glow_radius", image.glowRadius)
            put("glow_mask", image.glowMask)
        }
        val db = database.writableDatabase
        val updated = if (image.animationObjectId != null) {
            db.update("animated_objects", values, "id = ? AND project_id = ?", arrayOf(image.animationObjectId, projectId))
        } else {
            db.update("project_images", values, "id = ? AND project_id = ?", arrayOf(image.id, projectId))
        }
        check(updated == 1) { "Объект не найден" }
        touchProject(projectId)
    }

    fun getImages(projectId: String, frameId: String): List<ProjectImage> {
        val result = mutableListOf<ProjectImage>()
        val db = database.readableDatabase
        val attachments = mutableMapOf<String, RigAttachment>()
        db.query(
            "rig_attachments", null,
            "animated_object_id IN (SELECT id FROM animated_objects WHERE project_id = ?)",
            arrayOf(projectId), null, null, null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val objectId = cursor.getString(cursor.getColumnIndexOrThrow("animated_object_id"))
                attachments[objectId] = RigAttachment(
                    animatedObjectId = objectId,
                    jointId = cursor.getString(cursor.getColumnIndexOrThrow("joint_id")),
                    pivotX = cursor.getFloat(cursor.getColumnIndexOrThrow("pivot_x")),
                    pivotY = cursor.getFloat(cursor.getColumnIndexOrThrow("pivot_y")),
                    restAngle = cursor.getFloat(cursor.getColumnIndexOrThrow("rest_angle"))
                )
            }
        }
        val cursor = db.query(
            "project_images", null, "project_id = ? AND frame_id = ?",
            arrayOf(projectId, frameId), null, null, "created_at ASC"
        )
        cursor.use { c ->
            while (c.moveToNext()) result += ProjectImage(
                c.getString(c.getColumnIndexOrThrow("id")),
                projectId,
                c.getString(c.getColumnIndexOrThrow("layer_id")),
                frameId,
                c.getString(c.getColumnIndexOrThrow("file_path")),
                c.getFloat(c.getColumnIndexOrThrow("x")),
                c.getFloat(c.getColumnIndexOrThrow("y")),
                c.getFloat(c.getColumnIndexOrThrow("width")),
                c.getFloat(c.getColumnIndexOrThrow("height")),
                c.getFloat(c.getColumnIndexOrThrow("rotation")),
                displayName = c.getString(c.getColumnIndexOrThrow("display_name")),
                opacity = c.getFloat(c.getColumnIndexOrThrow("opacity")),
                glowEnabled = c.getInt(c.getColumnIndexOrThrow("glow_enabled")) == 1,
                glowColor = c.getLong(c.getColumnIndexOrThrow("glow_color")),
                glowIntensity = c.getFloat(c.getColumnIndexOrThrow("glow_intensity")),
                glowRadius = c.getFloat(c.getColumnIndexOrThrow("glow_radius")),
                glowMask = c.getString(c.getColumnIndexOrThrow("glow_mask"))
            )
        }

        val frameInfo = db.query(
            "animation_frames", arrayOf("position", "scene_id"), "id = ? AND project_id = ?",
            arrayOf(frameId, projectId), null, null, null
        ).use { c ->
            check(c.moveToFirst()) { "Кадр не найден" }
            c.getInt(0) to c.getString(1)
        }
        val framePosition = frameInfo.first
        val frameSceneId = frameInfo.second
        val objects = db.query(
            "animated_objects", null, "project_id = ?", arrayOf(projectId),
            null, null, "created_at ASC"
        )
        objects.use { objectCursor ->
            while (objectCursor.moveToNext()) {
                val objectId = objectCursor.getString(objectCursor.getColumnIndexOrThrow("id"))
                val keyframes = mutableListOf<ImageTransformKeyframe>()
                val keys = db.rawQuery(
                    """SELECT k.x, k.y, k.width, k.height, k.rotation, k.opacity, k.glow_intensity, f.position
                       FROM image_keyframes k
                       INNER JOIN animation_frames f ON f.id = k.frame_id
                       WHERE k.animated_object_id = ? AND f.scene_id = ?
                       ORDER BY f.position ASC""".trimIndent(),
                    arrayOf(objectId, frameSceneId)
                )
                keys.use { keyCursor ->
                    while (keyCursor.moveToNext()) keyframes += ImageTransformKeyframe(
                        framePosition = keyCursor.getInt(7),
                        x = keyCursor.getFloat(0),
                        y = keyCursor.getFloat(1),
                        width = keyCursor.getFloat(2),
                        height = keyCursor.getFloat(3),
                        rotation = keyCursor.getFloat(4),
                        opacity = keyCursor.getFloat(5),
                        glowIntensity = keyCursor.getFloat(6)
                    )
                }
                val transform = ProjectImageAnimation.evaluate(keyframes, framePosition) ?: continue
                result += ProjectImage(
                    id = objectId,
                    projectId = projectId,
                    layerId = objectCursor.getString(objectCursor.getColumnIndexOrThrow("layer_id")),
                    frameId = frameId,
                    filePath = objectCursor.getString(objectCursor.getColumnIndexOrThrow("file_path")),
                    x = transform.x,
                    y = transform.y,
                    width = transform.width,
                    height = transform.height,
                    rotation = transform.rotation,
                    opacity = transform.opacity,
                    animationObjectId = objectId,
                    rigAttachment = attachments[objectId],
                    displayName = objectCursor.getString(objectCursor.getColumnIndexOrThrow("display_name")),
                    glowEnabled = objectCursor.getInt(objectCursor.getColumnIndexOrThrow("glow_enabled")) == 1,
                    glowColor = objectCursor.getLong(objectCursor.getColumnIndexOrThrow("glow_color")),
                    glowIntensity = transform.glowIntensity,
                    glowRadius = objectCursor.getFloat(objectCursor.getColumnIndexOrThrow("glow_radius")),
                    glowMask = objectCursor.getString(objectCursor.getColumnIndexOrThrow("glow_mask"))
                )
            }
        }
        return result
    }

    fun updateImageTransform(projectId: String, image: ProjectImage) {
        require(image.projectId == projectId) { "Изображение относится к другому проекту" }
        if (image.animationObjectId != null) {
            setImageKeyframe(projectId, image)
            return
        }
        require(
            image.x.isFinite() && image.y.isFinite() &&
                image.width.isFinite() && image.height.isFinite() &&
                image.rotation.isFinite() && image.opacity.isFinite() && image.opacity in 0f..1f &&
                image.width in 0.0001f..5f && image.height in 0.0001f..5f &&
                image.x in -5f..5f && image.y in -5f..5f
        ) { "Неверное положение или размер изображения" }
        val values = ContentValues().apply {
            put("x", image.x); put("y", image.y)
            put("width", image.width); put("height", image.height)
            put("rotation", image.rotation)
            put("opacity", image.opacity)
        }
        check(database.writableDatabase.update(
            "project_images", values, "id = ? AND project_id = ?", arrayOf(image.id, projectId)
        ) == 1) { "Изображение не найдено" }
        touchProject(projectId)
    }

    fun updateImageName(projectId: String, imageId: String, name: String) {
        val clean = name.trim()
        require(clean.isNotEmpty()) { "Название части не может быть пустым" }
        require(clean.length <= 60) { "Название части не должно быть длиннее 60 символов" }
        val values = ContentValues().apply { put("display_name", clean) }
        val db = database.writableDatabase
        val updatedObject = db.update("animated_objects", values, "id = ? AND project_id = ?", arrayOf(imageId, projectId))
        val updatedImage = if (updatedObject == 1) 0 else
            db.update("project_images", values, "id = ? AND project_id = ?", arrayOf(imageId, projectId))
        check(updatedObject == 1 || updatedImage == 1) { "Часть персонажа не найдена" }
        touchProject(projectId)
    }

    fun deleteImage(projectId: String, imageId: String) {
        val db = database.writableDatabase
        val animatedDeleted = db.delete("animated_objects", "id = ? AND project_id = ?", arrayOf(imageId, projectId))
        val deleted = if (animatedDeleted == 1) 1 else
            db.delete("project_images", "id = ? AND project_id = ?", arrayOf(imageId, projectId))
        check(deleted == 1) { "Изображение не найдено" }
        touchProject(projectId)
    }

    fun getStrokes(projectId: String, frameId: String): List<CanvasStroke> {
        val result = mutableListOf<CanvasStroke>()
        val cursor = database.readableDatabase.query(
            "canvas_strokes", null, "project_id = ? AND frame_id = ?",
            arrayOf(projectId, frameId), null, null, "created_at ASC"
        )
        cursor.use { c ->
            while (c.moveToNext()) {
                val encoded = c.getString(c.getColumnIndexOrThrow("points"))
                val points = encoded.split(";").mapNotNull { pair ->
                    val parts = pair.split(",")
                    if (parts.size != 2) null else parts[0].toFloatOrNull()?.let { x ->
                        parts[1].toFloatOrNull()?.let { y -> NormalizedPoint(x, y) }
                    }
                }
                result += CanvasStroke(
                    c.getString(c.getColumnIndexOrThrow("id")),
                    c.getString(c.getColumnIndexOrThrow("layer_id")),
                    points,
                    c.getLong(c.getColumnIndexOrThrow("color")),
                    c.getFloat(c.getColumnIndexOrThrow("stroke_width")),
                    frameId
                )
            }
        }
        return result
    }

    fun addStroke(projectId: String, layerId: String, frameId: String, points: List<NormalizedPoint>, color: Long, width: Float) {
        if (points.size < 2) return
        val encoded = points.joinToString(";") { "${it.x},${it.y}" }
        val values = ContentValues().apply {
            put("id", UUID.randomUUID().toString()); put("project_id", projectId); put("layer_id", layerId)
            put("points", encoded); put("color", color); put("stroke_width", width)
            put("created_at", System.currentTimeMillis()); put("frame_id", frameId)
        }
        database.writableDatabase.insertOrThrow("canvas_strokes", null, values)
        touchProject(projectId)
    }

    fun deleteStroke(projectId: String, strokeId: String) {
        check(
            database.writableDatabase.delete(
                "canvas_strokes", "id = ? AND project_id = ?", arrayOf(strokeId, projectId)
            ) == 1
        ) { "Штрих не найден" }
        touchProject(projectId)
    }

    fun restoreStroke(projectId: String, stroke: CanvasStroke) {
        require(stroke.frameId.isNotBlank()) { "Кадр не найден" }
        val encoded = stroke.points.joinToString(";") { "${it.x},${it.y}" }
        val values = ContentValues().apply {
            put("id", stroke.id)
            put("project_id", projectId)
            put("layer_id", stroke.layerId)
            put("points", encoded)
            put("color", stroke.color)
            put("stroke_width", stroke.width)
            put("created_at", System.currentTimeMillis())
            put("frame_id", stroke.frameId)
        }
        database.writableDatabase.insertOrThrow("canvas_strokes", null, values)
        touchProject(projectId)
    }


    fun bindImageToJoint(
        projectId: String,
        objectId: String,
        jointId: String,
        pivotX: Float,
        pivotY: Float,
        restAngle: Float
    ) {
        require(pivotX.isFinite() && pivotY.isFinite() && pivotX in 0f..1f && pivotY in 0f..1f) {
            "Некорректная точка крепления"
        }
        require(restAngle.isFinite()) { "Некорректный угол крепления" }
        val db = database.writableDatabase
        check(db.rawQuery(
            "SELECT id FROM animated_objects WHERE id = ? AND project_id = ?",
            arrayOf(objectId, projectId)
        ).use { it.moveToFirst() }) { "Анимируемая часть персонажа не найдена" }
        check(db.rawQuery(
            "SELECT id FROM rig_joints WHERE id = ? AND project_id = ?",
            arrayOf(jointId, projectId)
        ).use { it.moveToFirst() }) { "Сустав не найден" }
        db.insertWithOnConflict(
            "rig_attachments", null,
            ContentValues().apply {
                put("animated_object_id", objectId)
                put("joint_id", jointId)
                put("pivot_x", pivotX)
                put("pivot_y", pivotY)
                put("rest_angle", restAngle)
                put("created_at", System.currentTimeMillis())
            },
            android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE
        )
        touchProject(projectId)
    }

    fun unbindImageFromJoint(projectId: String, objectId: String) {
        check(database.writableDatabase.delete(
            "rig_attachments",
            "animated_object_id = ? AND animated_object_id IN (SELECT id FROM animated_objects WHERE project_id = ?)",
            arrayOf(objectId, projectId)
        ) == 1) { "Привязка не найдена" }
        touchProject(projectId)
    }

    fun getRigJoints(projectId: String): List<RigJoint> {
        val result = mutableListOf<RigJoint>()
        val cursor = database.readableDatabase.query(
            "rig_joints", null, "project_id = ?", arrayOf(projectId), null, null, "rowid ASC"
        )
        cursor.use { c ->
            while (c.moveToNext()) {
                val parentIndex = c.getColumnIndexOrThrow("parent_id")
                result += RigJoint(
                    id = c.getString(c.getColumnIndexOrThrow("id")),
                    projectId = projectId,
                    name = c.getString(c.getColumnIndexOrThrow("name")),
                    parentId = if (c.isNull(parentIndex)) null else c.getString(parentIndex),
                    x = c.getFloat(c.getColumnIndexOrThrow("x")),
                    y = c.getFloat(c.getColumnIndexOrThrow("y"))
                )
            }
        }
        return result
    }

    fun saveRigJoints(projectId: String, joints: List<RigJoint>) {
        require(joints.all { it.projectId == projectId && it.x.isFinite() && it.y.isFinite() && it.x in 0f..1f && it.y in 0f..1f }) {
            "Некорректные координаты рига"
        }
        val ids = joints.map { it.id }.toSet()
        require(ids.size == joints.size && joints.all { it.parentId == null || (it.parentId in ids && it.parentId != it.id) }) {
            "Некорректная иерархия суставов"
        }
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            db.delete("rig_joints", "project_id = ?", arrayOf(projectId))
            joints.forEach { joint ->
                val values = ContentValues().apply {
                    put("id", joint.id); put("project_id", projectId); put("name", joint.name)
                    if (joint.parentId == null) putNull("parent_id") else put("parent_id", joint.parentId)
                    put("x", joint.x); put("y", joint.y)
                }
                db.insertOrThrow("rig_joints", null, values)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        touchProject(projectId)
    }

    private fun touchProjectForLayer(layerId: String) {
        val projectId = database.readableDatabase.query(
            "project_layers", arrayOf("project_id"), "id = ?", arrayOf(layerId), null, null, null
        ).use { cursor ->
            check(cursor.moveToFirst()) { "Слой не найден" }
            cursor.getString(0)
        }
        touchProject(projectId)
    }

    private fun touchProject(id: String) {
        val now = System.currentTimeMillis()
        database.writableDatabase.execSQL(
            "UPDATE projects SET updated_at = CASE WHEN updated_at >= ? THEN updated_at + 1 ELSE ? END WHERE id = ?",
            arrayOf(now, now, id)
        )
    }

    private fun getById(id: String): StudioProject? {
        val cursor = database.readableDatabase.query("projects", null, "id = ?", arrayOf(id), null, null, null)
        cursor.use { c ->
            if (!c.moveToFirst()) return null
            val formatName = c.getString(c.getColumnIndexOrThrow("frame_format"))
            val lastOpenedIndex = c.getColumnIndexOrThrow("last_opened_at")
            return StudioProject(
                id = c.getString(c.getColumnIndexOrThrow("id")),
                name = c.getString(c.getColumnIndexOrThrow("name")),
                mode = ProjectMode.fromStored(c.getString(c.getColumnIndexOrThrow("mode"))),
                format = FrameFormat.entries.firstOrNull { it.name == formatName } ?: FrameFormat.LANDSCAPE,
                frameRate = c.getInt(c.getColumnIndexOrThrow("frame_rate")),
                createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
                updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at")),
                lastOpenedAt = if (c.isNull(lastOpenedIndex)) null else c.getLong(lastOpenedIndex)
            )
        }
    }

    private fun AnimationFrame.toValues() = ContentValues().apply {
        put("id", id); put("project_id", projectId); put("name", name)
        put("position", position); put("scene_id", sceneId); put("created_at", System.currentTimeMillis())
    }

    private fun ProjectScene.toValues() = ContentValues().apply {
        put("id", id); put("project_id", projectId); put("name", name); put("position", position)
        put("created_at", createdAt); put("updated_at", updatedAt)
    }

    private fun ProjectLayer.toValues() = ContentValues().apply {
        put("id", id); put("project_id", projectId); put("name", name); put("position", position)
        put("is_visible", if (visible) 1 else 0); put("is_locked", if (locked) 1 else 0); put("created_at", System.currentTimeMillis())
    }

    private fun StudioProject.toValues() = ContentValues().apply {
        put("id", id); put("name", name); put("mode", mode.name); put("frame_format", format.name); put("workspace_type", "PROJECT")
        put("frame_rate", frameRate); put("created_at", createdAt); put("updated_at", updatedAt)
        if (lastOpenedAt == null) putNull("last_opened_at") else put("last_opened_at", lastOpenedAt)
    }


    fun getCameraKeyframes(projectId: String, sceneId: String): List<CameraKeyframe> {
        val result = mutableListOf<CameraKeyframe>()
        database.readableDatabase.query(
            "camera_keyframes", null, "project_id = ? AND scene_id = ?",
            arrayOf(projectId, sceneId), null, null, "frame_position ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += CameraKeyframe(
                    id = cursor.getString(cursor.getColumnIndexOrThrow("id")),
                    projectId = projectId,
                    sceneId = sceneId,
                    framePosition = cursor.getInt(cursor.getColumnIndexOrThrow("frame_position")),
                    centerX = cursor.getFloat(cursor.getColumnIndexOrThrow("center_x")),
                    centerY = cursor.getFloat(cursor.getColumnIndexOrThrow("center_y")),
                    zoom = cursor.getFloat(cursor.getColumnIndexOrThrow("zoom")),
                    rotation = cursor.getFloat(cursor.getColumnIndexOrThrow("rotation"))
                )
            }
        }
        return result
    }

    fun saveCameraKeyframe(keyframe: CameraKeyframe) {
        keyframe.validate()
        val db = database.writableDatabase
        check(db.rawQuery(
            "SELECT id FROM project_scenes WHERE id = ? AND project_id = ?",
            arrayOf(keyframe.sceneId, keyframe.projectId)
        ).use { it.moveToFirst() }) { "Сцена камеры не найдена в проекте" }
        db.insertWithOnConflict(
            "camera_keyframes", null,
            ContentValues().apply {
                put("id", keyframe.id)
                put("project_id", keyframe.projectId)
                put("scene_id", keyframe.sceneId)
                put("frame_position", keyframe.framePosition)
                put("center_x", keyframe.centerX)
                put("center_y", keyframe.centerY)
                put("zoom", keyframe.zoom)
                put("rotation", keyframe.rotation)
            },
            android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE
        )
        touchProject(keyframe.projectId)
    }

    fun deleteCameraKeyframe(projectId: String, sceneId: String, framePosition: Int) {
        database.writableDatabase.delete(
            "camera_keyframes",
            "project_id = ? AND scene_id = ? AND frame_position = ?",
            arrayOf(projectId, sceneId, framePosition.toString())
        )
        touchProject(projectId)
    }

    fun close() = database.close()
}
