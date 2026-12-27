import SwiftUI

struct CameraScreen: View {
    @StateObject private var model = CameraViewModel()
    @Environment(\.scenePhase) private var scenePhase
    @State private var isProPanelOpen = false
    @State private var zoomAtPinchStart: Double?
    @State private var focusPoint: CGPoint?

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            if model.access == .denied {
                PermissionView()
            } else {
                VStack(spacing: 12) {
                    topBar
                    viewfinder
                    goalPicker
                    if isProPanelOpen { ProPanel(model: model) }
                    Spacer(minLength: 0)
                    shutterRow
                }
                .padding(.vertical, 8)
            }
        }
        .preferredColorScheme(.dark)
        .statusBarHidden()
        .task(id: scenePhase) {
            switch scenePhase {
            case .active: await model.start()
            case .background: model.stop()
            default: break
            }
        }
        .fullScreenCover(isPresented: $model.isViewingPhoto) {
            if let photo = model.latestPhoto {
                PhotoViewer(image: photo) { model.isViewingPhoto = false }
            }
        }
        .alert("提示", isPresented: isShowingError) {
            Button("知道了", role: .cancel) {}
        } message: {
            Text(model.errorMessage ?? "")
        }
    }

    private var isShowingError: Binding<Bool> {
        Binding(
            get: { model.errorMessage != nil },
            set: { if !$0 { model.errorMessage = nil } }
        )
    }

    // MARK: - 顶部开关

    private var topBar: some View {
        HStack(spacing: 6) {
            ToggleIcon(
                symbol: model.isVoiceOn ? "speaker.wave.2.fill" : "speaker.slash.fill",
                label: "语音提示",
                isOn: model.isVoiceOn
            ) { model.isVoiceOn.toggle() }

            ToggleIcon(symbol: "grid", label: "九宫格", isOn: model.isGridOn) { model.isGridOn.toggle() }

            if model.isFlashAvailable {
                ToggleIcon(
                    symbol: model.isFlashOn ? "bolt.fill" : "bolt.slash.fill",
                    label: "闪光灯",
                    isOn: model.isFlashOn
                ) { model.isFlashOn.toggle() }
            }

            if model.goal.style == .timer {
                Button { model.toggleTimer() } label: {
                    Text("\(model.timerSeconds)秒")
                        .font(.footnote.weight(.bold))
                        .foregroundStyle(Color.yellow)
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel("倒计时 \(model.timerSeconds) 秒")
            }

            if model.isRAWAvailable {
                Button { model.toggleRAW() } label: {
                    Text("RAW")
                        .font(.footnote.weight(.bold))
                        .foregroundStyle(model.isRAWOn ? Color.yellow : Color.gray)
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel("RAW 格式")
                .accessibilityValue(model.isRAWOn ? "开" : "关")
            }

            Spacer()
            HistogramView(values: model.histogram)
        }
        .padding(.horizontal, 12)
    }

    // MARK: - 取景

    private var viewfinder: some View {
        ZStack(alignment: .bottom) {
            CameraPreview(view: model.previewView)
                .gesture(tapToFocus)
                .simultaneousGesture(pinchToZoom)

            if model.isCapturing {
                Color.black.opacity(0.4).allowsHitTesting(false)
            }

            GuideOverlay(
                advice: model.advice,
                isGridOn: model.isGridOn,
                quarterTurns: model.quarterTurns,
                countdown: model.countdown,
                note: model.note,
                motion: model.motion
            )

            if let focusPoint {
                RoundedRectangle(cornerRadius: 4)
                    .stroke(Color.yellow, lineWidth: 1.5)
                    .frame(width: 70, height: 70)
                    .position(focusPoint)
                    .allowsHitTesting(false)
            }

            lensPicker.padding(.bottom, 10)
        }
        .aspectRatio(3.0 / 4.0, contentMode: .fit)
        .clipped()
        .task(id: focusPoint) {
            guard focusPoint != nil else { return }
            try? await Task.sleep(nanoseconds: 1_200_000_000)
            if !Task.isCancelled { focusPoint = nil }
        }
    }

    private var tapToFocus: some Gesture {
        SpatialTapGesture().onEnded { value in
            focusPoint = value.location
            model.focus(atLayerPoint: value.location)
        }
    }

    private var pinchToZoom: some Gesture {
        MagnifyGesture()
            .onChanged { value in
                let start = zoomAtPinchStart ?? model.zoom
                zoomAtPinchStart = start
                model.setZoom(start * Double(value.magnification))
            }
            .onEnded { _ in zoomAtPinchStart = nil }
    }

    @ViewBuilder
    private var lensPicker: some View {
        if let current = model.currentLens, !current.isFront, model.lenses.count > 1 {
            HStack(spacing: 8) {
                ForEach(model.lenses) { lens in
                    Button { model.select(lens) } label: {
                        Text(lens.label)
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(lens == current ? Color.yellow : Color.white)
                            .frame(width: 44, height: 44)
                            .background(Color.black.opacity(0.5), in: Circle())
                    }
                }
            }
        }
    }

    // MARK: - 拍什么

    private var goalPicker: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 0) {
                    ForEach(ShootingGoal.allCases) { goal in
                        goalButton(goal)
                    }
                }
                .padding(.horizontal, 8)
            }
            .onChange(of: model.goal) { _, goal in
                withAnimation { proxy.scrollTo(goal.id, anchor: .center) }
            }
        }
        .frame(height: 44)
    }

    private func goalButton(_ goal: ShootingGoal) -> some View {
        let isSelected = model.goal == goal
        return Button { model.setGoal(goal) } label: {
            Text(goal.title)
                .font(.subheadline.weight(isSelected ? .bold : .regular))
                .foregroundStyle(isSelected ? Color.yellow : Color.white)
                .padding(.horizontal, 12)
                .frame(minHeight: 44)
        }
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }

    // MARK: - 底部

    private var shutterRow: some View {
        HStack {
            Button { model.isViewingPhoto = true } label: { thumbnail }
                .disabled(model.latestPhoto == nil || model.isCapturing || model.countdown != nil)
                .accessibilityLabel("查看照片")
                .frame(maxWidth: .infinity)

            Button { model.capture() } label: {
                ZStack {
                    Circle().stroke(Color.white, lineWidth: 4).frame(width: 76, height: 76)
                    if model.countdown == nil {
                        Circle()
                            .fill(model.advice?.kind == .perfect ? Color.green : Color.white)
                            .frame(width: 62, height: 62)
                    } else {
                        RoundedRectangle(cornerRadius: 6).fill(Color.red).frame(width: 28, height: 28)
                    }
                }
            }
            .disabled(model.isCapturing || model.currentLens == nil)
            .accessibilityLabel(model.countdown == nil ? "拍照" : "取消倒计时")

            HStack(spacing: 4) {
                ToggleIcon(symbol: "slider.horizontal.3", label: "专业参数", isOn: isProPanelOpen) {
                    withAnimation(.easeOut(duration: 0.2)) { isProPanelOpen.toggle() }
                }
                ToggleIcon(symbol: "arrow.triangle.2.circlepath.camera", label: "切换前后镜头", isOn: false) {
                    model.flipCamera()
                }
            }
            .frame(maxWidth: .infinity)
        }
        .padding(.horizontal, 12)
    }

    private var thumbnail: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 8).fill(Color.white.opacity(0.1))
            if let image = model.thumbnail {
                Image(uiImage: image).resizable().scaledToFill()
            }
        }
        .frame(width: 52, height: 52)
        .clipShape(RoundedRectangle(cornerRadius: 8))
    }
}

private struct ToggleIcon: View {
    let symbol: String
    let label: String
    let isOn: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: 18, weight: .medium))
                .foregroundStyle(isOn ? Color.yellow : Color.white)
                .frame(width: 44, height: 44)
        }
        .accessibilityLabel(label)
        .accessibilityAddTraits(isOn ? .isSelected : [])
    }
}

private struct PermissionView: View {
    @Environment(\.openURL) private var openURL

    var body: some View {
        VStack(spacing: 16) {
            Text("需要相机权限才能取景")
                .font(.headline)
            Button("去设置里打开") {
                if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
            }
            .buttonStyle(.borderedProminent)
        }
    }
}
