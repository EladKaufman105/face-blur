import XCTest
import CoreImage
import AVFoundation
@testable import ONIT

/// Background processing: the pure decisions (when to ask the system, the CPU instead of the GPU, a failure in the
/// background is an interruption). The system's task itself needs a device.
@MainActor
final class BackgroundWorkTests: XCTestCase {

    private func rules(_ tasks: Int, front: Bool, out: Bool, held: Bool, blocked: Bool = false) -> BackgroundRules.Action {
        return BackgroundRules(taskCount: tasks, inFront: front, requestOut: out, held: held, blocked: blocked).action
    }

    func testDecisions() {
        XCTAssertEqual(rules(0, front: true, out: false, held: false), .nothing)
        XCTAssertEqual(rules(1, front: true, out: false, held: false), .submit)
        XCTAssertEqual(rules(1, front: false, out: false, held: false), .nothing, "a request is made in front only")
        XCTAssertEqual(rules(1, front: true, out: true, held: false), .nothing, "one request at a time")
        XCTAssertEqual(rules(1, front: true, out: false, held: false, blocked: true), .nothing)
        XCTAssertEqual(rules(2, front: false, out: false, held: true), .update)
        XCTAssertEqual(rules(0, front: false, out: false, held: true), .complete)
        XCTAssertEqual(rules(0, front: true, out: true, held: false), .cancelRequest)
    }

    func testAStoppedTaskEndsWhenTheWorkHasUnwound() {
        func stopped(_ n: Int) -> BackgroundRules.Action {
            return BackgroundRules(taskCount: n, inFront: false, requestOut: false, held: true, blocked: true, stopping: true).action
        }
        XCTAssertEqual(stopped(1), .nothing)
        XCTAssertEqual(stopped(0), .finishStopped)
    }

    func testAPausedBatchGoesOnOnceTheAppIsActive() {
        XCTAssertTrue(BatchRunner.mustResume(state: .paused, appActive: true))
        XCTAssertFalse(BatchRunner.mustResume(state: .paused, appActive: false))
        XCTAssertFalse(BatchRunner.mustResume(state: .done, appActive: true))
        XCTAssertFalse(BatchRunner.mustResume(state: .running, appActive: true))
    }

    private func pausedRunner(active: Bool, _ w: BatchTests.FakeWorker) async -> (BatchRunner, UUID) {
        let runner = BatchRunner()
        runner.isAppActive = { active }
        let record = BatchRecord(id: UUID(), name: "b", at: Date(), templateName: "t", templateJSON: "{}",
                                 items: [BatchItem(name: "a", tempFile: nil)])
        w.hold = true
        XCTAssertTrue(runner.begin(record: record, settings: TemplateSettings.neutral(hebrewUI: true), worker: w))
        await waitUntil { w.isWaiting }
        runner.engine?.pause()
        w.releaseProcess()
        return (runner, record.id)
    }

    /// The pause unwinds only after the app is back: nothing else would start it again.
    func testAPauseThatEndsWithTheAppActiveGoesOnByItself() async {
        let w = BatchTests.FakeWorker()
        let (runner, id) = await pausedRunner(active: true, w)
        await waitUntil { !runner.isBusy }
        XCTAssertEqual(w.processed, ["a", "a"])
        XCTAssertEqual(w.exported, ["a"])
        BatchFiles.remove(id)
    }

    func testResumeGoesOnWithAPausedBatch() async {
        let w = BatchTests.FakeWorker()
        let (runner, id) = await pausedRunner(active: false, w)
        await waitUntil { runner.engine?.state == .paused }
        XCTAssertTrue(runner.isBusy)
        XCTAssertTrue(runner.resume(id))
        await waitUntil { !runner.isBusy }
        XCTAssertEqual(w.exported, ["a"])
        BatchFiles.remove(id)
    }

