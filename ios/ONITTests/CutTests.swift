import XCTest
@testable import ONIT

/// The Cut feature's pure parts against the web's output (fixtures from ios/scripts/make_fixtures_cut.mjs): the cut map,
/// the silence finder, the filler words, the edit slot and the cut operations.
final class CutTests: XCTestCase {

    private func spans(_ any: Any?) -> [TimeSpan] {
        (any as! [[NSNumber]]).map { TimeSpan(start: $0[0].doubleValue, end: $0[1].doubleValue) }
    }

    private func assertSpans(_ a: [TimeSpan], _ b: [TimeSpan], _ what: String, tol: Double = 1e-9,
                             file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(a.count, b.count, what, file: file, line: line)
        for (x, y) in zip(a, b) {
            XCTAssertEqual(x.start, y.start, accuracy: tol, what, file: file, line: line)
            XCTAssertEqual(x.end, y.end, accuracy: tol, what, file: file, line: line)
        }
    }

    // MARK: Cut map

    func testCutMapAgainstTheWeb() throws {
        let root = try TestResources.json("cut_cutmap") as! [String: Any]
        let cases = root["cases"] as! [[String: Any]]
        XCTAssertFalse(cases.isEmpty)
        for (n, c) in cases.enumerated() {
            let ranges = spans(c["ranges"])
            let duration = Fixture.d(c["duration"]), step = Fixture.d(c["step"])
            let probes = Fixture.doubles(c["probes"])
            let cm = CutMap(ranges)
            let isCut = c["isCut"] as! [Bool]
            let cutEnd = Fixture.doubles(c["cutEnd"])
            let out = Fixture.doubles(c["out"]), src = Fixture.doubles(c["src"]), snap = Fixture.doubles(c["snapKept"])
            for (i, t) in probes.enumerated() {
                let w = "case \(n) t=\(t)"
                XCTAssertEqual(cm.isCut(t), isCut[i], "isCut " + w)
                XCTAssertEqual(cm.cutEnd(t), cutEnd[i], accuracy: 1e-9, "cutEnd " + w)
                XCTAssertEqual(cm.out(t), out[i], accuracy: 2e-6, "out " + w)
                XCTAssertEqual(cm.src(t, duration: duration, step: step), src[i], accuracy: 2e-6, "src " + w)
                XCTAssertEqual(cm.snapKept(t, duration: duration, step: step), snap[i], accuracy: 2e-6, "snapKept " + w)
            }
            for k in c["kept"] as! [[NSNumber]] {
                XCTAssertEqual(cm.kept(min(k[0].doubleValue, k[1].doubleValue), max(k[0].doubleValue, k[1].doubleValue)),
                               k[2].doubleValue, accuracy: 2e-6, "kept case \(n)")
            }
            for p in c["pieces"] as! [[Any]] {
                let s = (p[0] as! NSNumber).doubleValue, e = (p[1] as! NSNumber).doubleValue
                assertSpans(cm.pieces(s, e), spans(p[2]), "pieces case \(n)")
            }
            let cutAt = c["cutAt"] as! [Any]
            for (i, t) in probes.enumerated() {
                let r = CutRanges.cutAt(ranges, t)
                if cutAt[i] is NSNull { XCTAssertNil(r, "cutAt case \(n) t=\(t)") }
                else {
                    let w = cutAt[i] as! [NSNumber]
                    XCTAssertEqual(r?.start ?? -1, w[0].doubleValue, accuracy: 1e-9)
                    XCTAssertEqual(r?.end ?? -1, w[1].doubleValue, accuracy: 1e-9)
                }
            }
            for k in c["covers"] as! [[Any]] {
                let s = (k[0] as! NSNumber).doubleValue, e = (k[1] as! NSNumber).doubleValue
                XCTAssertEqual(CutRanges.covers(ranges, s, e), k[2] as! Bool, "covers case \(n)")
            }
            XCTAssertEqual(CutRanges.total(ranges), Fixture.d(c["total"]), accuracy: 1e-9)
            let add = c["add"] as! [String: Any]
            assertSpans(CutRanges.addCut(ranges, Fixture.d(add["a"]), Fixture.d(add["b"]), join: Fixture.d(add["join"])),
                        spans(add["result"]), "addCut case \(n)")
            let many = c["addMany"] as! [String: Any]
            let am = CutRanges.addCuts(ranges, (many["add"] as! [[NSNumber]]).map { TimeSpan(start: $0[0].doubleValue, end: $0[1].doubleValue) })
            assertSpans(am.ranges, spans(many["result"]), "addCuts case \(n)")
            XCTAssertEqual(am.added, Fixture.i(many["added"]), "added case \(n)")
            let un = c["uncut"] as! [String: Any]
            assertSpans(CutRanges.uncut(ranges, Fixture.d(un["a"]), Fixture.d(un["b"])), spans(un["result"]), "uncut case \(n)")
        }
    }

