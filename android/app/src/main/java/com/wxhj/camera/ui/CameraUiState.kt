package com.wxhj.camera.ui

import androidx.compose.ui.graphics.ImageBitmap
import com.wxhj.camera.camera.CameraCapabilities
import com.wxhj.camera.camera.WhiteBalance
import com.wxhj.camera.composition.Advice
import com.wxhj.camera.composition.ShootingGoal

data class CameraUiState(
    val isReady: Boolean = false,
    val isFront: Boolean = false,
    val capabilities: CameraCapabilities = CameraCapabilities(),
    val quarterTurns: Int = 0,
    val isCapturing: Boolean = false,
    val hasPhoto: Boolean = false,
    val thumbnail: ImageBitmap? = null,
    val message: String? = null,

    val advice: Advice? = null,
    val histogram: List<Float> = emptyList(),
    val goal: ShootingGoal = ShootingGoal.AUTO,
    /** 合影倒计时的总秒数。 */
    val timerSeconds: Int = 10,
    /** 倒计时还剩几秒，null 表示没在倒计时。 */
    val countdown: Int? = null,
    /** 模式说明或拍摄进度，显示在画面下方。 */
    val note: String? = null,
    val isVoiceOn: Boolean = true,

    val isFlashOn: Boolean = false,
    val isGridOn: Boolean = true,
    val isRawOn: Boolean = false,
    val zoom: Float = 1f,
    val exposureBias: Double = 0.0,
    val isExposureManual: Boolean = false,
    val iso: Double = 100.0,
    val shutter: Double = 0.01,
    /** 0 是最远，1 是最近；null 表示自动对焦。 */
    val focus: Double? = null,
    val whiteBalance: WhiteBalance = WhiteBalance.AUTO,
) {
    /** 手动曝光和高速连拍时闪光灯不起作用，按钮也一起隐藏。 */
    val isFlashAvailable get() = capabilities.supportsFlash && !isExposureManual && !goal.style.isRapid
    val isRawAvailable get() = capabilities.supportsRaw && !goal.style.isRapid
}

enum class ProParameter(val title: String) {
    EXPOSURE_BIAS("亮度"),
    ISO("ISO"),
    SHUTTER("快门"),
    FOCUS("对焦"),
    WHITE_BALANCE("白平衡"),
}

/** 界面能触发的操作。 */
interface CameraActions {
    fun setGoal(goal: ShootingGoal)
    fun toggleTimer()
    fun toggleVoice()
    fun toggleGrid()
    fun toggleFlash()
    fun toggleRaw()
    fun flipCamera()
    fun setZoom(ratio: Float)
    fun focusAt(x: Float, y: Float)
    fun setExposureBias(ev: Double)
    fun setIso(iso: Double)
    fun setShutter(seconds: Double)
    fun setFocus(position: Double)
    fun setWhiteBalance(value: WhiteBalance)
    fun resetToAuto(parameter: ProParameter)
    /** 拍照；正在倒计时就取消。 */
    fun capture()
    fun openLatestPhoto()
    fun dismissMessage()
}