    /// The system stops the background task while the app is away: the batch pauses.
    func testAStopInTheBackgroundPausesTheBatch() async {
        let w = BatchTests.FakeWorker()
        let runner = BatchRunner()
        runner.isAppActive = { false }
        let record = BatchRecord(id: UUID(), name: "b", at: Date(), templateName: "t", templateJSON: "{}",
                                 items: [BatchItem(name: "a", tempFile: nil)])
        w.hold = true
        XCTAssertTrue(runner.begin(record: record, settings: TemplateSettings.neutral(hebrewUI: true), worker: w))
        await waitUntil { w.isWaiting }
        AppFront.shared.set(background: true)
        defer { AppFront.shared.set(background: false) }
        NotificationCenter.default.post(name: BackgroundWork.stopped, object: nil)
        await waitUntil { w.cancelledCalls == 1 }
        w.releaseProcess()
        await waitUntil { runner.engine?.state == .paused }
        XCTAssertEqual(runner.engine?.state, .paused)
        XCTAssertEqual(runner.engine?.record.items[0].status, .interrupted)
        XCTAssertEqual(w.exported, [])
        BatchFiles.remove(record.id)
    }

    // MARK: the people masks

    func testALongStretchOfUnreadFramesFailsThePass() {
        var c = PicturePeopleRun.Coverage()
        for _ in 0..<PicturePeopleRun.maxMissed { XCTAssertTrue(c.miss(at: 0.2)) }
        c.hit(at: 0.3)
        for _ in 0..<PicturePeopleRun.maxMissed { XCTAssertTrue(c.miss(at: 0.5)) }
        XCTAssertFalse(c.miss(at: 0.5))
    }

    /// Samples seconds apart: one miss is already too long a stretch.
    func testALongGapInSecondsFailsThePass() {
        var c = PicturePeopleRun.Coverage(from: 10)
        c.hit(at: 20)
        XCTAssertTrue(c.miss(at: 20 + PicturePeopleRun.maxGapSeconds))
        c.hit(at: 30)
        XCTAssertFalse(c.miss(at: 34))
    }

    func testALostPassSaysSoWhenTheBackgroundBrokeIt() {
        XCTAssertEqual(PictureIssue.unreadable(wasInBackground: true), .interrupted)
        XCTAssertEqual(PictureIssue.unreadable(wasInBackground: false), .cannotOpen)
    }

    func testAFrameReadThatFailsInTheBackgroundIsTriedAgainThenEndsThePass() async throws {
        let app = AppFront()
        var calls = 0
        let skipped: Int? = try await PicturePeopleRun.readFrame(app: app) { () async throws -> Int in calls += 1; throw Boom() }
        XCTAssertNil(skipped)
        XCTAssertEqual(calls, 1, "in front a frame is skipped, as before")
        app.set(background: true)
        calls = 0
        let again: Int? = try await PicturePeopleRun.readFrame(app: app) { () async throws -> Int in
            calls += 1
            if calls == 1 { throw Boom() }
            return 7
        }
        XCTAssertEqual(again, 7)
        calls = 0
        do {
            _ = try await PicturePeopleRun.readFrame(app: app) { () async throws -> Int in calls += 1; throw Boom() }
            XCTFail("the pass must fail")
        } catch {
            XCTAssertEqual(calls, 2)
        }
        calls = 0
        let outside: Int? = try await PicturePeopleRun.readFrame(app: app, hasPicture: false) { () async throws -> Int in calls += 1; throw Boom() }
        XCTAssertNil(outside)
        XCTAssertEqual(calls, 1, "a time with no picture is only skipped, in the background too")
    }

    // MARK: no speech

    func testAVideoWithNoSoundIsNotAnInterruption() {
        XCTAssertEqual(SubsSession.kind(of: SubsPcmError.noAudio, inBackground: true), .nothingToRecognize)
        XCTAssertEqual(SubsSession.kind(of: SubsPcmError.noAudio, inBackground: false), .nothingToRecognize)
        XCTAssertEqual(SubsSession.kind(of: SubsPcmError.failed, inBackground: true), .interrupted)
        XCTAssertEqual(SubsSession.kind(of: SubsPcmError.failed, inBackground: false), .failure)
    }