    // MARK: Time map

    func testTimeMapFromTheEdit() {
        var e = EditModel()
        XCTAssertEqual(TimeMap.make(edit: e, sourceDuration: 10), TimeMap.identity(sourceDuration: 10))
        CutOps.set(&e, [TimeSpan(start: 2, end: 3), TimeSpan(start: 3, end: 4), TimeSpan(start: 8, end: 12)])
        let m = TimeMap.make(edit: e, sourceDuration: 10)
        XCTAssertEqual(m.kept, [TimeRange(start: 0, end: 2), TimeRange(start: 4, end: 8)])
        XCTAssertEqual(m.outputDuration, 6, accuracy: 1e-9)
        // The map agrees with the web's CutMap away from the seams.
        let cm = CutMap(e.cutRanges)
        for out in [0.0, 0.5, 1.9, 2.1, 3.0, 5.5] {
            XCTAssertEqual(m.sourceTime(forOutput: out), cm.src(out, duration: 10, step: 1.0 / 30), accuracy: 1e-9, "out \(out)")
        }
        for src in [0.0, 1.0, 4.5, 7.9] {
            XCTAssertEqual(m.outputTime(forSource: src) ?? -1, cm.out(src), accuracy: 1e-9, "src \(src)")
        }
        XCTAssertNil(m.outputTime(forSource: 3.0))
        // A seam: the output time of the first frame after the cut is the next piece's first moment, even a hair under.
        XCTAssertEqual(m.sourceTime(forOutput: 2.0), 4.0, accuracy: 1e-9)
        XCTAssertEqual(m.sourceTime(forOutput: 2.0 - 1e-9), 4.0, accuracy: 1e-6)
        // Everything cut: ignored (the map never becomes empty).
        CutOps.set(&e, [TimeSpan(start: -1, end: 11)])
        XCTAssertEqual(TimeMap.make(edit: e, sourceDuration: 10), TimeMap.identity(sourceDuration: 10))
    }

    func testCutEditRoundTripAndOldJSON() throws {
        var m = EditModel()
        CutOps.set(&m, [TimeSpan(start: 1, end: 2.5)])
        m.cut?.steady = 2
        let data = try JSONEncoder().encode(m)
        let back = try JSONDecoder().decode(EditModel.self, from: data)
        XCTAssertEqual(back, m)
        XCTAssertEqual(back.cutRanges, [TimeSpan(start: 1, end: 2.5)])
        XCTAssertEqual(back.steadyLevel, 2)
        // A project without the keys (an old one) loads with the defaults.
        let old = try JSONDecoder().decode(EditModel.self, from: Data("{\"faces\":{}}".utf8))
        XCTAssertNil(old.cut)
        let empty = try JSONDecoder().decode(CutEdit.self, from: Data("{}".utf8))
        XCTAssertEqual(empty, CutEdit())
        // An out-of-range strength is clamped.
        let wild = try JSONDecoder().decode(CutEdit.self, from: Data("{\"steady\":9}".utf8))
        XCTAssertEqual(wild.steady, 3)
    }

    // MARK: Operations

