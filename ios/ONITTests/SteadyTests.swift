import XCTest
import CoreImage
@testable import ONIT

/// The stabilizer: the smoothing math against the web's `steady`, the stage, and where it sits relative to the face blur.
final class SteadyTests: XCTestCase {

    func testSteadyAgainstTheWeb() throws {
        let root = try TestResources.json("cut_steady") as! [String: Any]
        let cases = root["cases"] as! [[String: Any]]
        XCTAssertFalse(cases.isEmpty)
        for (n, c) in cases.enumerated() {
            let motion = Fixture.floats(c["motion"])
            let cuts = (c["cuts"] as! [NSNumber]).map { $0.intValue }
            let aspect = Fixture.d(c["aspect"]), fps = Fixture.d(c["fps"])
            let levels = c["levels"] as! [String: Any]
            for level in 1...3 {
                let w = "case \(n) level \(level)"
                let r = SteadyMath.steady(motion: motion, cuts: cuts, aspect: aspect, fps: fps, level: level)
                guard let expected = levels[String(level)] as? [String: Any] else {
                    XCTAssertNil(r, w)
                    continue
                }
                let p = try XCTUnwrap(r, w)
                let sx = Fixture.floats(expected["sx"]), sy = Fixture.floats(expected["sy"])
                XCTAssertEqual(p.sx.count, sx.count, w)
                XCTAssertEqual(p.zoom, Fixture.d(expected["zoom"]), accuracy: 1e-6, w)
                for i in 0..<min(sx.count, p.sx.count) {
                    XCTAssertEqual(p.sx[i], sx[i], accuracy: 1e-5, w + " sx \(i)")
                    XCTAssertEqual(p.sy[i], sy[i], accuracy: 1e-5, w + " sy \(i)")
                }
            }
        }
    }

    func testStrengthTable() {
        XCTAssertEqual(SteadyMath.sigmaSeconds(1), 0.25)
        XCTAssertEqual(SteadyMath.sigmaSeconds(2), 0.5)
        XCTAssertEqual(SteadyMath.sigmaSeconds(3), 0.9)
        XCTAssertEqual(SteadyMath.maxShift(1), 0.03)
        XCTAssertEqual(SteadyMath.maxShift(2), 0.06)
        XCTAssertEqual(SteadyMath.maxShift(3), 0.09)
        // Nothing to steady: no motion at all, or too few frames.
        XCTAssertNil(SteadyMath.steady(motion: [Float](repeating: 0, count: 60), cuts: [], aspect: 1, fps: 30, level: 2))
        XCTAssertNil(SteadyMath.steady(motion: [0.01, 0.01, 0.01, 0.01], cuts: [], aspect: 1, fps: 30, level: 2))
    }

    // MARK: The stage

    private func render(_ image: CIImage) -> (px: [UInt8], w: Int, h: Int) {
        let w = Int(image.extent.width), h = Int(image.extent.height)
        var buf = [UInt8](repeating: 0, count: w * h * 4)
        let ctx = CIContext(options: [.useSoftwareRenderer: true])
        ctx.render(image, toBitmap: &buf, rowBytes: w * 4, bounds: image.extent, format: .RGBA8, colorSpace: CGColorSpaceCreateDeviceRGB())
        return (buf, w, h)
    }

    private func red(_ r: (px: [UInt8], w: Int, h: Int), _ x: Int, _ y: Int) -> Int {
        Int(r.px[(y * r.w + x) * 4])
    }

    private func context(edit: EditModel, sourceTime: Double = 0, outlines: Bool = false) -> FrameContext {
        FrameContext(time: sourceTime, sourceTime: sourceTime, frameIndex: 0, uprightSize: CGSize(width: 200, height: 100),
                     renderSize: CGSize(width: 200, height: 100), edit: edit, outlinesOnly: outlines)
    }

