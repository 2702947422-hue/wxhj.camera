package com.wxhj.camera.night

import kotlin.math.abs

/** 只有亮度的图片，每个像素一个字节。 */
class LumaImage(val width: Int, val height: Int, val data: ByteArray) {
    operator fun get(x: Int, y: Int) = data[y * width + x].toInt() and 0xFF

    /** 长宽各缩小一半。 */
    fun half(): LumaImage {
        val w = width / 2
        val h = height / 2
        val result = ByteArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val sum = this[2 * x, 2 * y] + this[2 * x + 1, 2 * y] + this[2 * x, 2 * y + 1] + this[2 * x + 1, 2 * y + 1]
                result[y * w + x] = ((sum + 2) / 4).toByte()
            }
        }
        return LumaImage(w, h, result)
    }
}

/**
 * 一张照片相对第一张偏移了多少。
 *
 * 画面分成很多小格，每格有自己的偏移，中间平滑过渡，所以手机稍微转了一点也能对齐。
 * 第一张的 (x, y) 对应这一张的 (x + dx, y + dy)。
 */
class ShiftField(private val width: Int, private val height: Int, private val dx: FloatArray, private val dy: FloatArray) {
    fun dxAt(x: Int, y: Int) = sample(dx, x, y)
    fun dyAt(x: Int, y: Int) = sample(dy, x, y)

    val largestDy: Int get() = dy.maxOf { abs(it) }.toInt() + 1

    private fun sample(values: FloatArray, x: Int, y: Int): Float {
        val column = ((x + 0.5f) * COLUMNS / width - 0.5f).coerceIn(0f, COLUMNS - 1f)
        val row = ((y + 0.5f) * ROWS / height - 0.5f).coerceIn(0f, ROWS - 1f)
        val c = minOf(column.toInt(), COLUMNS - 2)
        val r = minOf(row.toInt(), ROWS - 2)
        val fx = column - c
        val fy = row - r
        val top = values[r * COLUMNS + c] * (1 - fx) + values[r * COLUMNS + c + 1] * fx
        val bottom = values[(r + 1) * COLUMNS + c] * (1 - fx) + values[(r + 1) * COLUMNS + c + 1] * fx
        return top * (1 - fy) + bottom * fy
    }

    companion object {
        const val COLUMNS = 8
        const val ROWS = 8
    }
}

/** 找出后面几张照片相对第一张的偏移。先在缩小的图上找大概位置，再逐级放大精修。 */
class FrameAligner(reference: LumaImage) {
    private val levels = pyramid(reference)

    fun align(frame: LumaImage): ShiftField {
        val frames = pyramid(frame)
        val top = levels.lastIndex

        // 整张画面的偏移。
        var shift = search(levels[top], frames[top], whole(top), Shift(0, 0), radius = 6)
        var level = top
        while (level > minOf(TILE_LEVEL, top)) {
            level--
            shift = search(levels[level], frames[level], whole(level), Shift(shift.dx * 2, shift.dy * 2), radius = 2)
        }

        // 每个小格各自精修。
        val count = ShiftField.COLUMNS * ShiftField.ROWS
        val dx = FloatArray(count)
        val dy = FloatArray(count)
        for (index in 0 until count) {
            var tile = search(levels[level], frames[level], tile(level, index), shift, radius = 3)
            for (finer in level - 1 downTo 0) {
                tile = search(levels[finer], frames[finer], tile(finer, index), Shift(tile.dx * 2, tile.dy * 2), radius = 1)
            }
            dx[index] = tile.dx.toFloat()
            dy[index] = tile.dy.toFloat()
        }
        return ShiftField(levels[0].width, levels[0].height, dx, dy)
    }

    private data class Shift(val dx: Int, val dy: Int)
    private class Area(val left: Int, val top: Int, val right: Int, val bottom: Int)

    private fun whole(level: Int) = Area(0, 0, levels[level].width, levels[level].height)

    private fun tile(level: Int, index: Int): Area {
        val column = index % ShiftField.COLUMNS
        val row = index / ShiftField.COLUMNS
        val image = levels[level]
        return Area(
            image.width * column / ShiftField.COLUMNS,
            image.height * row / ShiftField.ROWS,
            image.width * (column + 1) / ShiftField.COLUMNS,
            image.height * (row + 1) / ShiftField.ROWS,
        )
    }

    private fun search(reference: LumaImage, frame: LumaImage, area: Area, start: Shift, radius: Int): Shift {
        // 抽样比较，每块最多约 100 x 100 个点。
        val step = maxOf(1, minOf(area.right - area.left, area.bottom - area.top) / 100)
        val initial = difference(reference, frame, area, start, step)
        var best = start
        // 纯黑的天空挪到哪里都差不多，这时保持原来的偏移，不被噪点带偏。
        var bestValue = initial * 0.97f
        for (dy in -radius..radius) {
            for (dx in -radius..radius) {
                if (dx == 0 && dy == 0) continue
                val candidate = Shift(start.dx + dx, start.dy + dy)
                val value = difference(reference, frame, area, candidate, step)
                if (value < bestValue) {
                    bestValue = value
                    best = candidate
                }
            }
        }
        return best
    }

    /** 重叠部分每个像素的平均亮度差。 */
    private fun difference(reference: LumaImage, frame: LumaImage, area: Area, shift: Shift, step: Int): Float {
        val left = maxOf(area.left, -shift.dx)
        val right = minOf(area.right, frame.width - shift.dx)
        val top = maxOf(area.top, -shift.dy)
        val bottom = minOf(area.bottom, frame.height - shift.dy)
        if ((right - left) * 2 < area.right - area.left || (bottom - top) * 2 < area.bottom - area.top) {
            return Float.MAX_VALUE
        }
        var sum = 0L
        var count = 0
        for (y in top until bottom step step) {
            for (x in left until right step step) {
                sum += abs(reference[x, y] - frame[x + shift.dx, y + shift.dy])
                count++
            }
        }
        return sum.toFloat() / count
    }

    private companion object {
        const val LEVELS = 6
        const val TILE_LEVEL = 2

        fun pyramid(image: LumaImage): List<LumaImage> = buildList {
            add(image)
            while (size < LEVELS && minOf(last().width, last().height) >= 96) add(last().half())
        }
    }
}
