import XCTest
import SwiftUI
@testable import ONIT

/// The status line (UI/Editor/StatusLine.swift): its states (Android BlurStatusTest), what can be thrown away
/// (StatusDismissTest) and the X of a reminder (AlertCloseTest).
@MainActor
final class FaceStatusTests: XCTestCase {
    private func edit(off: Int = 0, count: Int = 3, mode: String = "normal", reduced: Bool = false) -> FacesEdit {
        let box: [Float] = [0.5, 0.5, 0.2, 0.2]
        let tracks = (0..<count).map { i -> Track in
            var t = Track(id: i, first: 0, boxes: box, best: 0)
            t.off = i < off
            return t
        }
        var a = Analysis(times: [0, 0.1], width: 100, height: 200, fps: 10, tracks: tracks)
        a.mode = mode
        a.reduced = reduced
        a.lowConfidence = 1
        return FacesEdit(blurOn: true, analysis: a, look: .default)
    }

    private func status(_ f: FacesEdit, holes: Int = 0, places: [Int] = [], tasks: Bool = false) -> FaceStatus? {
        return FaceStatus.of(f, running: false, failed: false, tasks: tasks, holes: holes, places: places)
    }

    func testAWeakDetectionThatIsBlurredIsNoReasonToCheck() {
        XCTAssertEqual(status(edit())?.kind, .ok)
    }

    func testSuspectedHolesAreSaidUntilClosed() {
        var f = edit(reduced: true)
        let two = status(f, holes: 2, places: [1, 2])
        XCTAssertEqual(two?.text, L.s("לבדיקה: ייתכן שפנים לא טושטשו ב-%d מקומות", 2))
        XCTAssertEqual(two?.action, .nextHole)
        XCTAssertEqual(two?.away, .closeCheck(shown: [1, 2]))
        XCTAssertEqual(status(f, holes: 1)?.text, L.s("לבדיקה: ייתכן שפנים לא טושטשו במקום אחד"))
        // Closing the lighter detection's line never silences holes.
        f.notices.checkDone = true
        XCTAssertEqual(status(f, holes: 2)?.action, .nextHole)
        XCTAssertEqual(status(f)?.kind, .ok)
        // Someone turned off does not hide a hole; and it can't be closed by itself.
        XCTAssertEqual(status(edit(off: 1), holes: 2)?.action, .nextHole)
        XCTAssertNil(status(edit(off: 1))?.away)
        XCTAssertEqual(status(edit(off: 3), holes: 2)?.kind, .blocked)
    }

    func testAReducedDetectionIsSaidAndCanBeClosed() {
        let f = edit(reduced: true)
        XCTAssertEqual(status(f)?.text, L.s("לבדיקה: הזיהוי חלקי, כדאי לעבור על הפנים"))
        XCTAssertEqual(status(f)?.away, .closeCheck(shown: []))
    }

    /// After a fast or selfie detection the alert says it; faces left showing and holes stay on the line.
    func testAFastDetectionIsLeftToItsAlert() {
        for mode in ["fast", "selfie"] {
            var f = edit(mode: mode)
            XCTAssertNil(status(f))
            f.notices.checkDone = true
            XCTAssertNil(status(f))
            XCTAssertEqual(status(f, holes: 1)?.kind, .check)
            XCTAssertEqual(status(edit(off: 1, mode: mode))?.kind, .check)
            XCTAssertEqual(status(edit(off: 3, mode: mode))?.kind, .blocked)
        }
    }

    /// Privacy: thrown away hides "protected" and nothing else, and what has no close button can't be thrown.
    func testEveryOtherStateShowsAndStays() {
        var thrown = edit()
        thrown.notices.okDone = true
        XCTAssertNil(status(thrown))
        var pending = FacesEdit(blurOn: true, analysis: nil, look: .default)
        pending.notices.okDone = true
        var off = FacesEdit(blurOn: false, analysis: nil, look: .default)
        off.notices.okDone = true
        for f in [pending, off] {
            XCTAssertNotNil(status(f))
            XCTAssertNil(status(f)?.away)
            XCTAssertNil(status(f)?.awayKey)
        }
        for var f in [edit(off: 1), edit(off: 3), edit(count: 0)] {
            f.notices.okDone = true
            f.notices.checkDone = true
            XCTAssertNotNil(status(f))
            XCTAssertNil(status(f)?.away)
        }
        var holes = edit()
        holes.notices.okDone = true
        XCTAssertEqual(status(holes, holes: 2)?.kind, .check)
        XCTAssertEqual(status(holes, holes: 2)?.folds, true)
        XCTAssertEqual(status(edit())?.away, .closeOk)
        XCTAssertEqual(status(edit())?.folds, true)
        XCTAssertNil(status(edit(), tasks: true))
        XCTAssertNotNil(status(edit(off: 1), tasks: true))
    }

