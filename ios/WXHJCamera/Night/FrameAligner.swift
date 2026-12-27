import Foundation

/// 只有亮度的图片，每个像素一个字节。
struct LumaImage {
    let width: Int
    let height: Int
    let data: [UInt8]

    /// 长宽各缩小一半。
    func half() -> LumaImage {
        let halfWidth = width / 2
        let halfHeight = height / 2
        let rowLength = width
        let result = data.withUnsafeBufferPointer { source in
            [UInt8](unsafeUninitializedCapacity: halfWidth * halfHeight) { target, count in
                for y in 0..<halfHeight {
                    let upper = 2 * y * rowLength
                    let lower = upper + rowLength
                    for x in 0..<halfWidth {
                        let top = Int(source[upper + 2 * x]) + Int(source[upper + 2 * x + 1])
                        let bottom = Int(source[lower + 2 * x]) + Int(source[lower + 2 * x + 1])
                        target[y * halfWidth + x] = UInt8((top + bottom + 2) / 4)
                    }
                }
                count = halfWidth * halfHeight
            }
        }
        return LumaImage(width: halfWidth, height: halfHeight, data: result)
    }
}

/// 一张照片相对第一张偏移了多少。
///
/// 画面分成很多小格，每格有自己的偏移，中间平滑过渡，所以手机稍微转了一点也能对齐。
/// 第一张的 (x, y) 对应这一张的 (x + dx, y + dy)。
struct ShiftField {
    static let columns = 8
    static let rows = 8

    let width: Int
    let height: Int
    let dx: [Float]
    let dy: [Float]

    func shift(x: Int, y: Int) -> (dx: Int, dy: Int) {
        let columns = ShiftField.columns
        let rows = ShiftField.rows
        let tileWidth = Float(width) / Float(columns)
        let tileHeight = Float(height) / Float(rows)
        let column: Float = min(max((Float(x) + 0.5) / tileWidth - 0.5, 0), Float(columns - 1))
        let row: Float = min(max((Float(y) + 0.5) / tileHeight - 0.5, 0), Float(rows - 1))
        let c = min(Int(column), columns - 2)
        let r = min(Int(row), rows - 2)
        let fx = column - Float(c)
        let fy = row - Float(r)
        let index = r * columns + c

        func sample(_ values: [Float]) -> Int {
            let below = index + columns
            let top: Float = values[index] + (values[index + 1] - values[index]) * fx
            let bottom: Float = values[below] + (values[below + 1] - values[below]) * fx
            let value: Float = top + (bottom - top) * fy
            return Int(value.rounded())
        }
        return (sample(dx), sample(dy))
    }
}

/// 找出后面几张照片相对第一张的偏移。先在缩小的图上找大概位置，再逐级放大精修。
/// 和安卓版的 FrameAligner 是同一套算法。
struct FrameAligner {
    private struct Shift {
        var dx: Int
        var dy: Int
        var doubled: Shift { Shift(dx: dx * 2, dy: dy * 2) }
    }

    private struct Area {
        let left: Int
        let top: Int
        let right: Int
        let bottom: Int
    }

    private static let levelCount = 6
    private static let tileLevel = 2

    private let levels: [LumaImage]

    init(reference: LumaImage) {
        levels = FrameAligner.pyramid(reference)
    }

    func align(_ frame: LumaImage) -> ShiftField {
        let frames = FrameAligner.pyramid(frame)
        let top = levels.count - 1

        // 整张画面的偏移。
        var shift = search(level: top, frames, whole(top), from: Shift(dx: 0, dy: 0), radius: 6)
        var level = top
        while level > min(FrameAligner.tileLevel, top) {
            level -= 1
            shift = search(level: level, frames, whole(level), from: shift.doubled, radius: 2)
        }

        // 每个小格各自精修。
        var dx: [Float] = []
        var dy: [Float] = []
        for index in 0..<(ShiftField.columns * ShiftField.rows) {
            var best = search(level: level, frames, tile(level, index), from: shift, radius: 3)
            for finer in stride(from: level - 1, through: 0, by: -1) {
                best = search(level: finer, frames, tile(finer, index), from: best.doubled, radius: 1)
            }
            dx.append(Float(best.dx))
            dy.append(Float(best.dy))
        }
        return ShiftField(width: levels[0].width, height: levels[0].height, dx: dx, dy: dy)
    }

    private static func pyramid(_ image: LumaImage) -> [LumaImage] {
        var result = [image]
        while result.count < levelCount, let last = result.last, min(last.width, last.height) >= 96 {
            result.append(last.half())
        }
        return result
    }

    private func whole(_ level: Int) -> Area {
        Area(left: 0, top: 0, right: levels[level].width, bottom: levels[level].height)
    }

    private func tile(_ level: Int, _ index: Int) -> Area {
        let column = index % ShiftField.columns
        let row = index / ShiftField.columns
        let image = levels[level]
        return Area(
            left: image.width * column / ShiftField.columns,
            top: image.height * row / ShiftField.rows,
            right: image.width * (column + 1) / ShiftField.columns,
            bottom: image.height * (row + 1) / ShiftField.rows
        )
    }

    private func search(level: Int, _ frames: [LumaImage], _ area: Area, from start: Shift, radius: Int) -> Shift {
        let reference = levels[level]
        let frame = frames[level]
        // 抽样比较，每块最多约 100 x 100 个点。
        let step = max(1, min(area.right - area.left, area.bottom - area.top) / 100)
        var best = start
        // 纯黑的天空挪到哪里都差不多，这时保持原来的偏移，不被噪点带偏。
        var bestValue = difference(reference, frame, area, start, step) * 0.97
        for dy in -radius...radius {
            for dx in -radius...radius where dx != 0 || dy != 0 {
                let candidate = Shift(dx: start.dx + dx, dy: start.dy + dy)
                let value = difference(reference, frame, area, candidate, step)
                if value < bestValue {
                    bestValue = value
                    best = candidate
                }
            }
        }
        return best
    }

    /// 重叠部分每个像素的平均亮度差。
    private func difference(
        _ reference: LumaImage,
        _ frame: LumaImage,
        _ area: Area,
        _ shift: Shift,
        _ step: Int
    ) -> Double {
        let left = max(area.left, -shift.dx)
        let right = min(area.right, frame.width - shift.dx)
        let top = max(area.top, -shift.dy)
        let bottom = min(area.bottom, frame.height - shift.dy)
        if (right - left) * 2 < area.right - area.left || (bottom - top) * 2 < area.bottom - area.top {
            return .greatestFiniteMagnitude
        }
        return reference.data.withUnsafeBufferPointer { a in
            frame.data.withUnsafeBufferPointer { b in
                var sum = 0
                var count = 0
                var y = top
                while y < bottom {
                    let rowA = y * reference.width
                    let rowB = (y + shift.dy) * frame.width + shift.dx
                    var x = left
                    while x < right {
                        sum += abs(Int(a[rowA + x]) - Int(b[rowB + x]))
                        count += 1
                        x += step
                    }
                    y += step
                }
                return Double(sum) / Double(max(count, 1))
            }
        }
    }
}
