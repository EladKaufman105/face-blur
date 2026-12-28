import XCTest
@testable import ONIT

final class SensitivityTests: XCTestCase {
    private func load() throws -> [String: Any] { return try TestResources.json("sensitivity_cases") as! [String: Any] }

    func testThresholdsMatchTheWeb() throws {
        let rows = try load()["thresholds"] as! [[String: Any]]
        XCTAssertEqual(rows.count, 21)
        for r in rows {
            let pct = Fixture.i(r["pct"])
            let v = Sensitivity.thresholdValues(Sensitivity.fraction(pct))
            for (k, name) in ["cut", "birth", "strong", "verified", "shortVerified"].enumerated() {
                XCTAssertEqual(v[k], Fixture.d(r[name]), accuracy: 1e-12, "\(name) at \(pct) %")
            }
            // The tracker's Float thresholds compare scores the way the web's Double ones do: never above them.
            if pct == 0 { continue }
            let t = Sensitivity.thresholds(pct)
            for (got, name) in [(t.cut, "cut"), (t.birth, "birth"), (t.strong, "strong"), (t.verified, "verified"), (t.shortVerified, "shortVerified")] {
                let want = Fixture.d(r[name])
                XCTAssertGreaterThanOrEqual(Double(got), want, "\(name) at \(pct) %")
                XCTAssertLessThan(Double(got) - want, 1e-6, "\(name) at \(pct) %")
                // The smallest Float at or above: the one below is under it.
                XCTAssertLessThan(Double(got.nextDown), want, "\(name) at \(pct) %")
            }
        }
        // At 0 exactly the defaults.
        XCTAssertEqual(Sensitivity.thresholds(0), DetectThresholds.standard)
        // Never above a default (the privacy floor), never below the most.
        for r in rows {
            let t = Sensitivity.thresholds(Fixture.i(r["pct"]))
            XCTAssertLessThanOrEqual(t.cut, DetectThresholds.standard.cut)
            XCTAssertGreaterThanOrEqual(t.cut, DetectConst.MOST_CUT)
        }
    }

    func testQuantizeSelfieAndLevelsMatchTheWeb() throws {
        let root = try load()
        for r in root["quantize"] as! [[String: Any]] {
            XCTAssertEqual(Sensitivity.quantize(Fixture.i(r["pct"])), Fixture.i(r["v"]), "quantize \(r["pct"]!)")
        }
        for r in root["selfie"] as! [[String: Any]] {
            XCTAssertEqual(Sensitivity.selfieThreshold(fraction: Sensitivity.fraction(Fixture.i(r["pct"]))), Fixture.d(r["v"]), accuracy: 1e-12)
        }
        for r in root["levels"] as! [[String: Any]] {
            let got = Sensitivity.levels(Fixture.i(r["pct"]))
            let want = Fixture.doubles(r["v"])
            XCTAssertEqual(got.count, want.count)
            for (a, b) in zip(got, want) { XCTAssertEqual(a, b, accuracy: 1e-15) }
        }
        XCTAssertEqual(DetectOptions(mode: .extended, sensitivity: 47).quantized, 45)
    }

    func testExtrasMatchTheWeb() throws {
        for (n, c) in (try load()["extras"] as! [[String: Any]]).enumerated() {
            let got = Sensitivity.extras(kept: Fixture.dets(c["kept"]), pool: Fixture.dets(c["pool"]), cut: Fixture.d(c["cut"]))
            Fixture.assertSame(got, Fixture.dets(c["out"]), "extras case \(n)")
        }
    }

    func testCombineAndWidenMatchTheWeb() throws {
        for (n, c) in (try load()["tracks"] as! [[String: Any]]).enumerated() {
            let base = Fixture.tracks(c["base"]), more = Fixture.tracks(c["more"])
            Fixture.assertSame(Sensitivity.combineTracks(base, more), Fixture.tracks(c["combined"]), "combine case \(n)")
            let widened = Sensitivity.widen(base, Fixture.i(c["pct"])) { level in level < 0.5 ? Array(more.prefix(1)) : more }
            Fixture.assertSame(widened, Fixture.tracks(c["widened"]), "widen case \(n)")
        }
    }

    func testCombineNeverChangesATrackThatIsThere() {
        let t = Track(id: 0, first: 5, boxes: [0.5, 0.5, 0.1, 0.1, 0.5, 0.5, 0.1, 0.1, 0.5, 0.5, 0.1, 0.1], best: 5)
        let m = Track(id: 0, first: 3, boxes: [Float](repeating: 0.5, count: 4) + [0.5, 0.5, 0.1, 0.1] + t.boxes + [0.5, 0.5, 0.1, 0.1], best: 3)
        let c = Sensitivity.combineTracks([t], [m])
        XCTAssertEqual(c.count, 1)
        XCTAssertLessThanOrEqual(c[0].first, t.first)
        XCTAssertGreaterThanOrEqual(c[0].last, t.last)
        for f in t.first...t.last {
            let a = t.box(at: f)!, b = c[0].box(at: f)!
            XCTAssertEqual(a.cx, b.cx); XCTAssertEqual(a.w, b.w)
        }
    }