    func testMoveShiftsAndZoomsAboutTheCenter() {
        // A white picture with a black square at (80...120, 40...60); moved right by 10 px and enlarged by 1.1.
        let base = CIImage(color: CIColor(red: 1, green: 1, blue: 1)).cropped(to: CGRect(x: 0, y: 0, width: 200, height: 100))
        let square = CIImage(color: CIColor(red: 0, green: 0, blue: 0)).cropped(to: CGRect(x: 80, y: 40, width: 40, height: 20))
        let img = square.composited(over: base)
        let moved = SteadyStage.move(img, sx: 0.05, sy: 0, zoom: 1.1)
        XCTAssertEqual(moved.extent, img.extent)
        let r = render(moved)
        // The square's center (100, 50) goes to 100 + 10 + (100 - 100) * 0.1 ... = 110 + 0 = 111 (x' = 1.1 * 100 - 10 + 1.1 * 10).
        XCTAssertLessThan(red(r, 111, 50), 40)
        // Its old left side is white now, and the far side of the new one is black.
        XCTAssertGreaterThan(red(r, 85, 50), 200)
        XCTAssertLessThan(red(r, 130, 50), 40)
    }

    func testStageIsOffWithoutAResultAndInTheOutlineView() {
        var e = EditModel()
        e.cut = CutEdit()
        e.cut?.steady = 2
        SteadyStore.shared.reset(times: [0, 0.1])
        let img = CIImage(color: CIColor(red: 0.5, green: 0.5, blue: 0.5)).cropped(to: CGRect(x: 0, y: 0, width: 200, height: 100))
        // No result yet: the picture is as it is.
        XCTAssertEqual(SteadyStage().apply(img, context: context(edit: e)).extent, img.extent)
        XCTAssertFalse(SteadyStore.shared.isReady(level: 2))
        SteadyStore.shared.set(level: 2, .path(SteadyPath(sx: [0.1, 0.1], sy: [0, 0], zoom: 1.2)))
        XCTAssertTrue(SteadyStore.shared.isReady(level: 2))
        XCTAssertTrue(SteadyStore.shared.isReady(level: 0))
        SteadyStore.shared.reset(times: [])
    }

    // MARK: Blur and stabilizer

    func testTheStabilizerFollowsTheBlurOnTheFrameChain() {
        // The chain: the face blur comes before the stabilizer.
        let chain = FrameEffectChain.standard()
        let blurAt = chain.firstIndex { $0 is FaceBlurStage }
        let steadyAt = chain.firstIndex { $0 is SteadyStage }
        XCTAssertNotNil(blurAt)
        XCTAssertNotNil(steadyAt)
        if let b = blurAt, let s = steadyAt { XCTAssertLessThan(b, s) }

        // One face in the middle of a white frame, solid blur; the stabilizer moves the picture right by 10 px, zoom 1.1.
        let track = Track(id: 0, first: 0, boxes: [0.5, 0.5, 0.2, 0.3], best: 0)
        var look = Look.default
        look.mode = .solid
        var e = EditModel()
        e.faces = FacesEdit(blurOn: true, analysis: Analysis(times: [0], width: 200, height: 100, fps: 30, tracks: [track]), look: look)
        e.cut = CutEdit()
        e.cut?.steady = 2
        SteadyStore.shared.reset(times: [0])
        SteadyStore.shared.set(level: 2, .path(SteadyPath(sx: [0.05], sy: [0], zoom: 1.1)))
        defer { SteadyStore.shared.reset(times: []) }

        var img = CIImage(color: CIColor(red: 1, green: 1, blue: 1)).cropped(to: CGRect(x: 0, y: 0, width: 200, height: 100))
        let ctx = context(edit: e)
        for stage in chain { img = stage.apply(img, context: ctx) }
        let r = render(img)
        // The blur moved with the picture: it covers the face's NEW place (the face center went to x = 111) ...
        XCTAssertLessThan(red(r, 111, 50), 90)
        XCTAssertLessThan(red(r, 100, 50), 90)
        XCTAssertLessThan(red(r, 125, 50), 90)
        // ... and the old place's far edge, now outside the moved face, is white again.
        XCTAssertGreaterThan(red(r, 70, 50), 200)

        // In the outline view the picture is not moved (the outlines drawn over it sit on the faces).
        var outlined = ctx
        outlined.outlinesOnly = true
        XCTAssertEqual(SteadyStage().apply(CIImage(color: CIColor(red: 1, green: 1, blue: 1)).cropped(to: CGRect(x: 0, y: 0, width: 200, height: 100)),
                                           context: outlined).extent, CGRect(x: 0, y: 0, width: 200, height: 100))
    }
}
