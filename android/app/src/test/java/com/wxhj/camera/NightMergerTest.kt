package com.wxhj.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import com.wxhj.camera.night.CapturedFrame
import com.wxhj.camera.night.NightMerger
import com.wxhj.camera.night.NightPhoto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** 用电脑生成的夜景检查合成效果：带噪点、手抖、有人走过。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class NightMergerTest {
    private val width = 800
    private val height = 600

    /** 夜晚的楼：暗背景上一格格亮度不同的窗户。 */
    private fun scene(x: Int, y: Int): Int {
        val column = Math.floorDiv(x, 37)
        val row = Math.floorDiv(y, 29)
        val isWindow = Math.floorMod(x, 37) in 8..28 && Math.floorMod(y, 29) in 6..22
        return if (isWindow) 50 + Math.floorMod(column * 71 + row * 113, 9) * 14 else 25
    }

    private fun frame(
        seed: Long,
        dx: Double = 0.0,
        dy: Double = 0.0,
        degrees: Double = 0.0,
        noise: Double = 9.0,
        passerbyAt: Int? = null,
    ): Bitmap {
        val random = Random(seed)
        val c = cos(Math.toRadians(degrees))
        val s = sin(Math.toRadians(degrees))
        val pixels = IntArray(width * height) { index ->
            val x = index % width - width / 2.0
            val y = index / width - height / 2.0
            // 手机移动后，同一个物体出现在 (dx, dy) 之外的位置。
            val sceneX = (c * x + s * y - dx + width / 2.0).roundToInt()
            val sceneY = (-s * x + c * y - dy + height / 2.0).roundToInt()
            val isPasserby = passerbyAt != null && index % width in passerbyAt..passerbyAt + 60 && index / width in 200..500
            val level = if (isPasserby) 230.0 else scene(sceneX, sceneY).toDouble()
            val value = (level + random.nextGaussian() * noise).roundToInt().coerceIn(0, 255)
            Color.rgb(value, value, value)
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }

    /** 和没有噪点的画面平均差多少。提亮曲线用两张完全干净的图合成来抵消。 */
    private fun error(actual: Bitmap, expected: Bitmap): Double {
        var sum = 0L
        var count = 0
        for (y in 20 until height - 20 step 3) {
            for (x in 20 until width - 20 step 3) {
                sum += abs(Color.green(actual.getPixel(x, y)) - Color.green(expected.getPixel(x, y)))
                count++
            }
        }
        return sum.toDouble() / count
    }

    private fun merge(vararg frames: Bitmap) = NightMerger(frames.first()).run {
        frames.drop(1).forEach(::add)
        finish()
    }

    private val clean by lazy { merge(frame(0, noise = 0.0)) }
    private val single by lazy { error(merge(frame(1)), clean) }

    @Test
    fun mergingRemovesNoiseDespiteHandShake() {
        val merged = merge(
            frame(1),
            frame(2, dx = 7.0, dy = -5.0),
            frame(3, dx = -18.0, dy = 11.0),
            frame(4, dx = 30.0, dy = 24.0),
            frame(5, dx = 3.0, dy = 2.0),
        )
        val result = error(merged, clean)
        assertTrue("一张 $single，合成后 $result", result < single * 0.65)
    }

    @Test
    fun slightRotationDoesNotBlur() {
        val merged = merge(frame(1), frame(2, dx = 4.0, degrees = 0.6), frame(3, dy = -6.0, degrees = -0.5))
        val result = error(merged, clean)
        assertTrue("一张 $single，合成后 $result", result < single * 0.85)
    }

    @Test
    fun passerbyLeavesNoGhost() {
        val merged = merge(frame(1), frame(2, passerbyAt = 300), frame(3, passerbyAt = 420), frame(4), frame(5))
        val result = error(merged, clean)
        assertTrue("一张 $single，合成后 $result", result < single * 0.75)
    }

    @Test
    fun brightensDarkScenesOnly() {
        assertTrue(NightMerger.brighteningGamma(0.1) in 0.6..0.9)
        assertEquals(1.0, NightMerger.brighteningGamma(0.4), 0.0)
        assertEquals(1.0, NightMerger.brighteningGamma(0.0), 0.0)
    }

    @Test
    fun savedPhotoKeepsItsOrientation() {
        val frames = (1L..3L).map { seed ->
            val jpeg = ByteArrayOutputStream()
            frame(seed).compress(Bitmap.CompressFormat.JPEG, 95, jpeg)
            CapturedFrame(jpeg.toByteArray(), rotationDegrees = 90)
        }
        val file = File.createTempFile("night", ".jpg")
        try {
            NightPhoto.merge(frames, file)
            val orientation = ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0)
            assertEquals(ExifInterface.ORIENTATION_ROTATE_90, orientation)
            assertEquals(width, BitmapFactory.decodeFile(file.path).width)
        } finally {
            file.delete()
        }
    }
}
