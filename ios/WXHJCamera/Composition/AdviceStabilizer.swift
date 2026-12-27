import Foundation

/// 把每秒好几条的判断变成不烦人的语音：
/// 判断稳定了才切换，两句话之间有间隔，同一句话最多重复几次。
struct AdviceStabilizer {
    struct Output: Equatable {
        var advice: Advice
        var shouldSpeak: Bool
        var changed: Bool
    }

    var holdTime: TimeInterval = 0.5
    var minimumGap: TimeInterval = 2.2
    var repeatGap: TimeInterval = 6
    var maximumRepeats = 3

    private(set) var current: Advice?
    private var candidate: AdviceKind?
    private var candidateSince: TimeInterval = 0
    private var lastSpokenAt: TimeInterval = -.infinity
    private var timesSpoken = 0

    /// 返回 nil 表示还没有稳定的判断。
    mutating func update(_ advice: Advice, now: TimeInterval) -> Output? {
        if candidate != advice.kind {
            candidate = advice.kind
            candidateSince = now
        }

        var changed = false
        if now - candidateSince >= holdTime {
            if current?.kind != advice.kind {
                changed = true
                timesSpoken = 0
            }
            current = advice
        }

        guard let current else { return nil }
        let speak = shouldSpeak(current, now: now)
        if speak {
            lastSpokenAt = now
            timesSpoken += 1
        }
        return Output(advice: current, shouldSpeak: speak, changed: changed)
    }

    /// 正在说别的话，这几秒先不要插嘴。
    mutating func holdSpeech(now: TimeInterval, seconds: TimeInterval) {
        lastSpokenAt = now + seconds - minimumGap
    }

    mutating func reset() {
        current = nil
        candidate = nil
        timesSpoken = 0
    }

    private func shouldSpeak(_ advice: Advice, now: TimeInterval) -> Bool {
        let elapsed = now - lastSpokenAt
        if timesSpoken == 0 { return elapsed >= minimumGap }
        if advice.kind == .perfect { return false }
        return timesSpoken < maximumRepeats && elapsed >= repeatGap
    }
}
