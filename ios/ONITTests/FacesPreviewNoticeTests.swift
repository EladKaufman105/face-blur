import XCTest
@testable import ONIT

/// What the preview says while faces are searched for and after (web `Editor.tsx` `notYet` / `.orig-badge`).
final class FacesPreviewNoticeTests: XCTestCase {
    private func found(_ tracks: [Track] = []) -> Analysis {
        return Analysis(times: [0, 0.1], width: 100, height: 100, fps: 10, tracks: tracks,
                        cuts: [], lowConfidence: 0, mode: "normal")
    }

    private func face() -> Track {
        return Track(id: 0, first: 0, boxes: [0.5, 0.5, 0.2, 0.2], best: 0)
    }

    private func edit(blurOn: Bool = true, _ analysis: Analysis? = nil) -> FacesEdit {
        var e = FacesEdit()
        e.blurOn = blurOn
        e.analysis = analysis
        return e
    }

    private func notice(_ e: FacesEdit, running: Bool = false, awaiting: Bool = false, outlines: Bool = false) -> FacesPreviewNotice {
        return FacesPreviewNotice.of(edit: e, running: running, awaitingBlurredFrame: awaiting, outlinesOnly: outlines)
    }

    func testFirstSearchIsLabelledInEveryView() {
        XCTAssertEqual(notice(edit(), running: true), .notYetBlurred)
        // Never both labels.
        XCTAssertEqual(notice(edit(), running: true, outlines: true), .notYetBlurred)
    }

    func testTheLabelStaysUntilAFrameWithTheBlursIsComposed() {
        XCTAssertEqual(notice(edit(found([face()])), awaiting: true), .notYetBlurred)
        XCTAssertEqual(notice(edit(found()), awaiting: true), .notYetBlurred)
        XCTAssertEqual(notice(edit(found([face()]))), .none)
        // Blur turned off meanwhile: no blur is on the way.
        XCTAssertEqual(notice(edit(blurOn: false, found([face()])), awaiting: true), .none)
    }

    func testReSearchKeepsTheBlursAndSaysNothing() {
        XCTAssertEqual(notice(edit(found([face()])), running: true), .none)
        XCTAssertEqual(notice(edit(found([face()])), running: true, outlines: true), .original)
    }

    /// Cancelled or failed: nothing is kept of the search (the edit still has no faces), and no label promises a blur.
    /// The alert strip and the export gate speak for it. A new run is labelled again.
    func testAStoppedSearchAndItsRestart() {
        let pending = edit()
        XCTAssertTrue(pending.faceBlurPending)
        XCTAssertEqual(notice(pending), .none)
        XCTAssertEqual(notice(pending, outlines: true), .none)
        XCTAssertEqual(notice(pending, running: true), .notYetBlurred)
    }

    func testOriginalLabelNeedsTheOutlinesViewAndBlurs() {
        XCTAssertEqual(notice(edit(found([face()])), outlines: true), .original)
        XCTAssertEqual(notice(edit(found()), outlines: true), .none)
    }

    func testTheLabelGoesToTheFootUnderTopSubtitles() {
        XCTAssertFalse(FacesPreviewNotice.atFoot(nil))
        var subs = SubsEdit()
        subs.style.position = 0.1
        // No subtitles on the picture: the label stays at the top.
        XCTAssertFalse(FacesPreviewNotice.atFoot(subs))
        subs.cues = [SubsCue(id: 1, start: 0, end: 1, text: "א")]
        XCTAssertTrue(FacesPreviewNotice.atFoot(subs))
        subs.style.position = 0.86
        XCTAssertFalse(FacesPreviewNotice.atFoot(subs))
    }

    func testOnlyAFrameMadeWithTheFacesEndsTheWait() {
        let state = RenderState(edit: EditModel(faces: edit()))
        var calls = 0
        state.whenFacesComposed { calls += 1 }
        state.composed(state.snapshot())
        XCTAssertEqual(calls, 0)
        state.set(edit: EditModel(faces: edit(found([face()]))))
        state.composed(state.snapshot())
        state.composed(state.snapshot())
        XCTAssertEqual(calls, 1)
    }
}
