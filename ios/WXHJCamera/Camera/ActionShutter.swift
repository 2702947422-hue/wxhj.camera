import Foundation

/// 抓拍模式允许的最慢快门。系统在这个限制内自动曝光，亮度主要靠 ISO 补。
enum ActionShutter {
    static let fast = 1.0 / 500
    static let slow = 1.0 / 125

    /// ISO 用到头还是太暗，才放慢一档；光线回来了再恢复。
    static func limit(current: Double, brightness: Double, iso: Double, maxISO: Double) -> Double {
        if current == fast, brightness < 0.25, iso >= maxISO * 0.9 { return slow }
        // 快门快 4 倍，ISO 就要高 4 倍，留出余量才切换，避免来回跳。
        if current == slow, iso * 4 < maxISO * 0.6 { return fast }
        return current
    }
}
