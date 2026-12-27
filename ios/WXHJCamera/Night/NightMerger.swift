import Foundation

/// 解码后的照片，每个像素 4 个字节：红、绿、蓝、空。
struct PixelImage {
    let width: Int
    let height: Int
    var bytes: [UInt8]

    func luma() -> LumaImage {
        let total = width * height
        let data = bytes.withUnsafeBufferPointer { source in
            [UInt8](unsafeUninitializedCapacity: total) { target, count in
                for index in 0..<total {
                    target[index] = UInt8(brightness(source, index * 4))
                }
                count = total
            }
        }
        return LumaImage(width: width, height: height, data: data)
    }
}

@inline(__always)
private func brightness(_ pixels: UnsafeBufferPointer<UInt8>, _ offset: Int) -> Int {
    let red = Int(pixels[offset]) * 77
    let green = Int(pixels[offset + 1]) * 150
    let blue = Int(pixels[offset + 2]) * 29
    return (red + green + blue) >> 8
}

/// 把几张同样的暗光照片合成一张：对齐后取平均，噪点互相抵消，再把暗部提亮。
///
/// 和第一张差别太大的地方（走动的人、开过的车）只用第一张，避免出现重影。
/// 逐张加进来，不需要同时在内存里放所有照片。和安卓版的 NightMerger 是同一套算法。
final class NightMerger {
    /// 亮度差在 same 以内当作噪点，超过 moved 当作有东西动了，中间平滑过渡。
    private static let same = 20
    private static let moved = 50
    private static let bandHeight = 64

    private let reference: PixelImage
    private let aligner: FrameAligner
    private var sums: [UInt16]
    private var count = 1

    init(reference: PixelImage) {
        self.reference = reference
        aligner = FrameAligner(reference: reference.luma())
        let total = reference.width * reference.height
        sums = reference.bytes.withUnsafeBufferPointer { source in
            [UInt16](unsafeUninitializedCapacity: total * 3) { target, count in
                for index in 0..<total {
                    target[index * 3] = UInt16(source[index * 4])
                    target[index * 3 + 1] = UInt16(source[index * 4 + 1])
                    target[index * 3 + 2] = UInt16(source[index * 4 + 2])
                }
                count = total * 3
            }
        }
    }

    /// 尺寸和第一张不一样的照片会被忽略。
    func add(_ frame: PixelImage) {
        let width = reference.width
        let height = reference.height
        guard frame.width == width, frame.height == height else { return }
        let shifts = aligner.align(frame.luma())

        reference.bytes.withUnsafeBufferPointer { base in
            frame.bytes.withUnsafeBufferPointer { source in
                sums.withUnsafeMutableBufferPointer { buffer in
                    let target = buffer
                    NightMerger.inBands(height) { rows in
                        for y in rows {
                            for x in 0..<width {
                                let index = y * width + x
                                let old = index * 4
                                let shift = shifts.shift(x: x, y: y)
                                let sx = x + shift.dx
                                let sy = y + shift.dy
                                let isInside = sx >= 0 && sx < width && sy >= 0 && sy < height
                                let new = isInside ? (sy * width + sx) * 4 : -1
                                let weight = isInside
                                    ? NightMerger.weight(brightness(source, new) - brightness(base, old))
                                    : 0
                                for channel in 0..<3 {
                                    let before = Int(base[old + channel])
                                    var value = before
                                    if weight > 0 {
                                        value += ((Int(source[new + channel]) - before) * weight) >> 8
                                    }
                                    target[index * 3 + channel] += UInt16(value)
                                }
                            }
                        }
                    }
                }
            }
        }
        count += 1
    }

    func finish() -> PixelImage {
        let width = reference.width
        let height = reference.height
        let curve = NightMerger.brighteningCurve(averageBrightness(), maximum: count * 255)
        var result = reference
        sums.withUnsafeBufferPointer { source in
            result.bytes.withUnsafeMutableBufferPointer { buffer in
                let target = buffer
                NightMerger.inBands(height) { rows in
                    for index in (rows.lowerBound * width)..<(rows.upperBound * width) {
                        for channel in 0..<3 {
                            target[index * 4 + channel] = curve[Int(source[index * 3 + channel])]
                        }
                    }
                }
            }
        }
        return result
    }

    private func averageBrightness() -> Double {
        var total = 0
        var samples = 0
        for index in stride(from: 0, to: reference.width * reference.height, by: 37) {
            total += Int(sums[index * 3]) * 77
            total += Int(sums[index * 3 + 1]) * 150
            total += Int(sums[index * 3 + 2]) * 29
            samples += 1
        }
        let whitest = 256 * max(samples, 1) * count * 255
        return Double(total) / Double(whitest)
    }

    /// 画面切成横条，用多个核心同时处理。
    private static func inBands(_ height: Int, _ work: (Range<Int>) -> Void) {
        DispatchQueue.concurrentPerform(iterations: (height + bandHeight - 1) / bandHeight) { band in
            let top = band * bandHeight
            work(top..<min(top + bandHeight, height))
        }
    }

    /// 0 是只用第一张，256 是完全采用新的一张。
    private static func weight(_ difference: Int) -> Int {
        min(max((moved - abs(difference)) * 256 / (moved - same), 0), 256)
    }

    /// 越暗提得越多，但不会提成白天；亮的地方（路灯）保持不变。
    static func brighteningGamma(_ brightness: Double) -> Double {
        guard brightness > 0.001, brightness < 0.30 else { return 1 }
        return log(min(0.30, brightness * 1.8)) / log(brightness)
    }

    private static func brighteningCurve(_ brightness: Double, maximum: Int) -> [UInt8] {
        let gamma = brighteningGamma(brightness)
        return (0...maximum).map { UInt8((pow(Double($0) / Double(maximum), gamma) * 255).rounded()) }
    }
}
