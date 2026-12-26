package com.wxhj.camera.ui

import android.app.Application
import android.content.ActivityNotFoundException
import android.os.SystemClock
import androidx.camera.view.PreviewView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.wxhj.camera.analysis.FrameFindings
import com.wxhj.camera.analysis.MotionMonitor
import com.wxhj.camera.analysis.SceneAnalyzer
import com.wxhj.camera.camera.CameraController
import com.wxhj.camera.camera.CameraUnavailableException
import com.wxhj.camera.camera.ManualExposure
import com.wxhj.camera.camera.ManualSettings
import com.wxhj.camera.camera.PhotoStore
import com.wxhj.camera.camera.WhiteBalance
import com.wxhj.camera.composition.AdviceKind
import com.wxhj.camera.composition.AdviceStabilizer
import com.wxhj.camera.composition.CompositionEngine
import com.wxhj.camera.composition.DeviceAttitude
import com.wxhj.camera.composition.SceneObservation
import com.wxhj.camera.composition.ShootingGoal
import com.wxhj.camera.composition.quarterTurns
import com.wxhj.camera.voice.VoiceCoach
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

class CameraViewModel(application: Application) : AndroidViewModel(application), CameraActions {
    var state by mutableStateOf(CameraUiState())
        private set

    /** 单独放，因为每秒更新 20 次，只该让水平线重画。 */
    var tilt by mutableStateOf<Double?>(null)
        private set

    /** 构图到位时加一，界面据此震动一下。 */
    var perfectCount by mutableStateOf(0)
        private set

    private val mainExecutor = ContextCompat.getMainExecutor(application)
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val analyzer = SceneAnalyzer(analysisExecutor) { findings ->
        mainExecutor.execute { onFindings(findings) }
    }
    private val photos = PhotoStore(application)
    private val controller = CameraController(application, analyzer, analysisExecutor, photos, ::onExposure)
    private val motion = MotionMonitor(application, ::onAttitude)
    private val voice = VoiceCoach(application) {
        show("手机上没有中文语音，提示只会显示在屏幕上。可以到系统设置的“文字转语音”里安装")
    }
    private val engine = CompositionEngine()
    private val stabilizer = AdviceStabilizer()
    private var attitude: DeviceAttitude? = null
    private var owner: LifecycleOwner? = null
    private var previewView: PreviewView? = null
    private var bindJob: Job? = null
    private var latestPhoto: PhotoStore.Photo? = null

    // region 生命周期

    fun attach(owner: LifecycleOwner, view: PreviewView) {
        this.owner = owner
        previewView = view
        rebind()
    }

    fun detach() {
        bindJob?.cancel()
        controller.release()
        owner = null
        previewView = null
    }

    fun onStart() {
        motion.start()
        refreshLatestPhoto()
    }

    fun onStop() {
        motion.stop()
        voice.stop()
        clearAdvice()
    }

    override fun onCleared() {
        voice.close()
        analyzer.close()
        analysisExecutor.shutdown()
    }

    private fun rebind() {
        val owner = owner ?: return
        val view = previewView ?: return
        val isFront = state.isFront
        bindJob?.cancel()
        state = state.copy(isReady = false)
        bindJob = viewModelScope.launch {
            try {
                analyzer.isFrontCamera = isFront
                val capabilities = controller.bind(owner, view, isFront, state.isRawOn)
                // 重新打开相机后，所有参数都恢复自动。
                state = state.copy(
                    isReady = true,
                    capabilities = capabilities,
                    isRawOn = state.isRawOn && capabilities.supportsRaw,
                    isFlashOn = state.isFlashOn && capabilities.supportsFlash,
                    zoom = 1f,
                    exposureBias = 0.0,
                    isExposureManual = false,
                    focus = null,
                    whiteBalance = WhiteBalance.AUTO,
                )
                controller.setZoom(1f)
                clearAdvice()
            } catch (e: CameraUnavailableException) {
                show(e.message)
            }
        }
    }

    // endregion
    // region 构图指导

    private fun onAttitude(value: DeviceAttitude) {
        attitude = value
        tilt = value.tilt
        val turns = quarterTurns(value, state.quarterTurns)
        if (turns != state.quarterTurns) {
            state = state.copy(quarterTurns = turns)
            controller.setRotation(turns)
        }
    }

    private fun onExposure(iso: Double, shutter: Double) {
        if (!state.isExposureManual) state = state.copy(iso = iso, shutter = shutter)
    }

