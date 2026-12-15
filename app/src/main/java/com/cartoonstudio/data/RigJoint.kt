package com.cartoonstudio.data

data class RigJoint(
    val id: String,
    val projectId: String,
    val name: String,
    val parentId: String?,
    val x: Float,
    val y: Float
)

object RigSkeletonDefaults {
    fun forProject(projectId: String): List<RigJoint> {
        val points = listOf(
            Triple("root", null, 0.50f to 0.48f),
            Triple("pelvis", "root", 0.50f to 0.55f),
            Triple("chest", "pelvis", 0.50f to 0.34f),
            Triple("neck", "chest", 0.50f to 0.25f),
            Triple("head", "neck", 0.50f to 0.15f),
            Triple("left_shoulder", "chest", 0.39f to 0.32f),
            Triple("left_elbow", "left_shoulder", 0.32f to 0.43f),
            Triple("left_wrist", "left_elbow", 0.29f to 0.54f),
            Triple("right_shoulder", "chest", 0.61f to 0.32f),
            Triple("right_elbow", "right_shoulder", 0.68f to 0.43f),
            Triple("right_wrist", "right_elbow", 0.71f to 0.54f),
            Triple("left_hip", "pelvis", 0.45f to 0.56f),
            Triple("left_knee", "left_hip", 0.44f to 0.75f),
            Triple("left_ankle", "left_knee", 0.43f to 0.93f),
            Triple("right_hip", "pelvis", 0.55f to 0.56f),
            Triple("right_knee", "right_hip", 0.56f to 0.75f),
            Triple("right_ankle", "right_knee", 0.57f to 0.93f)
        )
        val names = listOf(
            "Корень", "Таз", "Грудная клетка", "Шея", "Голова",
            "Левое плечо", "Левый локоть", "Левое запястье",
            "Правое плечо", "Правый локоть", "Правое запястье",
            "Левое бедро", "Левое колено", "Левая стопа",
            "Правое бедро", "Правое колено", "Правая стопа"
        )
        return points.mapIndexed { index, point ->
            RigJoint(point.first, projectId, names[index], point.second, point.third.first, point.third.second)
        }
    }
}
