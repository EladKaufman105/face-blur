// The editor's rules for what must not be lost or hidden: the alert strip, the subtitle drafts, the wait for a blurred
// frame.
import XCTest
@testable import ONIT

final class EditorReviewTests: XCTestCase {

    func testAPrivacyAlertThatComesInIsBroughtIntoView() {
        let now: [(id: String, blocking: Bool)] = [("faces-pending", true), ("sound-failed", true), ("check", false)]
        XCTAssertEqual(AlertStripLogic.scrollTarget(old: ["faces-pending", "check"], now: now), "sound-failed")
        // One that only informs never moves the strip.
        XCTAssertNil(AlertStripLogic.scrollTarget(old: ["faces-pending", "sound-failed"], now: now))
        XCTAssertNil(AlertStripLogic.scrollTarget(old: now.map { $0.id }, now: now))
        // One went away: back to the first privacy one.
        XCTAssertEqual(AlertStripLogic.scrollTarget(old: ["x"] + now.map { $0.id }, now: now), "faces-pending")
    }

    func testTheStripTakesWhatTheLayoutLeaves() {
        XCTAssertEqual(AlertStripLogic.cap(height: 800, kept: [56, 48, 104]), 592)
        XCTAssertEqual(AlertStripLogic.cap(height: 300, kept: [56, 48, 104, 60]), AlertStripLogic.floor)
    }

    func testWhatIsOutOfViewShows() {
        let seen = AlertStripLogic.hidden(content: CGRect(x: 0, y: 0, width: 100, height: 200), height: 200)
        XCTAssertFalse(seen.above)
        XCTAssertFalse(seen.below)
        let part = AlertStripLogic.hidden(content: CGRect(x: 0, y: -40, width: 100, height: 300), height: 200)
        XCTAssertTrue(part.above)
        XCTAssertTrue(part.below)
    }

    func testAnUntouchedDraftIsNeverWritten() {
        var d = CueDraft("A")
        XCTAssertNil(d.take(stored: "A"))
        // Merged while the field was open: the old text must not go over the new line.
        XCTAssertNil(d.take(stored: "A B"))
        XCTAssertEqual(d.text, "A B")
    }

    func testTypedTextIsWrittenOnce() {
        var d = CueDraft("A")
        d.text = "A!"
        XCTAssertEqual(d.take(stored: "A"), "A!")
        d.follow("A!")
        XCTAssertNil(d.take(stored: "A!"))
    }

    func testAChangeFromOutsideStartsTheDraftOver() {
        var d = CueDraft("A")
        d.text = "typed"
        d.follow("undone")
        XCTAssertEqual(d.text, "undone")
        XCTAssertNil(d.take(stored: "undone"))
        // Even before the view was told of the change.
        d.text = "typed again"
        XCTAssertNil(d.take(stored: "split"))
        XCTAssertEqual(d.text, "split")
    }

    func testTheFieldsOnScreenAreWrittenOnRequest() {
        let edits = PendingTextEdits()
        let field = UUID()
        var written = 0
        edits.register(field) { written += 1 }
        edits.flush()
        edits.remove(field)
        edits.flush()
        XCTAssertEqual(written, 1)
    }

    func testAnOutlinesFrameEndsNoWaitForTheBlur() {
        var edit = EditModel()
        let analysis = Analysis(times: [0, 0.1], width: 100, height: 100, fps: 10, tracks: [])
        edit.faces = FacesEdit(blurOn: true, analysis: analysis, look: Look.default)
        XCTAssertTrue(edit.faces.blurActive)
        let state = RenderState(edit: edit, outlinesOnly: true)
        var composed = 0
        state.whenFacesComposed { _ in composed += 1 }
        state.composed(state.snapshot(), at: 0)
        XCTAssertEqual(composed, 0)
        state.set(outlinesOnly: false)
        state.composed(state.snapshot(), at: 0)
        XCTAssertEqual(composed, 1)
    }
}
