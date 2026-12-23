import XCTest
@testable import ONIT

/// Subtitles' pure logic against the web's output: the shared vectors (shared/vectors/subs, words) read straight from the
/// repo, and fixtures/subs_logic.json from ios/scripts/make_fixtures_subs.mjs (web/src/lib/subtitles.ts).
enum SubsRepo {
    /// The repository root (this file is ios/ONITTests/SubsVectorTests.swift).
    static var root: URL {
        URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
    }

    static func vectors(_ rel: String) throws -> [[String: Any]] {
        let data = try Data(contentsOf: root.appendingPathComponent("shared/vectors").appendingPathComponent(rel))
        let obj = try JSONSerialization.jsonObject(with: data) as! [String: Any]
        return obj["cases"] as! [[String: Any]]
    }

    static func words(_ any: Any?) -> [SubsWord] {
        (any as! [[String: Any]]).map { SubsWord(text: $0["text"] as! String, start: Fixture.d($0["start"]), end: Fixture.d($0["end"])) }
    }

    static func cue(_ any: Any?, id: Int = 1) -> SubsCue {
        let o = any as! [String: Any]
        let wi: [Int]? = (o["wi"] as? [NSNumber])?.map { $0.intValue }
        return SubsCue(id: id, start: Fixture.d(o["start"]), end: Fixture.d(o["end"]), text: o["text"] as! String, wi: wi)
    }
}

final class SubsVectorTests: XCTestCase {

    func testAlignVectors() throws {
        let cases = try SubsRepo.vectors("subs/align.json")
        XCTAssertGreaterThan(cases.count, 100)
        for c in cases {
            let name = c["name"] as! String
            let words = SubsRepo.words(c["words"])
            let cue = SubsRepo.cue(c["cue"])
            let bleeped = Set((c["bleeped"] as! [NSNumber]).map { $0.intValue })
            let others = Set(((c["others"] as? [NSNumber]) ?? []).map { $0.intValue })
            let held = Set(cue.words).union(others)
            let orphans = bleeped.filter { !held.contains($0) }.sorted()
            XCTAssertEqual(SubsAlign.maskCue(cue, words: words, bleeped: bleeped, orphans: orphans), c["masked"] as! String, name)
            XCTAssertEqual(SubsAlign.maskWarning(cue, words: words, bleeped: bleeped, orphans: orphans), c["warn"] as! Bool, name)
        }
    }

    func testSplitVectors() throws {
        let cases = try SubsRepo.vectors("subs/split.json")
        for c in cases {
            let name = c["name"] as! String
            let words = SubsRepo.words(c["words"])
            let cue = SubsRepo.cue(c["cue"])
            let bounds = (c["bounds"] as! [NSNumber]).map { $0.intValue }
            let want = (c["wi"] as! [[NSNumber]]).map { $0.map { $0.intValue } }
            let got = SubsAlign.splitWi(tokens: SubsAlign.tokensOf(cue.text), wi: cue.words, words: words, bounds: bounds)
            XCTAssertEqual(got, want, name)
            if let allowed = c["allowed"] as? Bool, bounds.count == 3 {
                let bleeped = Set((c["bleeped"] as! [NSNumber]).map { $0.intValue })
                let orphans = bleeped.filter { !Set(cue.words).contains($0) }.sorted()
                let toks = SubsAlign.tokensOf(cue.text)
                let at = bounds[1] < toks.count ? toks[bounds[1]].i : cue.text.utf16.count
                let parts = SubsAlign.splitCue(cue, at: at, words: words, bleeped: bleeped, orphans: orphans, newID: 2)
                XCTAssertEqual(parts != nil, allowed, name)
                if let p = parts, let a = c["a"] as? String, let b = c["b"] as? String {
                    XCTAssertEqual(p.0.text, a, name)
                    XCTAssertEqual(p.1.text, b, name)
                }
            }
        }
    }

    func testCutVectors() throws {
        let cases = try SubsRepo.vectors("subs/cut.json")
        for c in cases {
            let name = c["name"] as! String
            let words = SubsRepo.words(c["words"])
            let cue = SubsRepo.cue(c["cue"])
            let cuts = (c["cuts"] as! [[NSNumber]]).map { ($0[0].doubleValue, $0[1].doubleValue) }
            let out = SubsCuts.dropCutWords([cue], cuts: SubsCutMap(cuts), words: words)
            if c["text"] is NSNull {
                XCTAssertTrue(out.isEmpty, name)
                continue
            }
            XCTAssertEqual(out.first?.text, c["text"] as? String, name)
            if c["wiAfter"] is NSNull {
                XCTAssertNil(out.first?.wi, name)
            } else {
                XCTAssertEqual(out.first?.wi, (c["wiAfter"] as! [NSNumber]).map { $0.intValue }, name)
            }
        }
    }

