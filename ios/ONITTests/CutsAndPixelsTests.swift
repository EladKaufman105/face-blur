import XCTest
import CoreGraphics
@testable import ONIT

final class CutsAndPixelsTests: XCTestCase {
    private func thumb(_ b: UInt8, _ g: UInt8, _ r: UInt8) -> [UInt8] {
        var px = [UInt8](repeating: 0, count: 64 * 36 * 4)
        for i in 0..<(64 * 36) { px[i * 4] = b; px[i * 4 + 1] = g; px[i * 4 + 2] = r; px[i * 4 + 3] = 255 }
        return px
    }

    func testStaticFramesAreNoCutAndAHardChangeIs() {
        let d = CutDetector()
        let dark = thumb(20, 20, 20), bright = thumb(230, 230, 230)
        XCTAssertFalse(dark.withUnsafeBufferPointer { d.isCut(bgra: $0.baseAddress!) })
        XCTAssertFalse(dark.withUnsafeBufferPointer { d.isCut(bgra: $0.baseAddress!) })
        XCTAssertTrue(bright.withUnsafeBufferPointer { d.isCut(bgra: $0.baseAddress!) })
        XCTAssertFalse(bright.withUnsafeBufferPointer { d.isCut(bgra: $0.baseAddress!) })
    }

    func testSmallChangeIsNoCut() {
        let d = CutDetector()
        let a = thumb(100, 100, 100), b = thumb(110, 110, 110)
        _ = a.withUnsafeBufferPointer { d.isCut(bgra: $0.baseAddress!) }
        XCTAssertFalse(b.withUnsafeBufferPointer { d.isCut(bgra: $0.baseAddress!) })
    }

    func testOrientationOfPreferredTransforms() {
        XCTAssertEqual(Orientation.of(CGAffineTransform.identity).rotation, 0)
        // A portrait phone video: stored landscape, rotated a quarter turn clockwise.
        XCTAssertEqual(Orientation.of(CGAffineTransform(a: 0, b: 1, c: -1, d: 0, tx: 1080, ty: 0)).rotation, 90)
        XCTAssertEqual(Orientation.of(CGAffineTransform(a: -1, b: 0, c: 0, d: -1, tx: 1920, ty: 1080)).rotation, 180)
        XCTAssertEqual(Orientation.of(CGAffineTransform(a: 0, b: -1, c: 1, d: 0, tx: 0, ty: 1920)).rotation, 270)
        XCTAssertFalse(Orientation.of(CGAffineTransform.identity).mirror)
    }

    /// Stored 40x20: top-left red, top-right green, bottom-left blue, bottom-right white.
    /// A quarter turn clockwise makes it 20x40: red top-right, green bottom-right, blue top-left, white bottom-left.
    func testUprightTurnsClockwise() {
        let src = BGRAImage(width: 40, height: 20)
        func paint(_ x0: Int, _ y0: Int, _ b: UInt8, _ g: UInt8, _ r: UInt8) {
            for y in y0..<(y0 + 10) { for x in x0..<(x0 + 20) {
                let o = (y * 40 + x) * 4
                src.data[o] = b; src.data[o + 1] = g; src.data[o + 2] = r; src.data[o + 3] = 255
            } }
        }
        paint(0, 0, 0, 0, 255)
        paint(20, 0, 0, 255, 0)
        paint(0, 10, 255, 0, 0)
        paint(20, 10, 255, 255, 255)
        let dst = BGRAImage(width: 20, height: 40)
        let scratch = BGRAImage(width: 40, height: 20)
        Resample.upright(src: UnsafeMutableRawPointer(src.data), srcW: 40, srcH: 20, srcRowBytes: 160,
                         rotation: 90, mirror: false, scratch: scratch, dst: dst)
        func px(_ x: Int, _ y: Int) -> (b: Int, g: Int, r: Int) {
            let o = (y * 20 + x) * 4
            return (Int(dst.data[o]), Int(dst.data[o + 1]), Int(dst.data[o + 2]))
        }
        let tl = px(5, 10), tr = px(15, 10), bl = px(5, 30), br = px(15, 30)
        XCTAssertGreaterThan(tl.b, 200); XCTAssertLessThan(tl.r, 60)          // blue
        XCTAssertGreaterThan(tr.r, 200); XCTAssertLessThan(tr.b, 60)          // red
        XCTAssertGreaterThan(bl.b, 200); XCTAssertGreaterThan(bl.g, 200); XCTAssertGreaterThan(bl.r, 200) // white
        XCTAssertGreaterThan(br.g, 200); XCTAssertLessThan(br.r, 60)          // green
    }
}
