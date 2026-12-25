import XCTest
@testable import ONIT

/// The speech run's session with a fake recognition (no engine, no model): what `finished` and `interrupted` say after each
/// way a run ends, and what a template does with it.
@MainActor
final class SubsSessionTests: XCTestCase {

    private struct Boom: Error {}

    private func makeEditor() async throws -> (EditorModel, ProjectStore, Project) {
        let clip = try await TestClip.make()
        let store = ProjectStore()
        let project = try await store.importVideo(from: clip, name: "subs")
        let model = EditorModel(project: project, store: store, tasks: TaskCenter())
        return (model, store, project)
    }

    private func waitUntil(_ cond: () -> Bool) async {
        var n = 0
        while !cond() && n < 500 {
            try? await Task.sleep(nanoseconds: 10_000_000)
            n += 1
        }
    }

    private nonisolated static func words() -> SubsRunResult {
        let w = [SubsWord(text: "um", start: 0.1, end: 0.3), SubsWord(text: "hello", start: 0.4, end: 0.8)]
        return SubsRunResult(words: w, cues: Subs.wordsToCues(w, duration: 1, firstID: 1), language: "en")
    }

    private nonisolated static func never() async throws -> SubsRunResult {
        try await Task.sleep(nanoseconds: 600_000_000_000)
        return words()
    }

    private func finishedRun(_ s: SubsSession, _ m: EditorModel) async {
        s.recognition = { SubsSessionTests.words() }
        s.start(m)
        await waitUntil { !s.isRunning }
        XCTAssertTrue(s.finished)
    }

    /// A 9 s clip with the cut bridge in place, for the "cut" state of a word or a line.
    private func makeCutEditor() async throws -> (EditorModel, ProjectStore, Project) {
        CutOps.installBridge()
        let clip = try await TestClip.make(frames: 90)
        let store = ProjectStore()
        let project = try await store.importVideo(from: clip, name: "subs-cut")
        let model = EditorModel(project: project, store: store, tasks: TaskCenter())
        return (model, store, project)
    }

    func testACutMiddleWordDoesNotMakeTheLineCutAndCuttingTheLineCutsAllOfIt() async throws {
        let (model, store, project) = try await makeCutEditor()
        defer { store.delete(project.id) }
        let s = SubsSessions.shared.session(for: project.id)
        let line = TimeSpan(start: 0.2, end: 2.0), middle = TimeSpan(start: 0.9, end: 1.3)
        s.toggleCut(model, middle)
        XCTAssertTrue(s.isCut(model, middle))
        // The line's midpoint is inside the cut word, but less than half of the line is cut.
        XCTAssertFalse(s.isCut(model, line))
        s.toggleCut(model, line)
        XCTAssertTrue(s.isCut(model, line))
        XCTAssertEqual(model.edit.cutRanges.count, 1)
        let cut = try XCTUnwrap(model.edit.cutRanges.first)
        XCTAssertEqual(cut.start, line.start, accuracy: 0.05)
        XCTAssertEqual(cut.end, line.end, accuracy: 0.05)
    }

    func testAWordIsCutOnlyWhenAtLeastHalfOfItIs() async throws {
        let (model, store, project) = try await makeCutEditor()
        defer { store.delete(project.id) }
        let s = SubsSessions.shared.session(for: project.id)
        let word = TimeSpan(start: 1.0, end: 2.0)
        model.mutate("cut") { CutOps.set(&$0, [TimeSpan(start: 1.3, end: 1.7)]) }
        XCTAssertFalse(s.isCut(model, word), "0.4 of 1 s, over its midpoint")
        model.mutate("cut") { CutOps.set(&$0, [TimeSpan(start: 0.5, end: 1.5)]) }
        XCTAssertTrue(s.isCut(model, word), "exactly half")
        model.mutate("cut") { CutOps.set(&$0, [TimeSpan(start: 1.0, end: 1.6)]) }
        XCTAssertTrue(s.isCut(model, word))
        s.toggleCut(model, word)
        XCTAssertTrue(model.edit.cutRanges.isEmpty)
    }

