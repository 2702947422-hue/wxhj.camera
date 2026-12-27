package com.wxhj.camera.night

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

/** 夜景模式连拍中的一张。 */
class CapturedFrame(val jpeg: ByteArray, val rotationDegrees: Int)

object NightPhoto {
    /** 合成并写成 JPEG 文件。要算几秒，不要在主线程调用。 */
    fun merge(frames: List<CapturedFrame>, output: File) {
        val first = frames.first()
        val result = try {
            mergeAll(frames)
        } catch (_: OutOfMemoryError) {
            // 内存小的手机合成不了，至少把第一张留下来。
            null
        }
        if (result == null) {
            output.writeBytes(first.jpeg)
        } else {
            output.outputStream().use { result.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            result.recycle()
        }
        writeDetails(first, output)
    }

    private fun mergeAll(frames: List<CapturedFrame>): Bitmap {
        val merger = NightMerger(decode(frames.first()))
        for (frame in frames.drop(1)) {
            val bitmap = decode(frame)
            merger.add(bitmap)
            bitmap.recycle()
        }
        return merger.finish()
    }

    private fun decode(frame: CapturedFrame): Bitmap {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(frame.jpeg, 0, frame.jpeg.size, options)
        options.inJustDecodeBounds = false
        options.inMutable = true
        // 晚上超高像素只会带来更多噪点，缩小到 1700 万像素以内。
        options.inSampleSize = 1
        while (options.outWidth.toLong() * options.outHeight / (options.inSampleSize * options.inSampleSize) > MAX_PIXELS) {
            options.inSampleSize *= 2
        }
        return BitmapFactory.decodeByteArray(frame.jpeg, 0, frame.jpeg.size, options)
            ?: throw IOException("照片数据无法读取")
    }

    /** 重新压缩会丢掉拍摄信息，从第一张抄过来，并写上照片的方向。 */
    private fun writeDetails(first: CapturedFrame, output: File) {
        val source = ExifInterface(ByteArrayInputStream(first.jpeg))
        val target = ExifInterface(output)
        for (tag in COPIED_TAGS) source.getAttribute(tag)?.let { target.setAttribute(tag, it) }
        val orientation = when (first.rotationDegrees) {
            90 -> ExifInterface.ORIENTATION_ROTATE_90
            180 -> ExifInterface.ORIENTATION_ROTATE_180
            270 -> ExifInterface.ORIENTATION_ROTATE_270
            else -> ExifInterface.ORIENTATION_NORMAL
        }
        target.setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
        target.saveAttributes()
    }

    private const val MAX_PIXELS = 17_000_000L

    private val COPIED_TAGS = listOf(
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME,
        ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
        ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        ExifInterface.TAG_WHITE_BALANCE,
    )
}
