import XCTest
@testable import ONIT

/// The batch's time estimate and learned speeds (as A/batch/BatchMath.kt), the one "download all" question, the list
/// rows' date rule and the speed test's comparison.
final class BatchMathTests: XCTestCase {
    private let even = BatchMath.Speeds(analysisRatio: 1, renderRatio: 1, subsSpeed: 1)
    private var settings = TemplateSettings.neutral(hebrewUI: true)

    func testTheStagesOfOneVideo() {
        XCTAssertEqual(BatchMath.videoMs(60_000, settings, even), 124_000, accuracy: 0.1)
        var s = settings
        s.blurOff = true
        XCTAssertEqual(BatchMath.videoMs(60_000, s, even), 65_200, accuracy: 0.1)
        s = settings
        s.createSubs = true
        s.translate = true
        XCTAssertEqual(BatchMath.videoMs(60_000, s, even), 193_000, accuracy: 0.1)
        // The speeds are held to sane ranges.
        let wild = BatchMath.Speeds(analysisRatio: 1000, renderRatio: 1000, subsSpeed: 1)
        XCTAssertEqual(BatchMath.videoMs(1_000, settings, wild), 20_000 + 100_000 + 4_000, accuracy: 0.1)
    }

    func testTimeLeft() {
        func item(_ phase: BatchMath.Phase, progress: Double = 0, elapsed: Double = 0, saved: Bool = false,
                  stage: BatchMath.Stage = .analyzing) -> BatchMath.ItemTiming {
            BatchMath.ItemTiming(durationMs: 60_000, progress: progress, phase: phase, elapsedMs: elapsed, saved: saved,
                                 stage: stage, stageElapsedMs: elapsed)
        }
        XCTAssertEqual(BatchMath.remainingMs([item(.waiting)], settings, even), 124_000, accuracy: 0.1)
        // A saved video that took twice its estimate doubles the next one's; a failed one teaches nothing.
        XCTAssertEqual(BatchMath.remainingMs([item(.done, elapsed: 248_000, saved: true), item(.waiting)], settings, even),
                       248_000, accuracy: 0.1)
        XCTAssertEqual(BatchMath.remainingMs([item(.done, elapsed: 1_000), item(.waiting)], settings, even), 124_000, accuracy: 0.1)
        // Half the analysis in 10 s: 10 s more of it, then the export.
        XCTAssertEqual(BatchMath.remainingMs([item(.running, progress: 0.2, elapsed: 10_000)], settings, even), 70_000, accuracy: 0.1)
        // Half the export.
        XCTAssertEqual(BatchMath.remainingMs([item(.running, progress: 0.775, elapsed: 5_000, stage: .exporting)], settings, even),
                       5_000, accuracy: 0.5)
    }

    func testAVideosProgressOverItsStages() {
        XCTAssertEqual(BatchMath.itemProgress(.analyzing, step: 1, settings), 0.4, accuracy: 0.0001)
        XCTAssertEqual(BatchMath.itemProgress(.processing, step: 0, settings), 0.4, accuracy: 0.0001)
        XCTAssertEqual(BatchMath.itemProgress(.exporting, step: 0, settings), 0.55, accuracy: 0.0001)
        XCTAssertEqual(BatchMath.itemProgress(.exporting, step: 1, settings), 1, accuracy: 0.0001)
    }

    func testTheTexts() {
        let was = L.current
        L.current = .he
        defer { L.current = was }
        XCTAssertEqual(BatchMath.estimateText(30_000), "כדקה")
        XCTAssertEqual(BatchMath.estimateText(11 * 60_000), "כ-11 דקות")
        XCTAssertEqual(BatchMath.estimateText(80 * 60_000), "כ-1:20 שעות")
        XCTAssertEqual(BatchMath.remainingText(44_000), "נותרה פחות מדקה")
        XCTAssertEqual(BatchMath.remainingText(45_000), "נותרה כדקה")
        XCTAssertEqual(BatchMath.remainingText(90_000), "נותרו כ-2 דקות")
        XCTAssertEqual(BatchMath.remainingText(61 * 60_000), "נותרו כ-1:01 שעות")
    }

