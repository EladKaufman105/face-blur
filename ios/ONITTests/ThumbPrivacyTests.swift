import XCTest
@testable import ONIT

/// A project's picture in the lists never shows a bare or partly covered face (A/project/ThumbPrivacy.kt).
final class ThumbPrivacyTests: XCTestCase {

    private func analysis(first: Int = 0, off: [Bool] = [false]) -> Analysis {
        let boxes: [Float] = [0.5, 0.5, 0.4, 0.4]
        let tracks = off.enumerated().map { i, o -> Track in
            var t = Track(id: i, first: first, boxes: boxes, best: first)
            t.off = o
            return t
        }
        return Analysis(times: [0, 0.1, 0.2, 0.3, 0.4], width: 100, height: 100, fps: 10, tracks: tracks)
    }

    private func faces(blurOn: Bool, _ a: Analysis?) -> FacesEdit {
        FacesEdit(blurOn: blurOn, analysis: a, look: Look.default)
    }

    func testWhatMayBeShown() {
        XCTAssertEqual(ThumbPrivacy.use(faces(blurOn: false, nil)), .picture)
        XCTAssertEqual(ThumbPrivacy.use(faces(blurOn: true, nil)), .placeholder)
        XCTAssertEqual(ThumbPrivacy.use(faces(blurOn: true, analysis(off: []))), .picture)
        guard case .covered(let list) = ThumbPrivacy.use(faces(blurOn: true, analysis())) else { return XCTFail("not covered") }
        XCTAssertFalse(list.isEmpty)
        // A face that comes in later, or a project whose blurs are all off: coarse.
        XCTAssertEqual(ThumbPrivacy.use(faces(blurOn: true, analysis(first: 4))), .coarse)
        XCTAssertEqual(ThumbPrivacy.use(faces(blurOn: true, analysis(off: [true]))), .coarse)
        // Blur turned off with blurs there ("on or off"): still covered.
        if case .covered = ThumbPrivacy.use(faces(blurOn: false, analysis())) {} else { XCTFail("blurs there are covered") }
    }

    func testBlurStartingRightAfterTheFirstFrameStillCounts() {
        XCTAssertTrue(ThumbPrivacy.complete(analysis(first: 1)))
        XCTAssertFalse(ThumbPrivacy.complete(analysis(first: 2)))
    }

    func testCoverMosaicsTheEllipseAndLeavesTheRest() {
        let w = 40, h = 40
        var px = (0..<(w * h)).map { i -> UInt32 in ((i % w) + (i / w)) % 2 == 0 ? 0xffff_ffff : 0xff00_0000 }
        let before = px
        ThumbPrivacy.cover(&px, width: w, height: h, faces: [FaceEllipse(cx: 0.5, cy: 0.5, rx: 0.2, ry: 0.2)])
        XCTAssertEqual(px[0], before[0])
        let centre = px[20 * w + 20]
        XCTAssertNotEqual(centre, 0xffff_ffff)
        XCTAssertNotEqual(centre, 0xff00_0000)
        XCTAssertEqual(px[20 * w + 21], centre)
    }

    func testCoarsePictureIsSmooth() {
        let w = 50, h = 50
        let px = (0..<(w * h)).map { i -> UInt32 in ((i % w) + (i / w)) % 2 == 0 ? 0xffff_ffff : 0xff00_0000 }
        let c = ThumbPrivacy.coarse(px, width: w, height: h)
        XCTAssertEqual(c.width, 96)
        XCTAssertEqual(c.height, 96)
        let reds = c.pixels.map { Int(($0 >> 16) & 0xff) }
        XCTAssertLessThan((reds.max() ?? 0) - (reds.min() ?? 0), 8)
    }
}
