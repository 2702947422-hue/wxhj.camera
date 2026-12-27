package com.wxhj.camera.camera

import android.content.ContentValues
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.wxhj.camera.night.CapturedFrame
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt
import kotlin.math.roundToLong

class CameraUnavailableException(message: String) : Exception(message)

class CaptureFailedException(message: String) : Exception(message)

/** 管理相机、手动参数和拍照。所有方法都在主线程调用。 */
@OptIn(ExperimentalCamera2Interop::class)
class CameraController(
    private val context: Context,
    private val analyzer: ImageAnalysis.Analyzer,
    private val analysisExecutor: Executor,
    private val photos: PhotoStore,
    /** 自动曝光时系统实际使用的 ISO 和快门（秒）。 */
    private val onExposure: (iso: Double, shutter: Double) -> Unit,
) {
    private val mainExecutor = ContextCompat.getMainExecutor(context)
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var previewView: PreviewView? = null
    private var rotation = 0

    suspend fun bind(
        owner: LifecycleOwner,
        view: PreviewView,
        isFront: Boolean,
        wantsRaw: Boolean,
        /** 连拍时优先速度，否则优先画质。 */
        isRapid: Boolean,
    ): CameraCapabilities {
        val provider = provider ?: ProcessCameraProvider.awaitInstance(context).also { provider = it }
        val selector = if (isFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        if (!provider.hasCamera(selector)) throw CameraUnavailableException("没有找到可用的摄像头")

        val fourByThree = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
        val preview = Preview.Builder()
            .setResolutionSelector(fourByThree.build())
            .also { Camera2Interop.Extender(it).setSessionCaptureCallback(ExposureReader()) }
            .build()
            .also { it.surfaceProvider = view.surfaceProvider }
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                fourByThree
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(640, 480),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        ),
                    )
                    .build(),
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setTargetRotation(rotation)
            .build()
            .also { it.setAnalyzer(analysisExecutor, analyzer) }

        val formats = ImageCapture.getImageCaptureCapabilities(provider.getCameraInfo(selector)).supportedOutputFormats
        val attempts = buildList {
            if (wantsRaw) {
                // 有的手机不能同时输出 RAW 和 JPEG，就只拍 RAW。
                add(ImageCapture.OUTPUT_FORMAT_RAW_JPEG)
                add(ImageCapture.OUTPUT_FORMAT_RAW)
            }
            add(ImageCapture.OUTPUT_FORMAT_JPEG)
        }.filter { it == ImageCapture.OUTPUT_FORMAT_JPEG || it in formats }

        var failure: Exception? = null
        for (format in attempts) {
            val capture = ImageCapture.Builder()
                .setCaptureMode(
                    if (isRapid) {
                        ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
                    } else {
                        ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
                    },
                )
                .setOutputFormat(format)
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .build(),
                )
                .setTargetRotation(rotation)
                .build()
            provider.unbindAll()
            try {
                val bound = provider.bindToLifecycle(owner, selector, preview, analysis, capture)
                camera = bound
                imageCapture = capture
                imageAnalysis = analysis
                previewView = view
                return capabilities(bound.cameraInfo, ImageCapture.OUTPUT_FORMAT_RAW in formats)
            } catch (e: IllegalArgumentException) {
                failure = e
            }
        }
        throw CameraUnavailableException("相机启动失败：${failure?.message}")
    }

    fun release() {
        provider?.unbindAll()
        camera = null
        imageCapture = null
        imageAnalysis = null
        previewView = null
    }

    /** @param value Surface.ROTATION_* */
    fun setRotation(value: Int) {
        rotation = value
        imageCapture?.targetRotation = value
        imageAnalysis?.targetRotation = value
    }

    private fun capabilities(info: CameraInfo, supportsRaw: Boolean): CameraCapabilities {
        val camera2 = Camera2CameraInfo.from(info)
        fun <T> read(key: CameraCharacteristics.Key<T>): T? = camera2.getCameraCharacteristic(key)

        val features = read(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
        val hasManualSensor =
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in features
        val iso = read(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE).takeIf { hasManualSensor }
        val exposure = read(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE).takeIf { hasManualSensor }
        val awbModes = read(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES) ?: intArrayOf()
        val afModes = read(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
        val canLockFocus = CameraMetadata.CONTROL_AF_MODE_OFF in afModes && hasManualSensor
        val sensorSize = read(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val focalLength = read(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()

        val ev = info.exposureState
        val step = if (ev.isExposureCompensationSupported) ev.exposureCompensationStep.toDouble() else 0.0
        val zoom = info.zoomState.value
        val defaults = CameraCapabilities()
        return CameraCapabilities(
            isoRange = iso?.let { it.lower.toDouble()..it.upper.toDouble() },
            // 超过 1 秒必须上三脚架，取景也会卡住，所以最长给到 1 秒。
            shutterRange = exposure?.let { it.lower / NANOS..minOf(it.upper / NANOS, 1.0) },
            evRange = ev.exposureCompensationRange.lower * step..ev.exposureCompensationRange.upper * step,
            evStep = step,
            nearestFocus = if (canLockFocus) {
                read(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
            } else {
                0f
            },
            whiteBalances = WhiteBalance.entries.filter { it == WhiteBalance.AUTO || it.mode in awbModes },
            supportsRaw = supportsRaw,
            supportsFlash = info.hasFlashUnit(),
            minZoom = zoom?.minZoomRatio ?: 1f,
            maxZoom = zoom?.maxZoomRatio ?: 1f,
            tanHalfLongSide = if (sensorSize != null && focalLength != null && focalLength > 0) {
                sensorSize.width / (2.0 * focalLength)
            } else {
                defaults.tanHalfLongSide
            },
        )
    }

    // region 参数

    fun apply(settings: ManualSettings, capabilities: CameraCapabilities) {
        val control = camera?.cameraControl ?: return
        val options = CaptureRequestOptions.Builder()
        settings.exposure?.let {
            options.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            options.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, it.iso.roundToInt())
            options.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, (it.shutter * NANOS).roundToLong())
        }
        settings.focus?.let {
            options.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            options.setCaptureRequestOption(
                CaptureRequest.LENS_FOCUS_DISTANCE,
                (it * capabilities.nearestFocus).toFloat(),
            )
        }
        if (settings.whiteBalance != WhiteBalance.AUTO) {
            options.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, settings.whiteBalance.mode)
        }
        Camera2CameraControl.from(control).captureRequestOptions = options.build()
    }

    fun setExposureBias(ev: Double, capabilities: CameraCapabilities) {
        if (capabilities.evStep <= 0) return
        camera?.cameraControl?.setExposureCompensationIndex((ev / capabilities.evStep).roundToInt())
    }

    fun setZoom(ratio: Float) {
        camera?.cameraControl?.setZoomRatio(ratio)
    }

    /** 点按对焦和测光，几秒后自动恢复。坐标是取景画面内的像素。 */
    fun focus(x: Float, y: Float) {
        val point = previewView?.meteringPointFactory?.createPoint(x, y) ?: return
        camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(point).build())
    }

    /** 读出每帧实际的 ISO 和快门，每秒最多 5 次。 */
    private inner class ExposureReader : CameraCaptureSession.CaptureCallback() {
        private var lastReport = 0L

        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult,
        ) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastReport < 200) return
            val iso = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: return
            val shutter = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: return
            lastReport = now
            mainExecutor.execute { onExposure(iso.toDouble(), shutter / NANOS) }
        }
    }

    // endregion
    // region 拍照

    /** 拍一张，存进系统相册。存好才返回。 */
    suspend fun takePhoto(useFlash: Boolean) {
        val capture = readyCapture()
        capture.flashMode = if (useFlash) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF

        val name = photos.newName()
        val jpeg = outputOptions(name, "image/jpeg")
        val raw = outputOptions(name, PhotoStore.RAW_MIME_TYPE)
        val format = capture.outputFormat
        suspendCancellableCoroutine { continuation ->
            val callback = SaveCallback(
                expectedFiles = if (format == ImageCapture.OUTPUT_FORMAT_RAW_JPEG) 2 else 1,
                onSaved = { continuation.resume(Unit) },
                onError = { continuation.resumeWithException(CaptureFailedException(it)) },
            )
            when (format) {
                ImageCapture.OUTPUT_FORMAT_RAW_JPEG -> capture.takePicture(raw, jpeg, mainExecutor, callback)
                ImageCapture.OUTPUT_FORMAT_RAW -> capture.takePicture(raw, mainExecutor, callback)
                else -> capture.takePicture(jpeg, mainExecutor, callback)
            }
        }
    }

    /** 拍一张，只放在内存里，用来合成夜景。 */
    suspend fun takeFrame(): CapturedFrame {
        val capture = readyCapture()
        capture.flashMode = ImageCapture.FLASH_MODE_OFF
        return suspendCancellableCoroutine { continuation ->
            capture.takePicture(
                mainExecutor,
                object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val frame = image.use {
                            val buffer = it.planes[0].buffer
                            CapturedFrame(ByteArray(buffer.remaining()).also(buffer::get), it.imageInfo.rotationDegrees)
                        }
                        continuation.resume(frame)
                    }

                    override fun onError(exception: ImageCaptureException) {
                        continuation.resumeWithException(CaptureFailedException("没有拍成功：${exception.message}"))
                    }
                },
            )
        }
    }

    private fun readyCapture() = imageCapture ?: throw CaptureFailedException("相机还没准备好，请稍等一下")

    private fun outputOptions(name: String, mimeType: String): ImageCapture.OutputFileOptions {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, photos.folder)
        }
        return ImageCapture.OutputFileOptions.Builder(
            context.contentResolver,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            values,
        ).build()
    }

    /** RAW + JPEG 时系统会回调两次，两张都存好才算拍完。 */
    private class SaveCallback(
        private val expectedFiles: Int,
        private val onSaved: () -> Unit,
        private val onError: (String) -> Unit,
    ) : ImageCapture.OnImageSavedCallback {
        private var savedFiles = 0
        private var isFinished = false

        override fun onImageSaved(results: ImageCapture.OutputFileResults) {
            savedFiles++
            if (savedFiles >= expectedFiles && !isFinished) {
                isFinished = true
                onSaved()
            }
        }

        override fun onError(exception: ImageCaptureException) {
            if (isFinished) return
            isFinished = true
            onError("照片没有保存成功：${exception.message}")
        }
    }

    // endregion

    private companion object {
        const val NANOS = 1e9
    }
}
