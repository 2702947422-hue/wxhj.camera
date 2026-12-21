import QuartzCore
import Vision

struct FrameFindings {
    var people: [PersonObservation]
    var salient: NormRect?
    var light: LightReading?
    var isLandscape: Bool
}

/// 用系统自带的 Vision 在手机本地识别人脸、人体姿态和主体，不联网。
///
/// 只能在相机的视频队列上调用。
final class SceneAnalyzer: @unchecked Sendable {
    private typealias Joint = VNHumanBodyPoseObservation.JointName

    private struct Point {
        var x: Double
        var y: Double
    }

    /// 每秒约 5 次，语音提示够用，也不会让手机太烫。
    private let interval: CFTimeInterval = 0.2
    private var lastRun: CFTimeInterval = 0
    private let faceRequest = VNDetectFaceRectanglesRequest()
    private let poseRequest = VNDetectHumanBodyPoseRequest()
    private let saliencyRequest = VNGenerateObjectnessBasedSaliencyImageRequest()

    /// 离上次分析太近时返回 nil。
    func analyze(_ buffer: CVPixelBuffer) -> FrameFindings? {
        let now = CACurrentMediaTime()
        guard now - lastRun >= interval else { return nil }
        lastRun = now

        let handler = VNImageRequestHandler(cvPixelBuffer: buffer, orientation: .up, options: [:])
        var faces: [NormRect] = []
        var poses: [VNHumanBodyPoseObservation] = []
        do {
            try handler.perform([faceRequest, poseRequest])
            faces = (faceRequest.results ?? []).map { Self.flipped($0.boundingBox) }
            poses = poseRequest.results ?? []
        } catch {
            // 这一帧识别失败就当没看到人，下一帧会重试。
        }

        let people = Self.people(poses: poses, faces: faces)
        var salient: NormRect?
        if people.isEmpty {
            salient = mainObject(handler)
        }

        let mainFace = faces.max { $0.area < $1.area }
        return FrameFindings(
            people: people,
            salient: salient,
            light: LightMeter.read(buffer, face: mainFace),
            isLandscape: CVPixelBufferGetWidth(buffer) > CVPixelBufferGetHeight(buffer)
        )
    }

    private func mainObject(_ handler: VNImageRequestHandler) -> NormRect? {
        do {
            try handler.perform([saliencyRequest])
        } catch {
            return nil
        }
        let objects = saliencyRequest.results?.first?.salientObjects ?? []
        return objects.map { Self.flipped($0.boundingBox) }.max { $0.area < $1.area }
    }

    // MARK: - 把人脸和姿态拼成“人”

    private static func people(poses: [VNHumanBodyPoseObservation], faces: [NormRect]) -> [PersonObservation] {
        var unusedFaces = faces
        var result: [PersonObservation] = []
        for pose in poses {
            let joints = reliableJoints(pose)
            guard joints.count >= 4 else { continue }
            var face: NormRect?
            if let nose = joints[.nose],
               let index = unusedFaces.firstIndex(where: { $0.contains(x: nose.x, y: nose.y) }) {
                face = unusedFaces.remove(at: index)
            }
            if let combined = person(joints: joints, face: face) { result.append(combined) }
        }
        // 特写时身体不在画面里，只有脸。
        for face in unusedFaces {
            result.append(person(faceOnly: face))
        }
        return result
    }

    private static func reliableJoints(_ pose: VNHumanBodyPoseObservation) -> [Joint: Point] {
        guard let points = try? pose.recognizedPoints(.all) else { return [:] }
        var joints: [Joint: Point] = [:]
        for (name, point) in points where point.confidence > 0.3 {
            joints[name] = Point(x: Double(point.location.x), y: 1 - Double(point.location.y))
        }
        return joints
    }

