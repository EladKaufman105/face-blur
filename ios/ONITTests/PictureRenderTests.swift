import XCTest
import CoreImage
import CoreGraphics
@testable import ONIT

/// The Picture stages on synthetic frames: every format's output size equals `RenderPipeline.outputSize`, the
/// background replaces what it should, the watermark draws, and the export is blocked while the people have no masks.
final class PictureRenderTests: XCTestCase {
    private let ci = CIContext(options: [.useSoftwareRenderer: true])

    private func solid(_ r: Double, _ g: Double, _ b: Double, w: Int, h: Int) -> CIImage {
        CIImage(color: CIColor(red: CGFloat(r), green: CGFloat(g), blue: CGFloat(b))).cropped(to: CGRect(x: 0, y: 0, width: w, height: h))
    }

    private func context(_ edit: EditModel, _ size: CGSize, renderSize: CGSize? = nil, time: Double = 0) -> FrameContext {
        FrameContext(time: time, sourceTime: time, frameIndex: Int(time * 30), uprightSize: size,
                     renderSize: renderSize ?? RenderPipeline.outputSize(edit: edit, upright: size), edit: edit, outlinesOnly: false)
    }

    private func run(_ image: CIImage, _ edit: EditModel, _ size: CGSize) -> CIImage {
        var out = image
        let ctx = context(edit, size)
        for stage in FrameEffectChain.standard() { out = stage.apply(out, context: ctx) }
        return out
    }

    /// RGB (0...255) of the pixel (x, y), top-left origin.
    private func pixel(_ img: CIImage, _ x: Int, _ y: Int) -> (Int, Int, Int) {
        let e = img.extent
        var buf = [UInt8](repeating: 0, count: 4)
        let h = Int(e.height)
        ci.render(img, toBitmap: &buf, rowBytes: 4, bounds: CGRect(x: e.minX + CGFloat(x), y: e.minY + CGFloat(h - 1 - y), width: 1, height: 1),
                  format: .RGBA8, colorSpace: CGColorSpace(name: CGColorSpace.sRGB))
        return (Int(buf[0]), Int(buf[1]), Int(buf[2]))
    }

    private func near(_ a: (Int, Int, Int), _ b: (Int, Int, Int), _ tol: Int = 14, _ what: String = "") {
        XCTAssertLessThanOrEqual(abs(a.0 - b.0), tol, "red \(a) vs \(b) \(what)")
        XCTAssertLessThanOrEqual(abs(a.1 - b.1), tol, "green \(a) vs \(b) \(what)")
        XCTAssertLessThanOrEqual(abs(a.2 - b.2), tol, "blue \(a) vs \(b) \(what)")
    }

    // MARK: Frame format

    func testEveryFormatsOutputExtentEqualsTheOutputSize() {
        for size in [CGSize(width: 640, height: 360), CGSize(width: 360, height: 640), CGSize(width: 400, height: 300), CGSize(width: 359, height: 641)] {
            for aspect in PictureAspect.allCases {
                var e = EditModel()
                var p = PictureEdit()
                p.aspect = aspect
                e.picture = p
                let out = run(solid(0.3, 0.4, 0.5, w: Int(size.width), h: Int(size.height)), e, size)
                let want = RenderPipeline.outputSize(edit: e, upright: size)
                XCTAssertEqual(out.extent.size, want, "\(aspect.rawValue) of \(size)")
                XCTAssertEqual(out.extent.origin, .zero, "\(aspect.rawValue) of \(size)")
                if aspect != .original {
                    XCTAssertEqual(Int(want.width) % 2, 0)
                    XCTAssertEqual(Int(want.height) % 2, 0)
                    let ratio = Double(want.width / want.height)
                    XCTAssertEqual(ratio, aspect.ratio, accuracy: 0.02)
                }
            }
        }
    }

    func testOriginalFormatKeepsTheUprightSize() {
        let size = CGSize(width: 321, height: 201)
        XCTAssertEqual(RenderPipeline.outputSize(edit: EditModel(), upright: size), size)
    }

