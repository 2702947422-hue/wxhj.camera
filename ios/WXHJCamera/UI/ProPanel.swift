import SwiftUI

/// 专业参数面板：选一项，用滑杆调，点“自动”恢复。
struct ProPanel: View {
    @ObservedObject var model: CameraViewModel
    @State private var selected: ProParameter = .exposureBias

    var body: some View {
        VStack(spacing: 10) {
            HStack(spacing: 0) {
                ForEach(ProParameter.allCases) { parameter in
                    parameterButton(parameter)
                }
            }
            if isSupported(selected) {
                HStack(spacing: 12) {
                    Slider(value: sliderBinding, in: 0...1)
                        .tint(.yellow)
                        .accessibilityLabel(selected.title)
                        .accessibilityValue(valueText(selected))
                    Button("自动") { model.resetToAuto(selected) }
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(model.isManual(selected) ? Color.yellow : Color.gray)
                        .disabled(!model.isManual(selected))
                }
            } else {
                Text("这颗镜头不支持调\(selected.title)")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
        .padding(.horizontal, 16)
    }

    private func parameterButton(_ parameter: ProParameter) -> some View {
        Button {
            selected = parameter
        } label: {
            VStack(spacing: 2) {
                Text(parameter.title)
                    .font(.caption2)
                    .foregroundStyle(Color.gray)
                Text(valueText(parameter))
                    .font(.footnote.monospacedDigit().weight(.semibold))
                    .foregroundStyle(model.isManual(parameter) ? Color.yellow : Color.white)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 6)
            .background(
                selected == parameter ? Color.white.opacity(0.15) : Color.clear,
                in: RoundedRectangle(cornerRadius: 8)
            )
        }
        .buttonStyle(.plain)
    }

    private func isSupported(_ parameter: ProParameter) -> Bool {
        switch parameter {
        case .exposureBias: return true
        case .iso, .shutter: return model.capabilities.supportsManualExposure
        case .focus: return model.capabilities.supportsManualFocus
        case .whiteBalance: return model.capabilities.supportsManualWhiteBalance
        }
    }

    private func valueText(_ parameter: ProParameter) -> String {
        switch parameter {
        case .exposureBias:
            return String(format: "%+.1f", model.exposureBias)
        case .iso:
            return "\(Int(model.iso.rounded()))"
        case .shutter:
            return Self.shutterText(model.shutter)
        case .focus:
            return model.isFocusManual ? String(format: "%.2f", model.focusPosition) : "自动"
        case .whiteBalance:
            return model.isWhiteBalanceManual ? "\(Int(model.temperature))K" : "自动"
        }
    }

    static func shutterText(_ seconds: Double) -> String {
        guard seconds > 0 else { return "-" }
        if seconds >= 0.3 { return String(format: "%.1f秒", seconds) }
        return "1/\(Int((1 / seconds).rounded()))"
    }

    // MARK: - 滑杆

    /// 滑杆统一用 0...1，ISO 和快门按倍数变化，手感才均匀。
    private var sliderBinding: Binding<Double> {
        let model = self.model
        let capabilities = model.capabilities
        switch selected {
        case .exposureBias:
            let scale = SliderScale(range: capabilities.evRange, isLogarithmic: false)
            return Binding(
                get: { scale.position(of: model.exposureBias) },
                set: { model.setExposureBias((scale.value(at: $0) * 10).rounded() / 10) }
            )
        case .iso:
            let scale = SliderScale(range: capabilities.isoRange, isLogarithmic: true)
            return Binding(
                get: { scale.position(of: model.iso) },
                set: { model.setISO(scale.value(at: $0)) }
            )
        case .shutter:
            let scale = SliderScale(range: capabilities.shutterRange, isLogarithmic: true)
            return Binding(
                get: { scale.position(of: model.shutter) },
                set: { model.setShutter(scale.value(at: $0)) }
            )
        case .focus:
            return Binding(
                get: { model.focusPosition },
                set: { model.setFocusPosition($0) }
            )
        case .whiteBalance:
            let scale = SliderScale(range: 2500...9000, isLogarithmic: false)
            return Binding(
                get: { scale.position(of: model.temperature) },
                set: { model.setTemperature((scale.value(at: $0) / 50).rounded() * 50) }
            )
        }
    }
}

struct SliderScale {
    let range: ClosedRange<Double>
    let isLogarithmic: Bool

    func value(at position: Double) -> Double {
        let lower = range.lowerBound
        let upper = range.upperBound
        if isLogarithmic, lower > 0 {
            return lower * pow(upper / lower, position)
        }
        return lower + (upper - lower) * position
    }

    func position(of value: Double) -> Double {
        let lower = range.lowerBound
        let upper = range.upperBound
        guard upper > lower else { return 0 }
        let clamped = min(max(value, lower), upper)
        if isLogarithmic, lower > 0 {
            return log(clamped / lower) / log(upper / lower)
        }
        return (clamped - lower) / (upper - lower)
    }
}
