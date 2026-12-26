import XCTest
@testable import WXHJCamera

final class PhotoPreviewTests: XCTestCase {
    func testLargePhotoIsScaledDownKeepingItsShape() {
        let size = PhotoPreview.size(for: CGSize(width: 6000, height: 8000))
        XCTAssertEqual(size, CGSize(width: 2250, height: 3000))
    }

    func testSmallPhotoIsUnchanged() {
        let original = CGSize(width: 1200, height: 900)
        XCTAssertEqual(PhotoPreview.size(for: original), original)
    }
}
