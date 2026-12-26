import AVFoundation
import SwiftUI

enum ProParameter: String, CaseIterable, Identifiable {
    case exposureBias
    case iso
    case shutter
    case focus
    case whiteBalance

    var id: String { rawValue }

    var title: String {
        switch self {
        case .exposureBias: return "亮度"
        case .iso: return "ISO"
        case .shutter: return "快门"
        case .focus: return "对焦"
        case .whiteBalance: return "色温"
        }
    }
}

@MainActor
final class CameraViewModel: ObservableObject {
    enum Access {
        case unknown, granted, denied
    }

    // 相机状态
    @Published private(set) var access: Access = .unknown
    @Published private(set) var lenses: [LensOption] = []
    @Published private(set) var currentLens: LensOption?
    @Published private(set) var capabilities = CameraCapabilities()
    @Published private(set) var quarterTurns = 0
    @Published private(set) var isCapturing = false
    @Published private(set) var thumbnail: UIImage?
    /// 这次打开 App 后最近拍的一张，用来全屏查看。
    @Published private(set) var latestPhoto: UIImage?
    /// 查看照片时暂停取景和语音，关掉后恢复。
    @Published var isViewingPhoto = false {
        didSet {
            guard isViewingPhoto != oldValue else { return }
            if isViewingPhoto {
                stop()
            } else {
                Task { await start() }
            }
        }
    }
    @Published var errorMessage: String?

    // 指导
    @Published private(set) var advice: Advice?
    @Published private(set) var histogram: [Double] = []
    @Published var goal: ShootingGoal = .auto {
        didSet {
            engine.goal = goal
            stabilizer.reset()
            advice = nil
        }
    }
    @Published var isVoiceOn = true {
        didSet { if !isVoiceOn { voice.stop() } }
    }

    // 拍摄参数
    @Published var isFlashOn = false
    @Published var isGridOn = true
    @Published private(set) var isRAWOn = false
    @Published private(set) var zoom: Double = 1
    @Published private(set) var exposureBias: Double = 0
    @Published private(set) var isExposureManual = false
    @Published private(set) var iso: Double = 100
    @Published private(set) var shutter: Double = 0.01
    @Published private(set) var isFocusManual = false
    @Published private(set) var focusPosition: Double = 0.5
    @Published private(set) var isWhiteBalanceManual = false
    @Published private(set) var temperature: Double = 5500

    /// RAW 和手动曝光时不使用闪光灯，按钮也一起隐藏。
    var isFlashAvailable: Bool {
        capabilities.supportsFlash && !isRAWOn && !isExposureManual
    }

    let previewView = PreviewView()
    let motion = MotionMonitor()

    private let service = CameraService()
    private let analyzer = SceneAnalyzer()
    private let voice = VoiceCoach()
    private var engine = CompositionEngine()
    private var stabilizer = AdviceStabilizer()
    private var rotationCoordinator: AVCaptureDevice.RotationCoordinator?
    private var rotationObservations: [NSKeyValueObservation] = []
    private var lastBackLens: LensOption?
    private let successHaptic = UINotificationFeedbackGenerator()

    init() {
        previewView.previewLayer.session = service.session
        // 画面完整显示，不裁切，这样看到的和拍到的一致。
        previewView.previewLayer.videoGravity = .resizeAspect

        let analyzer = self.analyzer
        service.onFrame = { [weak self] buffer, device in
            guard let findings = analyzer.analyze(buffer) else { return }
            let iso = Double(device.iso)
            let shutter = device.exposureDuration.seconds
            Task { @MainActor in self?.handle(findings, iso: iso, shutter: shutter) }
        }
        service.onConfigured = { [weak self] lens, capabilities in
            Task { @MainActor in self?.didConfigure(lens, capabilities) }
        }
        service.onError = { [weak self] error in
            Task { @MainActor in self?.errorMessage = error.localizedDescription }
        }
    }

    // MARK: - 启动

    func start() async {
        if access != .granted {
            access = await AVCaptureDevice.requestAccess(for: .video) ? .granted : .denied
        }
        guard access == .granted, !isViewingPhoto else { return }

        if currentLens == nil, lenses.isEmpty {
            lenses = LensOption.backLenses()
            let main = lenses.first { $0.device.deviceType == .builtInWideAngleCamera } ?? lenses.first
            guard let main else {
                errorMessage = CameraError.noCamera.localizedDescription
                return
            }
            service.use(main)
        }
        service.start()
        motion.start()
        // 取景时屏幕不自动熄灭。
        UIApplication.shared.isIdleTimerDisabled = true
    }

    func stop() {
        UIApplication.shared.isIdleTimerDisabled = false
        service.stop()
        motion.stop()
        voice.stop()
        stabilizer.reset()
        advice = nil
    }

    // MARK: - 镜头

    func select(_ lens: LensOption) {
        guard lens != currentLens, !isCapturing else { return }
        service.use(lens)
    }

    func flipCamera() {
        guard !isCapturing, let currentLens else { return }
        if currentLens.isFront {
            if let back = lastBackLens ?? lenses.first { service.use(back) }
        } else if let front = LensOption.frontLens() {
            service.use(front)
        }
    }

    private func didConfigure(_ lens: LensOption, _ capabilities: CameraCapabilities) {
        currentLens = lens
        if !lens.isFront { lastBackLens = lens }
        self.capabilities = capabilities

        // 换镜头后，服务那边已经全部恢复自动，这里保持一致。
        zoom = 1
        exposureBias = 0
        isExposureManual = false
        isFocusManual = false
        isWhiteBalanceManual = false
        if !capabilities.supportsRAW { isRAWOn = false }
        if !capabilities.supportsFlash { isFlashOn = false }
        stabilizer.reset()
        advice = nil

        observeRotation(of: lens)
    }

