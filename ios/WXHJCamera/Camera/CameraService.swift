import AVFoundation

/// 管理相机会话、手动参数和拍照。
///
/// 除了画面回调，所有工作都在 sessionQueue 上完成；onConfigured 和 onError 在主线程回调。
final class CameraService: NSObject, @unchecked Sendable {
    let session = AVCaptureSession()

    /// 每帧画面，已经转正。在视频队列上调用，里面不能直接更新界面。
    var onFrame: (@Sendable (CVPixelBuffer, AVCaptureDevice) -> Void)?
    var onConfigured: (@Sendable (LensOption, CameraCapabilities) -> Void)?
    var onError: (@Sendable (Error) -> Void)?

    private let sessionQueue = DispatchQueue(label: "com.wxhj.camera.session")
    private let videoQueue = DispatchQueue(label: "com.wxhj.camera.video", qos: .userInitiated)
    private let photoOutput = AVCapturePhotoOutput()
    private let videoOutput = AVCaptureVideoDataOutput()

    // 以下只在 sessionQueue 上访问。
    private var input: AVCaptureDeviceInput?
    private var outputsAdded = false
    private var shouldRun = false
    private var captureAngle: CGFloat = 90
    private var exposureIsManual = false
    private var focusIsManual = false
    private var processors: [Int64: PhotoProcessor] = [:]

    override init() {
        super.init()
        let center = NotificationCenter.default
        center.addObserver(
            self, selector: #selector(sessionRuntimeError),
            name: AVCaptureSession.runtimeErrorNotification, object: session
        )
        center.addObserver(
            self, selector: #selector(subjectAreaDidChange),
            name: AVCaptureDevice.subjectAreaDidChangeNotification, object: nil
        )
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
    }

    // MARK: - 启动和切换镜头

    func start() {
        sessionQueue.async {
            self.shouldRun = true
            if self.input != nil, !self.session.isRunning { self.session.startRunning() }
        }
    }

    func stop() {
        sessionQueue.async {
            self.shouldRun = false
            if self.session.isRunning { self.session.stopRunning() }
        }
    }

    func use(_ lens: LensOption) {
        sessionQueue.async {
            do {
                try self.configure(lens)
                let capabilities = self.capabilities(of: lens.device)
                DispatchQueue.main.async { self.onConfigured?(lens, capabilities) }
                if self.shouldRun, !self.session.isRunning { self.session.startRunning() }
            } catch {
                DispatchQueue.main.async { self.onError?(error) }
            }
        }
    }

    private func configure(_ lens: LensOption) throws {
        let newInput = try AVCaptureDeviceInput(device: lens.device)

        session.beginConfiguration()
        do {
            session.sessionPreset = .photo

            let oldInput = input
            if let oldInput { session.removeInput(oldInput) }
            guard session.canAddInput(newInput) else {
                if let oldInput, session.canAddInput(oldInput) { session.addInput(oldInput) }
                throw CameraError.cannotConfigure
            }
            session.addInput(newInput)
            input = newInput

            if !outputsAdded { try addOutputs() }
            photoOutput.isAppleProRAWEnabled = photoOutput.isAppleProRAWSupported

            if let connection = videoOutput.connection(with: .video), connection.isVideoMirroringSupported {
                // 自拍时预览是镜像的，识别用的画面也要镜像，左右提示才对得上。
                connection.automaticallyAdjustsVideoMirroring = false
                connection.isVideoMirrored = lens.isFront
            }
        } catch {
            session.commitConfiguration()
            throw error
        }
        session.commitConfiguration()

        // 提交之后 activeFormat 才确定，这时再设最大像素。
        if let largest = lens.device.activeFormat.supportedMaxPhotoDimensions.max(by: { $0.pixels < $1.pixels }) {
            photoOutput.maxPhotoDimensions = largest
        }
        applyCaptureAngle()
        resetToAutomatic(lens.device)
    }

    private func addOutputs() throws {
        guard session.canAddOutput(photoOutput), session.canAddOutput(videoOutput) else {
            throw CameraError.cannotConfigure
        }
        session.addOutput(photoOutput)
        photoOutput.maxPhotoQualityPrioritization = .quality

        videoOutput.videoSettings = [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_420YpCbCr8BiPlanarFullRange,
        ]
        videoOutput.alwaysDiscardsLateVideoFrames = true
        videoOutput.setSampleBufferDelegate(self, queue: videoQueue)
        session.addOutput(videoOutput)
        outputsAdded = true
    }

