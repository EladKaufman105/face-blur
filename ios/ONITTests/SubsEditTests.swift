import XCTest
import CoreImage
@testable import ONIT

/// The subtitles' edit (JSON, old projects, the list's operations), the resampler, the chunk plan, the burn-in and the engine.
final class SubsEditTests: XCTestCase {

    private func sample() -> SubsEdit {
        var s = SubsEdit()
        let t = ["דני", "אמר", "שלום", "שרון", "ולרון", "בבית"]
        s.words = t.enumerated().map { SubsWord(text: $0.element, start: Double($0.offset) * 0.5, end: Double($0.offset) * 0.5 + 0.5) }
        s.cues = Subs.wordsToCues(s.words, maxWords: 3, maxChars: 0, duration: 3)
        s.reserveIDs()
        return s
    }

    // MARK: JSON

    func testEditModelRoundTripWithSubtitles() throws {
        var e = EditModel()
        var s = sample()
        s.bleeped = [3]
        s.style.effect = "pop"
        s.style.weight = 600
        e.subs = s
        let back = try JSONDecoder().decode(EditModel.self, from: JSONEncoder().encode(e))
        XCTAssertEqual(back, e)
        XCTAssertEqual(back.subs?.bleeped, [3])
        XCTAssertEqual(back.subs?.style.effect, "pop")
    }

