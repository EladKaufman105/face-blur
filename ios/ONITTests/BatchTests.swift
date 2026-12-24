import XCTest
@testable import ONIT

/// The batch's state machine with fake jobs: a video whose protective step did not finish is NEVER exported, one failure does
/// not stop the rest, a second batch is refused while one runs, cancel and pause export nothing of the video in progress.
@MainActor
final class BatchTests: XCTestCase {

    /// A worker that does nothing real: what it "processes" is told by the test.
    @MainActor
    final class FakeWorker: BatchWorker {
        var results: [String: BatchProcessResult] = [:]
        var exportResults: [String: BatchExportResult] = [:]
        var processed: [String] = []
        var exported: [String] = []
        var cancelledCalls = 0
        /// While true, `process` waits for `releaseProcess()`.
        var hold = false
        private var gate: CheckedContinuation<Void, Never>?
        var isWaiting: Bool { return gate != nil }

        func process(_ item: BatchItem, projectReady: @escaping (UUID) -> Void, progress: @escaping (String, Double) -> Void) async -> BatchProcessResult {
            processed.append(item.name)
            projectReady(UUID())
            progress("x", 0.5)
            if hold {
                await withCheckedContinuation { (c: CheckedContinuation<Void, Never>) in gate = c }
            }
            return results[item.name] ?? BatchProcessResult(mayExport: true)
        }

        func export(_ item: BatchItem, progress: @escaping (Double) -> Void) async -> BatchExportResult {
            exported.append(item.name)
            return exportResults[item.name] ?? .saved
        }

        func cancelCurrent() { cancelledCalls += 1 }
        func release(_ item: BatchItem) {}

        func releaseProcess() {
            hold = false
            gate?.resume()
            gate = nil
        }
    }

    private func record(_ names: [String]) -> BatchRecord {
        return BatchRecord(id: UUID(), name: "b", at: Date(), templateName: "t", templateJSON: "{}",
                           items: names.map { BatchItem(name: $0, tempFile: nil) })
    }

    private func engine(_ names: [String], worker: FakeWorker, settings: TemplateSettings = TemplateSettings.neutral(hebrewUI: true)) -> BatchEngine {
        return BatchEngine(record: record(names), settings: settings, worker: worker, persist: { _ in })
    }

    private func waitUntil(_ cond: () -> Bool) async {
        var n = 0
        while !cond() && n < 2000 {
            await Task.yield()
            n += 1
        }
    }

    private func status(_ e: BatchEngine, _ name: String) -> BatchItemStatus? {
        return e.record.items.first { $0.name == name }?.status
    }

    // MARK: The export gate

    func testCleanVideosAreExported() async {
        let w = FakeWorker()
        let e = engine(["a", "b"], worker: w)
        await e.run()
        XCTAssertEqual(w.exported, ["a", "b"])
        XCTAssertEqual(e.record.savedCount, 2)
        XCTAssertTrue(e.record.finished)
        XCTAssertEqual(e.state, .done)
    }

    func testAFailedProtectiveStepIsNeverExported() async {
        let w = FakeWorker()
        w.results["a"] = BatchProcessResult(failures: ["faces not blurred"], mayExport: false)
        let e = engine(["a"], worker: w)
        await e.run()
        XCTAssertEqual(w.exported, [])
        XCTAssertEqual(status(e, "a"), .failed)
        XCTAssertEqual(e.record.items[0].failures, ["faces not blurred"])
    }

    func testNoExportWhenTheWorkerDidNotConfirmEvenWithoutAFailureText() async {
        let w = FakeWorker()
        w.results["a"] = BatchProcessResult(failures: [], mayExport: false)
        let e = engine(["a"], worker: w)
        await e.run()
        XCTAssertEqual(w.exported, [])
        XCTAssertEqual(status(e, "a"), .failed)
        XCTAssertFalse(e.record.items[0].failures.isEmpty, "the person is told why")
    }

    func testNoExportWhenTheWorkerSaysCancelledEvenIfItsAllowed() async {
        let w = FakeWorker()
        w.results["a"] = BatchProcessResult(cancelled: true, mayExport: true)
        let e = engine(["a"], worker: w)
        await e.run()
        XCTAssertEqual(w.exported, [])
        XCTAssertEqual(status(e, "a"), .failed)
    }

