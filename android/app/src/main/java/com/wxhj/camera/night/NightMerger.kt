package com.wxhj.camera.night

import android.graphics.Bitmap
import java.util.stream.IntStream
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 把几张同样的暗光照片合成一张：对齐后取平均，噪点互相抵消，再把暗部提亮。
 *
 * 和第一张差别太大的地方（走动的人、开过的车）只用第一张，避免出现重影。
 * 逐张加进来，不需要同时在内存里放所有照片。
 */
class NightMerger(private val reference: Bitmap) {
    private val width = reference.width
    private val height = reference.height
    private val aligner = FrameAligner(luma(reference))
    private val sums = ShortArray(width * height * 3)
    private var count = 1

    init {
        require(reference.isMutable) { "结果会直接写回第一张照片" }
        inBands { top, rows ->
            val pixels = reference.rows(top, rows)
            var target = top * width * 3
            for (pixel in pixels) {
                sums[target++] = pixel.red.toShort()
                sums[target++] = pixel.green.toShort()
                sums[target++] = pixel.blue.toShort()
            }
        }
    }

    fun add(frame: Bitmap) {
        require(frame.width == width && frame.height == height) { "照片尺寸不一致" }
        val shifts = aligner.align(luma(frame))
        val reach = shifts.largestDy
        inBands { top, rows ->
            val base = reference.rows(top, rows)
            val firstRow = maxOf(0, top - reach)
            val lastRow = minOf(height, top + rows + reach)
            val source = frame.rows(firstRow, lastRow - firstRow)
            var index = 0
            var target = top * width * 3
            for (y in top until top + rows) {
                for (x in 0 until width) {
                    val old = base[index++]
                    val sx = x + shifts.dxAt(x, y).roundToInt()
                    val sy = y + shifts.dyAt(x, y).roundToInt()
                    val new = if (sx in 0 until width && sy in firstRow until lastRow) {
                        source[(sy - firstRow) * width + sx]
                    } else {
                        old
                    }
                    val weight = weight(new.luma - old.luma)
                    sums[target] = (sums[target] + blend(old.red, new.red, weight)).toShort()
                    sums[target + 1] = (sums[target + 1] + blend(old.green, new.green, weight)).toShort()
                    sums[target + 2] = (sums[target + 2] + blend(old.blue, new.blue, weight)).toShort()
                    target += 3
                }
            }
        }
        count++
    }

    /** 写回第一张照片并返回它。 */
    fun finish(): Bitmap {
        val curve = brighteningCurve(averageBrightness(), count * 255)
        inBands { top, rows ->
            var source = top * width * 3
            val pixels = IntArray(rows * width) {
                val red = curve[sums[source++].toInt()]
                val green = curve[sums[source++].toInt()]
                val blue = curve[sums[source++].toInt()]
                (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
            }
            reference.setPixels(pixels, 0, width, 0, top, width, rows)
        }
        return reference
    }

    private fun averageBrightness(): Double {
        var total = 0L
        var samples = 0
        for (index in 0 until width * height step 37) {
            total += sums[index * 3] * 77 + sums[index * 3 + 1] * 150 + sums[index * 3 + 2] * 29
            samples++
        }
        return total / 256.0 / samples / (count * 255)
    }

    private fun luma(bitmap: Bitmap): LumaImage {
        val data = ByteArray(width * height)
        inBands { top, rows ->
            val pixels = bitmap.rows(top, rows)
            for (index in pixels.indices) data[top * width + index] = pixels[index].luma.toByte()
        }
        return LumaImage(width, height, data)
    }

    /** 画面切成横条，用多个核心同时处理。 */
    private fun inBands(work: (top: Int, rows: Int) -> Unit) {
        IntStream.range(0, (height + BAND - 1) / BAND).parallel().forEach { band ->
            val top = band * BAND
            work(top, minOf(BAND, height - top))
        }
    }

    private fun Bitmap.rows(top: Int, rows: Int) =
        IntArray(rows * width).also { getPixels(it, 0, width, 0, top, width, rows) }

    companion object {
        private const val BAND = 64

        /** 亮度差在 SAME 以内当作噪点，超过 MOVED 当作有东西动了，中间平滑过渡。 */
        private const val SAME = 20
        private const val MOVED = 50

        private val Int.red get() = this shr 16 and 0xFF
        private val Int.green get() = this shr 8 and 0xFF
        private val Int.blue get() = this and 0xFF
        private val Int.luma get() = (red * 77 + green * 150 + blue * 29) shr 8

        /** 0 是只用第一张，256 是完全采用新的一张。 */
        private fun weight(difference: Int): Int {
            val distance = if (difference < 0) -difference else difference
            return ((MOVED - distance) * 256 / (MOVED - SAME)).coerceIn(0, 256)
        }

        private fun blend(old: Int, new: Int, weight: Int) = old + (((new - old) * weight) shr 8)

        /** 越暗提得越多，但不会提成白天；亮的地方（路灯）保持不变。 */
        fun brighteningGamma(brightness: Double): Double {
            if (brightness <= 0.001 || brightness >= 0.30) return 1.0
            return ln(minOf(0.30, brightness * 1.8)) / ln(brightness)
        }

        private fun brighteningCurve(brightness: Double, maximum: Int): IntArray {
            val gamma = brighteningGamma(brightness)
            return IntArray(maximum + 1) { ((it.toDouble() / maximum).pow(gamma) * 255).roundToInt() }
        }
    }
}