    private func capabilities(of device: AVCaptureDevice) -> CameraCapabilities {
        let format = device.activeFormat
        var result = CameraCapabilities()
        result.isoRange = Double(format.minISO)...Double(format.maxISO)
        result.shutterRange = format.minExposureDuration.seconds...format.maxExposureDuration.seconds
        result.evRange = max(-3, Double(device.minExposureTargetBias))...min(3, Double(device.maxExposureTargetBias))
        result.supportsManualExposure = device.isExposureModeSupported(.custom)
        result.supportsManualFocus = device.isLockingFocusWithCustomLensPositionSupported
        result.supportsManualWhiteBalance = device.isLockingWhiteBalanceWithCustomDeviceGainsSupported
        result.supportsRAW = rawFormat() != nil
        result.supportsFlash = photoOutput.supportedFlashModes.contains(.on)
        result.maxZoom = min(8, Double(device.maxAvailableVideoZoomFactor))
        let halfAngle = Double(format.videoFieldOfView) / 2 * .pi / 180
        if halfAngle > 0 { result.tanHalfLongSide = tan(halfAngle) }
        return result
    }

    // MARK: - 方向

    func setCaptureAngle(_ angle: CGFloat) {
        sessionQueue.async {
            self.captureAngle = angle
            self.applyCaptureAngle()
        }
    }

    private func applyCaptureAngle() {
        let connections = [photoOutput.connection(with: .video), videoOutput.connection(with: .video)]
        for connection in connections.compactMap({ $0 })
        where connection.isVideoRotationAngleSupported(captureAngle) && connection.videoRotationAngle != captureAngle {
            connection.videoRotationAngle = captureAngle
        }
    }

    // MARK: - 曝光、对焦、白平衡、变焦

    func setAutoExposure() {
        withDevice { device in
            self.exposureIsManual = false
            if device.isExposureModeSupported(.continuousAutoExposure) {
                device.exposureMode = .continuousAutoExposure
            }
        }
    }

    /// 自动曝光时快门最慢放到多少秒，nil 表示由系统决定。
    func setSlowestShutter(_ seconds: Double?) {
        withDevice { device in
            guard let seconds else {
                device.activeMaxExposureDuration = .invalid
                return
            }
            let format = device.activeFormat
            var limit = CMTime(seconds: seconds, preferredTimescale: 1_000_000_000)
            limit = CMTimeMaximum(limit, format.minExposureDuration)
            limit = CMTimeMinimum(limit, format.maxExposureDuration)
            device.activeMaxExposureDuration = limit
        }
    }

    func setManualExposure(iso: Double, shutter: Double) {
        withDevice { device in
            guard device.isExposureModeSupported(.custom) else { return }
            self.exposureIsManual = true
            let format = device.activeFormat
            let safeISO = min(max(Float(iso), format.minISO), format.maxISO)
            var duration = CMTime(seconds: shutter, preferredTimescale: 1_000_000_000)
            duration = CMTimeMaximum(duration, format.minExposureDuration)
            duration = CMTimeMinimum(duration, format.maxExposureDuration)
            device.setExposureModeCustom(duration: duration, iso: safeISO, completionHandler: nil)
        }
    }

    func setExposureBias(_ ev: Double) {
        withDevice { device in
            let bias = min(max(Float(ev), device.minExposureTargetBias), device.maxExposureTargetBias)
            device.setExposureTargetBias(bias, completionHandler: nil)
        }
    }

    func setAutoFocus() {
        withDevice { device in
            self.focusIsManual = false
            if device.isFocusModeSupported(.continuousAutoFocus) {
                device.focusMode = .continuousAutoFocus
            }
        }
    }

    /// - Parameter position: 0 最近，1 最远。
    func setManualFocus(_ position: Double) {
        withDevice { device in
            guard device.isLockingFocusWithCustomLensPositionSupported else { return }
            self.focusIsManual = true
            device.setFocusModeLocked(lensPosition: Float(min(max(position, 0), 1)), completionHandler: nil)
        }
    }

    func setAutoWhiteBalance() {
        withDevice { device in
            if device.isWhiteBalanceModeSupported(.continuousAutoWhiteBalance) {
                device.whiteBalanceMode = .continuousAutoWhiteBalance
            }
        }
    }

