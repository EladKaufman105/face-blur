import XCTest
import CoreImage
import CoreGraphics
@testable import ONIT

/// The review's blocking findings: export blockers keyed by project, a template's detection strength, an export's own masks
/// and stabilizer path, the faces overlay's mapping through the crop and the stabilizer, per-project stabilizer state, and
/// cuts that leave nothing.
final class ReviewFixTests: XCTestCase {
    private let ci = CIContext(options: [.useSoftwareRenderer: true])

    override func setUp() {
        super.setUp()
        ProjectBusy.clearAll()
    }

    override func tearDown() {
        ProjectBusy.clearAll()
        super.tearDown()
    }

    // MARK: A-B1 / A-B2: what runs for a project blocks THAT project's export

    func testFollowBlocksOnlyItsOwnProject() {
        let p1 = UUID(), p2 = UUID()
        let edit = EditModel()
        XCTAssertTrue(Features.exportBlockers(edit, projectID: p1).isEmpty)
        let token = ProjectBusy.begin(p1, .follow)
        XCTAssertTrue(Features.exportBlockers(edit, projectID: p1).contains { $0.id == "faces-following" && $0.severity == .blocking })
        XCTAssertTrue(Features.exportBlockers(edit, projectID: p2).isEmpty)
        XCTAssertTrue(Features.exportBlockers(edit, projectID: nil).isEmpty)
        ProjectBusy.end(token)
        XCTAssertTrue(Features.exportBlockers(edit, projectID: p1).isEmpty)
    }

    func testOneSessionsEndNeverClearsAnothersBlock() {
        let p = UUID()
        let editorRerun = ProjectBusy.begin(p, .rerun)
        let otherRerun = ProjectBusy.begin(UUID(), .rerun)
        let sameProjectOtherSession = ProjectBusy.begin(p, .rerun)
        ProjectBusy.end(otherRerun)
        ProjectBusy.end(sameProjectOtherSession)
        XCTAssertTrue(ProjectBusy.isBusy(p, .rerun))
        XCTAssertFalse(Features.exportBlockers(EditModel(), projectID: p).isEmpty)
        ProjectBusy.end(editorRerun)
        XCTAssertFalse(ProjectBusy.isBusy(p, .rerun))
        // Ending nothing, or twice, does nothing.
        ProjectBusy.end(nil)
        ProjectBusy.end(editorRerun)
    }

    func testTemplateAndPeoplePassBlockTheExport() {
        let p = UUID()
        let t = ProjectBusy.begin(p, .template)
        XCTAssertTrue(Features.exportBlockers(EditModel(), projectID: p).contains { $0.id == "faces-template" })
        ProjectBusy.end(t)
        let people = ProjectBusy.begin(p, .people)
        XCTAssertTrue(Features.exportBlockers(EditModel(), projectID: p).contains { $0.id == "picture-people-running" })
        ProjectBusy.end(people)
        XCTAssertTrue(Features.exportBlockers(EditModel(), projectID: p).isEmpty)
    }

    func testExportPlanCarriesTheProjectAndIsBlockedWhileItFollows() {
        let p = UUID()
        let token = ProjectBusy.begin(p, .follow)
        let plan = ExportPlan.make(sourceURL: URL(fileURLWithPath: "/tmp/x.mp4"), name: "x", edit: EditModel(), prefs: ExportPrefs(),
                                   uprightSize: CGSize(width: 640, height: 360), sourceDuration: 3, projectID: p)
        XCTAssertEqual(plan.projectID, p)
        XCTAssertTrue(plan.isBlocked)
        ProjectBusy.end(token)
        let free = ExportPlan.make(sourceURL: URL(fileURLWithPath: "/tmp/x.mp4"), name: "x", edit: EditModel(), prefs: ExportPrefs(),
                                   uprightSize: CGSize(width: 640, height: 360), sourceDuration: 3, projectID: p)
        XCTAssertFalse(free.isBlocked)
    }

    // MARK: A-B3: a template never ends with a weaker detection than it asked for