    func testLearnedSpeeds() {
        let name = "onit.tests.batchspeeds"
        let d = UserDefaults(suiteName: name)!
        d.removePersistentDomain(forName: name)
        defer { d.removePersistentDomain(forName: name) }
        XCTAssertEqual(BatchSpeeds.analysis(d), 1.0)
        XCTAssertEqual(BatchSpeeds.render(d), 0.8)
        BatchSpeeds.learnAnalysis(2, d)
        XCTAssertEqual(BatchSpeeds.analysis(d), 2)
        BatchSpeeds.learnAnalysis(4, d)
        XCTAssertEqual(BatchSpeeds.analysis(d), 3)
        BatchSpeeds.learnAnalysis(0, d)
        BatchSpeeds.learnAnalysis(100, d)
        XCTAssertEqual(BatchSpeeds.analysis(d), 3)
        BatchSpeeds.learnRender(0.5, d)
        BatchSpeeds.learnRender(1.5, d)
        XCTAssertEqual(BatchSpeeds.render(d), 1)
    }

    func testTheSpaceNeeded() {
        XCTAssertEqual(BatchMath.neededBytes([100_000_000, 200_000_000]), 641_000_000)
        XCTAssertEqual(BatchMath.neededBytes([]), 0)
    }

    func testDownloadAllIsOneQuestionOnTheTotal() {
        let rule = SubsNetworkRule()
        // Each file alone is under the asking size; together they are over it.
        XCTAssertEqual(ModelBatch.decide(rule, .metered, bytes: [30_000_000, 30_000_000]), .ask)
        XCTAssertEqual(ModelBatch.decide(rule, .metered, bytes: [20_000_000, 20_000_000]), .start)
        XCTAssertEqual(ModelBatch.decide(rule, .unmetered, bytes: [900_000_000, 900_000_000]), .start)
        XCTAssertEqual(ModelBatch.decide(SubsNetworkRule(wifiOnly: true), .metered, bytes: [1]), .waitWifi)
        XCTAssertEqual(ModelBatch.decide(rule, .none, bytes: [1]), .waitNetwork)
    }

    func testListRowsStackTheirDatesTogether() {
        let room = HomeRows.dateRoom(350)
        XCTAssertFalse(HomeRows.stacks(dateWidths: [room - 1, 20], listWidth: 350))
        XCTAssertTrue(HomeRows.stacks(dateWidths: [20, room + 1], listWidth: 350))
        XCTAssertFalse(HomeRows.stacks(dateWidths: [500], listWidth: 0))
        XCTAssertEqual(HomeRows.columns(358), 2)
        XCTAssertEqual(HomeRows.columns(700), 3)
        XCTAssertEqual(HomeRows.columns(2000), 5)
    }

    func testSpeedTestComparisonAndReport() {
        func word(_ t: String, _ start: Int) -> SubsRawWord { SubsRawWord(startMs: start, endMs: start + 100, text: t) }
        let a = SpeedAgreement.compare([word("שלום,", 0), word("World", 500), word("gone", 900)],
                                       [word("שלום", 100), word("world", 1_800)])
        XCTAssertEqual(a.equalPct, 100.0 / 3, accuracy: 0.001)
        XCTAssertEqual(a.medianMs, 100)
        var row = SpeedRow(model: "m.bin", variant: "today")
        row.totalMs = 30_000
        row.speed = 0.5
        let report = SpeedReport.format(header: [("Phone", "x")], rows: [row])
        XCTAssertTrue(report.hasPrefix("ONIT speed test\nPhone: x\n\n== m.bin\ntoday: speed 0.50 | total 30.0 s"))
        XCTAssertEqual(SpeedVariant.list(cpus: 6, normalThreads: 4, quick: true).count, 4)
    }

    /// A batch whose results are deleted leaves no "last results" banner behind.
    @MainActor
    func testDeletingTheFinishedBatchLetsItGo() async {
        let runner = BatchRunner()
        let record = BatchRecord(id: UUID(), name: "b", at: Date(), templateName: "t", templateJSON: "{}",
                                 items: [BatchItem(name: "a", tempFile: nil)])
        XCTAssertTrue(runner.begin(record: record, settings: settings, worker: BatchTests.FakeWorker()))
        var n = 0
        while runner.isBusy && n < 2_000 {
            await Task.yield()
            n += 1
        }
        XCTAssertFalse(runner.isBusy)
        XCTAssertNotNil(runner.engine)
        runner.removeRecord(record.id)
        XCTAssertNil(runner.engine)
    }
}