    func testRepairVectors() throws {
        let cases = try SubsRepo.vectors("words/repair.json")
        func words(_ any: Any?) -> [SubsWord] {
            (any as! [[Any]]).map { SubsWord(text: $0[0] as! String, start: Fixture.d($0[1]) / 1000, end: Fixture.d($0[2]) / 1000) }
        }
        func ms(_ ws: [SubsWord]) -> [[Any]] { ws.map { [$0.text, Int(($0.start * 1000).rounded()), Int(($0.end * 1000).rounded())] } }
        for c in cases {
            let why = c["why"] as! String
            let back = ms(Subs.repairWordTimes(words(c["in"]), back: true))
            let fwd = ms(Subs.repairWordTimes(words(c["in"]), back: false))
            for (got, key) in [(back, "out"), (fwd, "fwd")] {
                let want = c[key] as! [[Any]]
                XCTAssertEqual(got.count, want.count, why)
                for (g, w) in zip(got, want) {
                    XCTAssertEqual(g[0] as? String, w[0] as? String, why)
                    XCTAssertEqual(g[1] as? Int, (w[1] as! NSNumber).intValue, "\(why) \(key) start of \(w[0])")
                    XCTAssertEqual(g[2] as? Int, (w[2] as! NSNumber).intValue, "\(why) \(key) end of \(w[0])")
                }
            }
        }
    }

    /// The clip with the owner's by-ear marks: the span of every marked word, padded, covers it.
    func testDtwSpansCoverMarkedWords() throws {
        let cases = try SubsRepo.vectors("words/dtw.json")
        let ws = cases[0]["words"] as! [[String: Any]]
        for (k, w) in ws.enumerated() {
            guard let ms = w["mark_start"] as? NSNumber, let me = w["mark_end"] as? NSNumber else { continue }
            let first = Fixture.i(w["first"]), last = Fixture.i(w["last"])
            let comma = (w["ends_comma"] as? Bool) == true ? Fixture.i(w["comma"]) : -1
            let next: Int? = k + 1 < ws.count ? Fixture.i(ws[k + 1]["first"]) : nil
            let (s, e) = Subs.dtwSpanMs(first: first, last: last, comma: comma, nextFirst: next)
            let pad = Int((SubsBleepConst.padS * 1000).rounded())
            XCTAssertLessThanOrEqual(s - pad, ms.intValue, "word \(k) start")
            XCTAssertGreaterThanOrEqual(e + pad, me.intValue - 30, "word \(k) end")
        }
    }
}

final class SubsLogicTests: XCTestCase {
    private var logic: [String: Any]!

    override func setUpWithError() throws {
        logic = (try TestResources.json("subs_logic") as! [String: Any])
    }

    func testHoldEnd() {
        for c in logic["hold"] as! [[String: Any]] {
            let next: Double? = c["nextStart"] is NSNull ? nil : Fixture.d(c["nextStart"])
            XCTAssertEqual(Subs.holdEnd(start: Fixture.d(c["start"]), lastEnd: Fixture.d(c["lastEnd"]), nextStart: next), Fixture.d(c["out"]), accuracy: 0.0011)
        }
    }

    func testWordsToCues() {
        for c in logic["cues"] as! [[String: Any]] {
            let words = SubsRepo.words(c["words"])
            let got = Subs.wordsToCues(words, maxWords: Fixture.i(c["maxWords"]), maxChars: Fixture.i(c["maxChars"]), duration: Fixture.d(c["duration"]))
            let want = c["cues"] as! [[String: Any]]
            XCTAssertEqual(got.count, want.count)
            for (g, w) in zip(got, want) {
                XCTAssertEqual(g.text, w["text"] as? String)
                XCTAssertEqual(g.start, Fixture.d(w["start"]), accuracy: 1e-6)
                XCTAssertEqual(g.end, Fixture.d(w["end"]), accuracy: 1e-6)
                if let wi = w["wi"] as? [NSNumber] { XCTAssertEqual(g.wi, wi.map { $0.intValue }) } else { XCTAssertNil(g.wi) }
            }
        }
    }

    func testBleepSpansAndCovered() {
        for c in logic["bleep"] as! [[String: Any]] {
            var words = SubsRepo.words(c["words"])
            let raw = c["words"] as! [[String: Any]]
            for i in words.indices {
                words[i].rs = (raw[i]["rs"] as? NSNumber)?.doubleValue
                words[i].re = (raw[i]["re"] as? NSNumber)?.doubleValue
                words[i].fs = (raw[i]["fs"] as? NSNumber)?.doubleValue
                words[i].fe = (raw[i]["fe"] as? NSNumber)?.doubleValue
            }
            let bleeped = Set((c["bleeped"] as! [NSNumber]).map { $0.intValue })
            let spans = Subs.bleepRanges(words, bleeped)
            let want = c["spans"] as! [[NSNumber]]
            XCTAssertEqual(spans.count, want.count)
            for (s, w) in zip(spans, want) {
                XCTAssertEqual(s.start, w[0].doubleValue, accuracy: 1e-6)
                XCTAssertEqual(s.end, w[1].doubleValue, accuracy: 1e-6)
            }
            XCTAssertEqual(Subs.withCovered(words, bleeped).sorted(), (c["covered"] as! [NSNumber]).map { $0.intValue })
        }
    }

