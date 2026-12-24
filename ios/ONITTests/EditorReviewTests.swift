// The editor's rules for what must not be lost or hidden: the alert strip, the subtitle drafts, the wait for a blurred
// frame.
import SwiftUI
import UIKit
import XCTest
@testable import ONIT

private final class DraftProbe: ObservableObject {
    @Published var stored = "A"
    var type: ((String) -> Void)?
    var writeAndUndo: (() -> Void)?
    var read: (() -> String)?
}

private struct DraftProbeView: View {
    @ObservedObject var probe: DraftProbe
    @State private var draft = CueDraft("A")

    var body: some View {
        Text(draft.text)
            .followsStoredText(probe.stored, $draft)
            .onAppear {
                probe.type = { draft.text = $0 }
                probe.read = { draft.text }
                probe.writeAndUndo = {
                    let before = probe.stored
                    if let text = draft.take(stored: before) {
                        probe.stored = text
                        draft.follow(text)
                    }
                    probe.stored = before
                }
            }
    }
}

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

    /// A field over a history of the line's text, as the editor's undo keeps it.
    private final class Line {
        var history: [String]
        var draft: CueDraft
        let edits = PendingTextEdits()
        var stored: String { history[history.count - 1] }

        init(_ history: [String]) {
            self.history = history
            draft = CueDraft(history[history.count - 1])
            edits.register(UUID()) { [unowned self] in
                guard let text = self.draft.take(stored: self.stored) else { return }
                self.history.append(text)
                self.draft.follow(self.stored)
            }
        }

        /// What the view does after any change (`followsStoredText`).
        func update() {
            if draft.stale(stored) { draft.follow(stored) }
        }
    }

    func testUndoWhileTypingThenASecondUndoSkipsNoStep() {
        let line = Line(["created", "A"])
        line.draft.text = "A typed"
        // The first undo: the text is written and undone in one action.
        line.edits.flush()
        line.history.removeLast()
        line.update()
        XCTAssertEqual(line.draft.text, "A")
        // The second: nothing is written first, so it undoes the step before.
        line.edits.flush()
        XCTAssertEqual(line.history, ["created", "A"])
        line.history.removeLast()
        line.update()
        XCTAssertEqual(line.draft.text, "created")
        // What is typed next is kept.
        line.draft.text = "again"
        line.edits.flush()
        XCTAssertEqual(line.stored, "again")
    }

    func testMergeIntoTheTextThatWasThereBeforeTyping() {
        let line = Line(["A B"])
        line.draft.text = "A"
        line.edits.flush()
        // Merged with the next line, "B": the same text as before the typing.
        line.history.append("A B")
        line.update()
        XCTAssertEqual(line.draft.text, "A B")
        line.draft.text = "A B C"
        line.edits.flush()
        XCTAssertEqual(line.stored, "A B C")
    }

    /// The same sequence through SwiftUI: one action writes the draft and takes the write back, so the stored text never
    /// looks changed to the view.
    @MainActor
    func testAFieldsDraftFollowsAWriteUndoneInTheSameAction() async throws {
        let probe = DraftProbe()
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = UIHostingController(rootView: DraftProbeView(probe: probe))
        window.isHidden = false
        defer { window.isHidden = true }
        func settle() async throws { try await Task.sleep(nanoseconds: 300_000_000) }
        try await settle()
        let type = try XCTUnwrap(probe.type)
        type("A typed")
        try await settle()
        probe.writeAndUndo?()
        try await settle()
        XCTAssertEqual(probe.read?(), "A")
        type("A again")
        try await settle()
        XCTAssertEqual(probe.read?(), "A again")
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
