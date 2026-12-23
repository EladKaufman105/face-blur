import XCTest
import CoreGraphics
@testable import ONIT

/// Review round 2: the stabilizer's resources of the preview (B1), and a hand-placed blur that is still one frame long (B2, B3).
final class ReviewFix2Tests: XCTestCase {
    override func setUp() {
        super.setUp()
        ProjectBusy.clearAll()
    }

    override func tearDown() {
        ProjectBusy.clearAll()
        super.tearDown()
    }

    // MARK: B1: the preview and the overlay read the stabilizer from the same, project-keyed resources

    func testPreviewResourcesSteadyUnderTheProjectKeyAndTheOverlayMapMatchesTheStage() {
        let project = UUID()
        let key = SteadyEngine.storeKey(project)
        let store = SteadyStore.shared
        store.reset(key: key, times: [0, 0.1])
        defer { store.remove(key: key) }
        var c = CutEdit()
        c.steady = 2
        var e = EditModel()
        e.cut = c
        let res = RenderResources.preview(project: project)
        XCTAssertEqual(res.projectKey, key)
        XCTAssertFalse(res.isExport)
        // Nothing measured yet: not steadied.
        XCTAssertNil(SteadyStage.shift(res.steady(level: 2), sourceTime: 0))
        store.set(key: key, level: 2, .path(SteadyPath(sx: [0.03, 0.03], sy: [0, 0], zoom: 1.1)))
        // The old preview (detached, key "") never saw it; the project's does.
        XCTAssertNil(RenderResources.detached.steady(level: 2))
        guard let shift = SteadyStage.shift(res.steady(level: 2), sourceTime: 0) else { return XCTFail("the preview is not steadied") }
        XCTAssertEqual(shift.sx, 0.03, accuracy: 1e-6)
        XCTAssertEqual(shift.zoom, 1.1, accuracy: 1e-6)
        // The stage moves by the shift of these resources; the overlay's map is built from the same resources.
        let up = CGSize(width: 1920, height: 1080)
        let stage = RenderPipeline.sourceToOutput(upright: up, aspect: .original, center: (0.5, 0.5),
                                                  steady: (sx: shift.sx, sy: shift.sy, zoom: shift.zoom))
        let overlay = RenderPipeline.sourceToOutput(edit: e, upright: up, frame: 0, sourceTime: 0, outlinesOnly: false, resources: res)
        let p = CGPoint(x: 1000, y: 540)
        let a = p.applying(stage), b = p.applying(overlay)
        // x = 960 + 1.1 * (1000 - 960 + 0.03 * 1920) = 1067.36
        XCTAssertEqual(Double(a.x), 1067.36, accuracy: 0.01)
        XCTAssertEqual(Double(b.x), Double(a.x), accuracy: 0.001)
        XCTAssertEqual(Double(b.y), Double(a.y), accuracy: 0.001)
        // The outline view skips the stabilizer in both.
        let plain = RenderPipeline.sourceToOutput(edit: e, upright: up, frame: 0, sourceTime: 0, outlinesOnly: true, resources: res)
        XCTAssertEqual(Double(p.applying(plain).x), 1000, accuracy: 0.001)
    }

    // MARK: B2 / B3: a hand-placed blur that is one frame long blocks the export

    private func edit(_ tracks: [Track], frames: Int = 3, blurOn: Bool = true) -> EditModel {
        var e = EditModel()
        let times = (0..<frames).map { Double($0) * 0.1 }
        e.faces = FacesEdit(blurOn: blurOn, analysis: Analysis(times: times, width: 100, height: 200, fps: 10, tracks: tracks), look: Look.default)
        return e
    }

    private func hand(_ id: Int, frame: Int = 1) -> Track {
        TrackEdits.newTrack(id: id, frame: frame, box: (cx: 0.5, cy: 0.5, w: 0.1, h: 0.1))
    }

    private func shortIDs(_ e: EditModel) -> [Int] { FacesShortBlur.ids(e.faces) }

    private func blockerIDs(_ e: EditModel, _ p: UUID? = nil) -> [String] {
        FacesFeature().exportBlockers(e, projectID: p).map { $0.id }
    }