    func testSnapToFrames() {
        let times = [0.0, 0.1, 0.2, 0.3, 0.4, 0.5]
        XCTAssertEqual(CutSnap.ceilFrame(0.11, times: times), 0.2, accuracy: 1e-12)
        XCTAssertEqual(CutSnap.ceilFrame(0.2, times: times), 0.2, accuracy: 1e-12)
        XCTAssertEqual(CutSnap.ceilFrame(0.9, times: times), 0.9, accuracy: 1e-12)
        XCTAssertEqual(CutSnap.ceilGrid(0.31, fps: 10), 0.4, accuracy: 1e-9)
        XCTAssertEqual(CutSnap.ceilGrid(0.3, fps: 10), 0.3, accuracy: 1e-9)
        let s = CutSnap.snap(TimeSpan(start: 0.11, end: 0.29), times: times, fps: nil)
        XCTAssertEqual(s?.start ?? -1, 0.2, accuracy: 1e-12)
        XCTAssertEqual(s?.end ?? -1, 0.3, accuracy: 1e-12)
        // Nothing left between two frames.
        XCTAssertNil(CutSnap.snap(TimeSpan(start: 0.11, end: 0.19), times: times, fps: nil))
    }

    func testBridgeAddRestoreAndIsCut() {
        CutOps.installBridge()
        var e = EditModel()
        FeatureBridge.addCut(&e, TimeSpan(start: 1, end: 2))
        // Within the join (160 ms) of the first: one cut.
        FeatureBridge.addCut(&e, TimeSpan(start: 2.1, end: 3))
        XCTAssertEqual(e.cutRanges, [TimeSpan(start: 1, end: 3)])
        XCTAssertTrue(FeatureBridge.isCut(e, 1.5))
        XCTAssertFalse(FeatureBridge.isCut(e, 3.0))
        XCTAssertFalse(FeatureBridge.isCut(e, 0.5))
        FeatureBridge.restoreCut(&e, TimeSpan(start: 1.8, end: 2.2))
        XCTAssertEqual(e.cutRanges, [TimeSpan(start: 1, end: 1.8), TimeSpan(start: 2.2, end: 3)])
        // The whole video cannot be cut by the panel's operations.
        var all = EditModel()
        XCTAssertFalse(CutOps.add(&all, TimeSpan(start: 0, end: 10), duration: 10))
        XCTAssertTrue(all.cutRanges.isEmpty)
        XCTAssertTrue(CutOps.add(&all, TimeSpan(start: 0, end: 5), duration: 10))
        XCTAssertEqual(CutOps.addMany(&all, [TimeSpan(start: 5, end: 9.9)], fps: nil, duration: 10), 0)
    }

    // MARK: Silences and filler words

    func testEnvelopeAndSilencesAgainstTheWeb() throws {
        let root = try TestResources.json("cut_silence") as! [String: Any]
        let rate = Fixture.d(root["rate"])
        let x = Fixture.floats(root["samples"])
        let db = CutSilence.envelope(x, rate: rate)
        let expectedDb = Fixture.floats(root["db"])
        XCTAssertEqual(db.count, expectedDb.count)
        for (a, b) in zip(db, expectedDb) { XCTAssertEqual(a, b, accuracy: 1e-4) }
        let cases = root["cases"] as! [[String: Any]]
        XCTAssertFalse(cases.isEmpty)
        for c in cases {
            let words = (c["words"] as! [[NSNumber]]).map { TimeSpan(start: $0[0].doubleValue, end: $0[1].doubleValue) }
            let minPause = Fixture.d(c["minPause"])
            assertSpans(CutSilence.find(db: db, minPause: minPause, words: words), spans(c["ranges"]),
                        "minPause \(minPause) words \(words.count)", tol: 1e-9)
        }
    }

    func testFillerWordsAgainstTheWeb() throws {
        let root = try TestResources.json("cut_silence") as! [String: Any]
        for pair in root["fillers"] as! [[Any]] {
            let w = pair[0] as! String
            XCTAssertEqual(CutSilence.isFiller(w), pair[1] as! Bool, "filler \(w)")
        }
        let words = [SpokenWord(text: "שלום", start: 0, end: 0.4), SpokenWord(text: "אממ", start: 0.5, end: 0.5),
                     SpokenWord(text: "um", start: 1.0, end: 1.3)]
        let f = CutSilence.fillerSpans(words)
        XCTAssertEqual(f.count, 2)
        // A word with no length gets 80 ms.
        XCTAssertEqual(f[0].end - f[0].start, 0.08, accuracy: 1e-12)
        XCTAssertEqual(f[1].start, 1.0, accuracy: 1e-12)
    }
}
