import XCTest
@testable import ONIT

/// A template's steps on a real project (no screen).
@MainActor
final class TemplateRunnerTests: XCTestCase {

    /// A measuring that failed (the video could not be read) is measured again by the next run, not taken as final.
    func testTheStabilizerIsMeasuredAgainAfterAFailure() async throws {
        let clip = try await TestClip.make()
        let store = ProjectStore()
        let project = try await store.importVideo(from: clip, name: "steady")
        defer { store.delete(project.id) }
        let model = EditorModel(project: project, store: store, tasks: TaskCenter())
        defer { model.close() }
        var settings = TemplateSettings.neutral(hebrewUI: true)
        settings.blurOff = true
        settings.stabilize = 2
        let level = settings.stabilize
        func wantSteady() {
            model.mutate("steady") { e in
                var c = e.cut ?? CutEdit()
                c.steady = level
                e.cut = c
            }
        }
        let video = try Data(contentsOf: model.videoURL)
        try Data("not a video".utf8).write(to: model.videoURL)
        wantSteady()
        let failed = await TemplateRunner(model: model, settings: settings, interactive: false).run()
        XCTAssertTrue(failed.stepFailed)
        XCTAssertEqual(SteadyEngine.shared.phase(for: project.id), .failed)
        XCTAssertEqual(model.edit.steadyLevel, 0)

        try video.write(to: model.videoURL)
        wantSteady()
        let again = await TemplateRunner(model: model, settings: settings, interactive: false).run()
        XCTAssertFalse(again.stepFailed, "\(again.notes)")
        XCTAssertEqual(model.edit.steadyLevel, level)
        XCTAssertTrue(SteadyStore.shared.isReady(key: SteadyEngine.storeKey(project.id), level: level))
    }
}
