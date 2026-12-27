import AVFoundation

/// 一颗真实的镜头。
///
/// 这里不用系统的“三摄合一”虚拟镜头，因为虚拟镜头不支持手动曝光、手动对焦和 Bayer RAW。
struct LensOption: Identifiable, Equatable {
    let id: String
    let label: String
    let isFront: Bool
    let device: AVCaptureDevice

    static func == (lhs: LensOption, rhs: LensOption) -> Bool {
        lhs.id == rhs.id
    }

    static func backLenses() -> [LensOption] {
        let physicalTypes: [AVCaptureDevice.DeviceType] = [
            .builtInUltraWideCamera, .builtInWideAngleCamera, .builtInTelephotoCamera,
        ]
        let factors = zoomFactors(for: physicalTypes)
        return physicalTypes.compactMap { type in
            guard let device = AVCaptureDevice.default(type, for: .video, position: .back) else { return nil }
            return LensOption(
                id: device.uniqueID,
                label: label(for: factors[type] ?? 1),
                isFront: false,
                device: device
            )
        }
    }

    static func frontLens() -> LensOption? {
        guard let device = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .front) else {
            return nil
        }
        return LensOption(id: device.uniqueID, label: "1×", isFront: true, device: device)
    }

    /// 从虚拟镜头的切换点算出每颗镜头相对主摄的倍数，例如 0.5、1、3。
    private static func zoomFactors(
        for physicalTypes: [AVCaptureDevice.DeviceType]
    ) -> [AVCaptureDevice.DeviceType: Double] {
        let discovery = AVCaptureDevice.DiscoverySession(
            deviceTypes: [.builtInTripleCamera, .builtInDualWideCamera, .builtInDualCamera],
            mediaType: .video,
            position: .back
        )
        guard let virtual = discovery.devices.first else { return [:] }

        let present = Set(virtual.constituentDevices.map(\.deviceType))
        let ordered = physicalTypes.filter { present.contains($0) }
        let steps = [1.0] + virtual.virtualDeviceSwitchOverVideoZoomFactors.map(\.doubleValue)
        guard ordered.count == steps.count,
              let wideIndex = ordered.firstIndex(of: .builtInWideAngleCamera) else { return [:] }

        var result: [AVCaptureDevice.DeviceType: Double] = [:]
        for (index, type) in ordered.enumerated() {
            result[type] = steps[index] / steps[wideIndex]
        }
        return result
    }

    private static func label(for factor: Double) -> String {
        let rounded = (factor * 10).rounded() / 10
        return rounded == rounded.rounded() ? "\(Int(rounded))×" : "\(rounded)×"
    }
}

/// 当前镜头能调什么、能调多少。
struct CameraCapabilities: Equatable {
    var isoRange: ClosedRange<Double> = 50...1600
    /// 快门时间，单位秒。
    var shutterRange: ClosedRange<Double> = 0.0001...0.5
    var evRange: ClosedRange<Double> = -2...2
    var supportsManualExposure = false
    var supportsManualFocus = false
    var supportsManualWhiteBalance = false
    var supportsRAW = false
    var supportsFlash = false
    var maxZoom: Double = 1
    /// 画面长边视角一半的正切值（未变焦时）。
    var tanHalfLongSide: Double = 0.7
}

struct CapturedPhoto {
    var processed: Data?
    var raw: Data?
}

struct CaptureOptions {
    var raw = false
    var flash: AVCaptureDevice.FlashMode = .off
    var manualExposure = false
    var style: CaptureStyle = .single
}

enum CameraError: LocalizedError {
    case noCamera
    case cannotConfigure
    case notReady
    case emptyPhoto
    case photoLibraryDenied

    var errorDescription: String? {
        switch self {
        case .noCamera: return "没有找到可用的摄像头，请在真机上运行"
        case .cannotConfigure: return "相机启动失败，请重新打开 App"
        case .notReady: return "相机还没准备好，请稍等一下"
        case .emptyPhoto: return "没有拿到照片数据，请再拍一次"
        case .photoLibraryDenied: return "没有相册权限，照片没有保存。请到系统设置里打开"
        }
    }
}
