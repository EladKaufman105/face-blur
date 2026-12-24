import XCTest
import CoreImage
@testable import ONIT

/// Subtitles' speakers against the web's output (ios/scripts/make_fixtures_subs_speak_translate.mjs -> fixtures/subs_speak.json):
/// the filterbank features of a synthetic signal, the grouping of synthetic voices, the speaker colours, the per-span embedding
/// (with a fake model) and the assignment of speakers to subtitles; plus the edit's JSON and what the burn-in draws.
final class SubsSpeakTests: XCTestCase {

    private func fixture() throws -> [String: Any] { try TestResources.json("subs_speak") as! [String: Any] }

    /// x[i] = 0.30 sin(2 pi 220 i / 16000) + 0.20 sin(2 pi 1330 i / 16000 + 1) + 0.10 sin(2 pi 3100 i / 16000) + noise: the fixture
    /// script's signal (the noise from an integer LCG, exact in both languages).
    static func signal(_ n: Int) -> [Float] {
        var out = [Float](repeating: 0, count: n)
        var s: UInt32 = 12345
        for i in 0..<n {
            s = s &* 1103515245 &+ 12345
            let noise = (Double((s >> 8) & 0xffff) / 65536 - 0.5) * 0.05
            let t = Double(i)
            let v = 0.3 * sin(2 * Double.pi * 220 * t / 16000) + 0.2 * sin(2 * Double.pi * 1330 * t / 16000 + 1) + 0.1 * sin(2 * Double.pi * 3100 * t / 16000) + noise
            out[i] = Float(v)
        }
        return out
    }

    private func floats(_ base64: String) -> [Float] {
        guard let d = Data(base64Encoded: base64), !d.isEmpty else { return [] }
        return d.withUnsafeBytes { raw in
            (0..<(d.count / 4)).map { Float(bitPattern: UInt32(littleEndian: raw.loadUnaligned(fromByteOffset: $0 * 4, as: UInt32.self))) }
        }
    }

    // MARK: fbank

    func testFbankMatchesTheWeb() throws {
        let cases = try fixture()["fbank"] as! [[String: Any]]
        XCTAssertEqual(cases.count, 3)
        for c in cases {
            let pcm = SubsSpeakTests.signal(Fixture.i(c["samples"]))
            let from = Fixture.i(c["from"]), to = Fixture.i(c["to"])
            let want = floats(c["data"] as! String)
            let got = SubsSpeakFbank.compute(pcm, from: from, to: to)
            XCTAssertEqual(got.count / SubsSpeakFbank.bins, Fixture.i(c["frames"]), "frames of \(from)..<\(to)")
            XCTAssertEqual(got.count, want.count)
            var worst: Float = 0
            for (a, b) in zip(got, want) { worst = max(worst, abs(a - b)) }
            XCTAssertLessThan(worst, 2e-3, "fbank \(from)..<\(to)")
        }
    }

    func testFbankFrameCount() {
        XCTAssertEqual(SubsSpeakFbank.frames(399), 0)
        XCTAssertEqual(SubsSpeakFbank.frames(400), 1)
        XCTAssertEqual(SubsSpeakFbank.frames(560), 2)
        XCTAssertEqual(SubsSpeakFbank.frames(16000), 98)
    }

    // MARK: clustering

    func testClusteringMatchesTheWeb() throws {
        let cases = try fixture()["cluster"] as! [[String: Any]]
        XCTAssertGreaterThan(cases.count, 10)
        for c in cases {
            let embs: [[Float]?] = (c["embs"] as! [Any]).map { e in (e as? [NSNumber]).map { $0.map { $0.floatValue } } }
            let count = (c["count"] as? NSNumber)?.intValue
            let got = SubsSpeakCluster.assign(embs, count: count, max: Fixture.i(c["max"]))
            XCTAssertEqual(got, (c["speakers"] as! [NSNumber]).map { $0.intValue }, c["name"] as! String)
        }
    }