    func testOneFailureDoesNotStopTheOthers() async {
        let w = FakeWorker()
        w.results["b"] = BatchProcessResult(failures: ["x"], mayExport: false)
        let e = engine(["a", "b", "c"], worker: w)
        await e.run()
        XCTAssertEqual(w.exported, ["a", "c"])
        XCTAssertEqual(status(e, "b"), .failed)
        XCTAssertEqual(e.record.checkCount, 1)
    }

    func testAnExportFailureIsAFailure() async {
        let w = FakeWorker()
        w.exportResults["a"] = .failed("no photos permission")
        let e = engine(["a"], worker: w)
        await e.run()
        XCTAssertEqual(status(e, "a"), .failed)
        XCTAssertEqual(e.record.savedCount, 0)
    }

    func testVideoWithNoFacesAndNothingElseIsNotExported() async {
        let w = FakeWorker()
        w.results["a"] = BatchProcessResult(noFaces: true, mayExport: true)
        let e = engine(["a"], worker: w)
        await e.run()
        XCTAssertEqual(w.exported, [])
        XCTAssertEqual(status(e, "a"), .noFaces)
        XCTAssertEqual(e.record.checkCount, 1, "flagged for review")
    }

    func testVideoWithNoFacesIsExportedWhenTheTemplateDoesMore() async {
        let w = FakeWorker()
        w.results["a"] = BatchProcessResult(noFaces: true, mayExport: true)
        var s = TemplateSettings.neutral(hebrewUI: true)
        s.voice = .deep
        let e = engine(["a"], worker: w, settings: s)
        await e.run()
        XCTAssertEqual(w.exported, ["a"])
        XCTAssertEqual(status(e, "a"), .saved)
    }

    func testLowConfidenceFlagsTheVideoButItIsSaved() async {
        let w = FakeWorker()
        w.results["a"] = BatchProcessResult(faceCheck: true, mayExport: true)
        let e = engine(["a"], worker: w)
        await e.run()
        XCTAssertEqual(status(e, "a"), .saved)
        XCTAssertTrue(e.record.items[0].faceCheck)
        XCTAssertTrue(e.record.items[0].needsCheck)
    }

    func testNotesFlagTheVideo() async {
        let w = FakeWorker()
        w.results["a"] = BatchProcessResult(notes: ["subtitles failed"], mayExport: true)
        let e = engine(["a"], worker: w)
        await e.run()
        XCTAssertEqual(status(e, "a"), .saved)
        XCTAssertTrue(e.record.items[0].needsCheck)
    }

    // MARK: Control

    func testCancelAllNeverExportsTheVideoInProgressAndSkipsTheRest() async {
        let w = FakeWorker()
        w.hold = true
        let e = engine(["a", "b"], worker: w)
        let job = Task { await e.run() }
        await waitUntil { w.isWaiting }
        e.cancelAll()
        XCTAssertEqual(w.cancelledCalls, 1)
        w.releaseProcess()   // the worker finishes "successfully" anyway: still not exported
        await job.value
        XCTAssertEqual(w.exported, [])
        XCTAssertEqual(status(e, "a"), .skipped)
        XCTAssertEqual(status(e, "b"), .skipped)
        XCTAssertTrue(e.record.cancelled)
        XCTAssertEqual(e.state, .done)
    }

    func testSkipLeavesOneVideoOut() async {
        let w = FakeWorker()
        w.hold = true
        let e = engine(["a", "b"], worker: w)
        let job = Task { await e.run() }
        await waitUntil { w.isWaiting }
        e.skip(e.record.items[0].id)
        w.releaseProcess()
        await job.value
        XCTAssertEqual(status(e, "a"), .skipped)
        XCTAssertEqual(status(e, "b"), .saved)
        XCTAssertEqual(w.exported, ["b"])
    }

    func testPauseMarksTheVideoInterruptedAndGoingOnStartsItAgain() async {
        let w = FakeWorker()
        w.hold = true
        let e = engine(["a", "b"], worker: w)
        let job = Task { await e.run() }
        await waitUntil { w.isWaiting }
        e.pause()
        w.releaseProcess()
        await job.value
        XCTAssertEqual(e.state, .paused)
        XCTAssertEqual(status(e, "a"), .interrupted)
        XCTAssertEqual(status(e, "b"), .waiting)
        XCTAssertEqual(w.exported, [], "nothing of the interrupted video was exported")
        await e.run()
        XCTAssertEqual(w.processed, ["a", "a", "b"], "the interrupted video starts again from the start")
        XCTAssertEqual(w.exported, ["a", "b"])
        XCTAssertEqual(e.state, .done)
    }