    func testTheCropFollowsTheFace() {
        // 640 x 360, a 9:16 crop: a face at the left keeps the window at the left, a face at the right at the right.
        func edit(faceX: Float) -> EditModel {
            var boxes: [Float] = []
            for _ in 0..<30 { boxes += [faceX, 0.5, 0.1, 0.18] }
            let a = Analysis(times: (0..<30).map { Double($0) / 30 }, width: 640, height: 360, fps: 30,
                             tracks: [Track(id: 1, first: 0, boxes: boxes, best: 0)])
            var e = EditModel()
            e.faces.blurOn = false
            e.faces.analysis = a
            var p = PictureEdit()
            p.aspect = .vertical
            e.picture = p
            return e
        }
        let size = CGSize(width: 640, height: 360)
        // Left half red, right half blue.
        let red = solid(1, 0, 0, w: 320, h: 360)
        let blue = solid(0, 0, 1, w: 320, h: 360).transformed(by: CGAffineTransform(translationX: 320, y: 0))
        let frame = blue.composited(over: red).cropped(to: CGRect(origin: .zero, size: size))
        let left = run(frame, edit(faceX: 0.1), size)
        let right = run(frame, edit(faceX: 0.9), size)
        near(pixel(left, 5, 100), (255, 0, 0), 20, "crop at the left")
        near(pixel(right, Int(right.extent.width) - 5, 100), (0, 0, 255), 20, "crop at the right")
    }

    // MARK: Background

    func testGreenScreenIsReplacedAndTheSubjectStays() {
        let size = CGSize(width: 64, height: 64)
        // Left: the key's green; right: a red subject.
        let green = solid(0.15, 0.75, 0.2, w: 32, h: 64)
        let red = solid(0.9, 0.1, 0.1, w: 32, h: 64).transformed(by: CGAffineTransform(translationX: 32, y: 0))
        let frame = red.composited(over: green).cropped(to: CGRect(origin: .zero, size: size))
        var e = EditModel()
        var p = PictureEdit()
        p.background.key = .green
        p.background.fill = .color
        p.background.color = "#0000ff"
        e.picture = p
        let out = run(frame, e, size)
        near(pixel(out, 8, 32), (0, 0, 255), 24, "the screen becomes the fill")
        near(pixel(out, 56, 32), (230, 26, 26), 24, "the subject stays")
        // Switched off: the picture is untouched.
        p.background.fill = .none
        e.picture = p
        near(pixel(run(frame, e, size), 8, 32), (38, 191, 51), 6, "no fill, no change")
    }

    func testBlurredPeopleBackgroundKeepsThePersonAndBlursTheRest() throws {
        let size = CGSize(width: 64, height: 36)
        // A person on the left (red), the rest blue.
        let w = 16, h = 9
        var m = [UInt8](repeating: 0, count: w * h)
        for y in 0..<h { for x in 0..<(w / 2) { m[y * w + x] = 255 } }
        let key = try PictureMaskStore.write(w: w, h: h, times: [0], masks: [m])
        defer { PictureMaskStore.remove(key) }
        let red = solid(1, 0, 0, w: 32, h: 36)
        let blue = solid(0, 0, 1, w: 32, h: 36).transformed(by: CGAffineTransform(translationX: 32, y: 0))
        let frame = blue.composited(over: red).cropped(to: CGRect(origin: .zero, size: size))
        var e = EditModel()
        var p = PictureEdit()
        p.background.key = .person
        p.background.fill = .blur
        p.maskKey = key
        e.picture = p
        let out = run(frame, e, size)
        near(pixel(out, 10, 18), (255, 0, 0), 20, "the person stays")
        near(pixel(out, 50, 18), (0, 0, 255), 25, "the blurred rest")
        // The person leaves no halo in the blur: right next to the person it is still blue, not purple.
        XCTAssertLessThan(pixel(out, 38, 18).0, 70, "a halo of the person's colour")
    }

    func testPeopleBackgroundUsesTheMasks() throws {
        let size = CGSize(width: 64, height: 36)
        // A mask file: the left half is a person (255), the right half not (0).
        let w = 16, h = 9
        var m = [UInt8](repeating: 0, count: w * h)
        for y in 0..<h { for x in 0..<(w / 2) { m[y * w + x] = 255 } }
        let key = try PictureMaskStore.write(w: w, h: h, times: [0], masks: [m])
        defer { PictureMaskStore.remove(key) }
        var e = EditModel()
        var p = PictureEdit()
        p.background.key = .person
        p.background.fill = .color
        p.background.color = "#00ff00"
        p.maskKey = key
        e.picture = p
        let out = run(solid(0.5, 0.5, 0.5, w: 64, h: 36), e, size)
        near(pixel(out, 6, 18), (128, 128, 128), 14, "the person stays")
        near(pixel(out, 58, 18), (0, 255, 0), 20, "the rest is replaced")
        // No masks yet: the picture is shown as it is (the export is blocked, see below).
        p.maskKey = nil
        e.picture = p
        near(pixel(run(solid(0.5, 0.5, 0.5, w: 64, h: 36), e, size), 58, 18), (128, 128, 128), 6)
    }

