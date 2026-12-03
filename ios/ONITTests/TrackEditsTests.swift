import XCTest
@testable import ONIT

final class TrackEditsTests: XCTestCase {
    /// A track of frames 10...13, each box moving right by 0.1.
    private func sample() -> Track {
        var boxes: [Float] = []
        for k in 0..<4 { boxes += [0.2 + 0.1 * Float(k), 0.5, 0.1, 0.2] }
        return Track(id: 3, first: 10, boxes: boxes, best: 12, manual: false, scale: 1.5, edited: false, off: false)
    }

    func testNextId() {
        XCTAssertEqual(TrackEdits.nextId([]), 0)
        XCTAssertEqual(TrackEdits.nextId([sample()]), 4)
    }

    func testNewTrack() {
        let t = TrackEdits.newTrack(id: 7, frame: 5, box: (cx: 0.4, cy: 0.5, w: 0.1, h: 0.2))
        XCTAssertEqual(t.id, 7)
        XCTAssertEqual(t.first, 5)
        XCTAssertEqual(t.boxes, [0.4, 0.5, 0.1, 0.2])
        XCTAssertEqual(t.best, 5)
        XCTAssertTrue(t.manual)
        XCTAssertEqual(t.scale, 1)
    }

    func testSetStartShorter() {
        let t = sample()
        let r = TrackEdits.setStart(t, 12)
        XCTAssertEqual(r.first, 12)
        XCTAssertEqual(r.count, 2)
        XCTAssertEqual(r.boxes[0], 0.4, accuracy: 1e-6)
        XCTAssertEqual(r.best, 12)
        XCTAssertTrue(r.edited)
        XCTAssertEqual(r.scale, 1.5)
        XCTAssertEqual(t.count, 4, "the input is not changed")
        XCTAssertFalse(t.edited)
    }

    func testSetStartLongerHoldsFirstBox() {
        let r = TrackEdits.setStart(sample(), 8)
        XCTAssertEqual(r.first, 8)
        XCTAssertEqual(r.count, 6)
        XCTAssertEqual(r.boxes[0], 0.2, accuracy: 1e-6)
        XCTAssertEqual(r.boxes[4], 0.2, accuracy: 1e-6)
        XCTAssertEqual(r.boxes[8], 0.2, accuracy: 1e-6)
        XCTAssertEqual(r.best, 12)
    }

    func testSetStartPastTheEndKeepsOneFrame() {
        let r = TrackEdits.setStart(sample(), 50)
        XCTAssertEqual(r.first, 13)
        XCTAssertEqual(r.count, 1)
    }

    func testSetEnd() {
        let shorter = TrackEdits.setEnd(sample(), 11)
        XCTAssertEqual(shorter.last, 11)
        XCTAssertEqual(shorter.best, 11)
        let longer = TrackEdits.setEnd(sample(), 16)
        XCTAssertEqual(longer.last, 16)
        XCTAssertEqual(longer.boxes[longer.boxes.count - 4], 0.5, accuracy: 1e-6)
        let before = TrackEdits.setEnd(sample(), 2)
        XCTAssertEqual(before.count, 1)
        XCTAssertEqual(before.first, 10)
    }

    func testSplit() {
        let t = sample()
        guard let (a, b) = TrackEdits.split(t, at: 12, newId: 9) else { return XCTFail("no split") }
        XCTAssertEqual(a.id, 3)
        XCTAssertEqual(b.id, 9)
        XCTAssertEqual(a.first, 10)
        XCTAssertEqual(a.last, 11)
        XCTAssertEqual(b.first, 12)
        XCTAssertEqual(b.last, 13)
        XCTAssertEqual(b.boxes[0], 0.4, accuracy: 1e-6)
        XCTAssertEqual(a.best, 11)
        XCTAssertEqual(b.best, 12)
        XCTAssertTrue(a.edited && b.edited)
    }

    func testSplitOutsideIsNil() {
        let t = sample()
        XCTAssertNil(TrackEdits.split(t, at: 10, newId: 9))
        XCTAssertNil(TrackEdits.split(t, at: 14, newId: 9))
        XCTAssertNil(TrackEdits.split(t, at: 2, newId: 9))
        XCTAssertNotNil(TrackEdits.split(t, at: 13, newId: 9))
    }

    func testShift() {
        let t = sample()
        let r = TrackEdits.shift(t, dx: 0.05, dy: -0.1)
        XCTAssertEqual(r.boxes[0], 0.25, accuracy: 1e-6)
        XCTAssertEqual(r.boxes[1], 0.4, accuracy: 1e-6)
        XCTAssertEqual(r.boxes[2], 0.1, accuracy: 1e-6)
        XCTAssertEqual(r.boxes[4], 0.35, accuracy: 1e-6)
        XCTAssertTrue(r.edited)
        XCTAssertEqual(t.boxes[0], 0.2, accuracy: 1e-6)
    }

    func testScaleLimits() {
        XCTAssertEqual(TrackEdits.minScale, 0.4)
        XCTAssertEqual(TrackEdits.maxScale, 3)
    }
}
