import Foundation

// 本目录只依赖 Foundation，不碰相机和界面，方便单独测试，也方便以后移植到安卓。
// 所有坐标都是“用户眼里摆正的画面”，范围 0...1，原点在左上角，y 向下。

struct NormRect: Equatable {
    var x: Double
    var y: Double
    var width: Double
    var height: Double

    var minX: Double { x }
    var maxX: Double { x + width }
    var minY: Double { y }
    var maxY: Double { y + height }
    var midX: Double { x + width / 2 }
    var midY: Double { y + height / 2 }
    var area: Double { width * height }

    init(x: Double, y: Double, width: Double, height: Double) {
        self.x = x
        self.y = y
        self.width = width
        self.height = height
    }

    init(minX: Double, minY: Double, maxX: Double, maxY: Double) {
        self.init(x: minX, y: minY, width: maxX - minX, height: maxY - minY)
    }

    func union(_ other: NormRect) -> NormRect {
        NormRect(
            minX: min(minX, other.minX),
            minY: min(minY, other.minY),
            maxX: max(maxX, other.maxX),
            maxY: max(maxY, other.maxY)
        )
    }

    func contains(x px: Double, y py: Double) -> Bool {
        px >= minX && px <= maxX && py >= minY && py <= maxY
    }
}

struct PersonObservation: Equatable {
    /// 人在画面里可见的范围，顶部到头顶。
    var box: NormRect
    /// 头顶到下巴的高度，占画面高度的比例。
    var headHeight: Double
    var feetVisible: Bool
    /// 脸朝画面哪边：负数朝左，正数朝右，0 是正对镜头，nil 是看不出来。
    var lookDirection: Double?

    var headTop: Double { box.minY }
}

struct LightReading: Equatable {
    /// 平均亮度，0 全黑，1 全白。
    var mean: Double
    /// 过曝像素的比例。
    var highlightClip: Double
    var faceMean: Double?
    var histogram: [Double]
}

struct SceneObservation: Equatable {
    var people: [PersonObservation] = []
    /// 没有人时，画面里最显眼的物体。
    var salient: NormRect?
    /// 手机歪了多少度，正数表示手机向右（顺时针）歪。手机放平时为 nil。
    var tiltDegrees: Double?
    /// 镜头俯仰角，正数是仰拍，负数是俯拍。前置镜头不适用，为 nil。
    var pitchDegrees: Double?
    /// 画面纵向视角一半的正切值，用来推算地平线位置。
    var tanHalfVerticalFOV: Double?
    var light: LightReading?
}

enum ShootingGoal: String, CaseIterable, Identifiable {
    case auto
    case fullBody
    case halfBody
    case closeUp
    case scenery
    case food

    var id: String { rawValue }

    var title: String {
        switch self {
        case .auto: return "自动"
        case .fullBody: return "全身"
        case .halfBody: return "半身"
        case .closeUp: return "特写"
        case .scenery: return "风景"
        case .food: return "美食"
        }
    }
}

enum AdviceKind: String, CaseIterable {
    case findSubject
    case moreLight
    case tooBright
    case backlit
    case stepBack
    case moveCloser
    case lowerPhone
    case raisePhone
    case aimUp
    case aimDown
    case aimLeft
    case aimRight
    case turnLeft
    case turnRight
    case perfect
}

struct Advice: Equatable {
    var kind: AdviceKind
    /// 读出来的话，要短，听完就能照做。
    var spoken: String
    /// 显示在屏幕上的原因，让用户顺便学会构图。
    var reason: String
}
