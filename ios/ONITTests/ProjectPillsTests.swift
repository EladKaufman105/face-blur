import XCTest
@testable import ONIT

/// A project card's labels and date, and deleting with an undo.
final class ProjectPillsTests: XCTestCase {

    func testNothingYet() {
        XCTAssertEqual(ProjectPills.of(EditModel()).map { $0.kind }, [.none])
    }

    func testUnfinishedDetectionIsSaidFirst() {
        var e = EditModel()
        e.faces.blurOn = true
        XCTAssertEqual(ProjectPills.of(e).map { $0.kind }, [.unfinished])
    }

    func testEveryEditHasItsLabelInOrder() {
        var e = EditModel()
        var subs = SubsEdit()
        subs.words = [SubsWord(text: "a", start: 0, end: 1)]
        subs.cues = [SubsCue(id: 1, start: 0, end: 1, text: "a", wi: [0])]
        subs.bleeped = [0]
        e.subs = subs
        var sound = SoundEdit()
        sound.voice = .deep
        sound.sfx = [SoundSfxClip(id: 1, sound: "whoosh", at: 0)]
        e.sound = sound
        var cut = CutEdit()
        cut.ranges = [TimeSpan(start: 1, end: 2)]
        e.cut = cut
        XCTAssertEqual(ProjectPills.of(e).map { $0.kind }, [.subs, .bleeped, .voice, .sounds, .cuts])
    }

    func testWhen() {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(identifier: "UTC")!
        let now = Date(timeIntervalSince1970: 1_798_027_200)   // 2026-12-23 12:00 UTC
        XCTAssertTrue(ProjectPills.when(now, now: now, language: .en, calendar: cal).hasPrefix("Today"))
        XCTAssertTrue(ProjectPills.when(now.addingTimeInterval(-86_400), now: now, language: .en, calendar: cal).hasPrefix("Yesterday"))
        XCTAssertEqual(ProjectPills.when(now.addingTimeInterval(-10 * 86_400), now: now, language: .en, calendar: cal), "Dec 13")
        XCTAssertEqual(ProjectPills.when(now.addingTimeInterval(-400 * 86_400), now: now, language: .en, calendar: cal), "Nov 18, 2025")
    }

    @MainActor func testAHiddenProjectComesBackOrGoesWithItsFiles() async throws {
        let clip = try await TestClip.make()
        let store = ProjectStore()
        let p = try await store.importVideo(from: clip, name: "undo delete")
        store.hide(p.id)
        XCTAssertTrue(store.canRestore(p.id))
        XCTAssertNil(store.project(p.id))
        XCTAssertTrue(FileManager.default.fileExists(atPath: store.videoURL(p).path))
        store.restore(p.id)
        XCTAssertNotNil(store.project(p.id))
        store.hide(p.id)
        store.commitDeletes()
        // The home screen's "Undo" goes with it.
        XCTAssertFalse(store.canRestore(p.id))
        store.restore(p.id)
        XCTAssertNil(store.project(p.id))
        let gone = expectation(description: "files removed")
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) { gone.fulfill() }
        await fulfillment(of: [gone], timeout: 5)
        XCTAssertFalse(FileManager.default.fileExists(atPath: store.videoURL(p).path))
    }
}
