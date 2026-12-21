package com.wxhj.camera.analysis

import com.wxhj.camera.composition.LightReading
import com.wxhj.camera.composition.NormRect
import java.nio.ByteBuffer

/** 传感器画面（没转正）和用户看到的画面之间的坐标换算。 */
class UprightMapper(private val rotationDegrees: Int, private val isMirrored: Boolean) {
    fun toUpright(u: Double, v: Double): NormPoint {
        val point = when (rotationDegrees) {
            90 -> NormPoint(1 - v, u)
            180 -> NormPoint(1 - u, 1 - v)
            270 -> NormPoint(v, 1 - u)
            else -> NormPoint(u, v)
        }
        return if (isMirrored) point.copy(x = 1 - point.x) else point
    }
}

object LightMeter {
    private const val BIN_COUNT = 64

    /** 抽样读取亮度平面，不需要逐个像素算。 */
    fun read(
        luma: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int,
        face: NormRect?,
        mapper: UprightMapper,
    ): LightReading {
        val step = maxOf(1, minOf(width, height) / 120)
        val counts = IntArray(BIN_COUNT)
        var total = 0
        var sum = 0L
        var clipped = 0
        var faceTotal = 0
        var faceSum = 0L

        for (row in 0 until height step step) {
            for (column in 0 until width step step) {
                val value = luma.get(row * rowStride + column * pixelStride).toInt() and 0xFF
                counts[value * BIN_COUNT / 256]++
                total++
                sum += value
                if (value >= 250) clipped++
                if (face != null) {
                    val point = mapper.toUpright(column.toDouble() / width, row.toDouble() / height)
                    if (face.contains(point.x, point.y)) {
                        faceTotal++
                        faceSum += value
                    }
                }
            }
        }

        val peak = maxOf(counts.max(), 1).toFloat()
        return LightReading(
            mean = sum.toDouble() / total / 255,
            highlightClip = clipped.toDouble() / total,
            faceMean = if (faceTotal > 0) faceSum.toDouble() / faceTotal / 255 else null,
            histogram = counts.map { it / peak },
        )
    }
}