    func testProgressIsTheMeanWithUnknownAsZero() {
        XCTAssertEqual(BackgroundRules.progress([]), 0)
        XCTAssertEqual(BackgroundRules.progress([0.5, nil]), 0.25, accuracy: 1e-9)
        XCTAssertEqual(BackgroundRules.progress([2, 1]), 1, accuracy: 1e-9)
    }

    func testTheShownProgressNeverFallsAndGoesOnMoving() {
        var p = BackgroundProgress()
        var shown: [Double] = []
        // one task, a second one added (the mean halves), then both go on; then a handover back to nothing
        for v in [0, 0.5, 0.8, 0.4, 0.6, 1.0, 0.0, 0.5, 1.0] { shown.append(p.next(v)) }
        for i in 1..<shown.count { XCTAssertGreaterThanOrEqual(shown[i], shown[i - 1], "\(shown)") }
        XCTAssertGreaterThan(shown[4], shown[3])
        XCTAssertGreaterThan(shown[7], shown[6])
        XCTAssertLessThan(shown[8], 1)
    }

    func testShortWorkIsAskedForOnlyOnceItHasLasted() {
        XCTAssertGreaterThan(BackgroundRules.submitDelay(long: [false, false]), 0)
        XCTAssertEqual(BackgroundRules.submitDelay(long: [false, true]), 0)
    }

    /// "You can leave the app" only while the system was asked (a refused request says to keep it open).
    func testTheBatchSaysToLeaveOnlyWhenTheSystemWasAsked() {
        XCTAssertNotEqual(BatchText.keepOpen(canLeave: true), BatchText.keepOpen(canLeave: false))
        XCTAssertEqual(BatchText.keepOpen, BatchText.keepOpen(canLeave: BackgroundWork.isAsked))
    }

    /// The export sheet's export shows as a long task while it runs, and is gone when it ends (here: refused at once).
    func testTheSheetsExportShowsAsATask() async {
        var seen: [[String]] = []
        var long: [Bool] = []
        let tasks = TaskCenter(changed: { c in
            seen.append(c.tasks.map { $0.id })
            long += c.tasks.map { $0.long }
        })
        let pid = UUID()
        var edit = EditModel()
        edit.faces.blurOn = true   // the faces were not found: the export is refused
        let plan = ExportPlan.make(sourceURL: URL(fileURLWithPath: "/nonexistent.mov"), name: "a", edit: edit, prefs: ExportPrefs(),
                                   uprightSize: CGSize(width: 160, height: 120), sourceDuration: 1, projectID: pid)
        let exporter = ExportModel()
        await exporter.start(plan: plan, showingIn: tasks, project: pid)
        XCTAssertEqual(seen.first, ["export-" + pid.uuidString])
        XCTAssertEqual(long.first, true)
        XCTAssertTrue(tasks.tasks.isEmpty)
        if case .failed = exporter.phase {} else { XCTFail("\(exporter.phase)") }
    }

    func testTheTaskCenterTellsAfterEveryChange() {
        var counts: [Int] = []
        let c = TaskCenter(changed: { counts.append($0.tasks.count) })
        c.set(ActiveTask(id: "a", projectID: nil, kind: .other, title: "a", progress: nil, cancel: nil))
        c.update("a", progress: 0.5)
        c.remove("a")
        XCTAssertEqual(counts, [1, 1, 0])
    }

    func testAppFrontRemembersAVisitToTheBackground() {
        let app = AppFront()
        let m = app.mark()
        XCTAssertFalse(app.wasInBackground(since: m))
        app.set(background: true)
        XCTAssertTrue(app.inBackground)
        app.set(background: false)
        XCTAssertTrue(app.wasInBackground(since: m))
        XCTAssertFalse(app.wasInBackground(since: app.mark()))
    }

    // MARK: the CPU in the background

    private struct Boom: Error {}

    private func runner(_ app: AppFront) throws -> DualRunner<String> {
        return try DualRunner(app: app, front: { "gpu" }, cpu: { "cpu" })
    }

