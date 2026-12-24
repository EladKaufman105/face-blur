import XCTest
import CoreImage
@testable import ONIT

/// Subtitles' privacy rows (mirroring web/tests/maskwarn, bleepset, cutsrt, splitmask ...): a bleeped word never shows in a
/// subtitle, the SRT or the burned picture, never plays in the sound, and an export that may leak is refused.
final class SubsPrivacyTests: XCTestCase {

    /// "דני אמר שלום לשרון" with the 4th word (שרון) bleeped.
    private func sample(bleeped: [Int] = [3], text: String = "דני אמר שלום שרון") -> SubsEdit {
        var s = SubsEdit()
        let t = ["דני", "אמר", "שלום", "שרון"]
        s.words = t.enumerated().map { SubsWord(text: $0.element, start: Double($0.offset) * 0.5, end: Double($0.offset) * 0.5 + 0.5) }
        s.cues = [SubsCue(id: 1, start: 0, end: 2, text: text, wi: [0, 1, 2, 3])]
        s.bleeped = bleeped
        s.reserveIDs()
        return s
    }

    private func edit(_ s: SubsEdit) -> EditModel {
        var e = EditModel()
        e.subs = s
        return e
    }

    func testMaskedTextHidesTheBleepedWord() {
        let s = sample()
        let d = SubsDerived.of(s, cutRanges: [])
        XCTAssertEqual(d.masked[1], "דני אמר שלום ****")
        XCTAssertTrue(d.warned.isEmpty)
        XCTAssertFalse(SubsExported.cues(s, cutRanges: []).contains { $0.text.contains("שרון") })
    }

    func testEditedTextThatMayShowTheWordWarnsAndBlocksTheExport() {
        // The bleeped word (the first, "דני") was edited away and another word typed: the mask cannot tell what it hides.
        let s = sample(bleeped: [0], text: "שרון")
        XCTAssertTrue(SubsDerived.of(s, cutRanges: []).warned.contains(1))
        let blockers = SubsFeature().exportBlockers(edit(s))
        XCTAssertEqual(blockers.count, 1)
        XCTAssertEqual(blockers.first?.id, "subs-mask-warn")
        XCTAssertEqual(blockers.first?.severity, .blocking)
        XCTAssertFalse(blockers.first?.actions.isEmpty ?? true)
        // The text that lost the bleeped word altogether warns too.
        XCTAssertTrue(SubsDerived.of(sample(bleeped: [3], text: "דני אמר שלום"), cutRanges: []).warned.contains(1))
    }

    func testNoBlockerWithoutBleepsOrWithTheMaskTurnedOff() {
        XCTAssertTrue(SubsFeature().exportBlockers(edit(sample(bleeped: []))).isEmpty)
        XCTAssertTrue(SubsFeature().exportBlockers(edit(sample())).isEmpty)
        var s = sample(bleeped: [0], text: "שרון")
        s.style.maskBleeped = false
        XCTAssertTrue(SubsFeature().exportBlockers(edit(s)).isEmpty)
        XCTAssertEqual(SubsExported.cues(s, cutRanges: []).first?.text, "שרון")
    }

    func testBridgeGivesThePaddedBleepSpans() {
        _ = SubsFeature()
        let e = edit(sample())
        let spans = FeatureBridge.bleepSpans(e)
        XCTAssertEqual(spans.count, 1)
        XCTAssertLessThanOrEqual(spans[0].start, 1.5 - 0.04 + 1e-9)
        XCTAssertGreaterThanOrEqual(spans[0].end, 2.0 + 0.04 - 1e-9)
        XCTAssertTrue(FeatureBridge.bleepTone(e))
        XCTAssertEqual(FeatureBridge.spokenWords(e).count, 4)
    }

    func testABleepSurvivesDeletingItsSubtitle() {
        var s = sample()
        SubsOps.deleteCue(&s, cue: 1)
        XCTAssertEqual(SubsDerived.of(s, cutRanges: []).orphans, [3])
        XCTAssertEqual(Subs.paddedBleepSpans(s).count, 1)
        SubsOps.dropOrphans(&s)
        XCTAssertTrue(Subs.paddedBleepSpans(s).isEmpty)
    }

    func testCutWordsLeaveTheBurnedText() {
        let s = sample(bleeped: [])
        let out = SubsExported.cues(s, cutRanges: [TimeSpan(start: 0.5, end: 1.0)])
        XCTAssertEqual(out.first?.text, "דני שלום שרון")
    }

    func testTranslationIsNotShownWhileWordsAreBleeped() {
        var s = sample()
        s.cues[0].tr = "Danny said hello Sharon"
        s.style.show = .both
        XCTAssertNil(SubsExported.cues(s, cutRanges: []).first?.tr)
        s.style.show = .tr
        XCTAssertEqual(SubsExported.cues(s, cutRanges: []).first?.text, "דני אמר שלום ****")
    }

    func testToggleBleepNeverAddsACoveredWord() {
        var s = sample(bleeped: [])
        XCTAssertTrue(SubsOps.toggleBleep(&s, 3))
        XCTAssertEqual(s.bleeped, [3])
        XCTAssertTrue(SubsOps.toggleBleep(&s, 3))
        XCTAssertTrue(s.bleeped.isEmpty)
        XCTAssertFalse(SubsOps.toggleBleep(&s, 99))
    }

    func testANewRunKeepsABleepedWordTheNewWordsDoNotCover() {
        let old = sample().words
        // The new recognition has no word near the bleeped one (1.5 to 2.0 s).
        let fresh = [SubsWord(text: "דני", start: 0, end: 0.5), SubsWord(text: "אמר", start: 0.5, end: 1)]
        let r = SubsOps.carryBleeps(oldWords: old, oldBleeped: [3], newWords: fresh)
        XCTAssertEqual(r.words.count, 3)
        XCTAssertEqual(r.bleeped.count, 1)
        XCTAssertEqual(r.words[r.bleeped[0]].text, "שרון")
        // New words at the same time carry the bleep.
        let same = [SubsWord(text: "שרון", start: 1.5, end: 2)]
        let r2 = SubsOps.carryBleeps(oldWords: old, oldBleeped: [3], newWords: same)
        XCTAssertEqual(r2.words.count, 1)
        XCTAssertEqual(r2.bleeped, [0])
    }

    func testSplitNeverUnmasksAWord() {
        var s = sample()
        _ = SubsOps.split(&s, cue: 1, at: 7, cutRanges: [])
        let out = SubsExported.cues(s, cutRanges: [])
        XCTAssertFalse(out.contains { $0.text.contains("שרון") })
        XCTAssertEqual(out.count, s.cues.count)
    }

    func testTheAnalysisCacheFollowsTheEdit() {
        var s = sample()
        XCTAssertEqual(SubsDerived.of(s, cutRanges: []).masked[1], "דני אמר שלום ****")
        s.bleeped = []
        XCTAssertEqual(SubsDerived.of(s, cutRanges: []).masked[1], "דני אמר שלום שרון")
        s.bleeped = [0]
        XCTAssertEqual(SubsDerived.of(s, cutRanges: []).masked[1], "**** אמר שלום שרון")
    }

    func testReplaceAllCannotLeaveTheWordShowing() {
        var s = sample()
        _ = SubsOps.replaceAll(&s, find: "****", with: "x")   // the mask is not in the stored text
        XCTAssertFalse(SubsExported.cues(s, cutRanges: []).contains { $0.text.contains("שרון") })
    }
}