    func testOneFrameHandBlurBlocksTheExport() {
        let e = edit([hand(0)])
        XCTAssertEqual(shortIDs(e), [0])
        XCTAssertTrue(blockerIDs(e).contains("faces-short"))
        XCTAssertTrue(blockerIDs(e, UUID()).contains("faces-short"))
        XCTAssertTrue(Features.exportBlockers(e, projectID: UUID()).contains { $0.id == "faces-short" })
        let alert = FacesFeature.shortBlurAlerts(e.faces).first
        XCTAssertEqual(alert?.severity, .blocking)
        XCTAssertEqual(alert?.actions.count, 2)
    }

    func testFollowedOrRemovedOrConfirmedHandBlurDoesNotBlock() {
        // Followed: longer than one frame.
        var e = edit([hand(0)])
        let long = TrackEdits.setEnd(hand(0), 2)
        XCTAssertGreaterThan(long.count, 1)
        e.faces.setTracks([long])
        XCTAssertTrue(shortIDs(e).isEmpty)
        XCTAssertFalse(blockerIDs(e).contains("faces-short"))
        // Deleted.
        XCTAssertTrue(shortIDs(edit([])).isEmpty)
        // Turned off by the person: it blurs nothing and says so.
        var off = hand(0)
        off.off = true
        XCTAssertTrue(shortIDs(edit([off])).isEmpty)
        // No face blur at all (explicit choice).
        XCTAssertTrue(shortIDs(edit([hand(0)], blurOn: false)).isEmpty)
    }

    func testOneFrameVideoAndAutomaticBlursAreNotAffected() {
        XCTAssertTrue(shortIDs(edit([hand(0, frame: 0)], frames: 1)).isEmpty)
        var auto = hand(1)
        auto.manual = false
        XCTAssertTrue(shortIDs(edit([auto])).isEmpty)
        XCTAssertEqual(shortIDs(edit([auto, hand(2)])), [2])
    }

    func testWhileFollowingOnlyTheFollowingLineBlocks() {
        let e = edit([hand(0)])
        let p = UUID()
        let token = ProjectBusy.begin(p, .follow)
        let ids = blockerIDs(e, p)
        XCTAssertTrue(ids.contains("faces-following"))
        XCTAssertFalse(ids.contains("faces-short"))
        ProjectBusy.end(token)
        // The follow ended without landing (the blur is still one frame): blocked again.
        XCTAssertTrue(blockerIDs(e, p).contains("faces-short"))
    }

    /// A piece a split or trim left can be made a frame longer; no Follow is offered while another follow runs.
    func testTheOneFrameAlertsActions() {
        func ids(_ t: Track, following: Bool = false) -> [String] {
            FacesFeature.shortBlurAlerts(edit([t]).faces, following: following).first?.actions.map { $0.id } ?? []
        }
        var piece = hand(0)
        piece.edited = true
        // No one-tap way past the block, whether the blur was touched (moved, resized, trimmed) or just placed: only
        // following the face or deleting the blur.
        XCTAssertEqual(ids(piece), ["faces-short-follow", "faces-short-delete"])
        XCTAssertEqual(ids(piece, following: true), ["faces-short-delete"])
        XCTAssertEqual(ids(hand(0)), ["faces-short-follow", "faces-short-delete"])
        let alert = FacesFeature.shortBlurAlerts(edit([hand(0)]).faces, following: false).first
        XCTAssertEqual(alert?.severity, .blocking)
        XCTAssertEqual(alert?.message, L.s("טשטוש ידני נמצא בפריים אחד בלבד, אז הפנים לא מטושטשות בשאר הסרטון."))
    }

    func testAReopenedProjectWithAOneFrameHandBlurIsBlocked() throws {
        let e = edit([hand(0)])
        let data = try JSONEncoder().encode(e)
        let back = try JSONDecoder().decode(EditModel.self, from: data)
        XCTAssertEqual(shortIDs(back), [0])
        let plan = ExportPlan.make(sourceURL: URL(fileURLWithPath: "/tmp/x.mp4"), name: "x", edit: back, prefs: ExportPrefs(),
                                   uprightSize: CGSize(width: 100, height: 200), sourceDuration: 0.3, projectID: UUID())
        XCTAssertTrue(plan.isBlocked)
    }

    func testFollowedFlagIsPerTrack() {
        let s = FacesSession()
        XCTAssertFalse(s.isFollowingTrack(0))
        XCTAssertFalse(s.isFollowing)
    }
}
