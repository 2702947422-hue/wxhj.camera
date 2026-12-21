package com.wxhj.camera.composition

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.roundToInt

data class DeviceAttitude(
    /** 歪了多少度，正数是向右（顺时针）歪。手机接近放平时没有意义，为 null。 */
    val tilt: Double?,
    /** 后置镜头的俯仰角，正数朝上，负数朝下。 */
    val pitch: Double,
    /** 手机顺时针转了多少度，竖着拿是 0。放平时为 null。 */
    val rollDegrees: Double?,
) {
    companion object {
        /** 重力方向的单位向量：x 指向屏幕右边，y 指向屏幕上边，z 从屏幕指向用户。 */
        fun fromGravity(x: Double, y: Double, z: Double): DeviceAttitude {
            val pitch = asin(z.coerceIn(-1.0, 1.0)) * 180 / PI
            if (abs(z) > 0.85) return DeviceAttitude(null, pitch, null)
            val roll = atan2(x, -y) * 180 / PI
            // 竖着拿、横着拿都算正，只看离最近的 90 度差多少。
            return DeviceAttitude(roll - (roll / 90).roundToInt() * 90, pitch, roll)
        }
    }
}

/**
 * 屏幕锁定竖屏，但用户可能横着拿手机。
 * 返回提示层要顺时针转几个 90 度，用户看着才是正的；数值正好等于 Surface.ROTATION_*。
 */
fun quarterTurns(attitude: DeviceAttitude, current: Int): Int {
    val roll = attitude.rollDegrees ?: return current
    // 在 45 度附近保持原样，免得界面来回转。
    if (abs(attitude.tilt ?: 0.0) > 30) return current
    return (4 - (roll / 90).roundToInt()).mod(4)
}
