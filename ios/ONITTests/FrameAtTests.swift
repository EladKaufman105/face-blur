import XCTest
@testable import ONIT

final class FrameAtTests: XCTestCase {
    private let times: [Double] = [0, 0.1, 0.2, 0.3, 0.4]

    func testEmpty() {
        XCTAssertEqual(Analysis.frameAt([], 3), 0)
    }

    func testBeforeFirstAndAfterLast() {
        XCTAssertEqual(Analysis.frameAt(times, -1), 0)
        XCTAssertEqual(Analysis.frameAt(times, 100), 4)
    }

    func testBetweenFrames() {
        XCTAssertEqual(Analysis.frameAt(times, 0.05), 0)
        XCTAssertEqual(Analysis.frameAt(times, 0.15), 1)
        XCTAssertEqual(Analysis.frameAt(times, 0.399), 3)
    }

    func testExactAndJustBeforeAFrameTime() {
        XCTAssertEqual(Analysis.frameAt(times, 0.2), 2)
        // Within 0.1 ms before a frame's time still shows that frame.
        XCTAssertEqual(Analysis.frameAt(times, 0.2 - 5e-5), 2)
        XCTAssertEqual(Analysis.frameAt(times, 0.2 - 5e-4), 1)
    }

    func testAnalysisFrameMethod() {
        let a = Analysis(times: times, width: 10, height: 10, fps: 10, tracks: [])
        XCTAssertEqual(a.frame(at: 0.31), 3)
    }

    func testStartsAtANonZeroTime() {
        let t = [1.0, 1.033, 1.066]
        XCTAssertEqual(Analysis.frameAt(t, 0), 0)
        XCTAssertEqual(Analysis.frameAt(t, 1.05), 1)
    }
}
