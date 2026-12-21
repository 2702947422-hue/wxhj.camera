package com.wxhj.camera.camera

import android.hardware.camera2.CameraMetadata

/** 当前摄像头能调什么、能调多少。不支持的项目为 null 或空。 */
data class CameraCapabilities(
    val isoRange: ClosedFloatingPointRange<Double>? = null,
    /** 快门时间，单位秒。 */
    val shutterRange: ClosedFloatingPointRange<Double>? = null,
    val evRange: ClosedFloatingPointRange<Double> = 0.0..0.0,
    val evStep: Double = 0.0,
    /** 最近对焦距离，单位屈光度；0 表示固定焦点，不能手动对焦。 */
    val nearestFocus: Float = 0f,
    val whiteBalances: List<WhiteBalance> = listOf(WhiteBalance.AUTO),
    val supportsRaw: Boolean = false,
    val supportsFlash: Boolean = false,
    val minZoom: Float = 1f,
    val maxZoom: Float = 1f,
    /** 画面长边视角一半的正切值（1 倍变焦时）。 */
    val tanHalfLongSide: Double = 0.7,
) {
    val supportsManualExposure get() = isoRange != null && shutterRange != null

    /** 快捷变焦按钮。系统会按倍数自动切换到超广角或长焦镜头。 */
    val zoomPresets: List<Float>
        get() = buildList {
            if (minZoom < 0.95f) add(minZoom)
            add(1f)
            if (maxZoom >= 2f) add(2f)
            if (maxZoom >= 5f) add(5f)
        }
}

enum class WhiteBalance(val title: String, val mode: Int) {
    AUTO("自动", CameraMetadata.CONTROL_AWB_MODE_AUTO),
    DAYLIGHT("晴天", CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT),
    CLOUDY("阴天", CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT),
    FLUORESCENT("荧光灯", CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT),
    INCANDESCENT("灯泡", CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT),
}

/** 手动参数，null 表示自动。 */
data class ManualSettings(
    val exposure: ManualExposure? = null,
    /** 对焦距离，0 是最远，1 是最近。 */
    val focus: Double? = null,
    val whiteBalance: WhiteBalance = WhiteBalance.AUTO,
)

data class ManualExposure(val iso: Double, val shutter: Double)