    private static func person(joints: [Joint: Point], face: NormRect?) -> PersonObservation? {
        let xs = joints.values.map(\.x)
        let ys = joints.values.map(\.y)
        guard var minX = xs.min(), var maxX = xs.max(),
              let topJoint = ys.min(), var bottom = ys.max() else { return nil }

        let headTop: Double
        var headHeight: Double
        if let face {
            // Vision 的人脸框大约从眉毛上方到下巴，不含头发。
            headHeight = face.height * 1.35
            headTop = face.minY - face.height * 0.3
            minX = min(minX, face.minX)
            maxX = max(maxX, face.maxX)
        } else if let nose = joints[.nose], let neck = joints[.neck], neck.y > nose.y {
            headHeight = (neck.y - nose.y) * 1.25
            headTop = nose.y - (neck.y - nose.y) * 0.7
        } else {
            // 背影或看不清头，用身体可见高度粗略估计。
            headHeight = (bottom - topJoint) / 6
            headTop = topJoint - headHeight * 0.5
        }
        headHeight = max(headHeight, 0.01)

        let ankles = [joints[.leftAnkle], joints[.rightAnkle]].compactMap { $0 }
        let lowestAnkle = ankles.map(\.y).max()
        if let lowestAnkle {
            // 脚踝到鞋底还有一小段。
            bottom = min(1, max(bottom, lowestAnkle + headHeight * 0.35))
        }

        var look: Double?
        if let nose = joints[.nose], let neck = joints[.neck] {
            look = min(max((nose.x - neck.x) / headHeight, -1), 1)
        }

        return PersonObservation(
            box: NormRect(minX: minX, minY: headTop, maxX: maxX, maxY: max(bottom, headTop + headHeight)),
            headHeight: headHeight,
            feetVisible: lowestAnkle.map { $0 < 0.98 } ?? false,
            lookDirection: look
        )
    }

    private static func person(faceOnly face: NormRect) -> PersonObservation {
        let headHeight = face.height * 1.35
        let headTop = face.minY - face.height * 0.3
        return PersonObservation(
            box: NormRect(minX: face.minX, minY: headTop, maxX: face.maxX, maxY: headTop + headHeight),
            headHeight: headHeight,
            feetVisible: false,
            lookDirection: nil
        )
    }

    /// Vision 的原点在左下角，转换成左上角。
    private static func flipped(_ rect: CGRect) -> NormRect {
        NormRect(
            x: Double(rect.minX),
            y: 1 - Double(rect.maxY),
            width: Double(rect.width),
            height: Double(rect.height)
        )
    }
}

enum LightMeter {
    static let binCount = 64

    /// 抽样读取亮度平面，不需要逐个像素算。
    static func read(_ buffer: CVPixelBuffer, face: NormRect?) -> LightReading? {
        guard CVPixelBufferGetPlaneCount(buffer) >= 1,
              CVPixelBufferLockBaseAddress(buffer, .readOnly) == kCVReturnSuccess else { return nil }
        defer { CVPixelBufferUnlockBaseAddress(buffer, .readOnly) }
        guard let base = CVPixelBufferGetBaseAddressOfPlane(buffer, 0) else { return nil }

        let luma = base.assumingMemoryBound(to: UInt8.self)
        let width = CVPixelBufferGetWidthOfPlane(buffer, 0)
        let height = CVPixelBufferGetHeightOfPlane(buffer, 0)
        let rowBytes = CVPixelBufferGetBytesPerRowOfPlane(buffer, 0)
        let step = max(1, min(width, height) / 120)

        var counts = [Int](repeating: 0, count: binCount)
        var total = 0
        var sum = 0
        var clipped = 0
        var faceTotal = 0
        var faceSum = 0

        for row in stride(from: 0, to: height, by: step) {
            let y = Double(row) / Double(height)
            for column in stride(from: 0, to: width, by: step) {
                let value = Int(luma[row * rowBytes + column])
                counts[value * binCount / 256] += 1
                total += 1
                sum += value
                if value >= 250 { clipped += 1 }
                if let face, face.contains(x: Double(column) / Double(width), y: y) {
                    faceTotal += 1
                    faceSum += value
                }
            }
        }
        guard total > 0 else { return nil }

        let peak = Double(max(counts.max() ?? 1, 1))
        return LightReading(
            mean: Double(sum) / Double(total) / 255,
            highlightClip: Double(clipped) / Double(total),
            faceMean: faceTotal > 0 ? Double(faceSum) / Double(faceTotal) / 255 : nil,
            histogram: counts.map { Double($0) / peak }
        )
    }
}
