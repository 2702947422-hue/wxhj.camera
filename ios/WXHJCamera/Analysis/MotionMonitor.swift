import Combine
import CoreMotion
import Foundation

struct DeviceAttitude: Equatable {
    /// 歪了多少度，正数是向右（顺时针）歪。手机接近放平时没有意义，为 nil。
    var tilt: Double?
    /// 后置镜头的俯仰角，正数朝上，负数朝下。
    var pitch: Double

    /// CoreMotion 的重力方向：x 指向屏幕右边，y 指向屏幕上边，z 从屏幕指向用户。
    init(gravityX: Double, gravityY: Double, gravityZ: Double) {
        pitch = asin(min(max(gravityZ, -1), 1)) * 180 / .pi
        if abs(gravityZ) > 0.85 {
            tilt = nil
        } else {
            let angle = atan2(gravityX, -gravityY) * 180 / .pi
            // 竖着拿、横着拿都算正，只看离最近的 90 度差多少。
            tilt = angle - (angle / 90).rounded() * 90
        }
    }
}

@MainActor
final class MotionMonitor: ObservableObject {
    @Published private(set) var attitude: DeviceAttitude?

    /// 手机晃动的速度，度每秒，已经平滑过。
    private(set) var shake: Double?

    private let manager = CMMotionManager()

    func start() {
        guard manager.isDeviceMotionAvailable, !manager.isDeviceMotionActive else { return }
        manager.deviceMotionUpdateInterval = 1.0 / 20
        manager.startDeviceMotionUpdates(to: .main) { [weak self] motion, _ in
            guard let motion else { return }
            let gravity = motion.gravity
            let rate = motion.rotationRate
            let speed = (rate.x * rate.x + rate.y * rate.y + rate.z * rate.z).squareRoot() * 180 / .pi
            let attitude = DeviceAttitude(gravityX: gravity.x, gravityY: gravity.y, gravityZ: gravity.z)
            Task { @MainActor in
                guard let self else { return }
                self.shake = self.shake.map { $0 * 0.8 + speed * 0.2 } ?? speed
                self.attitude = attitude
            }
        }
    }

    func stop() {
        manager.stopDeviceMotionUpdates()
        shake = nil
    }
}
