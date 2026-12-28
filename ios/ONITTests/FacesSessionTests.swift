import XCTest
@testable import ONIT

/// The detection's session with a fake analyzer and a fake comparison: a first search's faces are in the edit while
/// they are compared, whatever ends the comparing keeps them, and blurs edited meanwhile are not labelled.
@MainActor
final class FacesSessionTests: XCTestCase {
    private final class FakeAnalyzer: FaceAnalyzing {
        var result: Analysis?
        var calls = 0
        /// true: the analysis runs until it is cancelled.
        var hangs = false

        func analyze(url: URL, progress: @escaping (AnalyzeProgress) -> Void,
                     isCancelled: @escaping () -> Bool) async throws -> Analysis {
            calls += 1
            while hangs {
                if isCancelled() { throw AnalyzeError.cancelled }
                try? await Task.sleep(nanoseconds: 10_000_000)
            }
            guard let r = result else { throw AnalyzeError.readFailed("no") }
            return r
        }
    }

    /// The comparison: waits until `open`, then gives `groups` (nil: it failed); stopped: nothing.
    private final class Gate: @unchecked Sendable {
        var started = false
        var open = false
        var groups: [[Int]]? = [[0, 1]]

        var grouper: FacesGrouper {
            return { _, _, _, _, _, _, _, isStopped in
                self.started = true
                while !self.open && !isStopped() { try? await Task.sleep(nanoseconds: 10_000_000) }
                return isStopped() ? nil : self.groups
            }
        }
    }

    override func setUp() {
        super.setUp()
        ProjectBusy.clearAll()
    }

    override func tearDown() {
        ProjectBusy.clearAll()
        super.tearDown()
    }

    /// Two faces one after the other, with crops to compare.
    private func twoFaces() -> Analysis {
        let box: [Float] = [0.5, 0.5, 0.2, 0.2]
        var boxes: [Float] = []
        for _ in 0..<3 { boxes += box }
        var a = Analysis(times: (0..<10).map { Double($0) / 10 }, width: 160, height: 120, fps: 10,
                         tracks: [Track(id: 0, first: 0, boxes: boxes, best: 0), Track(id: 1, first: 5, boxes: boxes, best: 5)])
        a.reidPlan = [ReidPick(id: 0, frame: 0, box: box), ReidPick(id: 1, frame: 5, box: box)]
        return a
    }

    private func makeEditor() async throws -> (EditorModel, ProjectStore, Project, FakeAnalyzer, Gate) {
        let clip = try await TestClip.make()
        let store = ProjectStore()
        let project = try await store.importVideo(from: clip, name: "faces")
        let model = EditorModel(project: project, store: store, tasks: TaskCenter())
        let fake = FakeAnalyzer()
        fake.result = twoFaces()
        let gate = Gate()
        model.faces.analyzers = AnalyzerProvider(make: { fake })
        model.faces.grouper = gate.grouper
        return (model, store, project, fake, gate)
    }

    private func waitUntil(_ done: () -> Bool, file: StaticString = #filePath, line: UInt = #line) async {
        for _ in 0..<500 {
            if done() { return }
            try? await Task.sleep(nanoseconds: 10_000_000)
        }
        XCTFail("timed out", file: file, line: line)
    }

    private func people(_ model: EditorModel) -> [Int?] { model.tracks.map { $0.person } }

    // MARK: A first search

