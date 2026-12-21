import XCTest
@testable import WXHJCamera

final class DeviceAttitudeTests: XCTestCase {
    func testUprightPhoneIsLevel() throws {
        let attitude = DeviceAttitude(gravityX: 0, gravityY: -1, gravityZ: 0)
        XCTAssertEqual(try XCTUnwrap(attitude.tilt), 0, accuracy: 0.001)
        XCTAssertEqual(attitude.pitch, 0, accuracy: 0.001)
    }

    func testClockwiseTiltIsPositive() throws {
        let radians = 10.0 * .pi / 180
        let attitude = DeviceAttitude(gravityX: sin(radians), gravityY: -cos(radians), gravityZ: 0)
        XCTAssertEqual(try XCTUnwrap(attitude.tilt), 10, accuracy: 0.001)
    }

    func testLandscapeIsAlsoLevel() throws {
        let attitude = DeviceAttitude(gravityX: -1, gravityY: 0, gravityZ: 0)
        XCTAssertEqual(try XCTUnwrap(attitude.tilt), 0, accuracy: 0.001)
    }

    func testPhoneFlatOnTablePointsDown() {
        let attitude = DeviceAttitude(gravityX: 0, gravityY: 0, gravityZ: -1)
        XCTAssertNil(attitude.tilt)
        XCTAssertEqual(attitude.pitch, -90, accuracy: 0.001)
    }
}