    private fun onFindings(findings: FrameFindings) {
        if (state.isCapturing || !state.isReady) return

        // 画面是 4:3，竖着拿时长边是纵向。
        val longSide = state.capabilities.tanHalfLongSide / state.zoom
        val scene = SceneObservation(
            people = findings.people,
            salient = findings.salient,
            tiltDegrees = attitude?.tilt,
            pitchDegrees = attitude?.pitch.takeIf { !state.isFront },
            tanHalfVerticalFov = if (findings.isLandscape) longSide * 0.75 else longSide,
            light = findings.light,
        )
        val judgement = engine.advise(scene, stabilizer.current?.kind)
        val output = stabilizer.update(judgement, SystemClock.elapsedRealtime() / 1000.0)

        state = state.copy(histogram = findings.light.histogram, advice = output?.advice)
        if (output == null) return
        if (output.changed && output.advice.kind == AdviceKind.PERFECT) perfectCount++
        if (output.shouldSpeak && state.isVoiceOn) voice.say(output.advice.spoken)
    }

    private fun clearAdvice() {
        stabilizer.reset()
        state = state.copy(advice = null)
    }

    // endregion
    // region 操作

    override fun setGoal(goal: ShootingGoal) {
        engine.goal = goal
        state = state.copy(goal = goal)
        clearAdvice()
    }

    override fun toggleVoice() {
        state = state.copy(isVoiceOn = !state.isVoiceOn)
        if (!state.isVoiceOn) voice.stop()
    }

    override fun toggleGrid() {
        state = state.copy(isGridOn = !state.isGridOn)
    }

    override fun toggleFlash() {
        state = state.copy(isFlashOn = !state.isFlashOn)
    }

    override fun toggleRaw() {
        if (state.isCapturing) return
        state = state.copy(isRawOn = !state.isRawOn)
        rebind()
    }

    override fun flipCamera() {
        if (state.isCapturing) return
        state = state.copy(isFront = !state.isFront)
        rebind()
    }

    override fun setZoom(ratio: Float) {
        val zoom = ratio.coerceIn(state.capabilities.minZoom, state.capabilities.maxZoom)
        state = state.copy(zoom = zoom)
        controller.setZoom(zoom)
    }

    override fun focusAt(x: Float, y: Float) = controller.focus(x, y)

    override fun setExposureBias(ev: Double) {
        if (state.isExposureManual) {
            state = state.copy(isExposureManual = false)
            applyManualSettings()
        }
        state = state.copy(exposureBias = ev)
        controller.setExposureBias(ev, state.capabilities)
    }

    override fun setIso(iso: Double) {
        state = state.copy(iso = iso, isExposureManual = true)
        applyManualSettings()
    }

    override fun setShutter(seconds: Double) {
        state = state.copy(shutter = seconds, isExposureManual = true)
        applyManualSettings()
    }

    override fun setFocus(position: Double) {
        state = state.copy(focus = position)
        applyManualSettings()
    }

    override fun setWhiteBalance(value: WhiteBalance) {
        state = state.copy(whiteBalance = value)
        applyManualSettings()
    }

    override fun resetToAuto(parameter: ProParameter) {
        when (parameter) {
            ProParameter.EXPOSURE_BIAS -> setExposureBias(0.0)
            ProParameter.ISO, ProParameter.SHUTTER -> {
                state = state.copy(isExposureManual = false)
                applyManualSettings()
            }
            ProParameter.FOCUS -> {
                state = state.copy(focus = null)
                applyManualSettings()
            }
            ProParameter.WHITE_BALANCE -> setWhiteBalance(WhiteBalance.AUTO)
        }
    }

    private fun applyManualSettings() {
        val exposure = if (state.isExposureManual) ManualExposure(state.iso, state.shutter) else null
        controller.apply(ManualSettings(exposure, state.focus, state.whiteBalance), state.capabilities)
    }

    override fun capture() {
        if (state.isCapturing || !state.isReady) return
        state = state.copy(isCapturing = true)
        voice.stop()
        controller.capture(
            useFlash = state.isFlashOn && state.isFlashAvailable,
            onSaved = {
                state = state.copy(isCapturing = false)
                refreshLatestPhoto()
            },
            onError = { message ->
                state = state.copy(isCapturing = false)
                show(message)
            },
        )
    }

    /** 每次回到 App 都重新查一遍，因为照片可能在相册里被删掉了。 */
    private fun refreshLatestPhoto() {
        viewModelScope.launch {
            val photo = withContext(Dispatchers.IO) { photos.latest() }
            latestPhoto = photo
            state = state.copy(hasPhoto = photo != null, thumbnail = photo?.thumbnail?.asImageBitmap())
        }
    }

    override fun openLatestPhoto() {
        val photo = latestPhoto ?: return
        try {
            getApplication<Application>().startActivity(photos.viewIntent(photo))
        } catch (_: ActivityNotFoundException) {
            show("没有找到能打开照片的应用。照片已经存好，在“${photos.folder}”文件夹里")
        }
    }

    override fun dismissMessage() {
        state = state.copy(message = null)
    }

    private fun show(message: String?) {
        state = state.copy(message = message)
    }

    // endregion
}