    private func observeRotation(of lens: LensOption) {
        let coordinator = AVCaptureDevice.RotationCoordinator(
            device: lens.device,
            previewLayer: previewView.previewLayer
        )
        rotationCoordinator = coordinator
        rotationObservations = [
            coordinator.observe(\.videoRotationAngleForHorizonLevelCapture) { [weak self] _, _ in
                Task { @MainActor in self?.updateRotation() }
            },
            coordinator.observe(\.videoRotationAngleForHorizonLevelPreview) { [weak self] _, _ in
                Task { @MainActor in self?.updateRotation() }
            },
        ]
        updateRotation()
    }

    private func updateRotation() {
        guard let rotationCoordinator, let currentLens else { return }
        let captureAngle = rotationCoordinator.videoRotationAngleForHorizonLevelCapture
        let previewAngle = rotationCoordinator.videoRotationAngleForHorizonLevelPreview

        if let connection = previewView.previewLayer.connection,
           connection.isVideoRotationAngleSupported(previewAngle) {
            connection.videoRotationAngle = previewAngle
        }
        service.setCaptureAngle(captureAngle)
        quarterTurns = ScreenRotation.quarterTurns(
            captureAngle: Double(captureAngle),
            previewAngle: Double(previewAngle),
            isFront: currentLens.isFront
        )
    }

    // MARK: - 构图指导

    private func handle(_ findings: FrameFindings, iso: Double, shutter: Double) {
        guard !isCapturing, let currentLens else { return }
        histogram = findings.light?.histogram ?? []
        if !isExposureManual {
            self.iso = iso
            self.shutter = shutter
        }

        // 画面是 4:3，竖着拿时长边是纵向。
        let longSide = capabilities.tanHalfLongSide / zoom
        let scene = SceneObservation(
            people: findings.people,
            salient: findings.salient,
            tiltDegrees: motion.attitude?.tilt,
            pitchDegrees: currentLens.isFront ? nil : motion.attitude?.pitch,
            tanHalfVerticalFOV: findings.isLandscape ? longSide * 0.75 : longSide,
            light: findings.light
        )
        let judgement = engine.advise(scene, previous: stabilizer.current?.kind)
        guard let output = stabilizer.update(judgement, now: CACurrentMediaTime()) else { return }

        advice = output.advice
        if output.changed, output.advice.kind == .perfect {
            successHaptic.notificationOccurred(.success)
        }
        if output.shouldSpeak, isVoiceOn {
            voice.say(output.advice.spoken)
        }
    }

    // MARK: - 参数

    func toggleRAW() {
        guard capabilities.supportsRAW else { return }
        isRAWOn.toggle()
        if isRAWOn { setZoom(1) }
    }

    func setZoom(_ value: Double) {
        // RAW 记录的是传感器原始数据，不做数码变焦。
        let upper = isRAWOn ? 1 : max(1, capabilities.maxZoom)
        zoom = min(max(value, 1), upper)
        service.setZoom(zoom)
    }

    func focus(atLayerPoint point: CGPoint) {
        service.focus(at: previewView.previewLayer.captureDevicePointConverted(fromLayerPoint: point))
    }

    func setExposureBias(_ value: Double) {
        if isExposureManual { setAutoExposure() }
        exposureBias = value
        service.setExposureBias(value)
    }

    func setISO(_ value: Double) {
        iso = value
        applyManualExposure()
    }

    func setShutter(_ value: Double) {
        shutter = value
        applyManualExposure()
    }

    private func applyManualExposure() {
        isExposureManual = true
        service.setManualExposure(iso: iso, shutter: shutter)
    }

    func setFocusPosition(_ value: Double) {
        focusPosition = value
        isFocusManual = true
        service.setManualFocus(value)
    }

    func setTemperature(_ value: Double) {
        temperature = value
        isWhiteBalanceManual = true
        service.setWhiteBalance(temperature: value)
    }

    func isManual(_ parameter: ProParameter) -> Bool {
        switch parameter {
        case .exposureBias: return exposureBias != 0
        case .iso, .shutter: return isExposureManual
        case .focus: return isFocusManual
        case .whiteBalance: return isWhiteBalanceManual
        }
    }

    func resetToAuto(_ parameter: ProParameter) {
        switch parameter {
        case .exposureBias:
            exposureBias = 0
            service.setExposureBias(0)
        case .iso, .shutter:
            setAutoExposure()
        case .focus:
            isFocusManual = false
            service.setAutoFocus()
        case .whiteBalance:
            isWhiteBalanceManual = false
            service.setAutoWhiteBalance()
        }
    }

    private func setAutoExposure() {
        isExposureManual = false
        service.setAutoExposure()
    }

    // MARK: - 拍照

    func capture() {
        guard !isCapturing, currentLens != nil else { return }
        isCapturing = true
        voice.stop()
        let options = CaptureOptions(
            raw: isRAWOn,
            flash: isFlashOn && isFlashAvailable ? .on : .off,
            manualExposure: isExposureManual
        )
        service.capture(options) { [weak self] result in
            Task { @MainActor in await self?.finishCapture(result) }
        }
    }

    private func finishCapture(_ result: Result<CapturedPhoto, Error>) async {
        // 照片数据已经拿到，保存期间就可以继续取景。
        isCapturing = false
        do {
            let photo = try result.get()
            try await PhotoSaver.save(photo)
            if let data = photo.processed ?? photo.raw, let image = UIImage(data: data) {
                let preview = await image.byPreparingThumbnail(ofSize: PhotoPreview.size(for: image.size))
                latestPhoto = preview ?? image
                thumbnail = await image.byPreparingThumbnail(ofSize: CGSize(width: 160, height: 160))
            }
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}