    func testFacesAreInTheEditWhileComparedAndThePeopleAreNoUndoStep() async throws {
        let (model, store, project, _, gate) = try await makeEditor()
        defer { store.delete(project.id) }
        model.faces.startDetection()
        await waitUntil { gate.started }
        XCTAssertTrue(model.faces.isRunning)
        XCTAssertNotNil(model.faces.comparing)
        XCTAssertTrue(model.edit.faces.blurActive)
        XCTAssertEqual(people(model), [nil, nil])
        XCTAssertNotNil(store.project(project.id)?.edit.faces.analysis)
        // The export still waits for the run.
        XCTAssertTrue(model.exportBlockers.contains { $0.id == "faces-rerunning" })
        let steps = model.undoCount
        gate.open = true
        await waitUntil { !model.faces.isRunning }
        XCTAssertNotNil(model.tracks[0].person)
        XCTAssertEqual(model.tracks[0].person, model.tracks[1].person)
        XCTAssertEqual(model.undoCount, steps)
        XCTAssertTrue(model.exportBlockers.isEmpty)
        XCTAssertEqual(model.faces.lastOutcome?.ok, true)
        model.close()
    }

    private func assertKeptUngrouped(_ model: EditorModel, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(model.edit.faces.blurActive, file: file, line: line)
        XCTAssertEqual(model.edit.faces.enabledCount, 2, file: file, line: line)
        XCTAssertEqual(people(model), [nil, nil], file: file, line: line)
        XCTAssertEqual(model.faces.lastOutcome?.ok, true, file: file, line: line)
        XCTAssertTrue(model.exportBlockers.isEmpty, file: file, line: line)
    }

    func testCancelWhileComparingKeepsTheFaces() async throws {
        let (model, store, project, _, gate) = try await makeEditor()
        defer { store.delete(project.id) }
        model.faces.startDetection()
        await waitUntil { gate.started }
        model.faces.userCancel()
        await waitUntil { !model.faces.isRunning }
        assertKeptUngrouped(model)
        model.close()
    }

    func testTheTimeLimitAndAFailureKeepTheFaces() async throws {
        for limit in [true, false] {
            let (model, store, project, _, gate) = try await makeEditor()
            defer { store.delete(project.id) }
            if limit {
                model.faces.budgetSeconds = -1
            } else {
                gate.groups = nil
                gate.open = true
            }
            model.faces.startDetection()
            await waitUntil { gate.started && !model.faces.isRunning }
            assertKeptUngrouped(model)
            model.close()
        }
    }

    func testLeavingTheEditorWhileComparingKeepsTheFaces() async throws {
        let (model, store, project, _, gate) = try await makeEditor()
        defer { store.delete(project.id) }
        model.faces.startDetection()
        await waitUntil { gate.started }
        model.close()
        XCTAssertFalse(model.faces.isRunning)
        assertKeptUngrouped(model)
        XCTAssertEqual(store.project(project.id)?.edit.faces.analysis?.tracks.count, 2)
    }

    func testABlurTurnedOffWhileComparedIsNotGrouped() async throws {
        let (model, store, project, _, gate) = try await makeEditor()
        defer { store.delete(project.id) }
        model.faces.startDetection()
        await waitUntil { gate.started }
        model.toggleOff(0)
        gate.open = true
        await waitUntil { !model.faces.isRunning }
        XCTAssertTrue(model.tracks[0].off)
        XCTAssertNotEqual(model.tracks[0].person, model.tracks[1].person)
        model.close()
    }

    // MARK: Grouping asked for by hand

    private func ungrouped() async throws -> (EditorModel, ProjectStore, Project, Gate) {
        let (model, store, project, _, gate) = try await makeEditor()
        let a = twoFaces()
        model.mutate("faces") { e in
            e.faces.blurOn = true
            e.faces.analysis = a
        }
        XCTAssertTrue(model.faces.canGroup)
        model.faces.groupNow()
        return (model, store, project, gate)
    }

    private func finishGrouping(_ model: EditorModel, _ gate: Gate) async {
        await waitUntil { gate.started }
        gate.open = true
        await waitUntil { !model.faces.isGrouping }
    }

    func testGroupNowGroupsUntouchedBlurs() async throws {
        let (model, store, project, gate) = try await ungrouped()
        defer { store.delete(project.id) }
        await finishGrouping(model, gate)
        XCTAssertNotNil(model.tracks[0].person)
        XCTAssertEqual(model.tracks[0].person, model.tracks[1].person)
        model.close()
    }

