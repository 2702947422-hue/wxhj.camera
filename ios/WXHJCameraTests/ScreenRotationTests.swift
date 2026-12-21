import XCTest
@testable import WXHJCamera

final class ScreenRotationTests: XCTestCase {
    func testPortraitNeedsNoRotation() {
        XCTAssertEqual(ScreenRotation.quarterTurns(captureAngle: 90, previewAngle: 90, isFront: false), 0)
        XCTAssertEqual(ScreenRotation.quarterTurns(captureAngle: 90, previewAngle: 90, isFront: true), 0)
    }

    func testPhoneTurnedCounterClockwise() {
        // 手机逆时针横过来：后置传感器角度是 0，前置是 180，提示都要顺时针转 90 度。
        XCTAssertEqual(ScreenRotation.quarterTurns(captureAngle: 0, previewAngle: 90, isFront: false), 1)
        XCTAssertEqual(ScreenRotation.quarterTurns(captureAngle: 180, previewAngle: 90, isFront: true), 1)
    }

    func testPhoneTurnedClockwise() {
        XCTAssertEqual(ScreenRotation.quarterTurns(captureAngle: 180, previewAngle: 90, isFront: false), 3)
        XCTAssertEqual(ScreenRotation.quarterTurns(captureAngle: 0, previewAngle: 90, isFront: true), 3)
    }
}