    func testDetectionStrengthComparison() {
        func c(_ m: DetectMode, _ s: Int) -> FacesDetectChoice { FacesDetectChoice(mode: m, sensitivity: s) }
        XCTAssertTrue(FacesRerun.satisfies(have: c(.normal, 0), want: c(.normal, 0)))
        XCTAssertTrue(FacesRerun.satisfies(have: c(.extended, 0), want: c(.normal, 0)))
        XCTAssertTrue(FacesRerun.satisfies(have: c(.normal, 50), want: c(.normal, 25)))
        XCTAssertFalse(FacesRerun.satisfies(have: c(.normal, 0), want: c(.extended, 0)))
        XCTAssertFalse(FacesRerun.satisfies(have: c(.fast, 0), want: c(.normal, 0)))
        XCTAssertFalse(FacesRerun.satisfies(have: c(.selfie, 0), want: c(.normal, 0)))
        XCTAssertFalse(FacesRerun.satisfies(have: c(.normal, 0), want: c(.normal, 50)))
        XCTAssertFalse(FacesRerun.satisfies(have: c(.extended, 0), want: c(.extended, 25)))
        XCTAssertTrue(FacesRerun.satisfies(have: c(.normal, 0), want: c(.fast, 0)))
    }

    // MARK: C-B1: an export draws with the masks it started with, and never falls back to the original

    private func personEdit(maskKey: String?) -> EditModel {
        var e = EditModel()
        var p = PictureEdit()
        p.background.key = .person
        p.background.fill = .color
        p.maskKey = maskKey
        e.picture = p
        return e
    }

    private func red(_ w: Int, _ h: Int) -> CIImage {
        CIImage(color: CIColor(red: 1, green: 0, blue: 0)).cropped(to: CGRect(x: 0, y: 0, width: w, height: h))
    }

    private func pixel(_ img: CIImage, _ x: Int, _ y: Int) -> (Int, Int, Int) {
        let e = img.extent
        var buf = [UInt8](repeating: 0, count: 4)
        ci.render(img, toBitmap: &buf, rowBytes: 4, bounds: CGRect(x: e.minX + CGFloat(x), y: e.minY + CGFloat(Int(e.height) - 1 - y), width: 1, height: 1),
                  format: .RGBA8, colorSpace: CGColorSpace(name: CGColorSpace.sRGB))
        return (Int(buf[0]), Int(buf[1]), Int(buf[2]))
    }

    private func context(_ e: EditModel, _ res: RenderResources) -> FrameContext {
        FrameContext(time: 0, sourceTime: 0, frameIndex: 0, uprightSize: CGSize(width: 64, height: 64), renderSize: CGSize(width: 64, height: 64),
                     edit: e, outlinesOnly: false, resources: res)
    }

    func testExportKeepsItsMasksWhenTheFileIsReplaced() throws {
        let key = try PictureMaskStore.write(w: 8, h: 4, times: [0, 1], masks: [[UInt8](repeating: 255, count: 32), [UInt8](repeating: 255, count: 32)])
        defer { PictureMaskStore.remove(key) }
        let e = personEdit(maskKey: key)
        let res = RenderResources(projectKey: "p", isExport: true)
        res.pin(edit: e)
        // A re-run replaces the file (the live store forgets it too).
        PictureMaskStore.beginExport()
        PictureMaskStore.remove(key)
        XCTAssertTrue(FileManager.default.fileExists(atPath: PictureMaskStore.url(key).path), "kept while an export runs")
        PictureMaskStore.endExport()
        XCTAssertFalse(FileManager.default.fileExists(atPath: PictureMaskStore.url(key).path), "deleted when the export ends")
        XCTAssertNotNil(res.masks(forKey: key), "the export still has its own masks")
        // And the stage draws with them: no failure.
        _ = PictureBackgroundStage().apply(red(64, 64), context: context(e, res))
        XCTAssertFalse(res.failed)
    }

    func testExportWithoutAMatteFailsAndNeverReturnsTheOriginal() {
        let e = personEdit(maskKey: "00000000-0000-0000-0000-000000000000")
        let res = RenderResources(projectKey: "p", isExport: true)
        res.pin(edit: e)
        let out = PictureBackgroundStage().apply(red(64, 64), context: context(e, res))
        XCTAssertTrue(res.hasFailed(.background))
        let px = pixel(out, 32, 32)
        XCTAssertLessThan(px.0, 30, "not the original red picture")
    }

    func testPreviewWithoutAMatteShowsThePictureAsShot() {
        let e = personEdit(maskKey: "00000000-0000-0000-0000-000000000000")
        let res = RenderResources(projectKey: "p", isExport: false)
        let out = PictureBackgroundStage().apply(red(64, 64), context: context(e, res))
        XCTAssertFalse(res.failed)
        XCTAssertGreaterThan(pixel(out, 32, 32).0, 200)
    }