    func testGroupNowLeavesABlurEditedMeanwhile() async throws {
        let (model, store, project, gate) = try await ungrouped()
        defer { store.delete(project.id) }
        model.mutate("trim") { e in
            var list = e.faces.tracks
            list[0] = TrackEdits.setEnd(list[0], 1)
            e.faces.setTracks(list)
        }
        await finishGrouping(model, gate)
        XCTAssertNil(model.tracks[0].person)
        XCTAssertNotNil(model.tracks[1].person)
        model.close()
    }

    func testGroupNowNeverGroupsABlurTurnedOffMeanwhile() async throws {
        let (model, store, project, gate) = try await ungrouped()
        defer { store.delete(project.id) }
        model.toggleOff(0)
        await finishGrouping(model, gate)
        XCTAssertTrue(model.tracks[0].off)
        XCTAssertNotEqual(model.tracks[0].person, model.tracks[1].person)
        model.close()
    }

    // MARK: A following and the editor's close

    func testAFollowingGoesOnAfterTheEditorIsClosedAndEndsWhenTheProjectIsOpenedAgain() async throws {
        let (model, store, project, _, _) = try await makeEditor()
        defer { store.delete(project.id) }
        let a = twoFaces()
        model.mutate("faces") { e in
            e.faces.blurOn = true
            e.faces.analysis = a
        }
        XCTAssertTrue(model.faces.follow(trackID: 0, direction: 0, frame: 0))
        model.close()
        XCTAssertTrue(ProjectBusy.isBusy(project.id, .follow))
        XCTAssertTrue(model.faces.isFollowing)
        // (Nothing ran in between: the following lands on the main thread.)
        let again = EditorModel(project: try XCTUnwrap(store.project(project.id)), store: store, tasks: TaskCenter())
        XCTAssertFalse(ProjectBusy.isBusy(project.id, .follow))
        XCTAssertFalse(model.faces.isFollowing)
        again.close()
    }

    // MARK: A template's faces step

    private func runner(_ model: EditorModel) -> TemplateRunner {
        var s = TemplateSettings.neutral(hebrewUI: true)
        s.blurOff = false
        return TemplateRunner(model: model, settings: s, interactive: false)
    }

    func testATemplatesFacesStepFindsTheFacesAndSaysWhenItCompares() async throws {
        let (model, store, project, fake, gate) = try await makeEditor()
        defer { store.delete(project.id) }
        let r = runner(model)
        var phases: [TemplatePhase] = []
        r.report = { phase, _ in
            phases.append(phase)
            if phase == .comparing { gate.open = true }
        }
        var result = TemplateRunResult()
        await r.facesStep(&result)
        XCTAssertEqual(result.failures, [])
        XCTAssertTrue(phases.contains(.comparing))
        XCTAssertTrue(model.edit.faces.blurActive)
        XCTAssertEqual(fake.calls, 1)
        // Faces found with enough: not looked for again.
        await r.facesStep(&result)
        XCTAssertEqual(fake.calls, 1)
        model.close()
    }

    func testATemplatesFacesStepFailsWhenTheDetectionDoes() async throws {
        let (model, store, project, fake, _) = try await makeEditor()
        defer { store.delete(project.id) }
        fake.result = nil
        var result = TemplateRunResult()
        await runner(model).facesStep(&result)
        XCTAssertEqual(result.failures, [L.s("הפנים לא מטושטשות: זיהוי הפנים נכשל")])
        XCTAssertEqual(fake.calls, 1)
        XCTAssertTrue(model.edit.faces.faceBlurPending)
        model.close()
    }

    func testATemplatesFacesStepDoesNotRestartWhatThePersonCancelled() async throws {
        let (model, store, project, fake, _) = try await makeEditor()
        defer { store.delete(project.id) }
        fake.hangs = true
        let r = runner(model)
        r.report = { _, _ in model.faces.userCancel() }
        var result = TemplateRunResult()
        await r.facesStep(&result)
        XCTAssertEqual(result.failures, [L.s("הזיהוי לא הסתיים: הפנים לא מטושטשות")])
        XCTAssertTrue(model.edit.faces.faceBlurPending)
        model.close()
    }

