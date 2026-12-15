package com.cartoonstudio.data

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

data class RigAttachmentPose(
    val translateX: Float,
    val translateY: Float,
    val rotationDegrees: Float,
    val pivotX: Float,
    val pivotY: Float
)

object RigAttachmentTransform {
    fun boneAngle(jointId: String, joints: List<RigJoint>, canvasWidth: Float, canvasHeight: Float): Float {
        val joint = joints.firstOrNull { it.id == jointId } ?: return 0f
        val parent = joint.parentId?.let { parentId -> joints.firstOrNull { it.id == parentId } } ?: return 0f
        return Math.toDegrees(
            atan2(
                (joint.y - parent.y) * canvasHeight,
                (joint.x - parent.x) * canvasWidth
            ).toDouble()
        ).toFloat()
    }

    fun evaluate(
        image: ProjectImage,
        attachment: RigAttachment,
        joints: List<RigJoint>,
        canvasWidth: Float,
        canvasHeight: Float
    ): RigAttachmentPose? {
        if (canvasWidth <= 0f || canvasHeight <= 0f) return null
        val joint = joints.firstOrNull { it.id == attachment.jointId } ?: return null
        val centerX = (image.x + image.width / 2f) * canvasWidth
        val centerY = (image.y + image.height / 2f) * canvasHeight
        val localX = (attachment.pivotX - 0.5f) * image.width * canvasWidth
        val localY = (attachment.pivotY - 0.5f) * image.height * canvasHeight
        val radians = Math.toRadians(image.rotation.toDouble())
        val pivotX = centerX + localX * cos(radians).toFloat() - localY * sin(radians).toFloat()
        val pivotY = centerY + localX * sin(radians).toFloat() + localY * cos(radians).toFloat()
        val jointX = joint.x * canvasWidth
        val jointY = joint.y * canvasHeight
        val currentAngle = boneAngle(attachment.jointId, joints, canvasWidth, canvasHeight)
        val angleDelta = ((currentAngle - attachment.restAngle + 540f) % 360f) - 180f
        return RigAttachmentPose(
            translateX = jointX - pivotX,
            translateY = jointY - pivotY,
            rotationDegrees = image.rotation + angleDelta,
            pivotX = pivotX,
            pivotY = pivotY
        )
    }
}