    func testFinalTracksMatchTheWeb() throws {
        let root = try TestResources.json("final_tracks") as! [String: Any]
        let n = Fixture.i(root["n"]), fps = Fixture.d(root["fps"]), aspect = Fixture.d(root["aspect"])
        let cuts = (root["cuts"] as! [NSNumber]).map { $0.intValue }
        let soft = (root["soft"] as! [NSNumber]).map { $0.intValue }
        let dets = Fixture.detMap(root["dets"]), extra = Fixture.detMap(root["extra"])
        let cases = root["cases"] as! [[String: Any]]
        XCTAssertEqual(cases.count, 7)
        for c in cases {
            let sensitive = c["sensitive"] as! Bool, selfie = c["selfie"] as! Bool, sens = Fixture.i(c["sensitivity"])
            let name = "sensitive \(sensitive) sensitivity \(sens) selfie \(selfie)"
            let got = FinalTracks.make(n: n, dets: dets, extra: extra, cuts: cuts, fps: fps, aspect: aspect, sensitive: sensitive, sensitivity: sens, selfie: selfie, softCuts: soft)
            let want = c["tracks"] as! [[String: Any]]
            XCTAssertEqual(got.count, want.count, name)
            for (t, e) in zip(got, want) {
                XCTAssertEqual(t.first, Fixture.i(e["first"]), "\(name): first of \(e["id"]!)")
                XCTAssertEqual(t.count, Fixture.i(e["count"]), "\(name): count of \(e["id"]!)")
                XCTAssertEqual(t.best, Fixture.i(e["best"]), "\(name): best of \(e["id"]!)")
                let boxes = Fixture.floats(e["boxes"])
                var worst: Float = 0
                for k in 0..<min(t.boxes.count, boxes.count) { worst = max(worst, abs(t.boxes[k] - boxes[k])) }
                XCTAssertLessThan(worst, 1e-3, "\(name): boxes of \(e["id"]!)")
                let runs = e["guess"] as! [[String: Any]]
                XCTAssertEqual((t.guess ?? []).map { $0.first }, runs.map { Fixture.i($0["first"]) }, "\(name): guesses of \(e["id"]!)")
                for (g, r) in zip(t.guess ?? [], runs) {
                    let gb = Fixture.floats(r["boxes"])
                    XCTAssertEqual(g.boxes.count, gb.count, "\(name): guess length of \(e["id"]!)")
                    for k in 0..<min(g.boxes.count, gb.count) { XCTAssertEqual(g.boxes[k], gb[k], accuracy: 1e-3, "\(name): guess of \(e["id"]!)") }
                }
            }
        }
    }

    func testTrackFpsMatchesTheWeb() throws {
        for c in try TestResources.json("fps_cases") as! [[String: Any]] {
            XCTAssertEqual(FinalTracks.trackFps(Fixture.doubles(c["times"]), nominal: Fixture.d(c["nominal"])), Fixture.d(c["v"]), accuracy: 1e-9)
        }
    }

    func testFlags() {
        var a = Analysis(times: [0], width: 10, height: 10, fps: 30, tracks: [])
        XCTAssertFalse(a.needsFaceCheck)
        a.mode = "fast"; XCTAssertTrue(a.needsFaceCheck); XCTAssertTrue(a.ranFast)
        a.mode = "selfie"; XCTAssertTrue(a.needsFaceCheck); XCTAssertTrue(a.ranSelfie)
        a.mode = "extended"; XCTAssertFalse(a.needsFaceCheck); XCTAssertTrue(a.ranExtended)
        a.mode = "normal"; a.reduced = true; XCTAssertTrue(a.needsFaceCheck)
        // A blurred face with weak detections is no reason to check (suspected holes are told apart).
        a.reduced = nil; a.lowConfidence = 2; XCTAssertFalse(a.needsFaceCheck)
        XCTAssertEqual(DetectMode.allCases.map { $0.rawValue }, ["normal", "extended", "fast", "selfie"])
    }

    func testAnalysisDecodesAnOlderFileAndKeepsTheNewFields() throws {
        let old = #"{"times":[0,0.1],"width":10,"height":10,"fps":10,"tracks":[],"cuts":[],"lowConfidence":0,"mode":"normal"}"#
        let a = try JSONDecoder().decode(Analysis.self, from: Data(old.utf8))
        XCTAssertEqual(a.sensitivityPercent, 0)
        XCTAssertNil(a.reduced)
        var b = a
        b.mode = "fast"; b.sensitivity = 35; b.reduced = true
        let round = try JSONDecoder().decode(Analysis.self, from: JSONEncoder().encode(b))
        XCTAssertEqual(round, b)
        XCTAssertEqual(round.sensitivityPercent, 35)
    }
}