    func testOldJsonWithoutMyKeysDecodes() throws {
        let none = try JSONDecoder().decode(EditModel.self, from: Data(#"{"faces":{}}"#.utf8))
        XCTAssertNil(none.subs)
        let bare = try JSONDecoder().decode(EditModel.self, from: Data(#"{"subs":{}}"#.utf8))
        XCTAssertEqual(bare.subs?.cues.count, 0)
        XCTAssertEqual(bare.subs?.style, SubsStyle())
        XCTAssertTrue(bare.subs?.bleepTone ?? false)
        let partial = try JSONDecoder().decode(SubsEdit.self, from: Data(#"{"words":[{"text":"a","start":0,"end":1}],"bleeped":[0,5,-1],"style":{"effect":"fade","position":9}}"#.utf8))
        XCTAssertEqual(partial.bleeped, [0], "an index with no word is dropped")
        XCTAssertEqual(partial.style.effect, "fade")
        XCTAssertEqual(partial.style.position, 0.95, accuracy: 1e-9)
        XCTAssertEqual(partial.style.font, "heebo")
    }

    // MARK: operations

    func testSplitMergeAddRetimeReplaceDelete() {
        var s = sample()
        let n = s.cues.count
        XCTAssertEqual(n, 2)
        let first = SubsOps.sorted(s)[0]
        XCTAssertTrue(SubsOps.mergeNext(&s, cue: first.id))
        XCTAssertEqual(s.cues.count, 1)
        XCTAssertEqual(s.cues[0].words.count, 6)
        XCTAssertTrue(SubsOps.split(&s, cue: s.cues[0].id, at: 8, cutRanges: []))
        XCTAssertEqual(s.cues.count, 2)
        XCTAssertEqual(Set(s.cues.flatMap { $0.words }), Set(0..<6), "every word still has an owner")
        XCTAssertEqual(Set(s.cues.map { $0.id }).count, 2, "ids are unique")
        let id = s.cues[0].id
        SubsOps.retime(&s, cue: id, start: false, to: 100, duration: 3)
        XCTAssertLessThanOrEqual(s.cues.first { $0.id == id }!.end, s.cues.first { $0.id != id }!.start + 1e-9)
        XCTAssertEqual(SubsOps.replaceAll(&s, find: "שלום", with: "היי"), 1)
        XCTAssertTrue(s.cues.contains { $0.text.contains("היי") })
        SubsOps.deleteCue(&s, cue: id)
        XCTAssertEqual(s.cues.count, 1)
    }

    func testAddNeedsRoomAndTakesFreeWords() {
        var s = sample()
        s.cues = [s.cues[0]]                                   // words 3...5 have no line now
        XCTAssertNil(SubsOps.add(&s, at: s.cues[0].start + 0.1), "inside a line")
        let id = SubsOps.add(&s, at: 1.5)
        XCTAssertNotNil(id)
        XCTAssertEqual(s.cues.first { $0.id == id }?.words.first, 3)
    }

    func testImportReplacesEverythingAndKeepsIdsUnique() {
        var s = sample()
        s.bleeped = [1]
        let imported = SubsSrt.parse("1\n00:00:00,000 --> 00:00:01,000\nhi\n", firstID: s.nextCueID)
        SubsOps.replace(&s, with: imported)
        XCTAssertTrue(s.words.isEmpty)
        XCTAssertTrue(s.bleeped.isEmpty)
        XCTAssertEqual(s.cues.count, 1)
        XCTAssertGreaterThanOrEqual(s.nextCueID, 2)
    }

    func testRegroupKeepsTheBleeps() {
        var s = sample()
        s.bleeped = [2]
        SubsOps.regroup(&s, maxWords: 1, maxChars: 0, duration: 3)
        XCTAssertEqual(s.cues.count, 6)
        XCTAssertEqual(s.bleeped, [2])
    }

    // MARK: resampler, chunks

    func testResamplerMatchesTheWeb() throws {
        let cases = (try TestResources.json("subs_resample") as! [String: Any])["cases"] as! [[String: Any]]
        func floats(_ b64: String) -> [Float] {
            let d = Data(base64Encoded: b64)!
            return d.withUnsafeBytes { Array($0.bindMemory(to: Float.self)) }
        }
        for c in cases {
            let x = floats(c["input"] as! String)
            let want = floats(c["output"] as! String)
            let got = SubsResampler.resample(x, inRate: Fixture.i(c["inRate"]), outRate: 16000)
            XCTAssertEqual(got.count, want.count, "length at \(c["inRate"]!)")
            var worst: Float = 0
            for (a, b) in zip(got, want) { worst = max(worst, abs(a - b)) }
            XCTAssertLessThan(worst, 1e-4, "rate \(c["inRate"]!)")
        }
    }

    func testChunkPlanCoversTheSoundWithOverlap() {
        let single = SubsChunkPlan.plan(totalMs: 200_000, env: nil, chunkSec: 300)
        XCTAssertEqual(single.count, 1)
        let long = SubsChunkPlan.plan(totalMs: 1_000_000, env: nil, chunkSec: 300)
        XCTAssertGreaterThan(long.count, 2)
        XCTAssertEqual(long.first?.ownStartMs, 0)
        for (a, b) in zip(long, long.dropFirst()) {
            XCTAssertEqual(a.ownEndMs, b.ownStartMs, "own parts follow each other")
            XCTAssertLessThan(b.readStartMs, a.ownEndMs, "the read windows overlap")
        }
        XCTAssertGreaterThanOrEqual(long.last!.ownEndMs, 1_000_000)
    }

    // MARK: burn-in

    private func render(_ cue: SubsCue, words: [SubsWord], style: SubsStyle, t: Double = 0.5) -> [UInt8]? {
        guard let cg = SubsRender.cgImage(cue: cue, words: words, style: style, t: t, width: 320, height: 240) else { return nil }
        guard let data = cg.dataProvider?.data else { return nil }
        return Array(CFDataGetBytePtr(data)!.withMemoryRebound(to: UInt8.self, capacity: CFDataGetLength(data)) {
            UnsafeBufferPointer(start: $0, count: CFDataGetLength(data))
        })
    }

    func testAMaskedLineRendersDifferentlyAndEqualsTheMaskString() throws {
        var s = sample()
        s.bleeped = [3]
        let cue = SubsCue(id: 1, start: 0, end: 3, text: "דני אמר שלום שרון", wi: [0, 1, 2, 3])
        let masked = SubsAlign.maskCue(cue, words: s.words, bleeped: [3])
        XCTAssertEqual(masked, "דני אמר שלום ****")
        var m = cue
        m.text = masked
        let plain = try XCTUnwrap(render(cue, words: s.words, style: s.style))
        let hidden = try XCTUnwrap(render(m, words: s.words, style: s.style))
        XCTAssertNotEqual(plain, hidden, "the masked line looks different")
        // What the stage draws for the edit is the render of the mask string.
        var e = EditModel()
        e.subs = s
        e.subs!.cues = [cue]
        let shown = SubsExported.cues(e.subs!, cutRanges: []).first!
        XCTAssertEqual(shown.text, masked)
        XCTAssertEqual(try XCTUnwrap(render(shown, words: s.words, style: s.style)), hidden)
        XCTAssertTrue(hidden.contains { $0 != 0 }, "something is drawn")
    }

    func testTheStageDrawsOnlyWhileALineIsShown() {
        let ctx = CIContext()
        let base = CIImage(color: CIColor(red: 0, green: 0, blue: 0)).cropped(to: CGRect(x: 0, y: 0, width: 320, height: 240))
        var e = EditModel()
        e.subs = sample()
        func frame(_ t: Double) -> [UInt8] {
            let fc = FrameContext(time: t, sourceTime: t, frameIndex: 0, uprightSize: CGSize(width: 320, height: 240), renderSize: CGSize(width: 320, height: 240), edit: e, outlinesOnly: false)
            let out = SubsStage().apply(base, context: fc)
            var px = [UInt8](repeating: 0, count: 320 * 240 * 4)
            ctx.render(out, toBitmap: &px, rowBytes: 320 * 4, bounds: CGRect(x: 0, y: 0, width: 320, height: 240), format: .RGBA8, colorSpace: CGColorSpaceCreateDeviceRGB())
            return px
        }
        let shown = frame(0.5), after = frame(50)
        XCTAssertNotEqual(shown, after, "a line is drawn at 0.5 s")
        var colored = false
        for (i, v) in after.enumerated() where i % 4 != 3 && v != 0 { colored = true }
        XCTAssertFalse(colored, "nothing is drawn after the last line")
    }

    func testTheEffectsDrawAtEveryMoment() {
        let s = sample()
        for (id, _) in SubsPresets.effects {
            var st = s.style
            st.effect = id
            for t in [0.0, 0.2, 0.9, 2.9] {
                XCTAssertNotNil(render(s.cues[0], words: s.words, style: st, t: t), "\(id) at \(t)")
            }
        }
    }

    // MARK: engine

    /// Needs a ggml model: ONIT_WHISPER_MODEL=/path/ggml-small-q5_1.bin (the CI does not download one).
    func testWhisperEngineSmoke() throws {
        guard let path = ProcessInfo.processInfo.environment["ONIT_WHISPER_MODEL"], FileManager.default.fileExists(atPath: path) else {
            throw XCTSkip("ONIT_WHISPER_MODEL is not set")
        }
        guard SubsRecognizerFactory.isAvailable else { throw XCTSkip("whisper.xcframework was not linked") }
        let rec = try SubsRecognizerFactory.make(modelPath: path)
        let silence = [Float](repeating: 0, count: 16000 * 2)
        let r = try rec.transcribe(samples: silence, lang: "en", threads: 2, beam: 1, progress: { _ in }, cancelled: { false })
        XCTAssertNotNil(r as SubsWindowResult?)
    }

    func testWithoutTheEngineTheFactoryThrows() throws {
        if SubsRecognizerFactory.isAvailable { throw XCTSkip("the engine is linked") }
        XCTAssertThrowsError(try SubsRecognizerFactory.make(modelPath: "/nonexistent"))
    }
}