    func testDtwSpanMs() {
        for c in logic["dtw"] as! [[String: Any]] {
            let next: Int? = c["next"] is NSNull ? nil : Fixture.i(c["next"])
            let (s, e) = Subs.dtwSpanMs(first: Fixture.i(c["first"]), last: Fixture.i(c["last"]), comma: Fixture.i(c["comma"]), nextFirst: next)
            let out = c["out"] as! [NSNumber]
            XCTAssertEqual(s, out[0].intValue)
            XCTAssertEqual(e, out[1].intValue)
        }
    }

    /// Hebrew with niqqud, Arabic with harakat and letters outside the BMP, edited in many ways: the mask and the privacy
    /// warning equal the web's (UTF-16 units where the web counts `.length`, code points where it spreads the string).
    func testMaskAndWarningOverCombiningMarksAndNonBmpLetters() {
        let cases = logic["mask"] as! [[String: Any]]
        XCTAssertGreaterThan(cases.count, 500)
        for (n, c) in cases.enumerated() {
            let words = SubsRepo.words(c["words"])
            let cue = SubsRepo.cue(c["cue"])
            let bleeped = Set((c["bleeped"] as! [NSNumber]).map { $0.intValue })
            let others = Set((c["others"] as! [NSNumber]).map { $0.intValue })
            let held = Set(cue.words).union(others)
            let orphans = bleeped.filter { !held.contains($0) }.sorted()
            let what = "case \(n): \(cue.text)"
            XCTAssertEqual(SubsAlign.maskCue(cue, words: words, bleeped: bleeped, orphans: orphans), c["masked"] as! String, what)
            XCTAssertEqual(SubsAlign.maskWarning(cue, words: words, bleeped: bleeped, orphans: orphans), c["warn"] as! Bool, what)
        }
    }

    func testNormWord() {
        for c in logic["norm"] as! [[String: Any]] {
            XCTAssertEqual(SubsM.current.normWord(c["in"] as! String), c["out"] as! String, "normWord of \(c["in"] as! String)")
        }
    }

    func testSrtParseAndFormat() {
        for c in logic["srtParse"] as! [[String: Any]] {
            let got = SubsSrt.parse(c["text"] as! String, firstID: 1)
            let want = c["cues"] as! [[String: Any]]
            XCTAssertEqual(got.count, want.count)
            for (g, w) in zip(got, want) {
                XCTAssertEqual(g.text, w["text"] as? String)
                XCTAssertEqual(g.start, Fixture.d(w["start"]), accuracy: 1e-6)
                XCTAssertEqual(g.end, Fixture.d(w["end"]), accuracy: 1e-6)
            }
        }
        for c in logic["srtFormat"] as! [[String: Any]] {
            let cues = (c["cues"] as! [[String: Any]]).enumerated().map { i, o in
                SubsCue(id: i + 1, start: Fixture.d(o["start"]), end: Fixture.d(o["end"]), text: o["text"] as! String)
            }
            XCTAssertEqual(SubsSrt.format(cues), c["out"] as! String)
        }
    }

    /// SRT out and in again: times to the millisecond, the text as it was.
    func testSrtRoundTrip() {
        let cues = [SubsCue(id: 1, start: 1.5, end: 3.25, text: "שלום עולם"), SubsCue(id: 2, start: 3600.5, end: 3601, text: "Hello there")]
        let back = SubsSrt.parse(SubsSrt.format(cues), firstID: 10)
        XCTAssertEqual(back.map { $0.text }, cues.map { $0.text })
        for (a, b) in zip(back, cues) {
            XCTAssertEqual(a.start, b.start, accuracy: 0.0006)
            XCTAssertEqual(a.end, b.end, accuracy: 0.0006)
        }
        XCTAssertEqual(back.first?.id, 10)
    }

    func testSrtFileNameByLanguage() {
        let he = [SubsCue(id: 1, start: 0, end: 1, text: "שלום")]
        let en = [SubsCue(id: 1, start: 0, end: 1, text: "Hello")]
        XCTAssertEqual(SubsSrt.fileName(base: "clip", cues: he), "clip.he.srt")
        XCTAssertEqual(SubsSrt.fileName(base: "clip", cues: en, unmasked: true), "clip-unmasked.en.srt")
    }
}
