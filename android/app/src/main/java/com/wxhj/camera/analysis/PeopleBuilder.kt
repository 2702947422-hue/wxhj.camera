package com.wxhj.camera.analysis

import com.wxhj.camera.composition.NormRect
import com.wxhj.camera.composition.PersonObservation

data class NormPoint(val x: Double, val y: Double)

/** 一个人的姿态关键点，只包含可信并且在画面里的点。 */
data class BodyPose(
    val points: List<NormPoint>,
    val nose: NormPoint?,
    /** 两肩中点。 */
    val shoulders: NormPoint?,
    /** 脚踝、脚跟、脚尖里最低的一个，看不到脚时为 null。 */
    val lowestFoot: Double?,
)

/** 把识别出来的人脸和姿态拼成“人”。 */
object PeopleBuilder {
    fun build(pose: BodyPose?, faces: List<NormRect>): List<PersonObservation> {
        val nose = pose?.nose
        val poseFace = nose?.let { faces.firstOrNull { face -> face.contains(it.x, it.y) } }
        val people = faces.filter { it !== poseFace }.map(::fromFace)
        return if (pose == null) people else listOf(fromPose(pose, poseFace)) + people
    }

    private fun fromPose(pose: BodyPose, face: NormRect?): PersonObservation {
        val top = pose.points.minOf { it.y }
        val bottom = pose.points.maxOf { it.y }
        val nose = pose.nose
        val shoulders = pose.shoulders

        val headHeight: Double
        val headTop: Double
        if (face != null) {
            headHeight = headHeight(face)
            headTop = headTop(face)
        } else if (nose != null && shoulders != null && shoulders.y > nose.y) {
            // 鼻子到肩线大约是 0.8 个头高。
            headHeight = (shoulders.y - nose.y) * 1.25
            headTop = nose.y - (shoulders.y - nose.y) * 0.7
        } else {
            headHeight = maxOf((bottom - top) / 6, 0.01)
            headTop = top - headHeight * 0.5
        }

        val left = minOf(pose.points.minOf { it.x }, face?.left ?: 1.0)
        val right = maxOf(pose.points.maxOf { it.x }, face?.right ?: 0.0)
        val look = if (nose != null && shoulders != null) {
            ((nose.x - shoulders.x) / headHeight).coerceIn(-1.0, 1.0)
        } else {
            null
        }
        return PersonObservation(
            box = NormRect(left, headTop, right, maxOf(bottom, headTop + headHeight)),
            headHeight = headHeight,
            feetVisible = pose.lowestFoot != null && pose.lowestFoot < 0.99,
            lookDirection = look,
        )
    }

    /**
     * ML Kit 的姿态识别一次只认一个人，合影里其他人只有脸。
     * 脸比较小时，按站着 7 个头高推算身体位置。
     */
    private fun fromFace(face: NormRect): PersonObservation {
        val headHeight = headHeight(face)
        val headTop = headTop(face)
        val isFar = headHeight < 0.15
        val feet = headTop + headHeight * 7
        return PersonObservation(
            box = NormRect(face.left, headTop, face.right, if (isFar) minOf(feet, 1.0) else headTop + headHeight),
            headHeight = headHeight,
            feetVisible = isFar && feet < 0.99,
        )
    }

    // 人脸框大约从额头到下巴，不含头发。
    private fun headHeight(face: NormRect) = face.height * 1.3
    private fun headTop(face: NormRect) = face.top - face.height * 0.25
}