    // MARK: The provider and the budget

    func testTheAnalyzerIsMadeOnce() async throws {
        final class Count: @unchecked Sendable { var made = 0 }
        let count = Count()
        let provider = AnalyzerProvider(make: {
            count.made += 1
            Thread.sleep(forTimeInterval: 0.05)
            if count.made == 1 { throw AnalyzeError.modelMissing("x") }
            return FakeAnalyzer()
        })
        do {
            _ = try await provider.analyzer()
            XCTFail("the first one fails")
        } catch {}
        async let a = provider.analyzer()
        async let b = provider.analyzer()
        let (x, y) = try await (a, b)
        XCTAssertTrue(x === y)
        XCTAssertEqual(count.made, 2)
    }

    func testTheBudgetCountsOnlyTimeAtWork() {
        var now = 100.0
        let budget = ActiveTimeBudget(seconds: 10, maxGap: 5, now: { now })
        now += 4
        XCTAssertFalse(budget.isSpent())
        // Suspended for an hour: it counts as one gap.
        now += 3600
        XCTAssertFalse(budget.isSpent())
        now += 2
        XCTAssertTrue(budget.isSpent())
    }

    // MARK: The notices (Android DetectionHistoryTest)

    /// One face lost for over a second and found again: one place to check.
    private func lostFace() -> Analysis {
        let box: [Float] = [0.5, 0.4, 0.08, 0.08]
        let boxes = (0..<60).flatMap { _ in box }
        return Analysis(times: (0..<200).map { Double($0) / 30 }, width: 1080, height: 1920, fps: 30,
                        tracks: [Track(id: 0, first: 0, boxes: boxes, best: 0), Track(id: 1, first: 100, boxes: boxes, best: 100)])
    }

    func testAPlaceGoneToStaysSeenThroughUndoUntilANewDetection() async throws {
        let (model, store, project, fake, _) = try await makeEditor()
        defer { store.delete(project.id) }
        fake.result = lostFace()
        model.faces.startDetection()
        await waitUntil { !model.faces.isRunning }
        XCTAssertEqual(model.faces.openHoles().places.map { $0.frame }, [60])
        model.mutate("x") { $0.faces.analysis?.tracks[0].scale = 1.1 }
        let steps = model.undoCount
        model.faces.nextHole()
        XCTAssertEqual(model.undoCount, steps)
        XCTAssertTrue(model.faces.openHoles().places.isEmpty)
        model.faces.closeOk()
        model.undo()
        XCTAssertTrue(model.faces.openHoles().places.isEmpty)
        XCTAssertTrue(model.edit.faces.notices.okDone)
        XCTAssertEqual(store.project(project.id)?.edit.faces.notices, model.edit.faces.notices)
        // Run again: everything is said again.
        model.faces.rerun(choice: model.edit.faces.detect, mode: .add)
        await waitUntil { !model.faces.isRunning }
        XCTAssertEqual(model.edit.faces.notices, FacesNotices())
        XCTAssertFalse(model.faces.openHoles().places.isEmpty)
        model.close()
    }

    func testClosingTheNoticeClosesOnlyWhatItSaid() async throws {
        let (model, store, project, fake, _) = try await makeEditor()
        defer { store.delete(project.id) }
        fake.result = lostFace()
        model.faces.startDetection()
        await waitUntil { !model.faces.isRunning }
        let said = model.faces.openHoles().keys
        XCTAssertEqual(said.count, 1)
        model.faces.closeCheck(shown: said)
        XCTAssertTrue(model.faces.openHoles().places.isEmpty)
        XCTAssertFalse(model.edit.faces.notices.checkDone)
        model.close()
    }
}
