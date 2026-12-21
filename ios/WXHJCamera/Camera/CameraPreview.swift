import AVFoundation
import SwiftUI

final class PreviewView: UIView {
    override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }

    var previewLayer: AVCaptureVideoPreviewLayer {
        // layerClass 已经保证了类型。
        layer as! AVCaptureVideoPreviewLayer
    }
}

struct CameraPreview: UIViewRepresentable {
    let view: PreviewView

    func makeUIView(context: Context) -> PreviewView { view }

    func updateUIView(_ uiView: PreviewView, context: Context) {}
}

enum ScreenRotation {
    /// 屏幕锁定竖屏，但用户可能横着拿手机。返回提示层要顺时针转几个 90 度，用户看着才是正的。
    static func quarterTurns(captureAngle: Double, previewAngle: Double, isFront: Bool) -> Int {
        let delta = isFront ? captureAngle - previewAngle : previewAngle - captureAngle
        let turns = Int((delta / 90).rounded()) % 4
        return (turns + 4) % 4
    }
}
