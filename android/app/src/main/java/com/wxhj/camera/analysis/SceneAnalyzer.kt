package com.wxhj.camera.analysis

import android.graphics.Rect
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.objects.DetectedObject
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import com.wxhj.camera.composition.LightReading
import com.wxhj.camera.composition.NormRect
import com.wxhj.camera.composition.PersonObservation
import java.util.concurrent.Executor

data class FrameFindings(
    val people: List<PersonObservation>,
    val salient: NormRect?,
    val light: LightReading,
    val isLandscape: Boolean,
)

/** 用 ML Kit 在手机本地识别人脸、人体姿态和主体，画面不上传。 */
class SceneAnalyzer(
    private val executor: Executor,
    private val onFindings: (FrameFindings) -> Unit,
) : ImageAnalysis.Analyzer {

    @Volatile
    var isFrontCamera = false

    private var lastRun = 0L
    private val faces = FaceDetection.getClient(
        FaceDetectorOptions.Builder().setMinFaceSize(0.05f).build(),
    )
    private val poses = PoseDetection.getClient(
        PoseDetectorOptions.Builder().setDetectorMode(PoseDetectorOptions.STREAM_MODE).build(),
    )
    private val objects = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder().setDetectorMode(ObjectDetectorOptions.STREAM_MODE).build(),
    )

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(image: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        val media = image.image
        // 每秒约 5 次，语音提示够用，也不会让手机太烫。
        if (media == null || now - lastRun < INTERVAL_MS) {
            image.close()
            return
        }
        lastRun = now

        val rotation = image.imageInfo.rotationDegrees
        val input = InputImage.fromMediaImage(media, rotation)
        val frame = Frame(image, rotation, isFrontCamera)

        val faceTask = faces.process(input)
        val poseTask = poses.process(input)
        // 某一项识别失败就当没看到，下一帧会重试。
        Tasks.whenAllComplete(faceTask, poseTask)
            .continueWithTask(executor) {
                val faceBoxes = faceTask.valueOrNull().orEmpty().map { face: Face -> frame.normalize(face.boundingBox) }
                val people = PeopleBuilder.build(poseTask.valueOrNull()?.let(frame::toBodyPose), faceBoxes)
                if (people.isEmpty()) {
                    objects.process(input).continueWith(executor) { task ->
                        val boxes = task.valueOrNull().orEmpty().map { found: DetectedObject -> frame.normalize(found.boundingBox) }
                        frame.findings(people, boxes.maxByOrNull { it.area }, null)
                    }
                } else {
                    Tasks.forResult(frame.findings(people, null, faceBoxes.maxByOrNull { it.area }))
                }
            }
            .addOnCompleteListener(executor) { task ->
                image.close()
                task.valueOrNull()?.let(onFindings)
            }
    }

    fun close() {
        faces.close()
        poses.close()
        objects.close()
    }

    private fun <T> Task<T>.valueOrNull(): T? = if (isSuccessful) result else null

    /** 一帧画面，以及从像素坐标到 0..1 坐标的换算。 */
    private class Frame(private val image: ImageProxy, rotation: Int, private val isMirrored: Boolean) {
        private val isTurned = rotation % 180 != 0
        private val width = (if (isTurned) image.height else image.width).toDouble()
        private val height = (if (isTurned) image.width else image.height).toDouble()
        private val mapper = UprightMapper(rotation, isMirrored)

        fun normalize(rect: Rect): NormRect {
            val left = rect.left / width
            val right = rect.right / width
            // 自拍预览是镜像的，左右要跟着翻过来，提示才对得上。
            return NormRect(
                left = if (isMirrored) 1 - right else left,
                top = rect.top / height,
                right = if (isMirrored) 1 - left else right,
                bottom = rect.bottom / height,
            )
        }

        fun toBodyPose(pose: Pose): BodyPose? {
            fun point(type: Int): NormPoint? {
                val landmark = pose.getPoseLandmark(type) ?: return null
                if (landmark.inFrameLikelihood < 0.6f) return null
                val x = landmark.position.x / width
                val y = landmark.position.y / height
                if (x !in 0.0..1.0 || y !in 0.0..1.0) return null
                return NormPoint(if (isMirrored) 1 - x else x, y)
            }

            val points = pose.allPoseLandmarks.mapNotNull { point(it.landmarkType) }
            if (points.size < 6) return null
            val left = point(PoseLandmark.LEFT_SHOULDER)
            val right = point(PoseLandmark.RIGHT_SHOULDER)
            return BodyPose(
                points = points,
                nose = point(PoseLandmark.NOSE),
                shoulders = if (left != null && right != null) {
                    NormPoint((left.x + right.x) / 2, (left.y + right.y) / 2)
                } else {
                    null
                },
                lowestFoot = FEET.mapNotNull { point(it)?.y }.maxOrNull(),
            )
        }

        fun findings(people: List<PersonObservation>, salient: NormRect?, face: NormRect?): FrameFindings {
            val luma = image.planes[0]
            return FrameFindings(
                people = people,
                salient = salient,
                light = LightMeter.read(
                    luma.buffer, image.width, image.height, luma.rowStride, luma.pixelStride, face, mapper,
                ),
                isLandscape = width > height,
            )
        }
    }

    private companion object {
        const val INTERVAL_MS = 200L
        val FEET = listOf(
            PoseLandmark.LEFT_ANKLE, PoseLandmark.RIGHT_ANKLE,
            PoseLandmark.LEFT_HEEL, PoseLandmark.RIGHT_HEEL,
            PoseLandmark.LEFT_FOOT_INDEX, PoseLandmark.RIGHT_FOOT_INDEX,
        )
    }
}
