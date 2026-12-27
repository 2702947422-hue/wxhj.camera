import CoreGraphics
import Foundation
import ImageIO
import UniformTypeIdentifiers

enum NightPhoto {
    /// 把连拍的几张照片合成一张。合成不了时返回第一张。要算几秒，不要在主线程调用。
    static func merge(_ frames: [Data]) -> Data? {
        guard let first = frames.first else { return nil }
        guard frames.count > 1, let (reference, colorSpace) = decode(first) else { return first }

        let merger = NightMerger(reference: reference)
        for data in frames.dropFirst() {
            autoreleasepool {
                if let (frame, _) = decode(data) { merger.add(frame) }
            }
        }
        return encode(merger.finish(), colorSpace: colorSpace, detailsFrom: first) ?? first
    }

    private static let bitmapInfo = CGImageAlphaInfo.noneSkipLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue

    private static func decode(_ data: Data) -> (PixelImage, CGColorSpace)? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateImageAtIndex(source, 0, nil),
              let fallback = CGColorSpace(name: CGColorSpace.sRGB) else { return nil }
        // 保留照片原来的广色域。
        let original = image.colorSpace.flatMap { $0.model == .rgb && $0.supportsOutput ? $0 : nil }
        let colorSpace = original ?? fallback
        let width = image.width
        let height = image.height
        var bytes = [UInt8](repeating: 255, count: width * height * 4)
        let isDrawn = bytes.withUnsafeMutableBytes { buffer -> Bool in
            guard let context = CGContext(
                data: buffer.baseAddress,
                width: width,
                height: height,
                bitsPerComponent: 8,
                bytesPerRow: width * 4,
                space: colorSpace,
                bitmapInfo: bitmapInfo
            ) else { return false }
            context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
            return true
        }
        return isDrawn ? (PixelImage(width: width, height: height, bytes: bytes), colorSpace) : nil
    }

    /// 像素没有旋转过，所以拍摄时间、方向等信息可以直接从第一张抄过来。
    private static func encode(_ image: PixelImage, colorSpace: CGColorSpace, detailsFrom first: Data) -> Data? {
        guard let provider = CGDataProvider(data: Data(image.bytes) as CFData),
              let picture = CGImage(
                  width: image.width,
                  height: image.height,
                  bitsPerComponent: 8,
                  bitsPerPixel: 32,
                  bytesPerRow: image.width * 4,
                  space: colorSpace,
                  bitmapInfo: CGBitmapInfo(rawValue: bitmapInfo),
                  provider: provider,
                  decode: nil,
                  shouldInterpolate: false,
                  intent: .defaultIntent
              ) else { return nil }

        var details: [CFString: Any] = [:]
        if let source = CGImageSourceCreateWithData(first as CFData, nil),
           let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any] {
            details = properties
            // 苹果的私有信息描述的是原来那一张，合成后不再适用。
            details[kCGImagePropertyMakerAppleDictionary] = nil
        }
        details[kCGImageDestinationLossyCompressionQuality] = 0.92

        for type in [UTType.heic, UTType.jpeg] {
            let output = NSMutableData()
            guard let destination = CGImageDestinationCreateWithData(output, type.identifier as CFString, 1, nil) else {
                continue
            }
            CGImageDestinationAddImage(destination, picture, details as CFDictionary)
            if CGImageDestinationFinalize(destination) { return output as Data }
        }
        return nil
    }
}
