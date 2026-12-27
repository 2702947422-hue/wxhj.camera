package com.wxhj.camera.composition

// 本目录是纯 Kotlin，不碰相机和界面，和 iOS 版 Composition 目录的规则一一对应。
// 所有坐标都是“用户眼里摆正的画面”，范围 0..1，原点在左上角，y 向下。

data class NormRect(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2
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
    /** 手机晃动的速度，度每秒。没有陀螺仪时为 null。 */
    val shake: Double? = null,
    val light: LightReading? = null,
)

/** 按下快门后怎么拍。 */
enum class CaptureStyle(val shots: Int) {
    SINGLE(1),

    /** 连拍几张合成一张，减少噪点。 */
    NIGHT(5),

    /** 高速快门连拍，每张都保存。 */
    BURST(5),

    /** 倒计时后连拍，每张都保存。 */
    TIMER(3),
    ;

    /** 要拍得快的模式，相机会改用低延迟方式，不支持 RAW 和闪光灯。 */
    val isRapid get() = this == NIGHT || this == BURST
}

enum class ShootingGoal(
    val title: String,
    val style: CaptureStyle = CaptureStyle.SINGLE,
    /** 选中时告诉用户这个模式怎么用。 */
    val hint: String? = null,
) {
    AUTO("自动"),
    NIGHT("夜景", CaptureStyle.NIGHT, "夜景模式，按下快门后拿稳别动，等几秒"),
    FULL_BODY("全身"),
    HALF_BODY("半身"),
    CLOSE_UP("特写"),
    GROUP("合影", CaptureStyle.TIMER, "合影模式，倒计时后连拍三张，不怕有人闭眼"),
    ACTION("抓拍", CaptureStyle.BURST, "抓拍模式，拍孩子、宠物和运动，一次连拍五张"),
    SCENERY("风景"),
    ARCHITECTURE("建筑", hint = "建筑模式，手机端平，楼才不会往后倒"),
    FOOD("美食"),
    FLAT_LAY("俯拍", hint = "俯拍模式，手机放平，正对下面拍文件或摆盘"),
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
    GATHER,
    LAY_FLAT,
    HOLD_STEADY,
    PERFECT,
}

data class Advice(
    val kind: AdviceKind,
    /** 读出来的话，要短，听完就能照做。 */
    val spoken: String,
    /** 显示在屏幕上的原因，让用户顺便学会构图。 */
    val reason: String,
)
