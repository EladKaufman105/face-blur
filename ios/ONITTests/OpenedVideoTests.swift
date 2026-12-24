import XCTest
@testable import ONIT

/// A video another app hands over: only the app's own copy of it is deleted.
final class OpenedVideoTests: XCTestCase {
    func testOnlyTheAppsOwnCopyIsItsToDelete() {
        let docs = URL(fileURLWithPath: "/x/Documents"), tmp = URL(fileURLWithPath: "/x/tmp")
        func own(_ p: String) -> Bool { OpenedVideo.isOwnCopy(URL(fileURLWithPath: p), documents: docs, temporary: tmp) }
        XCTAssertTrue(own("/x/Documents/Inbox/a.mov"))
        XCTAssertTrue(own("/x/tmp/a.mov"))
        XCTAssertFalse(own("/x/Documents/a.mov"))
        XCTAssertFalse(own("/x/Documents/Inbox/../a.mov"))
        XCTAssertFalse(own("/elsewhere/a.mov"))
    }

    @MainActor func testTheHandedFileBecomesAProjectAndStaysWhereItWasNotOurs() async throws {
        let clip = try await TestClip.make()
        let dir = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("handed-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let original = dir.appendingPathComponent("holiday.mov")
        try FileManager.default.moveItem(at: clip, to: original)
        let store = ProjectStore()
        let p = try await OpenedVideo.take(original, into: store, look: Look.default, fallbackName: "video")
        defer { store.delete(p.id) }
        XCTAssertEqual(p.name, "holiday")
        XCTAssertTrue(FileManager.default.fileExists(atPath: original.path))
    }
}

/// The full-screen preview says when faces are not blurred.
final class FullPreviewTests: XCTestCase {
    func testAnUnfinishedDetectionIsNeverSilent() {
        var f = FacesEdit()
        XCTAssertNil(FullPreview.warning(edit: f, notice: .none))
        f.blurOn = true
        XCTAssertNotNil(FullPreview.warning(edit: f, notice: .none))
        XCTAssertNotNil(FullPreview.warning(edit: f, notice: .notYetBlurred))
    }
}