    /// The mask's first row is the picture's top: a matte upside down would replace the person and keep the rest.
    func testTheMatteIsTheRightWayUp() throws {
        let size = CGSize(width: 64, height: 36)
        let w = 16, h = 9
        var m = [UInt8](repeating: 0, count: w * h)
        for y in 0..<(h / 2) { for x in 0..<w { m[y * w + x] = 255 } }
        let key = try PictureMaskStore.write(w: w, h: h, times: [0], masks: [m])
        defer { PictureMaskStore.remove(key) }
        var e = EditModel()
        var p = PictureEdit()
        p.background.key = .person
        p.background.fill = .color
        p.background.color = "#00ff00"
        p.maskKey = key
        e.picture = p
        let out = run(solid(0.5, 0.5, 0.5, w: 64, h: 36), e, size)
        near(pixel(out, 32, 4), (128, 128, 128), 14, "the top stays")
        near(pixel(out, 32, 32), (0, 255, 0), 20, "the bottom is replaced")
    }

    // MARK: Watermark

    func testWatermarkIsDrawn() {
        let size = CGSize(width: 320, height: 180)
        let base = solid(0, 0, 0, w: 320, h: 180)
        var e = EditModel()
        var p = PictureEdit()
        p.watermark.text = "@onit"
        p.watermark.position = .br
        p.watermark.look = .plain
        p.watermark.opacity = 1
        p.watermark.size = 3
        p.watermark.color = "#ffffff"
        e.picture = p
        let out = run(base, e, size)
        XCTAssertEqual(out.extent.size, size)
        // Somewhere in the bottom-right quarter a pixel is lit; the top-left quarter stays black.
        var lit = 0
        for y in stride(from: 90, to: 180, by: 2) { for x in stride(from: 160, to: 320, by: 2) { if pixel(out, x, y).0 > 100 { lit += 1 } } }
        XCTAssertGreaterThan(lit, 3, "the watermark is not there")
        var stray = 0
        for y in stride(from: 0, to: 90, by: 6) { for x in stride(from: 0, to: 160, by: 6) { if pixel(out, x, y).0 > 30 { stray += 1 } } }
        XCTAssertEqual(stray, 0)
        // No text and no logo: nothing is drawn.
        p.watermark.text = "  "
        e.picture = p
        XCTAssertEqual(pixel(run(base, e, size), 300, 170).0, 0)
    }

    func testWatermarkAfterTheFormatStageIsOnTheCroppedPicture() {
        let size = CGSize(width: 640, height: 360)
        var e = EditModel()
        var p = PictureEdit()
        p.aspect = .square
        p.watermark.text = "ONIT"
        p.watermark.look = .plain
        p.watermark.position = .br
        p.watermark.opacity = 1
        p.watermark.size = 3
        e.picture = p
        let out = run(solid(0, 0, 0, w: 640, h: 360), e, size)
        XCTAssertEqual(out.extent.size, CGSize(width: 360, height: 360))
        var lit = 0
        for y in stride(from: 250, to: 360, by: 2) { for x in stride(from: 200, to: 360, by: 2) { if pixel(out, x, y).0 > 100 { lit += 1 } } }
        XCTAssertGreaterThan(lit, 3, "the watermark is not inside the cropped picture")
    }

    // MARK: The export gate

