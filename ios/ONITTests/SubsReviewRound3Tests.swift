import XCTest
import AVFoundation
@testable import ONIT

/// Review round 2 fixes: a new recognition never leaves part of a bleeped word audible; the SRT files are in the cut video's
/// time (web `cutCues`); an export never gets a silent or unprocessed sound.
final class SubsReviewRound3Tests: XCTestCase {

    // MARK: 1. carryBleeps

    private func edit(words: [SubsWord], bleeped: [Int]) -> SubsEdit {
        var s = SubsEdit()
        s.words = words
        s.bleeped = bleeped
        return s
    }

    /// Every instant of [a, b] is inside one of the padded bleep spans of the edit.
    private func assertHeard(_ s: SubsEdit, from a: Double, to b: Double, _ message: String, file: StaticString = #filePath, line: UInt = #line) {
        let spans = Subs.paddedBleepSpans(s)
        var t = a
        while t <= b + 1e-9 {
            XCTAssertTrue(spans.contains { $0.start <= t + 1e-9 && t <= $0.end + 1e-9 }, "\(message): \(t) is not under a bleep", file: file, line: line)
            t += 0.01
        }
    }

    func testHalfCoveredBleepIsBleepedAgainInWhole() {
        let old = [SubsWord(text: "שרון", start: 1.0, end: 1.6)]
        let fresh = [SubsWord(text: "של", start: 0.70, end: 1.25), SubsWord(text: "רון", start: 1.25, end: 1.60)]
        let r = SubsOps.carryBleeps(oldWords: old, oldBleeped: [0], newWords: fresh)
        XCTAssertEqual(r.words.count, 3, "the old word stays as a bleeped word of its own")
        let s = edit(words: r.words, bleeped: r.bleeped)
        assertHeard(s, from: 1.0, to: 1.6, "the whole old span")
        // The old span itself is bleeped through FeatureBridge too.
        var e = EditModel()
        e.subs = s
        _ = SubsFeature()
        let bridged = FeatureBridge.bleepSpans(e)
        XCTAssertTrue(bridged.contains { $0.start <= 1.0 && $0.end >= 1.6 })
    }

    func testFullyCoveredBleepAddsNoExtraWord() {
        let old = [SubsWord(text: "שרון", start: 1.0, end: 1.6)]
        let fresh = [SubsWord(text: "שרון", start: 0.98, end: 1.62)]
        let r = SubsOps.carryBleeps(oldWords: old, oldBleeped: [0], newWords: fresh)
        XCTAssertEqual(r.words.count, 1)
        XCTAssertEqual(r.bleeped, [0])
        assertHeard(edit(words: r.words, bleeped: r.bleeped), from: 1.0, to: 1.6, "covered")
    }

    func testCoveredByTwoNewWordsAddsNoExtraWord() {
        let old = [SubsWord(text: "שרון", start: 1.0, end: 1.6)]
        let fresh = [SubsWord(text: "של", start: 0.95, end: 1.3), SubsWord(text: "רון", start: 1.3, end: 1.65)]
        let r = SubsOps.carryBleeps(oldWords: old, oldBleeped: [0], newWords: fresh)
        XCTAssertEqual(r.words.count, 2)
        assertHeard(edit(words: r.words, bleeped: r.bleeped), from: 1.0, to: 1.6, "covered by two")
    }

    func testDisjointBleepIsKept() {
        let old = [SubsWord(text: "שרון", start: 1.0, end: 1.6)]
        let fresh = [SubsWord(text: "דני", start: 3.0, end: 3.5)]
        let r = SubsOps.carryBleeps(oldWords: old, oldBleeped: [0], newWords: fresh)
        XCTAssertEqual(r.words.count, 2)
        XCTAssertEqual(r.bleeped.count, 1)
        XCTAssertEqual(r.words[r.bleeped[0]].text, "שרון")
        assertHeard(edit(words: r.words, bleeped: r.bleeped), from: 1.0, to: 1.6, "disjoint")
    }