    func setWhiteBalance(temperature: Double) {
        withDevice { device in
            guard device.isLockingWhiteBalanceWithCustomDeviceGainsSupported else { return }
            let values = AVCaptureDevice.WhiteBalanceTemperatureAndTintValues(temperature: Float(temperature), tint: 0)
            var gains = device.deviceWhiteBalanceGains(for: values)
            let limit = device.maxWhiteBalanceGain
            gains.redGain = min(max(gains.redGain, 1), limit)
            gains.greenGain = min(max(gains.greenGain, 1), limit)
            gains.blueGain = min(max(gains.blueGain, 1), limit)
            device.setWhiteBalanceModeLocked(with: gains, completionHandler: nil)
        }
    }

    func setZoom(_ factor: Double) {
        withDevice { device in
            let upper = min(8, device.maxAvailableVideoZoomFactor)
            device.videoZoomFactor = min(max(CGFloat(factor), device.minAvailableVideoZoomFactor), upper)
        }
    }

    /// 点按对焦和测光。已经手动锁定的项目不会被改动。
    func focus(at devicePoint: CGPoint) {
        withDevice { device in
            self.setPointOfInterest(devicePoint, on: device, continuous: false)
            device.isSubjectAreaChangeMonitoringEnabled = true
        }
    }

    private func setPointOfInterest(_ point: CGPoint, on device: AVCaptureDevice, continuous: Bool) {
        if !focusIsManual {
            if device.isFocusPointOfInterestSupported { device.focusPointOfInterest = point }
            let mode: AVCaptureDevice.FocusMode = continuous ? .continuousAutoFocus : .autoFocus
            if device.isFocusModeSupported(mode) { device.focusMode = mode }
        }
        if !exposureIsManual {
            if device.isExposurePointOfInterestSupported { device.exposurePointOfInterest = point }
            if device.isExposureModeSupported(.continuousAutoExposure) {
                device.exposureMode = .continuousAutoExposure
            }
        }
    }

    private func resetToAutomatic(_ device: AVCaptureDevice) {
        exposureIsManual = false
        focusIsManual = false
        do {
            try device.lockForConfiguration()
        } catch {
            return
        }
        defer { device.unlockForConfiguration() }
        setPointOfInterest(CGPoint(x: 0.5, y: 0.5), on: device, continuous: true)
        if device.isWhiteBalanceModeSupported(.continuousAutoWhiteBalance) {
            device.whiteBalanceMode = .continuousAutoWhiteBalance
        }
        device.activeMaxExposureDuration = .invalid
        device.setExposureTargetBias(0, completionHandler: nil)
        device.videoZoomFactor = max(1, device.minAvailableVideoZoomFactor)
        device.isSubjectAreaChangeMonitoringEnabled = false
    }

    private func withDevice(_ change: @escaping (AVCaptureDevice) -> Void) {
        sessionQueue.async {
            guard let device = self.input?.device else { return }
            do {
                try device.lockForConfiguration()
            } catch {
                return
            }
            change(device)
            device.unlockForConfiguration()
        }
    }

    // MARK: - 拍照

    func capture(
        _ options: CaptureOptions,
        completion: @escaping @Sendable (Result<CapturedPhoto, Error>) -> Void
    ) {
        sessionQueue.async {
            guard self.session.isRunning,
                  let device = self.input?.device,
                  self.photoOutput.connection(with: .video)?.isActive == true else {
                completion(.failure(CameraError.notReady))
                return
            }
            let settings = self.photoSettings(for: options, device: device)
            let id = settings.uniqueID
            let processor = PhotoProcessor { [weak self] result in
                completion(result)
                self?.sessionQueue.async { self?.processors[id] = nil }
            }
            self.processors[id] = processor
            self.photoOutput.capturePhoto(with: settings, delegate: processor)
        }
    }

    func capture(_ options: CaptureOptions) async throws -> CapturedPhoto {
        try await withCheckedThrowingContinuation { continuation in
            capture(options) { continuation.resume(with: $0) }
        }
    }

