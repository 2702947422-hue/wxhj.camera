package com.wxhj.camera.composition

// 本目录是纯 Kotlin，不碰相机和界面，和 iOS 版 Composition 目录的规则一一对应。
// 所有坐标都是“用户眼里摆正的画面”，范围 0..1，原点在左上角，y 向下。

data class NormRect(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2
    val area get() = width * height

    fun union(other: NormRect) = NormRect(
        minOf(left, other.left),
        minOf(top, other.top),
        maxOf(right, other.right),
        maxOf(bottom, other.bottom),
    )

    fun contains(x: Double, y: Double) = x in left..right && y in top..bottom
}

data class PersonObservation(
    /** 人在画面里可见的范围，顶部到头顶。 */
    val box: NormRect,
    /** 头顶到下巴的高度，占画面高度的比例。 */
    val headHeight: Double,
    val feetVisible: Boolean,
    /** 脸朝画面哪边：负数朝左，正数朝右，0 是正对镜头，null 是看不出来。 */
    val lookDirection: Double? = null,
) {
    val headTop get() = box.top
}

data class LightReading(
    /** 平均亮度，0 全黑，1 全白。 */
    val mean: Double,
    /** 过曝像素的比例。 */
    val highlightClip: Double,
    val faceMean: Double? = null,
    val histogram: List<Float> = emptyList(),
)

data class SceneObservation(
    val people: List<PersonObservation> = emptyList(),
    /** 没有人时，画面里最显眼的物体。 */
    val salient: NormRect? = null,
    /** 手机歪了多少度，正数表示向右（顺时针）歪。手机放平时为 null。 */
    val tiltDegrees: Double? = null,
    /** 镜头俯仰角，正数是仰拍，负数是俯拍。前置镜头不适用，为 null。 */
    val pitchDegrees: Double? = null,
    /** 画面纵向视角一半的正切值，用来推算地平线位置。 */
    val tanHalfVerticalFov: Double? = null,
    val light: LightReading? = null,
)

enum class ShootingGoal(val title: String) {
    AUTO("自动"),
    FULL_BODY("全身"),
    HALF_BODY("半身"),
    CLOSE_UP("特写"),
    SCENERY("风景"),
    FOOD("美食"),
}

enum class AdviceKind {
    FIND_SUBJECT,
    MORE_LIGHT,
    TOO_BRIGHT,
    BACKLIT,
    STEP_BACK,
    MOVE_CLOSER,
    LOWER_PHONE,
    RAISE_PHONE,
    AIM_UP,
    AIM_DOWN,
    AIM_LEFT,
    AIM_RIGHT,
    TURN_LEFT,
    TURN_RIGHT,
    PERFECT,
}

data class Advice(
    val kind: AdviceKind,
    /** 读出来的话，要短，听完就能照做。 */
    val spoken: String,
    /** 显示在屏幕上的原因，让用户顺便学会构图。 */
    val reason: String,
)