    func testTheModelInFrontAndInTheBackground() throws {
        let app = AppFront()
        let r = try runner(app)
        XCTAssertEqual(try r.run { $0 }, "gpu")
        app.set(background: true)
        XCTAssertEqual(try r.run { $0 }, "cpu")
        app.set(background: false)
        XCTAssertEqual(try r.run { $0 }, "gpu")
    }

    func testAPredictionCaughtByTheMoveIsMadeAgainOnTheCPU() throws {
        for fails in [true, false] {
            let app = AppFront()
            var used: [String] = []
            let out: String = try runner(app).run { m in
                used.append(m)
                if m == "gpu" {
                    app.set(background: true)
                    if fails { throw Boom() }
                }
                return m
            }
            XCTAssertEqual(out, "cpu")
            XCTAssertEqual(used, ["gpu", "cpu"])
        }
    }

    func testAFailureInFrontStaysAFailure() throws {
        var calls = 0
        let r = try runner(AppFront())
        XCTAssertThrowsError(try r.run { (_: String) -> String in calls += 1; throw Boom() })
        XCTAssertEqual(calls, 1)
    }

    // MARK: the recognizer

    private final class FakeRecognizer: SubsRecognizer {
        let gpu: Bool
        init(_ gpu: Bool) { self.gpu = gpu }
        var hasDtw: Bool { return false }
        func transcribe(samples: [Float], lang: String, threads: Int, beam: Int, progress: @escaping (Int) -> Void,
                        cancelled: @escaping () -> Bool) throws -> SubsWindowResult {
            return SubsWindowResult(words: [], language: gpu ? "gpu" : "cpu")
        }
    }

    private func transcribe(_ r: SubsRecognizer) throws -> String {
        return try r.transcribe(samples: [], lang: "he", threads: 1, beam: 1, progress: { _ in }, cancelled: { false }).language
    }

    func testAChunkOnTheGPUThatMetTheBackgroundIsThrownAwayAndMadeOnTheCPU() throws {
        for fails in [true, false] {
            let app = AppFront()
            var made: [Bool] = []
            let s = SubsRecognizerSwitch(app: app, make: { made.append($0); return FakeRecognizer($0) })
            XCTAssertEqual(try s.chunk(isActive: { true }) { r, _ in try self.transcribe(r) }, "gpu")
            let out: String = try s.chunk(isActive: { true }) { r, stale in
                let lang = try self.transcribe(r)
                if lang == "gpu" {
                    app.set(background: true)
                    XCTAssertTrue(stale())
                    if fails { throw Boom() }
                }
                return lang
            }
            XCTAssertEqual(out, "cpu")
            app.set(background: false)
            XCTAssertEqual(try s.chunk(isActive: { true }) { r, _ in try self.transcribe(r) }, "cpu", "the run stays on the CPU")
            XCTAssertEqual(made, [true, false])
        }
    }

    func testARunStartedInTheBackgroundNeverLoadsTheGPU() throws {
        let app = AppFront()
        app.set(background: true)
        var made: [Bool] = []
        let s = SubsRecognizerSwitch(app: app, make: { made.append($0); return FakeRecognizer($0) })
        XCTAssertEqual(try s.chunk(isActive: { true }) { r, _ in try self.transcribe(r) }, "cpu")
        XCTAssertEqual(made, [false])
    }

    func testAStoppedRunIsNotMadeAgainAndAFailureInFrontStays() {
        let app = AppFront()
        let s = SubsRecognizerSwitch(app: app, make: { FakeRecognizer($0) })
        XCTAssertThrowsError(try s.chunk(isActive: { true }) { _, _ -> Int in throw Boom() }) { XCTAssertTrue($0 is Boom) }
        var calls = 0
        XCTAssertThrowsError(try s.chunk(isActive: { false }) { _, _ -> Int in
            calls += 1
            app.set(background: true)
            throw Boom()
        }) { XCTAssertTrue($0 is CancellationError) }
        XCTAssertEqual(calls, 1)
    }

