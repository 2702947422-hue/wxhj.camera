import ImageIO
import UniformTypeIdentifiers
import XCTest
@testable import WXHJCamera

/// 用电脑生成的夜景检查合成效果：带噪点、手抖、有人走过。和安卓版用同样的场景。
final class NightMergerTests: XCTestCase {
    private let width = 480
    private let height = 360

    /// 固定种子的随机数，每次测试结果一样。
    private struct Noise {
        var state: UInt64

        mutating func next() -> Double {
            state = state &* 6_364_136_223_846_793_005 &+ 1_442_695_040_888_963_407
            return Double(state >> 33) / Double(UInt64(1) << 31)
        }

        /// 接近正态分布，标准差 1。
        mutating func gaussian() -> Double {
            var sum = 0.0
            for _ in 0..<12 { sum += next() }
            return sum - 6
        }
    }

    private func modulo(_ value: Int, _ divisor: Int) -> Int {
        let rest = value % divisor
        return rest < 0 ? rest + divisor : rest
    }

    /// 夜晚的楼：暗背景上一格格亮度不同的窗户。
    private func scene(_ x: Int, _ y: Int) -> Int {
        let left = modulo(x, 37)
        let top = modulo(y, 29)
        guard (8...28).contains(left), (6...22).contains(top) else { return 25 }
        let column = (x - left) / 37
        let row = (y - top) / 29
        return 50 + modulo(column * 71 + row * 113, 9) * 14
    }

    private func frame(
        seed: UInt64,
        dx: Int = 0,
        dy: Int = 0,
        noise: Double = 9,
        passerbyAt: Int? = nil
    ) -> PixelImage {
        var random = Noise(state: seed &* 7919 &+ 17)
        var bytes = [UInt8](repeating: 255, count: width * height * 4)
        for y in 0..<height {
            for x in 0..<width {
                var level = Double(scene(x - dx, y - dy))
                if let passerbyAt, x >= passerbyAt, x < passerbyAt + 40, y > 100, y < 300 { level = 230 }
                let value = (level + random.gaussian() * noise).rounded()
                let pixel = UInt8(min(max(value, 0), 255))
                let offset = (y * width + x) * 4
                bytes[offset] = pixel
                bytes[offset + 1] = pixel
                bytes[offset + 2] = pixel
            }
        }
        return PixelImage(width: width, height: height, bytes: bytes)
    }

    private func merge(_ frames: [PixelImage]) -> PixelImage {
        let merger = NightMerger(reference: frames[0])
        for frame in frames.dropFirst() { merger.add(frame) }
        return merger.finish()
    }

    /// 和没有噪点的画面平均差多少。
    private func error(_ image: PixelImage) -> Double {
        let clean = merge([frame(seed: 0, noise: 0)])
        var sum = 0
        var count = 0
        for y in stride(from: 30, to: height - 30, by: 3) {
            for x in stride(from: 30, to: width - 30, by: 3) {
                let offset = (y * width + x) * 4
                sum += abs(Int(image.bytes[offset]) - Int(clean.bytes[offset]))
                count += 1
            }
        }
        return Double(sum) / Double(count)
    }

    func testMergingRemovesNoiseDespiteHandShake() {
        let single = error(merge([frame(seed: 1)]))
        let merged = error(merge([
            frame(seed: 1),
            frame(seed: 2, dx: 7, dy: -5),
            frame(seed: 3, dx: -18, dy: 11),
            frame(seed: 4, dx: 20, dy: 14),
            frame(seed: 5, dx: 3, dy: 2),
        ]))
        XCTAssertLessThan(merged, single * 0.65)
    }

    func testPasserbyLeavesNoGhost() {
        let single = error(merge([frame(seed: 1)]))
        let merged = error(merge([
            frame(seed: 1),
            frame(seed: 2, passerbyAt: 150),
            frame(seed: 3, passerbyAt: 260),
            frame(seed: 4),
            frame(seed: 5),
        ]))
        XCTAssertLessThan(merged, single * 0.75)
    }

    func testBrightensDarkScenesOnly() {
        XCTAssertLessThan(NightMerger.brighteningGamma(0.1), 0.9)
        XCTAssertEqual(NightMerger.brighteningGamma(0.4), 1)
        XCTAssertEqual(NightMerger.brighteningGamma(0), 1)
    }

    func testMergedPhotoKeepsItsOrientation() throws {
        let frames = try (1...3).map { try jpeg(frame(seed: UInt64($0)), orientation: 6) }
        let merged = try XCTUnwrap(NightPhoto.merge(frames))
        XCTAssertNotEqual(merged, frames[0])

        let source = try XCTUnwrap(CGImageSourceCreateWithData(merged as CFData, nil))
        let details = try XCTUnwrap(CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any])
        XCTAssertEqual(details[kCGImagePropertyOrientation] as? Int, 6)
        XCTAssertEqual(CGImageSourceCreateImageAtIndex(source, 0, nil)?.width, width)
    }

    private func jpeg(_ image: PixelImage, orientation: Int) throws -> Data {
        let provider = try XCTUnwrap(CGDataProvider(data: Data(image.bytes) as CFData))
        let picture = try XCTUnwrap(CGImage(
            width: image.width,
            height: image.height,
            bitsPerComponent: 8,
            bitsPerPixel: 32,
            bytesPerRow: image.width * 4,
            space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.noneSkipLast.rawValue),
            provider: provider,
            decode: nil,
            shouldInterpolate: false,
            intent: .defaultIntent
        ))
        let output = NSMutableData()
        let type = UTType.jpeg.identifier as CFString
        let destination = try XCTUnwrap(CGImageDestinationCreateWithData(output, type, 1, nil))
        CGImageDestinationAddImage(destination, picture, [kCGImagePropertyOrientation: orientation] as CFDictionary)
        XCTAssertTrue(CGImageDestinationFinalize(destination))
        return output as Data
    }
}

final class ActionShutterTests: XCTestCase {
    func testSlowsDownOnlyWhenIsoRunsOut() {
        let fast = ActionShutter.fast
        XCTAssertEqual(ActionShutter.limit(current: fast, brightness: 0.4, iso: 800, maxISO: 3000), fast)
        XCTAssertEqual(ActionShutter.limit(current: fast, brightness: 0.1, iso: 800, maxISO: 3000), fast)
        XCTAssertEqual(ActionShutter.limit(current: fast, brightness: 0.1, iso: 3000, maxISO: 3000), ActionShutter.slow)
    }

    func testReturnsToFastWhenLightComesBack() {
        let slow = ActionShutter.slow
        XCTAssertEqual(ActionShutter.limit(current: slow, brightness: 0.4, iso: 1500, maxISO: 3000), slow)
        XCTAssertEqual(ActionShutter.limit(current: slow, brightness: 0.4, iso: 300, maxISO: 3000), ActionShutter.fast)
    }
}
