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
    /// 手机晃动的速度，度每秒。没有陀螺仪时为 nil。
    var shake: Double?
    var light: LightReading?
}

/// 按下快门后怎么拍。
enum CaptureStyle {
    case single
    /// 连拍几张合成一张，减少噪点。
    case night
    /// 高速快门连拍，每张都保存。
    case burst
    /// 倒计时后连拍，每张都保存。
    case timer

    var shots: Int {
        switch self {
        case .single: return 1
        case .night, .burst: return 5
        case .timer: return 3
        }
    }

    /// 要拍得快的模式，不支持 RAW 和闪光灯。
    var isRapid: Bool { self == .night || self == .burst }
}

enum ShootingGoal: String, CaseIterable, Identifiable {
    case auto
    case night
    case fullBody
    case halfBody
    case closeUp
    case group
    case action
    case scenery
    case architecture
    case food
    case flatLay

    var id: String { rawValue }

    var title: String {
        switch self {
        case .auto: return "自动"
        case .night: return "夜景"
        case .fullBody: return "全身"
        case .halfBody: return "半身"
        case .closeUp: return "特写"
        case .group: return "合影"
        case .action: return "抓拍"
        case .scenery: return "风景"
        case .architecture: return "建筑"
        case .food: return "美食"
        case .flatLay: return "俯拍"
        }
    }

    var style: CaptureStyle {
        switch self {
        case .night: return .night
        case .action: return .burst
        case .group: return .timer
        default: return .single
        }
    }

    /// 选中时告诉用户这个模式怎么用。
    var hint: String? {
        switch self {
        case .night: return "夜景模式，按下快门后拿稳别动，等几秒"
        case .group: return "合影模式，倒计时后连拍三张，不怕有人闭眼"
        case .action: return "抓拍模式，拍孩子、宠物和运动，一次连拍五张"
        case .architecture: return "建筑模式，手机端平，楼才不会往后倒"
        case .flatLay: return "俯拍模式，手机放平，正对下面拍文件或摆盘"
        default: return nil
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
    case gather
    case layFlat
    case holdSteady
    case perfect
}

struct Advice: Equatable {
    var kind: AdviceKind
    /// 读出来的话，要短，听完就能照做。
    var spoken: String
    /// 显示在屏幕上的原因，让用户顺便学会构图。
    var reason: String
}