    func testClusteringOfNothingAndOfOne() {
        XCTAssertEqual(SubsSpeakCluster.assign([], count: nil), [])
        XCTAssertEqual(SubsSpeakCluster.assign([nil, nil], count: 3), [1, 1])
        XCTAssertEqual(SubsSpeakCluster.assign([[1, 0, 0]], count: nil), [1])
        // Two unlike voices stay two; a chosen count of one joins them.
        XCTAssertEqual(SubsSpeakCluster.assign([[1, 0], [0, 1]], count: nil), [1, 2])
        XCTAssertEqual(SubsSpeakCluster.assign([[1, 0], [0, 1]], count: 1), [1, 1])
    }

    // MARK: colours

    func testSpeakerColorsMatchTheWeb() throws {
        let rows = try fixture()["colors"] as! [[String: Any]]
        XCTAssertEqual(rows.count, 24)
        let speakers: [Int?] = [nil, 0, 1, 2, 3, 4, 5, 6]
        for r in rows {
            let base = r["base"] as! String
            let chosen = r["chosen"] as? [String]
            let want = r["colors"] as! [String]
            for (k, sp) in speakers.enumerated() {
                XCTAssertEqual(SubsSpeakColor.color(base: base, speaker: sp, chosen: chosen), want[k], "\(base) \(String(describing: chosen)) speaker \(String(describing: sp))")
            }
            for w in r["with"] as! [[String: Any]] {
                XCTAssertEqual(SubsSpeakColor.with(base: base, chosen: chosen, speaker: Fixture.i(w["speaker"]), color: w["color"] as! String), w["list"] as! [String])
            }
        }
    }

    // MARK: the embedding of a span

    private struct FakeVoice: SubsSpeakerEmbedding {
        let calls: Calls
        final class Calls { var n = 0 }
        func embed(window: [Float]) throws -> [Float] {
            calls.n += 1
            XCTAssertEqual(window.count, 300 * 80)
            var v = [Float](repeating: 0, count: 6)
            for k in 0..<6 {
                var s = 0.0
                for t in 0..<300 { s += Double(window[t * 80 + k]) * Double(t + 1) / 300 }
                v[k] = Float(s)
            }
            return v
        }
    }

    func testSpanEmbeddingMatchesTheWebWorker() throws {
        let f = try fixture()["embed"] as! [String: Any]
        let pcm = SubsSpeakTests.signal(Fixture.i(f["samples"]))
        for c in f["spans"] as! [[String: Any]] {
            let span = Fixture.doubles(c["span"])
            let calls = FakeVoice.Calls()
            let got = try SubsSpeak.embed(pcm: pcm, span: (span[0], span[1]), model: FakeVoice(calls: calls))
            XCTAssertEqual(calls.n, Fixture.i(c["windows"]), "windows of \(span)")
            if let want = c["emb"] as? [NSNumber] {
                let g = try XCTUnwrap(got, "\(span)")
                XCTAssertEqual(g.count, want.count)
                for (a, b) in zip(g, want) { XCTAssertEqual(Double(a), b.doubleValue, accuracy: 2e-3 * max(1, abs(b.doubleValue)), "\(span)") }
            } else {
                XCTAssertNil(got, "\(span) is too short to tell")
            }
        }
    }

    func testDetectGroupsSpansAndReportsProgress() throws {
        // A model that tells two "voices" apart by the sound's level: loud spans and quiet spans.
        struct ByLevel: SubsSpeakerEmbedding {
            func embed(window: [Float]) throws -> [Float] {
                var s = 0.0
                for v in window { s += Double(v) * Double(v) }
                return s > 1e9 ? [1, 0] : [0, 1]
            }
        }
        let pcm = SubsSpeakTests.signal(16000 * 12)
        var progress: [Double] = []
        // Features are mean-removed, so every span looks alike to ByLevel: one speaker. What matters here is the plumbing.
        let got = try SubsSpeak.detect(spans: [(0, 3), (3, 6), (6, 9), (9, 12)], total: pcm.count, read: { a, n in Array(pcm[a..<(a + n)]) },
                                       count: nil, model: ByLevel(), isActive: { true }, progress: { progress.append($0) })
        XCTAssertEqual(got.count, 4)
        XCTAssertEqual(progress.last ?? 0, 1, accuracy: 1e-9)
        XCTAssertEqual(progress.count, 4)
        // Stopped: CancellationError, nothing returned.
        XCTAssertThrowsError(try SubsSpeak.detect(spans: [(0, 3)], total: pcm.count, read: { a, n in Array(pcm[a..<(a + n)]) },
                                                  count: nil, model: ByLevel(), isActive: { false }, progress: { _ in })) { e in
            XCTAssertTrue(e is CancellationError)
        }
    }

