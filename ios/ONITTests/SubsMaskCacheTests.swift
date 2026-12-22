import XCTest
@testable import ONIT

/// PRIVACY: the mask and the warning cache sees EVERYTHING they depend on (the lines' times, the cuts), and the cuts take part in
/// the masking as on the web (a word mostly cut out of the video is not "heard"). Expected values come from the web's own functions
/// (ios/scripts/make_fixtures_subs_privacy.mjs -> Fixtures/subs_privacy.json).
final class SubsMaskCacheTests: XCTestCase {

    private func cases() throws -> [[String: Any]] {
        let root = try TestResources.json("subs_privacy") as! [String: Any]
        return root["cases"] as! [[String: Any]]
    }

    private func edit(_ c: [String: Any]) -> (SubsEdit, [TimeSpan]) {
        var s = SubsEdit()
        s.words = (c["words"] as! [[String: Any]]).map { SubsWord(text: $0["text"] as! String, start: Fixture.d($0["start"]), end: Fixture.d($0["end"])) }
        s.cues = (c["cues"] as! [[String: Any]]).map { o in
            SubsCue(id: Fixture.i(o["id"]), start: Fixture.d(o["start"]), end: Fixture.d(o["end"]), text: o["text"] as! String,
                    wi: (o["wi"] as? [NSNumber])?.map { $0.intValue })
        }
        s.bleeped = (c["bleeped"] as! [NSNumber]).map { $0.intValue }
        s.reserveIDs()
        let cuts = (c["cuts"] as! [[NSNumber]]).map { TimeSpan(start: $0[0].doubleValue, end: $0[1].doubleValue) }
        return (s, cuts)
    }

    func testMaskAndWarningWithCutsMatchTheWeb() throws {
        for c in try cases() {
            let name = c["name"] as! String
            let (s, cuts) = edit(c)
            let expect = c["expect"] as! [String: Any]
            let masked = expect["masked"] as! [String: String]
            let warn = expect["warn"] as! [String: Bool]
            let d = SubsDerived.of(s, cutRanges: cuts)
            XCTAssertEqual(d.orphans, (expect["orphans"] as! [NSNumber]).map { $0.intValue }, name)
            for cue in s.cues {
                XCTAssertEqual(d.masked[cue.id], masked[String(cue.id)], name)
                XCTAssertEqual(d.warned.contains(cue.id), warn[String(cue.id)], name)
            }
        }
    }

    /// The word that would vouch for the line ("Dani") is cut out of the video: the line warns and the export is blocked.
    func testAHeardWordThatIsCutOutNoLongerVouchesForALine() throws {
        let all = try cases()
        let (s, _) = edit(all[0])
        var e = EditModel()
        e.subs = s
        XCTAssertTrue(SubsFeature().exportBlockers(e).isEmpty, "the respelling is a word that is said")
        e.cut = CutEdit()
        e.cut?.ranges = [TimeSpan(start: 3, end: 3.5)]
        let blockers = SubsFeature().exportBlockers(e)
        XCTAssertEqual(blockers.first?.id, "subs-mask-warn")
        XCTAssertEqual(blockers.first?.severity, .blocking)
        // The translator is not handed that line either.
        XCTAssertEqual(SubsTranslate.inputs(s, cutRanges: e.cutRanges).items.count, 0)
        XCTAssertEqual(SubsTranslate.inputs(s, cutRanges: []).items.count, 1)
    }

    /// The review's scenario: a bleeped word whose line was deleted; a line retimed over it with a respelling must warn at once
    /// (the cache must not hand back the answer for the old times).
    func testRetimingALineOverAnOrphanedBleepedWordWarnsAtOnce() throws {
        let all = try cases()
        var (s, cuts) = edit(all[3])
        XCTAssertFalse(SubsDerived.of(s, cutRanges: cuts).warned.contains(2))
        let before = SubsExported.cached(s, cutRanges: cuts)
        XCTAssertEqual(before.first?.start, 3)
        s.cues[0].start = 0.9
        s.cues[0].end = 4
        XCTAssertTrue(SubsDerived.of(s, cutRanges: cuts).warned.contains(2), "warns after the retime")
        XCTAssertEqual(SubsExported.cached(s, cutRanges: cuts).first?.start, 0.9)
        var e = EditModel()
        e.subs = s
        XCTAssertEqual(SubsFeature().exportBlockers(e).first?.id, "subs-mask-warn")
        // The answer for the old times is still the old one (the cache is keyed by everything, not replaced).
        s.cues[0].start = 3
        s.cues[0].end = 4
        XCTAssertFalse(SubsDerived.of(s, cutRanges: cuts).warned.contains(2))
        cuts = [TimeSpan(start: 0, end: 0.1)]
        XCTAssertFalse(SubsDerived.of(s, cutRanges: cuts).warned.contains(2))
    }

    func testTheCacheKeyCoversTheCutsAndTheLinesTimes() throws {
        let (s, cuts) = edit(try cases()[0])
        let k0 = SubsDerivedInputs(s, cutRanges: cuts)
        XCTAssertEqual(k0, SubsDerivedInputs(s, cutRanges: cuts))
        XCTAssertNotEqual(k0, SubsDerivedInputs(s, cutRanges: [TimeSpan(start: 3, end: 3.5)]))
        var t = s
        t.cues[0].end += 0.5
        XCTAssertNotEqual(k0, SubsDerivedInputs(t, cutRanges: cuts))
        t = s
        t.words[1].start += 0.01
        XCTAssertNotEqual(k0, SubsDerivedInputs(t, cutRanges: cuts))
    }

    func testSplitJudgesWithTheCutsToo() throws {
        // "Dana" is bleeped; the hand-made line "Dani ok" is judged against what is said: "Dani" said at 3 s, unbleeped.
        var s = SubsEdit()
        s.words = [SubsWord(text: "Dana", start: 0, end: 0.5), SubsWord(text: "Dani", start: 3, end: 3.5), SubsWord(text: "ok", start: 3.5, end: 4)]
        s.cues = [SubsCue(id: 1, start: 5, end: 7, text: "Dani ok", wi: nil)]
        s.bleeped = [0]
        s.reserveIDs()
        var cutOut = s
        XCTAssertTrue(SubsOps.split(&s, cue: 1, at: 5, cutRanges: []), "no warning without cuts: it splits")
        XCTAssertFalse(SubsOps.split(&cutOut, cue: 1, at: 5, cutRanges: [TimeSpan(start: 3, end: 3.5)]),
                       "with the heard word cut out the line may show the bleeped word: no split")
    }
}