    func testTheGPURecognizerIsFreedBeforeTheCPUOneIsLoaded() throws {
        let app = AppFront()
        weak var first: FakeRecognizer?
        var checked = false
        let s = SubsRecognizerSwitch(app: app, make: { gpu in
            if !gpu {
                XCTAssertNil(first, "two models at once")
                checked = true
            }
            let r = FakeRecognizer(gpu)
            if gpu { first = r }
            return r
        })
        let out: String = try s.chunk(isActive: { true }) { r, _ in
            if (r as? FakeRecognizer)?.gpu == true { app.set(background: true) }
            return try self.transcribe(r)
        }
        XCTAssertEqual(out, "cpu")
        XCTAssertTrue(checked)
    }

    func testALoadOnTheGPUCaughtByTheMoveIsMadeOnTheCPU() throws {
        let app = AppFront()
        var made: [Bool] = []
        let s = SubsRecognizerSwitch(app: app, make: { gpu in
            made.append(gpu)
            if gpu {
                app.set(background: true)
                throw Boom()
            }
            return FakeRecognizer(gpu)
        })
        XCTAssertEqual(try s.chunk(isActive: { true }) { r, _ in try self.transcribe(r) }, "cpu")
        XCTAssertEqual(made, [true, false])
    }

    // MARK: the export

    func testAnExportThatDrewOnTheGPUWhileTheAppLeftIsMadeAgain() {
        XCTAssertTrue(ExportRedo.mustRedo(softwareOnly: false, cancelled: false, backgrounded: true, supported: true))
        XCTAssertFalse(ExportRedo.mustRedo(softwareOnly: true, cancelled: false, backgrounded: true, supported: true))
        XCTAssertFalse(ExportRedo.mustRedo(softwareOnly: false, cancelled: true, backgrounded: true, supported: true))
        XCTAssertFalse(ExportRedo.mustRedo(softwareOnly: false, cancelled: false, backgrounded: false, supported: true))
        XCTAssertFalse(ExportRedo.mustRedo(softwareOnly: false, cancelled: false, backgrounded: true, supported: false), "iOS 17-25: as before")
        XCTAssertFalse(ExportRedo.softwareOnly(attempt: 0, inBackground: false, supported: true))
        XCTAssertTrue(ExportRedo.softwareOnly(attempt: 0, inBackground: true, supported: true))
        XCTAssertTrue(ExportRedo.softwareOnly(attempt: ExportRedo.gpuAttempts, inBackground: false, supported: true), "it ends")
        XCTAssertFalse(ExportRedo.softwareOnly(attempt: 0, inBackground: true, supported: false))
    }

    func testWhereAnExportIsNotMadeAgainAFileFinishedAfterTheAppLeftIsNotKept() {
        XCTAssertTrue(ExportRedo.untrusted(completed: true, backgrounded: true, supported: false))
        XCTAssertFalse(ExportRedo.untrusted(completed: false, backgrounded: true, supported: false), "it failed on its own")
        XCTAssertFalse(ExportRedo.untrusted(completed: true, backgrounded: false, supported: false))
        XCTAssertFalse(ExportRedo.untrusted(completed: true, backgrounded: true, supported: true), "iOS 26 makes it again")
    }

    func testTheSoftwareRendererIsUsedInTheBackgroundAndDraws() {
        let app = AppFront()
        XCTAssertNil(RenderContexts.context(softwareOnly: false, app: app, background: true))
        XCTAssertNotNil(RenderContexts.context(softwareOnly: true, app: app, background: true))
        app.set(background: true)
        XCTAssertNil(RenderContexts.context(softwareOnly: false, app: app, background: false))
        XCTAssertTrue(RenderContexts.context(softwareOnly: false, app: app, background: true) === RenderContexts.software)
        let red = CIImage(color: CIColor(red: 1, green: 0, blue: 0)).cropped(to: CGRect(x: 0, y: 0, width: 8, height: 8))
        let blurred = red.clampedToExtent().applyingFilter("CIGaussianBlur", parameters: [kCIInputRadiusKey: 2]).cropped(to: red.extent)
        var px = [UInt8](repeating: 0, count: 4)
        RenderContexts.software.render(blurred, toBitmap: &px, rowBytes: 4, bounds: CGRect(x: 4, y: 4, width: 1, height: 1),
                                       format: .RGBA8, colorSpace: CGColorSpaceCreateDeviceRGB())
        XCTAssertGreaterThan(px[0], 200)
        XCTAssertLessThan(px[1], 60)
    }