    // MARK: C-B2: the overlay maps through the crop window and the stabilizer

    func testFormatMappingRoundTripAndCentre() {
        let up = CGSize(width: 1920, height: 1080)
        let center = (0.7, 0.5)
        let t = RenderPipeline.sourceToOutput(upright: up, aspect: .vertical, center: center, steady: nil)
        let (ow, oh) = PictureGeometry.outputSize(w: 1920, h: 1080, aspect: .vertical)
        let crop = PictureGeometry.cropFraction(w: 1920, h: 1080, ratio: PictureAspect.vertical.ratio)
        let r = PictureGeometry.pixelRect(w: 1920, h: 1080, outW: ow, outH: oh, crop: crop, center: center)
        // A source point -> output -> source.
        let p = CGPoint(x: 1300, y: 400)
        let back = p.applying(t).applying(t.inverted())
        XCTAssertEqual(back.x, p.x, accuracy: 0.001)
        XCTAssertEqual(back.y, p.y, accuracy: 0.001)
        // The window's top-left is the output's origin.
        let o = CGPoint(x: r.minX, y: r.minY).applying(t)
        XCTAssertEqual(o.x, 0, accuracy: 0.001)
        XCTAssertEqual(o.y, 0, accuracy: 0.001)
        // A tap at the middle of the output is the window's centre in source space, near the reframe centre.
        let mid = CGPoint(x: ow / 2, y: oh / 2).applying(t.inverted())
        XCTAssertEqual(mid.x, r.midX, accuracy: 0.001)
        XCTAssertEqual(mid.y, r.midY, accuracy: 0.001)
        XCTAssertEqual(mid.x / 1920, 0.7, accuracy: 0.004)
        XCTAssertEqual(mid.y / 1080, 0.5, accuracy: 0.004)
    }

    func testStabilizerMappingMatchesTheStageMove() {
        let up = CGSize(width: 200, height: 100)
        let t = RenderPipeline.sourceToOutput(upright: up, aspect: .original, center: (0.5, 0.5), steady: (sx: 0.1, sy: -0.05, zoom: 1.2))
        // The frame's centre moves by z * d (d = (0.1 W, -0.05 H)), as SteadyStage.move does.
        let c = CGPoint(x: 100, y: 50).applying(t)
        XCTAssertEqual(c.x, 100 + 1.2 * 20, accuracy: 0.001)
        XCTAssertEqual(c.y, 50 + 1.2 * -5, accuracy: 0.001)
        // A point 10 px right of the centre is 12 px right of the moved centre.
        let q = CGPoint(x: 110, y: 50).applying(t)
        XCTAssertEqual(q.x - c.x, 12, accuracy: 0.001)
    }

    func testStageMapIgnoresTapsOutsideTheSourceAndScalesDrags() {
        let up = CGSize(width: 1920, height: 1080)
        let toOut = RenderPipeline.sourceToOutput(upright: up, aspect: .vertical, center: (0.5, 0.5), steady: nil)
        let (ow, oh) = PictureGeometry.outputSize(w: 1920, h: 1080, aspect: .vertical)
        let rect = CGRect(x: 10, y: 20, width: ow / 2, height: oh / 2)
        let map = StageMap(toStage: RenderPipeline.sourceToStage(toOut, output: CGSize(width: ow, height: oh), rect: rect), source: up)
        let f = map.sourceFraction(ofStage: CGPoint(x: rect.midX, y: rect.midY))
        XCTAssertNotNil(f)
        XCTAssertEqual(f?.x ?? 0, 0.5, accuracy: 0.004)
        // The picture is half-size on the stage: a 10 pt drag is 20 source pixels.
        let d = map.sourceDelta(ofStage: CGSize(width: 10, height: 0))
        XCTAssertEqual((d?.width ?? 0) * 1920, 20, accuracy: 0.001)
        // A stabilized, zoomed and shifted frame can leave a stage point outside the source: no blur is placed there.
        let steadied = RenderPipeline.sourceToOutput(upright: up, aspect: .original, center: (0.5, 0.5), steady: (sx: 0.3, sy: 0, zoom: 1.1))
        let stage = StageMap(toStage: RenderPipeline.sourceToStage(steadied, output: up, rect: CGRect(origin: .zero, size: up)), source: up)
        XCTAssertNil(stage.sourceFraction(ofStage: CGPoint(x: 0, y: 540)))
        XCTAssertNotNil(stage.sourceFraction(ofStage: CGPoint(x: 1000, y: 540)))
        // Drags are divided by the zoom.
        let dz = stage.sourceDelta(ofStage: CGSize(width: 11, height: 0))
        XCTAssertEqual((dz?.width ?? 0) * 1920, 10, accuracy: 0.001)
    }

