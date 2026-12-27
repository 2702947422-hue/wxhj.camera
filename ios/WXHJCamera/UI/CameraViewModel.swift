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
    @Published private(set) var goal: ShootingGoal = .auto
    /// 合影倒计时的总秒数。
    @Published private(set) var timerSeconds = 10
    /// 倒计时还剩几秒，nil 表示没在倒计时。
    @Published private(set) var countdown: Int?
    /// 模式说明或拍摄进度，显示在画面下方。
    @Published private(set) var note: String?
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

    /// RAW、手动曝光和高速连拍时不使用闪光灯，按钮也一起隐藏。
    var isFlashAvailable: Bool {
        capabilities.supportsFlash && !usesRAW && !isExposureManual && !goal.style.isRapid
    }

    var isRAWAvailable: Bool { capabilities.supportsRAW && !goal.style.isRapid }
    private var usesRAW: Bool { isRAWOn && isRAWAvailable }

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
    private var captureTask: Task<Void, Never>?
    private var hintTask: Task<Void, Never>?
    private var slowestShutter = ActionShutter.fast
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
        cancelCountdown()
        UIApplication.shared.isIdleTimerDisabled = false
        service.stop()
        motion.stop()
        voice.stop()
        clearAdvice()
    }

    // MARK: - 模式

    func setGoal(_ goal: ShootingGoal) {
        guard !isCapturing, goal != self.goal else { return }
        cancelCountdown()
        voice.stop()
        self.goal = goal
        engine.goal = goal
        clearAdvice()
        applyShutterLimit()
        // 从连拍模式回到 RAW 时，RAW 不支持变焦。
        if usesRAW { setZoom(1) }
        showHint(goal)
    }

    func toggleTimer() {
        guard !isCapturing, countdown == nil else { return }
        timerSeconds = timerSeconds == 10 ? 3 : 10
    }

    private func applyShutterLimit() {
        slowestShutter = ActionShutter.fast
        service.setSlowestShutter(goal == .action ? slowestShutter : nil)
    }

    private func adjustShutterLimit(brightness: Double) {
        guard goal == .action, !isExposureManual else { return }
        let limit = ActionShutter.limit(
            current: slowestShutter,
            brightness: brightness,
            iso: iso,
            maxISO: capabilities.isoRange.upperBound
        )
        guard limit != slowestShutter else { return }
        slowestShutter = limit
        service.setSlowestShutter(limit)
    }

    // MARK: - 镜头

    func select(_ lens: LensOption) {
        guard lens != currentLens, !isCapturing else { return }
        cancelCountdown()
        service.use(lens)
    }

    func flipCamera() {
        guard !isCapturing, let currentLens else { return }
        cancelCountdown()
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
        clearAdvice()
        applyShutterLimit()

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
        guard !isCapturing, countdown == nil, let currentLens else { return }
        histogram = findings.light?.histogram ?? []
        if !isExposureManual {
            self.iso = iso
            self.shutter = shutter
        }
        if let light = findings.light { adjustShutterLimit(brightness: light.mean) }

        // 画面是 4:3，竖着拿时长边是纵向。
        let longSide = capabilities.tanHalfLongSide / zoom
        let scene = SceneObservation(
            people: findings.people,
            salient: findings.salient,
            tiltDegrees: motion.attitude?.tilt,
            pitchDegrees: currentLens.isFront ? nil : motion.attitude?.pitch,
            tanHalfVerticalFOV: findings.isLandscape ? longSide * 0.75 : longSide,
            shake: motion.shake,
            light: findings.light
        )
        let judgement = engine.advise(scene, previous: stabilizer.current?.kind)
        guard let output = stabilizer.update(judgement, now: CACurrentMediaTime()) else { return }

        advice = output.advice
        if output.changed, output.advice.kind == .perfect {
            successHaptic.notificationOccurred(.success)
        }
        if output.shouldSpeak { say(output.advice.spoken) }
    }

    // MARK: - 参数

    func toggleRAW() {
        guard isRAWAvailable, !isCapturing else { return }
        isRAWOn.toggle()
        if isRAWOn { setZoom(1) }
    }

    func setZoom(_ value: Double) {
        // RAW 记录的是传感器原始数据，不做数码变焦。
        let upper = usesRAW ? 1 : max(1, capabilities.maxZoom)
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

    /// 拍照；正在倒计时就取消。
    func capture() {
        if countdown != nil {
            cancelCountdown()
            return
        }
        guard !isCapturing, currentLens != nil else { return }
        voice.stop()
        clearAdvice()

        let style = goal.style
        if style == .timer {
            countdown = timerSeconds
        } else {
            isCapturing = true
        }
        captureTask = Task {
            if style == .timer {
                await countDown()
                if Task.isCancelled { return }
                countdown = nil
                isCapturing = true
            }
            let shot = await shoot(style)
            // 照片数据已经拿到，保存期间就可以继续取景。
            isCapturing = false
            setNote(nil)
            await save(shot, style: style)
        }
    }

    private func countDown() async {
        setNote("再按一次快门可以取消")
        for second in stride(from: timerSeconds, to: 0, by: -1) {
            countdown = second
            if second <= 3 {
                say(["一", "二", "三"][second - 1])
            } else if second == timerSeconds {
                say("\(second)秒后拍，大家看镜头")
            }
            try? await Task.sleep(nanoseconds: 1_000_000_000)
            if Task.isCancelled { return }
        }
    }

    private func cancelCountdown() {
        guard countdown != nil else { return }
        captureTask?.cancel()
        voice.stop()
        countdown = nil
        setNote(nil)
    }

    private struct Shot {
        var photos: [CapturedPhoto] = []
        var failure: Error?
    }

    /// 连着拍几张。中途失败时，保留已经拍到的。
    private func shoot(_ style: CaptureStyle) async -> Shot {
        let options = CaptureOptions(
            raw: usesRAW,
            flash: isFlashOn && isFlashAvailable ? .on : .off,
            manualExposure: isExposureManual,
            style: style
        )
        if style == .night { say("拿稳，别动") }

        var shot = Shot()
        for index in 1...style.shots {
            if style == .night {
                setNote("拿稳别动 \(index)/\(style.shots)")
            } else if style.shots > 1 {
                setNote("连拍 \(index)/\(style.shots)")
            }
            do {
                shot.photos.append(try await service.capture(options))
            } catch {
                shot.failure = error
                break
            }
        }

        let frames = shot.photos.compactMap(\.processed)
        if style == .night, !frames.isEmpty {
            setNote("可以放下手机了，正在合成")
            say("好了")
            let merged = await Task.detached(priority: .userInitiated) { NightPhoto.merge(frames) }.value
            // 少拍几张也能合成，不算失败。
            shot = Shot(photos: [CapturedPhoto(processed: merged ?? frames[0])])
        }
        return shot
    }

    private func save(_ shot: Shot, style: CaptureStyle) async {
        do {
            for photo in shot.photos { try await PhotoSaver.save(photo) }
            if let last = shot.photos.last { await showLatest(last) }
            if let failure = shot.failure { throw failure }
            if style == .burst || style == .timer { say("拍好了\(style.shots)张，挑最好的留下") }
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func showLatest(_ photo: CapturedPhoto) async {
        guard let data = photo.processed ?? photo.raw, let image = UIImage(data: data) else { return }
        let preview = await image.byPreparingThumbnail(ofSize: PhotoPreview.size(for: image.size))
        latestPhoto = preview ?? image
        thumbnail = await image.byPreparingThumbnail(ofSize: CGSize(width: 160, height: 160))
    }

    // MARK: - 说话和屏幕提示

    private func say(_ text: String) {
        if isVoiceOn { voice.say(text) }
    }

    /// 画面下方的一行字。拍摄进度会一直显示到拍完，模式说明过几秒自动消失。
    private func setNote(_ text: String?) {
        hintTask?.cancel()
        note = text
    }

    private func showHint(_ goal: ShootingGoal) {
        setNote(goal.hint)
        guard let hint = goal.hint else { return }
        say(hint)
        // 先把模式说明讲完，再开始提示构图。
        if isVoiceOn { stabilizer.holdSpeech(now: CACurrentMediaTime(), seconds: Self.hintSeconds) }
        hintTask = Task {
            try? await Task.sleep(nanoseconds: UInt64(Self.hintSeconds * 1_000_000_000))
            if !Task.isCancelled { note = nil }
        }
    }

    private func clearAdvice() {
        stabilizer.reset()
        advice = nil
    }

    private static let hintSeconds = 5.0
}