    // MARK: the batch

    private func engine(_ names: [String], worker: BatchTests.FakeWorker, app: AppFront) -> BatchEngine {
        let record = BatchRecord(id: UUID(), name: "b", at: Date(), templateName: "t", templateJSON: "{}",
                                 items: names.map { BatchItem(name: $0, tempFile: nil) })
        return BatchEngine(record: record, settings: TemplateSettings.neutral(hebrewUI: true), worker: worker, app: app, persist: { _ in })
    }

    private func waitUntil(_ cond: () -> Bool) async {
        var n = 0
        while !cond() && n < 2000 {
            await Task.yield()
            n += 1
        }
    }

    /// Runs the batch with the first video's work held, calls `during`, lets it end with `result`.
    private func run(_ result: BatchProcessResult, during: (AppFront) -> Void) async -> (BatchEngine, BatchTests.FakeWorker) {
        let w = BatchTests.FakeWorker()
        w.results["a"] = result
        w.hold = true
        let app = AppFront()
        let e = engine(["a", "b"], worker: w, app: app)
        let job = Task { await e.run() }
        await waitUntil { w.isWaiting }
        during(app)
        w.releaseProcess()
        await job.value
        return (e, w)
    }

    func testAFailureWhileInTheBackgroundIsAnInterruption() async {
        for result in [BatchProcessResult(failures: ["x"]), BatchProcessResult(cancelled: true, mayExport: true),
                       BatchProcessResult(stepFailed: true, mayExport: true)] {
            let (e, w) = await run(result) { $0.set(background: true) }
            XCTAssertEqual(e.state, .paused)
            XCTAssertEqual(e.record.items[0].status, .interrupted)
            XCTAssertTrue(e.record.items[0].failures.isEmpty)
            XCTAssertEqual(e.record.items[1].status, .waiting)
            XCTAssertEqual(w.exported, [])
        }
    }

    func testTheSameFailureInFrontStaysAFailure() async {
        let (e, w) = await run(BatchProcessResult(failures: ["x"])) { _ in }
        XCTAssertEqual(e.record.items[0].status, .failed)
        XCTAssertEqual(e.record.items[0].failures, ["x"])
        XCTAssertEqual(e.state, .done)
        XCTAssertEqual(w.exported, ["b"])
    }

    func testBackInFrontTheVideoIsMadeAgainAndARealFailureShows() async {
        let (e, w) = await run(BatchProcessResult(failures: ["x"])) { app in
            app.set(background: true)
            app.set(background: false)
        }
        XCTAssertEqual(w.processed, ["a", "a", "b"])
        XCTAssertEqual(e.record.items[0].status, .failed)
        XCTAssertEqual(w.exported, ["b"])
        XCTAssertEqual(e.state, .done)
    }

    func testAnExportThatFailsInTheBackgroundIsAnInterruption() async {
        let w = BatchTests.FakeWorker()
        w.exportResults["a"] = .failed("x")
        let app = AppFront()
        app.set(background: true)
        let e = engine(["a"], worker: w, app: app)
        await e.run()
        XCTAssertEqual(e.state, .paused)
        XCTAssertEqual(e.record.items[0].status, .interrupted)
        XCTAssertEqual(e.record.savedCount, 0)
    }

    func testAGoodVideoInTheBackgroundIsSaved() async {
        let w = BatchTests.FakeWorker()
        let app = AppFront()
        app.set(background: true)
        let e = engine(["a"], worker: w, app: app)
        await e.run()
        XCTAssertEqual(e.record.items[0].status, .saved)
    }
}
