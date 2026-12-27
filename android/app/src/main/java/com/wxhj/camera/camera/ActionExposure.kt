package com.wxhj.camera.camera

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow

/**
 * 抓拍用的自动曝光。系统的自动曝光光线一暗就放慢快门，动作会糊；
 * 这里优先保证快门够快，亮度主要靠 ISO 补。
 */
object ActionExposure {
    private const val FAST = 1.0 / 500
    private const val ACCEPTABLE = 1.0 / 125
    private const val SLOWEST = 1.0 / 60

    /** 噪点还不明显的 ISO。 */
    private const val CLEAN_ISO = 1600.0

    /** 画面的目标平均亮度，0..1。 */
    private const val TARGET = 0.42

    /** 根据刚看到的画面亮度，算出下一步的曝光。每次只走一部分，避免忽明忽暗。 */
    fun next(
        current: ManualExposure,
        brightness: Double,
        bias: Double,
        isoRange: ClosedFloatingPointRange<Double>,
        shutterRange: ClosedFloatingPointRange<Double>,
    ): ManualExposure {
        // 画面数值经过伽马编码，换回实际的光量要做 2.2 次方。
        val ratio = (TARGET / brightness.coerceAtLeast(0.02)).pow(2.2) * 2.0.pow(bias)
        if (abs(ln(ratio)) < 0.2) return current
        return split(current.iso * current.shutter * ratio.pow(0.6), isoRange, shutterRange)
    }

    /** 把需要的光量（ISO × 秒）分给 ISO 和快门。 */
    fun split(
        light: Double,
        isoRange: ClosedFloatingPointRange<Double>,
        shutterRange: ClosedFloatingPointRange<Double>,
    ): ManualExposure {
        val maximum = isoRange.endInclusive
        val clean = CLEAN_ISO.coerceIn(isoRange)
        val exposure = when {
            // 光线很足，快门还能更快。
            light <= isoRange.start * FAST -> ManualExposure(isoRange.start, light / isoRange.start)
            light <= clean * FAST -> ManualExposure(light / FAST, FAST)
            light <= clean * ACCEPTABLE -> ManualExposure(clean, light / clean)
            light <= maximum * ACCEPTABLE -> ManualExposure(light / ACCEPTABLE, ACCEPTABLE)
            else -> ManualExposure(maximum, minOf(light / maximum, SLOWEST))
        }
        return exposure.copy(shutter = exposure.shutter.coerceIn(shutterRange))
    }
}