    func testFinishedIsFalseAfterACancelAndIsResetByTheNextStart() async throws {
        let (model, store, project) = try await makeEditor()
        defer { store.delete(project.id) }
        let s = SubsSessions.shared.session(for: project.id)
        await finishedRun(s, model)
        s.recognition = { try await SubsSessionTests.never() }
        s.start(model)
        XCTAssertFalse(s.finished, "reset by the second start")
        s.cancel()
        XCTAssertFalse(s.finished)
        XCTAssertTrue(s.endedByCancel)
        XCTAssertEqual(s.stage, .idle)
        model.close()
    }

    func testFinishedIsFalseAfterAFailure() async throws {
        let (model, store, project) = try await makeEditor()
        defer { store.delete(project.id) }
        let s = SubsSessions.shared.session(for: project.id)
        await finishedRun(s, model)
        s.recognition = { throw Boom() }
        s.start(model)
        await waitUntil { !s.isRunning }
        XCTAssertFalse(s.finished)
        XCTAssertFalse(s.endedByCancel)
        if case .failed = s.stage {} else { XCTFail("\(s.stage)") }
        model.close()
    }

    /// A real error in the background is handled as an interruption there and said on return.
    func testAFailureInTheBackgroundIsAnInterruptionShownOnReturn() async throws {
        let (model, store, project) = try await makeEditor()
        defer { store.delete(project.id) }
        let s = SubsSessions.shared.session(for: project.id)
        await finishedRun(s, model)
        AppFront.shared.set(background: true)
        defer { AppFront.shared.set(background: false) }
        s.recognition = { throw Boom() }
        s.start(model)
        await waitUntil { !s.isRunning }
        XCTAssertFalse(s.finished)
        XCTAssertTrue(s.interrupted)
        XCTAssertFalse(s.endedByCancel)
        XCTAssertEqual(s.stage, .idle)
        AppFront.shared.set(background: false)
        s.appCameBack()
        XCTAssertEqual(s.stage, .failed(SubsSession.message(Boom())))
        model.close()
    }

    private func settings() -> TemplateSettings {
        var t = TemplateSettings.neutral(hebrewUI: true)
        t.blurOff = true
        t.createSubs = true
        t.cutFillers = true
        return t
    }

    /// The empty result of a recognition: a note, and not a step that failed (the batch does not make the video again).
    func testATemplateNotesAVideoWithNoSpeech() async throws {
        let (model, store, project) = try await makeEditor()
        defer { store.delete(project.id) }
        let s = SubsSessions.shared.session(for: project.id)
        s.recognition = { SubsRunResult(words: [], cues: [], language: "en") }
        let r = await TemplateRunner(model: model, settings: settings(), interactive: false).run()
        XCTAssertTrue(s.nothingToRecognize)
        XCTAssertFalse(r.stepFailed)
        XCTAssertFalse(r.cancelled)
        XCTAssertTrue(r.notes.contains(L.s("הכתוביות לא נוצרו: %@", L.s("לא זוהה דיבור בסרטון"))), "\(r.notes)")
        model.close()
    }

    /// Cancelled in the status strip: the template stops, with no "no speech" note and no cuts from older words.
    func testCancellingTheRecognitionCancelsTheTemplate() async throws {
        let (model, store, project) = try await makeEditor()
        defer { store.delete(project.id) }
        let s = SubsSessions.shared.session(for: project.id)
        await finishedRun(s, model)
        let cuts = model.edit.cutRanges
        s.recognition = { try await SubsSessionTests.never() }
        let runner = TemplateRunner(model: model, settings: settings(), interactive: false)
        let job = Task { await runner.run() }
        await waitUntil { s.isRunning }
        s.cancel()
        let r = await job.value
        XCTAssertTrue(r.cancelled)
        XCTAssertEqual(r.notes, [])
        XCTAssertEqual(model.edit.cutRanges, cuts)
        model.close()
    }
}