    private func photoSettings(for options: CaptureOptions, device: AVCaptureDevice) -> AVCapturePhotoSettings {
        let codec: AVVideoCodecType = photoOutput.availablePhotoCodecTypes.contains(.hevc) ? .hevc : .jpeg
        let processedFormat: [String: Any] = [AVVideoCodecKey: codec]

        // Bayer RAW 不支持数码变焦。
        let isUnzoomed = abs(device.videoZoomFactor - 1) < 0.001
        if options.raw, isUnzoomed, let raw = rawFormat() {
            let settings = AVCapturePhotoSettings(rawPixelFormatType: raw, processedFormat: processedFormat)
            if AVCapturePhotoOutput.isAppleProRAWPixelFormat(raw) {
                settings.photoQualityPrioritization = .quality
                settings.maxPhotoDimensions = photoOutput.maxPhotoDimensions
            } else {
                settings.photoQualityPrioritization = .speed
            }
            return settings
        }

        let settings = AVCapturePhotoSettings(format: processedFormat)
        // 手动曝光时不做多帧合成，拍出来的就是设定的参数。
        // 夜景靠我们自己合成多张，单张不用等系统做最慢的处理。
        if options.manualExposure || options.style == .burst {
            settings.photoQualityPrioritization = .speed
        } else {
            settings.photoQualityPrioritization = options.style == .night ? .balanced : .quality
        }
        if !options.manualExposure, photoOutput.supportedFlashModes.contains(options.flash) {
            settings.flashMode = options.flash
        }
        // 日常照片最高用 2400 万像素，4800 万只留给 RAW，否则文件很大、拍得也慢。
        // 连拍和夜景用 1200 万，拍得快，合成时也省内存。
        let pixelLimit = options.style.isRapid ? 13_000_000 : 25_000_000
        let everyday = device.activeFormat.supportedMaxPhotoDimensions
            .filter { $0.pixels <= pixelLimit }
            .max { $0.pixels < $1.pixels }
        if let everyday { settings.maxPhotoDimensions = everyday }
        return settings
    }

    /// 优先用 ProRAW（Pro 机型），没有就用 Bayer RAW。
    private func rawFormat() -> OSType? {
        let formats = photoOutput.availableRawPhotoPixelFormatTypes
        return formats.first { AVCapturePhotoOutput.isAppleProRAWPixelFormat($0) }
            ?? formats.first { AVCapturePhotoOutput.isBayerRAWPixelFormat($0) }
    }

    // MARK: - 通知

    @objc private func sessionRuntimeError(_ notification: Notification) {
        sessionQueue.async {
            if self.shouldRun, self.input != nil, !self.session.isRunning { self.session.startRunning() }
        }
    }

    /// 点按对焦之后画面大幅变化，就恢复成自动对焦。
    @objc private func subjectAreaDidChange(_ notification: Notification) {
        withDevice { device in
            self.setPointOfInterest(CGPoint(x: 0.5, y: 0.5), on: device, continuous: true)
            device.isSubjectAreaChangeMonitoringEnabled = false
        }
    }
}

extension CameraService: AVCaptureVideoDataOutputSampleBufferDelegate {
    func captureOutput(
        _ output: AVCaptureOutput,
        didOutput sampleBuffer: CMSampleBuffer,
        from connection: AVCaptureConnection
    ) {
        guard let buffer = CMSampleBufferGetImageBuffer(sampleBuffer),
              let deviceInput = connection.inputPorts.first?.input as? AVCaptureDeviceInput else { return }
        onFrame?(buffer, deviceInput.device)
    }
}

/// 收集一次拍摄产生的 HEIC 和 RAW 数据。
private final class PhotoProcessor: NSObject, AVCapturePhotoCaptureDelegate {
    private var photo = CapturedPhoto()
    private var failure: Error?
    private let completion: (Result<CapturedPhoto, Error>) -> Void

    init(completion: @escaping (Result<CapturedPhoto, Error>) -> Void) {
        self.completion = completion
    }

    func photoOutput(_ output: AVCapturePhotoOutput, didFinishProcessingPhoto photo: AVCapturePhoto, error: Error?) {
        if let error {
            failure = error
            return
        }
        if photo.isRawPhoto {
            self.photo.raw = photo.fileDataRepresentation()
        } else {
            self.photo.processed = photo.fileDataRepresentation()
        }
    }

    func photoOutput(
        _ output: AVCapturePhotoOutput,
        didFinishCaptureFor resolvedSettings: AVCaptureResolvedPhotoSettings,
        error: Error?
    ) {
        if photo.processed != nil || photo.raw != nil {
            completion(.success(photo))
        } else {
            completion(.failure(error ?? failure ?? CameraError.emptyPhoto))
        }
    }
}

private extension CMVideoDimensions {
    var pixels: Int { Int(width) * Int(height) }
}