    private func swiped(_ part: CGFloat, velocity: CGFloat = 0, key: String? = "ok") -> StatusSwipe {
        var s = StatusSwipe()
        s.drag(dx: 12 * (part < 0 ? -1 : 1), dy: 2, key: key)
        s.drag(dx: 360 * part, dy: 2, key: key)
        s.release(velocity: velocity, width: 360, key: key)
        return s
    }

    func testFarEnoughOrFlungItGoesEitherWay() {
        XCTAssertTrue(swiped(-0.6).leaving)
        XCTAssertTrue(swiped(0.6).leaving)
        XCTAssertTrue(swiped(-0.15, velocity: -900).leaving)
        XCTAssertTrue(swiped(0.15, velocity: 900).leaving)
        // Short and slow, or flung back: it stays.
        XCTAssertEqual(swiped(0.15), StatusSwipe())
        XCTAssertEqual(swiped(-0.15), StatusSwipe())
        XCTAssertEqual(swiped(0.6, velocity: -900), StatusSwipe())
    }

    func testAVerticalMoveAndAStateThatCantBeThrownLeaveIt() {
        var s = StatusSwipe()
        s.drag(dx: 10, dy: 30, key: "ok")
        s.drag(dx: 300, dy: 30, key: "ok")
        XCTAssertEqual(s.offset(for: "ok"), 0)
        s.release(velocity: 900, width: 360, key: "ok")
        XCTAssertFalse(s.leaving)
        XCTAssertEqual(swiped(0.9, key: nil), StatusSwipe())
    }

    /// A warning, or other places, arriving under the finger or during the slide out: nothing is moved or closed.
    func testWhatTheLineSaysChangingEndsTheSwipe() {
        for next in [nil, "check holes [7]", "check holes [3, 7, 9]"] as [String?] {
            var s = StatusSwipe()
            s.drag(dx: -216, dy: 0, key: "check holes [3]")
            XCTAssertEqual(s.offset(for: "check holes [3]"), -216)
            s.changed(to: next)
            XCTAssertEqual(s.offset(for: next), 0)
            s.drag(dx: -250, dy: 0, key: next)
            XCTAssertEqual(s.offset(for: next), 0)
            s.release(velocity: -900, width: 360, key: next)
            XCTAssertFalse(s.leaving)
        }
        var leaving = swiped(-0.6, key: "check holes [3]")
        XCTAssertTrue(leaving.leaving)
        leaving.changed(to: "check holes [7]")
        XCTAssertFalse(leaving.leaving)
        XCTAssertEqual(leaving.offset(for: "check holes [7]"), 0)
    }

    func testAnotherNoticeHasAnotherKey() {
        let f = edit()
        XCTAssertNotEqual(status(f, holes: 1, places: [3])?.awayKey, status(f, holes: 1, places: [7])?.awayKey)
        XCTAssertNotEqual(status(f)?.awayKey, status(f, holes: 1, places: [3])?.awayKey)
    }

    // MARK: The alert's X

    private func height(_ alert: EditorAlert, width: CGFloat, size: DynamicTypeSize) -> CGFloat {
        let card = AlertCard(alert: alert, run: { _ in })
            .environment(\.layoutDirection, .rightToLeft)
            .dynamicTypeSize(size)
        return UIHostingController(rootView: card).sizeThatFits(in: CGSize(width: width, height: 1000)).height
    }

    func testTheXMakesAOneLineCardNoTallerThanItself() {
        let plain = EditorAlert(id: "faces-fast", severity: .notice, message: "זיהוי מהיר: בקהל כדאי לבדוק")
        var closable = plain
        closable.close = AlertAction(id: "x", title: "x") { _ in }
        for (width, size) in [(CGFloat(360), DynamicTypeSize.large), (411, .xxxLarge)] {
            XCTAssertLessThanOrEqual(height(plain, width: width, size: size), 49)
            XCTAssertLessThanOrEqual(height(closable, width: width, size: size), 49)
        }
        XCTAssertGreaterThanOrEqual(height(closable, width: 360, size: .large), AlertStripLogic.closeSize - 0.5)
    }

    func testTheFastReminderCanBeClosedAndStaysClosed() {
        var f = edit(mode: "fast")
        let notes = FacesFeature.reminders(f)
        XCTAssertEqual(notes.map { $0.id }, ["faces-fast"])
        XCTAssertEqual(notes[0].message, L.s("זיהוי מהיר: בקהל כדאי לבדוק"))
        XCTAssertNotNil(notes[0].close)
        f.notices.lighterNoteClosed = true
        XCTAssertEqual(FacesFeature.reminders(f), [])
        // The export sheet still says it.
        XCTAssertEqual(FacesFeature.caveats(f).map { $0.id }, ["faces-fast"])
        // A face left unblurred has no X.
        let partial = FacesFeature.reminders(edit(off: 1))
        XCTAssertEqual(partial.map { $0.id }, ["faces-partial"])
        XCTAssertNil(partial[0].close)
    }
}