    func testExportIsBlockedWhileThePeopleBackgroundHasNoMasks() throws {
        var e = EditModel()
        var p = PictureEdit()
        p.background.key = .person
        p.background.fill = .blur
        e.picture = p
        let plan = ExportPlan.make(sourceURL: URL(fileURLWithPath: "/tmp/x.mp4"), name: "x", edit: e, prefs: ExportPrefs(),
                                   uprightSize: CGSize(width: 640, height: 360), sourceDuration: 3)
        XCTAssertTrue(plan.isBlocked)
        XCTAssertTrue(plan.blockers.contains { $0.id == "picture-people-block" && $0.severity == .blocking })
        // A mask mark whose file is gone is no masks.
        p.maskKey = "00000000-0000-0000-0000-000000000000"
        e.picture = p
        XCTAssertFalse(Features.exportBlockers(e).filter { $0.id == "picture-people-block" }.isEmpty)
        // With the masks on disk the export may go on.
        let key = try PictureMaskStore.write(w: 8, h: 4, times: [0, 1], masks: [[UInt8](repeating: 255, count: 32), [UInt8](repeating: 0, count: 32)])
        defer { PictureMaskStore.remove(key) }
        p.maskKey = key
        e.picture = p
        XCTAssertTrue(Features.exportBlockers(e).filter { $0.id == "picture-people-block" }.isEmpty)
        // A damaged file is no masks either.
        let bad = UUID().uuidString
        try Data("ONPM garbage".utf8).write(to: PictureMaskStore.url(bad))
        defer { PictureMaskStore.remove(bad) }
        p.maskKey = bad
        e.picture = p
        XCTAssertFalse(Features.exportBlockers(e).filter { $0.id == "picture-people-block" }.isEmpty)
        // A green screen, or no background: no gate.
        p.maskKey = nil
        p.background.key = .green
        e.picture = p
        XCTAssertTrue(Features.exportBlockers(e).filter { $0.id == "picture-people-block" }.isEmpty)
        p.background.key = .person
        p.background.fill = .none
        e.picture = p
        XCTAssertTrue(Features.exportBlockers(e).filter { $0.id == "picture-people-block" }.isEmpty)
    }

    func testMaskStoreRoundTripAndNearest() throws {
        let times = [0.0, 0.5, 1.0, 2.0]
        let masks = (0..<4).map { k in [UInt8](repeating: UInt8(k * 10), count: 6) }
        let key = try PictureMaskStore.write(w: 3, h: 2, times: times, masks: masks)
        defer { PictureMaskStore.remove(key) }
        let m = try XCTUnwrap(PictureMaskStore.load(key))
        XCTAssertEqual(m.count, 4)
        XCTAssertEqual(m.w, 3)
        XCTAssertEqual(m.h, 2)
        XCTAssertEqual(m.times, times)
        XCTAssertEqual(Array(m.mask(2)), [UInt8](repeating: 20, count: 6))
        XCTAssertEqual(m.nearest(to: -1), 0)
        XCTAssertEqual(m.nearest(to: 0.3), 1)
        XCTAssertEqual(m.nearest(to: 0.7), 1)
        XCTAssertEqual(m.nearest(to: 1.6), 3)
        XCTAssertEqual(m.nearest(to: 99), 3)
    }

    func testAMaskIsNeverTakenFromAcrossACut() throws {
        let times = [0.0, 0.5, 1.0, 2.0]
        let masks = (0..<4).map { _ in [UInt8](repeating: 0, count: 6) }
        let key = try PictureMaskStore.write(w: 3, h: 2, times: times, masks: masks)
        defer { PictureMaskStore.remove(key) }
        let m = try XCTUnwrap(PictureMaskStore.load(key))
        // A cut at 0.9: the frames just before it keep the earlier shot's mask, though the later one is nearer.
        XCTAssertEqual(m.nearest(to: 0.85, cuts: [0.9]), 1)
        XCTAssertEqual(m.nearest(to: 0.9, cuts: [0.9]), 2)
        XCTAssertEqual(m.nearest(to: 0.6, cuts: [0.55]), 2)
        // A shot between two samples has none.
        XCTAssertEqual(m.nearest(to: 1.5, cuts: [1.2, 1.8]), -1)
        XCTAssertEqual(m.nearest(to: -1, cuts: [0.9]), 0)
        XCTAssertEqual(m.nearest(to: 99, cuts: [3]), -1)
    }

    func testEveryShotIsSampled() {
        let t = PicturePeopleRun.sampleTimes(count: 3, step: 30, nominal: 30, duration: 3, cuts: [1.5, 2.0])
        XCTAssertEqual(t.count, 4)
        XCTAssertEqual(t[2], 1.5 + 0.25 / 30, accuracy: 1e-9)
        XCTAssertEqual(t, t.sorted())
    }

    func testPeopleRunSamplingStride() {
        XCTAssertEqual(PicturePeopleRun.stride(total: 300, nominal: 30), 2)     // 15 a second
        XCTAssertEqual(PicturePeopleRun.stride(total: 300, nominal: 60), 4)
        XCTAssertEqual(PicturePeopleRun.stride(total: 60_000, nominal: 30), 40) // at most 1500 in all
        XCTAssertEqual(PicturePeopleRun.stride(total: 10, nominal: 10), 1)
    }
}