    /// Cancel, then leaving the app at once: the batch stays cancelled.
    func testAPauseDoesNotOverwriteACancel() async {
        let w = FakeWorker()
        w.hold = true
        let e = engine(["a", "b"], worker: w)
        let job = Task { await e.run() }
        await waitUntil { w.isWaiting }
        e.cancelAll()
        e.pause()
        w.releaseProcess()
        await job.value
        XCTAssertEqual(e.state, .done)
        XCTAssertEqual(status(e, "a"), .skipped)
        XCTAssertEqual(status(e, "b"), .skipped)
        XCTAssertTrue(e.record.cancelled)
        XCTAssertEqual(w.exported, [])
    }

    /// Skip, then leaving the app at once: that video stays skipped, the rest goes on later.
    func testAPauseDoesNotOverwriteASkip() async {
        let w = FakeWorker()
        w.hold = true
        let e = engine(["a", "b"], worker: w)
        let job = Task { await e.run() }
        await waitUntil { w.isWaiting }
        e.skip(e.record.items[0].id)
        e.pause()
        w.releaseProcess()
        await job.value
        XCTAssertEqual(e.state, .paused)
        XCTAssertEqual(status(e, "a"), .skipped)
        XCTAssertEqual(status(e, "b"), .waiting)
        await e.run()
        XCTAssertEqual(w.processed, ["a", "b"])
        XCTAssertEqual(w.exported, ["b"])
    }

    func testRecordSurvivesRestartWithBusyItemsAsInterrupted() throws {
        var r = record(["a", "b"])
        r.items[0].status = .exporting
        let enc = JSONEncoder()
        enc.dateEncodingStrategy = .iso8601
        let dec = JSONDecoder()
        dec.dateDecodingStrategy = .iso8601
        let back = try dec.decode(BatchRecord.self, from: try enc.encode(r))
        XCTAssertTrue(back.hasUnfinished)
        XCTAssertTrue(back.items[0].status.isBusy)
    }

    // MARK: One batch at a time

    func testASecondBatchIsRefusedWhileOneRuns() async {
        let w = FakeWorker()
        w.hold = true
        let runner = BatchRunner()
        let first = record(["a"])
        XCTAssertTrue(runner.begin(record: first, settings: TemplateSettings.neutral(hebrewUI: true), worker: w))
        XCTAssertTrue(runner.isBusy)
        XCTAssertTrue(runner.isLocked(batch: first.id))
        let w2 = FakeWorker()
        XCTAssertFalse(runner.begin(record: record(["b"]), settings: TemplateSettings.neutral(hebrewUI: true), worker: w2), "refused")
        XCTAssertEqual(w2.processed, [])
        await waitUntil { w.isWaiting }
        w.releaseProcess()
        await waitUntil { !runner.isBusy }
        XCTAssertFalse(runner.isBusy)
        XCTAssertFalse(runner.isLocked(batch: first.id))
        // now another one may start
        XCTAssertTrue(runner.begin(record: record(["c"]), settings: TemplateSettings.neutral(hebrewUI: true), worker: w2))
        await waitUntil { !runner.isBusy }
        BatchFiles.remove(first.id)
    }

    func testTheLimitIsTen() {
        XCTAssertEqual(batchMaxVideos, 10)
    }

    func testRunningBatchLocksItsProjects() {
        let runner = BatchRunner()
        let w = FakeWorker()
        w.hold = true
        let rec = record(["a"])
        XCTAssertTrue(runner.begin(record: rec, settings: TemplateSettings.neutral(hebrewUI: true), worker: w))
        var p = Project(id: UUID(), name: "p", created: Date(), modified: Date(), videoFile: "v.mov", duration: 1, width: 1, height: 1,
                        edit: EditModel(), export: ExportPrefs())
        XCTAssertFalse(runner.isLocked(project: p))
        p.batch = rec.folder
        XCTAssertTrue(runner.isLocked(project: p), "neither the folder nor its projects can be renamed, deleted or opened while it runs")
        w.hold = false
        runner.cancel()
        w.releaseProcess()
        BatchFiles.remove(rec.id)
    }
}