    // MARK: C-B3: the stabilizer's state is per project

    func testSteadyStoreIsKeyedByProject() {
        let store = SteadyStore.shared
        store.reset(key: "A", times: [0, 0.1])
        store.reset(key: "B", times: [0, 0.1])
        defer { store.remove(key: "A"); store.remove(key: "B") }
        store.set(key: "A", level: 2, .path(SteadyPath(sx: [0.1, 0.1], sy: [0, 0], zoom: 1.2)))
        XCTAssertTrue(store.isReady(key: "A", level: 2))
        XCTAssertFalse(store.isReady(key: "B", level: 2))
        // Another project being reset or measured never touches A.
        store.reset(key: "B", times: [])
        XCTAssertTrue(store.isReady(key: "A", level: 2))
        XCTAssertNil(store.result(key: "B", level: 2))
        // The blocker asks about its own project.
        var c = CutEdit()
        c.steady = 2
        var e = EditModel()
        e.cut = c
        let pa = UUID(), pb = UUID()
        XCTAssertFalse(CutFeature().exportBlockers(e, projectID: pa).isEmpty)
        store.set(key: SteadyEngine.storeKey(pa), level: 2, .nothing)
        defer { store.remove(key: SteadyEngine.storeKey(pa)) }
        XCTAssertTrue(CutFeature().exportBlockers(e, projectID: pa).isEmpty)
        XCTAssertFalse(CutFeature().exportBlockers(e, projectID: pb).isEmpty)
    }

    func testExportKeepsTheStabilizerPathItStartedWith() {
        let key = "export-test"
        let store = SteadyStore.shared
        store.reset(key: key, times: [0, 0.1])
        defer { store.remove(key: key) }
        store.set(key: key, level: 2, .path(SteadyPath(sx: [0.1, 0.1], sy: [0, 0], zoom: 1.2)))
        var c = CutEdit()
        c.steady = 2
        var e = EditModel()
        e.cut = c
        let res = RenderResources(projectKey: key, isExport: true)
        res.pin(edit: e)
        // Another measuring resets the store; the export's path stays.
        store.reset(key: key, times: [])
        XCTAssertNotNil(res.steady(level: 2))
        // A preview reads the live store.
        let live = RenderResources(projectKey: key, isExport: false)
        XCTAssertNil(live.steady(level: 2))
    }

    // MARK: Cuts that leave nothing

    func testCutsThatLeaveNothingBlockTheExport() {
        var c = CutEdit()
        c.ranges = [TimeSpan(start: 0, end: 10)]
        var e = EditModel()
        e.cut = c
        XCTAssertTrue(TimeMap.cutsEverything(edit: e, sourceDuration: 10))
        let plan = ExportPlan.make(sourceURL: URL(fileURLWithPath: "/tmp/x.mp4"), name: "x", edit: e, prefs: ExportPrefs(),
                                   uprightSize: CGSize(width: 640, height: 360), sourceDuration: 10)
        XCTAssertTrue(plan.blockers.contains { $0.id == "cut-all" })
        c.ranges = [TimeSpan(start: 0, end: 4)]
        e.cut = c
        XCTAssertFalse(TimeMap.cutsEverything(edit: e, sourceDuration: 10))
        XCTAssertFalse(TimeMap.cutsEverything(edit: EditModel(), sourceDuration: 10))
    }

    func testCutBridgeKeepsAtLeastAFifthOfASecond() {
        CutOps.installBridge()
        var e = EditModel()
        FeatureBridge.addCutBounded(&e, TimeSpan(start: 0, end: 9.95), 10, 30)
        XCTAssertTrue(e.cutRanges.isEmpty, "a cut that leaves under 0.2 s is not made")
        FeatureBridge.addCutBounded(&e, TimeSpan(start: 1, end: 2), 10, 30)
        XCTAssertEqual(e.cutRanges.count, 1)
    }
}
