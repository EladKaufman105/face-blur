// The pure parts of the editor's background-task deck, the blur numbers, the context row's slots and the detection
// statistics.
import XCTest
@testable import ONIT

final class TaskDeckTests: XCTestCase {

    private func deck(_ ids: [String] = ["a", "b", "c"]) -> TaskDeckState {
        var s = TaskDeckState(ids: ids)
        s.travel = TaskDeckState.cardHeight + TaskDeckState.gap
        return s
    }

    func testAShortDragSpringsBack() {
        var s = deck()
        s.finger(-10)
        XCTAssertEqual(s.underID, "b")
        XCTAssertEqual(s.release(velocity: 0, sends: true, still: false), .settle(velocity: 0))
        XCTAssertEqual(s.curID, "a")
        s.settled()
        XCTAssertFalse(s.busy)
    }

    func testFarOrFlungSendsTheCardAway() {
        var far = deck()
        far.finger(-30)
        _ = far.release(velocity: 0, sends: true, still: false)
        XCTAssertEqual(far.curID, "b")
        // Nothing on screen moved: the arriving card is where it was.
        XCTAssertEqual(far.y, -30 + far.travel, accuracy: 0.001)

        var flung = deck()
        flung.finger(10)
        _ = flung.release(velocity: 500, sends: true, still: false)
        XCTAssertEqual(flung.curID, "c")

        // Flung back home: it stays, however far it was.
        var back = deck()
        back.finger(-30)
        _ = back.release(velocity: 500, sends: true, still: false)
        XCTAssertEqual(back.curID, "a")

        // A gesture that was taken away never sends.
        var taken = deck()
        taken.finger(-50)
        _ = taken.release(velocity: -900, sends: false, still: false)
        XCTAssertEqual(taken.curID, "a")
    }

    func testReducedMotionCrossfades() {
        var s = deck()
        XCTAssertEqual(s.next(still: true), .crossfade)
        XCTAssertEqual(s.curID, "b")
        XCTAssertEqual(s.fading, "a")
        XCTAssertEqual(s.y, 0)
    }

    func testAnEndedTaskMakesWayForTheNext() {
        var s = deck()
        s.sync(["b", "c"])
        XCTAssertEqual(s.curID, "b")
        XCTAssertEqual(s.gesture, 1)
        s.sync(["b", "c", "d"])
        XCTAssertEqual(s.curID, "b")
        XCTAssertEqual(s.gesture, 1)
    }

    func testPastItsWayOnlyTheArrivingCardGives() {
        var s = deck()
        s.finger(-500)
        XCTAssertEqual(s.y, -s.travel)
        XCTAssertLessThan(s.rub, 0)
        XCTAssertGreaterThan(s.rub, -TaskDeckState.rubber)
    }

    func testTheSpringNeverPassesHome() {
        for i in 0..<100 {
            XCTAssertGreaterThanOrEqual(TaskDeckState.spring(from: 20, velocity: -10_000, t: Double(i) / 100), 0)
        }
        XCTAssertEqual(TaskDeckState.spring(from: 20, velocity: 0, t: 0), 20, accuracy: 0.001)
        XCTAssertLessThan(TaskDeckState.spring(from: 20, velocity: 0, t: 0.4), 0.5)
    }

    func testOrderPercentAndSpokenText() {
        let cards = [TaskCard(id: "1", kind: .speech, label: "1"),
                     TaskCard(id: "2", kind: .engine, label: "2", waiting: true),
                     TaskCard(id: "3", kind: .faces, label: "3"),
                     TaskCard(id: "4", kind: .speech, label: "4")]
        XCTAssertEqual(TaskCard.sorted(cards).map { $0.id }, ["3", "1", "4", "2"])
        XCTAssertNil(TaskCard.percent(nil))
        XCTAssertEqual(TaskCard.percent(1), 99)
        XCTAssertEqual(TaskCard.percent(0.479), 47)
        XCTAssertTrue(TaskCard(id: "x", kind: .faces, label: "x", progress: 0.479).said.contains("40%"))
    }

    func testTheCardOfAJob() {
        func card(_ id: String, _ progress: Double?) -> TaskCard {
            TaskCard.of(ActiveTask(id: id, projectID: nil, kind: .faces, title: "t", progress: progress, cancel: nil))
        }
        XCTAssertEqual(card("faces-abc", nil).kind, .engine)
        XCTAssertEqual(card("faces-abc", 0.5).kind, .faces)
        XCTAssertTrue(card("faces-abc", 0.5).isDetection)
        XCTAssertEqual(card("faces-follow-abc", 0.5).kind, .follow)
        XCTAssertEqual(card("faces-group-abc", 0.5).kind, .faces)
        XCTAssertFalse(card("faces-group-abc", 0.5).isDetection)
    }

    func testKeyframesAndDrawings() {
        XCTAssertEqual(TaskMotion.keyframe(0.5, [(0, 0), (1, 10)]), 5, accuracy: 0.01)
        XCTAssertEqual(TaskMotion.swing(0.5, 1, 3), 3, accuracy: 0.001)
        XCTAssertEqual(TaskMotion.phase(1.5, 1), 0.5, accuracy: 0.001)
        let r = SVGPath.path("M0 0 H10 V10 L0 10 Z").boundingRect
        XCTAssertEqual(r.width, 10, accuracy: 0.001)
        XCTAssertEqual(r.height, 10, accuracy: 0.001)
    }

    func testBlursAreNumberedFromOne() {
        XCTAssertEqual(BlurNumber.of(0), 1)
        XCTAssertEqual(BlurNumber.of(7), 8)
    }

    @MainActor
    func testContextSlotsAndLengths() {
        XCTAssertEqual(EditorContextBar.slot(room: 360, count: 4), 90, accuracy: 0.001)
        // More than fit: whole buttons and a part of the next.
        XCTAssertEqual(EditorContextBar.slot(room: 360, count: 10), 360 / 4.55, accuracy: 0.001)
        XCTAssertEqual(CutPanel.length(65.4), "1:05")
        XCTAssertEqual(CutPanel.length(-3), "0:00")
    }

    func testStatsRates() {
        var history = FacesStatsHistory()
        _ = history.add(StatsSnapshot(atMs: 0))
        let v = history.add(StatsSnapshot(atMs: 1000, frames: 30, frameMs: 300, detections: 10, detectMs: 200))
        XCTAssertEqual(v.detectMs, 20, accuracy: 0.001)
        XCTAssertEqual(v.frameMs, 10, accuracy: 0.001)
        XCTAssertEqual(v.every, 3)
        XCTAssertEqual(v.detectHistory.count, 1)
        XCTAssertEqual(FacesStats.format(9.94), "9.9")
        XCTAssertEqual(FacesStats.format(12.4), "12")
    }
}