    // MARK: speakers in the subtitles

    func testAssignmentToSubtitlesMatchesTheWeb() throws {
        for c in try fixture()["assign"] as! [[String: Any]] {
            let name = c["name"] as! String
            var cues = (c["cues"] as! [[String: Any]]).map { o -> SubsCue in
                var cue = SubsCue(id: Fixture.i(o["id"]), start: Fixture.d(o["start"]), end: Fixture.d(o["end"]), text: "x")
                cue.speaker = (o["speaker"] as? NSNumber)?.intValue
                return cue
            }
            let ordered = SubsSpeak.order(cues)
            XCTAssertEqual(ordered.map { $0.id }, (c["order"] as! [NSNumber]).map { $0.intValue }, name)
            SubsSpeak.apply((c["speakers"] as! [NSNumber]).map { $0.intValue }, toCuesOrderedBy: ordered, in: &cues)
            let want = (c["result"] as! [Any]).map { ($0 as? NSNumber)?.intValue }
            XCTAssertEqual(cues.map { $0.speaker }, want, name)
        }
    }

    func testTheDotAndTheCounts() {
        var cues = [SubsCue(id: 1, start: 0, end: 1, text: "a"), SubsCue(id: 2, start: 1, end: 2, text: "b")]
        XCTAssertEqual(SubsSpeak.count(cues), 0)
        XCTAssertFalse(SubsSpeak.shows(cues))
        cues[0].speaker = 1
        cues[1].speaker = 1
        XCTAssertFalse(SubsSpeak.shows(cues), "one speaker is not shown")
        cues[1].speaker = 2
        XCTAssertTrue(SubsSpeak.shows(cues))
        XCTAssertEqual(SubsSpeak.dotMax(cues), 3)
        cues[1].speaker = 6
        XCTAssertEqual(SubsSpeak.dotMax(cues), 6)
        // A tap goes to the next speaker and after the last back to the first.
        XCTAssertEqual(SubsSpeak.next(nil, max: 3), 2)
        XCTAssertEqual(SubsSpeak.next(2, max: 3), 3)
        XCTAssertEqual(SubsSpeak.next(3, max: 3), 1)
    }

    func testChangingASpeakerByHandAndClearing() {
        var s = SubsEdit()
        s.cues = [SubsCue(id: 1, start: 0, end: 1, text: "a"), SubsCue(id: 2, start: 1, end: 2, text: "b")]
        XCTAssertTrue(SubsOps.setSpeaker(&s, cue: 2, to: 3))
        XCTAssertEqual(s.cues[1].speaker, 3)
        XCTAssertFalse(SubsOps.setSpeaker(&s, cue: 2, to: 3), "no change, no undo step")
        XCTAssertFalse(SubsOps.setSpeaker(&s, cue: 9, to: 2))
        XCTAssertTrue(SubsOps.setSpeaker(&s, cue: 1, to: 99))
        XCTAssertEqual(s.cues[0].speaker, 6)
        SubsOps.clearSpeakers(&s)
        XCTAssertNil(s.cues[0].speaker)
        XCTAssertNil(s.cues[1].speaker)
        SubsOps.setSpeakerColor(&s, speaker: 3, color: "#123456")
        XCTAssertEqual(s.style.speakerColors, ["#ffd60a", "#123456"])
    }

    // MARK: the edit

