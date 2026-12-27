import SwiftUI

/// 叠在取景画面上的九宫格、水平线和提示。
///
/// 界面锁定竖屏；用户横着拿手机时，整层跟着转，文字始终是正的。
struct GuideOverlay: View {
    let advice: Advice?
    let isGridOn: Bool
    let quarterTurns: Int
    let countdown: Int?
    let note: String?
    @ObservedObject var motion: MotionMonitor

    var body: some View {
        GeometryReader { proxy in
            let size = proxy.size
            let isSideways = quarterTurns % 2 == 1
            ZStack {
                if isGridOn {
                    GridLines().stroke(Color.white.opacity(0.35), lineWidth: 0.7)
                }
                if let tilt = motion.attitude?.tilt {
                    LevelLine(tilt: tilt)
                }
                if let advice {
                    AdviceArrow(kind: advice.kind)
                    VStack {
                        AdviceBubble(advice: advice)
                        Spacer()
                    }
                    .padding(12)
                }
                if let countdown {
                    Text("\(countdown)")
                        .font(.system(size: 120, weight: .bold))
                        .foregroundStyle(Color.white)
                        .shadow(color: .black, radius: 12)
                }
                if let note { NoteBubble(text: note) }
            }
            .frame(
                width: isSideways ? size.height : size.width,
                height: isSideways ? size.width : size.height
            )
            .rotationEffect(.degrees(Double(quarterTurns) * 90))
            .position(x: size.width / 2, y: size.height / 2)
        }
        .allowsHitTesting(false)
        .animation(.easeOut(duration: 0.2), value: advice)
    }
}

/// 画面下方的一行字：模式说明或拍摄进度。
private struct NoteBubble: View {
    let text: String

    var body: some View {
        VStack {
            Spacer()
            Text(text)
                .font(.subheadline)
                .multilineTextAlignment(.center)
                .foregroundStyle(Color.white)
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
                .background(Color.black.opacity(0.6), in: RoundedRectangle(cornerRadius: 12))
        }
        .padding(.horizontal, 12)
        // 下面留给镜头按钮。
        .padding(.bottom, 64)
    }
}

private struct GridLines: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        for index in 1...2 {
            let x = rect.width * CGFloat(index) / 3
            let y = rect.height * CGFloat(index) / 3
            path.move(to: CGPoint(x: x, y: 0))
            path.addLine(to: CGPoint(x: x, y: rect.height))
            path.move(to: CGPoint(x: 0, y: y))
            path.addLine(to: CGPoint(x: rect.width, y: y))
        }
        return path
    }
}

private struct LevelLine: View {
    let tilt: Double

    private var isLevel: Bool { abs(tilt) < 1 }

    var body: some View {
        Capsule()
            .fill(isLevel ? Color.green : Color.white)
            .frame(width: 110, height: 2)
            // 手机向右歪，真实的水平线在屏幕里就向左歪。
            .rotationEffect(.degrees(isLevel ? 0 : -tilt))
            .opacity(abs(tilt) < 25 ? 0.9 : 0)
    }
}

private struct AdviceBubble: View {
    let advice: Advice

    private var isPerfect: Bool { advice.kind == .perfect }

    var body: some View {
        VStack(spacing: 4) {
            Text(advice.spoken)
                .font(.title3.weight(.semibold))
            Text(advice.reason)
                .font(.footnote)
                .opacity(0.85)
        }
        .multilineTextAlignment(.center)
        .foregroundStyle(isPerfect ? Color.black : Color.white)
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .background(
            isPerfect ? Color.green : Color.black.opacity(0.6),
            in: RoundedRectangle(cornerRadius: 14)
        )
    }
}

private struct AdviceArrow: View {
    let kind: AdviceKind

    private var symbol: String? {
        switch kind {
        case .aimLeft: return "arrow.left"
        case .aimRight: return "arrow.right"
        case .aimUp, .raisePhone: return "arrow.up"
        case .aimDown, .lowerPhone: return "arrow.down"
        case .moveCloser: return "plus.magnifyingglass"
        case .stepBack: return "minus.magnifyingglass"
        case .turnLeft: return "rotate.left"
        case .turnRight: return "rotate.right"
        case .findSubject, .moreLight, .tooBright, .backlit, .gather, .layFlat, .holdSteady, .perfect:
            return nil
        }
    }

    private var alignment: Alignment {
        switch kind {
        case .aimLeft: return .leading
        case .aimRight: return .trailing
        case .aimDown, .lowerPhone: return .bottom
        default: return .center
        }
    }

    var body: some View {
        if let symbol {
            Image(systemName: symbol)
                .font(.system(size: 44, weight: .bold))
                .foregroundStyle(Color.yellow)
                .shadow(color: .black.opacity(0.6), radius: 4)
                .padding(20)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: alignment)
        }
    }
}

struct HistogramView: View {
    let values: [Double]

    var body: some View {
        Canvas { context, size in
            guard !values.isEmpty else { return }
            let barWidth = size.width / CGFloat(values.count)
            for (index, value) in values.enumerated() {
                // 开方让暗部和亮部的小柱子也看得见。
                let height = size.height * CGFloat(value.squareRoot())
                let bar = CGRect(
                    x: CGFloat(index) * barWidth,
                    y: size.height - height,
                    width: barWidth,
                    height: height
                )
                context.fill(Path(bar), with: .color(.white.opacity(0.8)))
            }
        }
        .frame(width: 72, height: 30)
        .background(Color.white.opacity(0.1), in: RoundedRectangle(cornerRadius: 4))
        .accessibilityHidden(true)
    }
}