    func testCoverageHelper() {
        let o = SubsSpan(start: 1.0, end: 1.6)
        XCTAssertFalse(SubsOps.coveredByPadded(o, [SubsSpan(start: 1.25, end: 1.6)]))
        XCTAssertTrue(SubsOps.coveredByPadded(o, [SubsSpan(start: 1.04, end: 1.56)]), "the pad closes a 0.04 s gap")
        XCTAssertFalse(SubsOps.coveredByPadded(o, [SubsSpan(start: 1.0, end: 1.2), SubsSpan(start: 1.4, end: 1.6)]), "a hole in the middle")
        XCTAssertFalse(SubsOps.coveredByPadded(o, []))
    }

    // MARK: 2. cutCues

    func testCutCuesMatchTheWeb() throws {
        let root = try TestResources.json("subs_cutcues") as! [String: Any]
        for c in root["cases"] as! [[String: Any]] {
            let name = c["name"] as! String
            let cues = (c["cues"] as! [[String: Any]]).map {
                SubsCue(id: Fixture.i($0["id"]), start: Fixture.d($0["start"]), end: Fixture.d($0["end"]), text: $0["text"] as! String)
            }
            let cuts = (c["cuts"] as! [[NSNumber]]).map { TimeSpan(start: $0[0].doubleValue, end: $0[1].doubleValue) }
            let got = SubsCuts.cutCues(cues, cutRanges: cuts)
            let want = c["expect"] as! [[String: Any]]
            XCTAssertEqual(got.count, want.count, name)
            for (g, w) in zip(got, want) {
                XCTAssertEqual(g.id, Fixture.i(w["id"]), name)
                XCTAssertEqual(g.start, Fixture.d(w["start"]), accuracy: 1e-9, name)
                XCTAssertEqual(g.end, Fixture.d(w["end"]), accuracy: 1e-9, name)
            }
        }
    }

    func testSrtFilesAreInTheCutVideosTime() {
        var s = SubsEdit()
        s.words = [SubsWord(text: "a", start: 0, end: 1), SubsWord(text: "b", start: 2, end: 3)]
        s.cues = [SubsCue(id: 1, start: 0, end: 1, text: "a", wi: [0]), SubsCue(id: 2, start: 2, end: 3, text: "b", wi: [1])]
        s.reserveIDs()
        let cut = [TimeSpan(start: 1, end: 2)]
        let masked = SubsExported.srtFiles(s, cutRanges: cut)
        XCTAssertEqual(masked.count, 1)
        XCTAssertTrue(masked[0].text.contains("00:00:01,000 --> 00:00:02,000"), "the second line moved to the cut video's time")
        XCTAssertFalse(masked[0].text.contains("00:00:02,000 --> 00:00:03,000"))
        let unmasked = SubsExported.srtFilesUnmasked(s, cutRanges: cut)
        XCTAssertTrue(unmasked[0].text.contains("00:00:01,000 --> 00:00:02,000"))
        // The burn-in keeps source times: SubsExported.cues is untouched by the cut mapping.
        XCTAssertEqual(SubsExported.cues(s, cutRanges: cut).last?.start, 2)
    }

    // MARK: 5. an export never gets a silent or unprocessed sound

    func testExportPrepareThrowsUnlessTheProcessedFileIsReady() async throws {
        let url = try await SoundTestClip.make()
        defer { try? FileManager.default.removeItem(at: url) }
        let source = AVURLAsset(url: url)
        let job = SoundJob(voice: .none, cleanup: SoundCleanupSettings(denoise: 0, enhance: false, loud: false),
                           bleeps: [TimeSpan(start: 0.8, end: 1.0)], tone: true, sfx: [])
        let plan = AudioPlan(replacesOriginal: true, job: job)
        let key = SoundCache.key(job, sourceURL: url)
        for state in [SoundRenderState.busy(0.5), .cancelled] {
            SoundRenderer.shared.setStateForTesting(key, state)
            XCTAssertThrowsError(try plan.prepare(source: source, forExport: true), "the export never gets the silent fallback")
        }
        // The preview keeps the picture-only fallback while it is made.
        SoundRenderer.shared.setStateForTesting(key, .busy(0.5))
        XCTAssertNoThrow(try plan.prepare(source: source))
        SoundRenderer.shared.setStateForTesting(key, nil)
        SoundRenderer.shared.stopAll()
    }
}