    func testSpeakerFieldsRoundTripAndOldJsonLoads() throws {
        var e = EditModel()
        var s = SubsEdit()
        s.words = [SubsWord(text: "a", start: 0, end: 1)]
        s.cues = [SubsCue(id: 1, start: 0, end: 1, text: "a", wi: [0])]
        s.cues[0].speaker = 2
        s.reserveIDs()   // decoding makes the next id follow the existing ones; the original must hold the same
        s.style.speakerColors = ["#ff6fb5", "#34e07a"]
        e.subs = s
        let back = try JSONDecoder().decode(EditModel.self, from: JSONEncoder().encode(e))
        XCTAssertEqual(back, e)
        XCTAssertEqual(back.subs?.cues[0].speaker, 2)
        XCTAssertEqual(back.subs?.style.speakerColors, ["#ff6fb5", "#34e07a"])
        // A project from before speakers: no key, the standard colours.
        let old = try JSONDecoder().decode(SubsEdit.self, from: Data(#"{"cues":[{"id":1,"start":0,"end":1,"text":"a"}],"style":{"effect":"pop"}}"#.utf8))
        XCTAssertNil(old.cues[0].speaker)
        XCTAssertNil(old.style.speakerColors)
        XCTAssertEqual(SubsSpeakColor.color(base: old.style.color, speaker: 2, chosen: old.style.speakerColors), "#ffd60a")
    }

    func testPresetsKeepTheSpeakerColors() {
        var cur = SubsStyle()
        cur.speakerColors = ["#123456"]
        XCTAssertEqual(SubsPresets.applying(SubsPresets.all[1].style, over: cur).speakerColors, ["#123456"])
    }

    // MARK: what the video draws

    func testASpeakersLineIsDrawnInTheirColour() throws {
        var s = SubsEdit()
        s.words = [SubsWord(text: "hello", start: 0, end: 1)]
        var cue = SubsCue(id: 1, start: 0, end: 3, text: "hello", wi: [0])
        s.cues = [cue]
        s.style.outline = 0
        s.style.shadow = false
        s.style.effect = "none"
        s.style.color = "#ffffff"
        func dominant(_ speaker: Int?) throws -> (r: Int, g: Int, b: Int) {
            cue.speaker = speaker
            let style = SubsSpeakStyle.forSpeaker(s.style, cue.speaker)
            let cg = try XCTUnwrap(SubsRender.cgImage(cue: cue, words: s.words, style: style, t: 0.5, width: 320, height: 240))
            let data = try XCTUnwrap(cg.dataProvider?.data)
            let p = try XCTUnwrap(CFDataGetBytePtr(data))
            var r = 0, g = 0, b = 0, n = 0
            for i in stride(from: 0, to: CFDataGetLength(data) - 3, by: 4) where p[i + 3] > 200 {
                r += Int(p[i]); g += Int(p[i + 1]); b += Int(p[i + 2]); n += 1
            }
            XCTAssertGreaterThan(n, 0, "the line is drawn")
            return (r / max(1, n), g / max(1, n), b / max(1, n))
        }
        let one = try dominant(1), two = try dominant(2)
        XCTAssertGreaterThan(one.b, 200, "speaker 1 has the text colour: white")
        XCTAssertLessThan(two.b, 120, "speaker 2 is yellow: little blue")
        XCTAssertGreaterThan(two.r, 200)
        XCTAssertEqual(SubsSpeakStyle.forSpeaker(s.style, nil), s.style)
        XCTAssertEqual(SubsSpeakStyle.forSpeaker(s.style, 1), s.style)
    }

    func testTheExportedLinesKeepTheirSpeaker() {
        var s = SubsEdit()
        s.cues = [SubsCue(id: 1, start: 0, end: 1, text: "a")]
        s.cues[0].speaker = 3
        XCTAssertEqual(SubsExported.cues(s, cutRanges: []).first?.speaker, 3)
        XCTAssertEqual(SubsExported.cached(s, cutRanges: []).first?.speaker, 3)
        s.cues[0].speaker = 4
        XCTAssertEqual(SubsExported.cached(s, cutRanges: []).first?.speaker, 4, "the cache knows a speaker changed")
    }
}
