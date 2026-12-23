import XCTest
@testable import ONIT

final class BlazeFaceTests: XCTestCase {
    private func cands(_ any: Any?) -> [BlazeFace.Cand] {
        return (any as! [[String: Any]]).map { BlazeFace.Cand(score: Fixture.d($0["score"]), x0: Fixture.d($0["x0"]), y0: Fixture.d($0["y0"]), x1: Fixture.d($0["x1"]), y1: Fixture.d($0["y1"])) }
    }

    private func assertSame(_ a: [BlazeFace.Cand], _ b: [BlazeFace.Cand], _ what: String) {
        XCTAssertEqual(a.count, b.count, what)
        for (x, y) in zip(a, b) {
            XCTAssertEqual(x.score, y.score, accuracy: 1e-12, what)
            XCTAssertEqual(x.x0, y.x0, accuracy: 1e-12, what); XCTAssertEqual(x.y0, y.y0, accuracy: 1e-12, what)
            XCTAssertEqual(x.x1, y.x1, accuracy: 1e-12, what); XCTAssertEqual(x.y1, y.y1, accuracy: 1e-12, what)
        }
    }

    func testAnchorsAndSigmoidMatchTheWeb() throws {
        let root = try TestResources.json("blaze_case") as! [String: Any]
        XCTAssertEqual(BlazeFace.anchors.count, 2304 * 2)
        let idx = (root["anchorIdx"] as! [NSNumber]).map { $0.intValue }
        for (k, p) in (root["anchorSample"] as! [[NSNumber]]).enumerated() {
            XCTAssertEqual(BlazeFace.anchors[2 * idx[k]], p[0].floatValue)
            XCTAssertEqual(BlazeFace.anchors[2 * idx[k] + 1], p[1].floatValue)
        }
        for p in root["sigmoid"] as! [[NSNumber]] { XCTAssertEqual(BlazeFace.sigmoid(p[0].doubleValue), p[1].doubleValue, accuracy: 1e-15) }
    }

    func testDecodeNmsAndFacesMatchTheWeb() throws {
        let root = try TestResources.json("blaze_case") as! [String: Any]
        for (n, c) in (root["cases"] as! [[String: Any]]).enumerated() {
            let w = Fixture.i(c["w"]), h = Fixture.i(c["h"])
            let reg = Fixture.floats(c["reg"]), logit = Fixture.floats(c["logit"])
            let dec = BlazeFace.decode(regressors: reg, logits: logit, threshold: 0.5)
            assertSame(dec, cands(c["decode"]), "decode case \(n)")
            XCTAssertFalse(dec.isEmpty, "case \(n) has faces")
            assertSame(BlazeFace.weightedNms(BlazeFace.decode(regressors: reg, logits: logit, threshold: 0.3)), cands(c["nms"]), "nms case \(n)")
            let lb = BlazeFace.letterbox(w, h), want = c["lb"] as! [String: Any]
            XCTAssertEqual(lb.scale, Fixture.d(want["scale"]), accuracy: 1e-15)
            XCTAssertEqual(lb.padX, Fixture.d(want["padX"]), accuracy: 1e-15)
            XCTAssertEqual(lb.padY, Fixture.d(want["padY"]), accuracy: 1e-15)
            let plain = BlazeFace.faces(regressors: reg, logits: logit, w: w, h: h, withExtras: false)
            Fixture.assertSame(plain.faces, Fixture.dets(c["faces"]), "faces case \(n)", tol: 1e-6)
            XCTAssertTrue(plain.extras.isEmpty)
            let more = BlazeFace.faces(regressors: reg, logits: logit, w: w, h: h, withExtras: true)
            Fixture.assertSame(more.faces, Fixture.dets(c["extraFaces"]), "faces (with extras) case \(n)", tol: 1e-6)
            Fixture.assertSame(more.extras, Fixture.dets(c["extras"]), "extras case \(n)", tol: 1e-6)
            // Scores are rounded up to Float: never below the web's Double score.
            for (g, e) in zip(plain.faces, Fixture.dets(c["faces"])) { XCTAssertGreaterThanOrEqual(Double(g.score), Double(e.score) - 1e-7) }
        }
    }
}

final class FlowTests: XCTestCase {
    private func load() throws -> [String: Any] { return try TestResources.json("flow_case") as! [String: Any] }

    /// The fixture's RGBA pixels as the engine's BGRA, then gray.
    private func gray(_ root: [String: Any], _ key: String) -> GrayImage {
        let w = Fixture.i(root["w"]), h = Fixture.i(root["h"])
        var px = (root[key] as! [NSNumber]).map { UInt8($0.intValue) }
        for i in 0..<(w * h) { px.swapAt(i * 4, i * 4 + 2) }
        return px.withUnsafeBufferPointer { Flow.toGray(bgra: $0.baseAddress!, w: w, h: h) }
    }

    private func assertClose(_ a: [Float], _ b: [Float], _ tol: Float, _ what: String) {
        XCTAssertEqual(a.count, b.count, what)
        var worst: Float = 0
        for k in 0..<min(a.count, b.count) { worst = max(worst, abs(a[k] - b[k])) }
        XCTAssertLessThanOrEqual(worst, tol, what)
    }

    func testGrayPyramidAndMedianMatchTheWeb() throws {
        let root = try load()
        let a = gray(root, "a")
        assertClose(a.d, Fixture.floats(root["grayA"]), 1e-4, "toGray")
        let pyr = Flow.pyramid(a)
        XCTAssertEqual(pyr.count, Fixture.i(root["levels"]))
        assertClose(pyr[1].d, Fixture.floats(root["pyrA1"]), 1e-4, "pyramid 1")
        assertClose(pyr[2].d, Fixture.floats(root["pyrA2"]), 1e-4, "pyramid 2")
        for m in root["median"] as! [[Any]] { XCTAssertEqual(Flow.median(Fixture.doubles(m[0])), Fixture.d(m[1])) }
    }

    func testLucasKanadeMatchesTheWeb() throws {
        let root = try load()
        let pa = Flow.pyramid(gray(root, "a")), pb = Flow.pyramid(gray(root, "b"))
        let pts = Fixture.floats(root["pts"])
        let lk = Flow.lk(pa, pb, pts)
        let wantLk = root["lk"] as! [String: Any]
        assertClose(lk.out, Fixture.floats(wantLk["out"]), 2e-3, "lk")
        XCTAssertEqual(lk.ok.map { $0 ? 1 : 0 }, (wantLk["ok"] as! [NSNumber]).map { $0.intValue })
        let ck = Flow.lkChecked(pa, pb, pts)
        let wantCk = root["lkChecked"] as! [String: Any]
        assertClose(ck.out, Fixture.floats(wantCk["out"]), 2e-3, "lkChecked")
        XCTAssertEqual(ck.ok.map { $0 ? 1 : 0 }, (wantCk["ok"] as! [NSNumber]).map { $0.intValue })
        XCTAssertGreaterThanOrEqual(ck.ok.filter { $0 }.count, 4, "the fixture must follow some points")
    }

    func testFollowerStepAndSmoothMatchTheWeb() throws {
        let root = try load()
        let pa = Flow.pyramid(gray(root, "a")), pb = Flow.pyramid(gray(root, "b"))
        var followed = 0
        for s in root["steps"] as! [[String: Any]] {
            let got = BlurFollower.flowStep(pa, pb, cx: Fixture.d(s["cx"]), cy: Fixture.d(s["cy"]), bw: Fixture.d(s["bw"]), bh: Fixture.d(s["bh"]))
            if s["out"] is NSNull || s["out"] == nil {
                XCTAssertNil(got, "lost in the web")
            } else {
                let want = Fixture.doubles(s["out"])
                let g = try XCTUnwrap(got)
                XCTAssertEqual(g.dx, want[0], accuracy: 2e-3); XCTAssertEqual(g.dy, want[1], accuracy: 2e-3); XCTAssertEqual(g.scale, want[2], accuracy: 2e-3)
                followed += 1
            }
        }
        XCTAssertGreaterThan(followed, 0)
        let sm = root["smooth"] as! [String: Any]
        let keys = (sm["keys"] as! [NSNumber]).map { $0.intValue }
        let vals = (sm["vals"] as! [[NSNumber]]).map { $0.map { $0.doubleValue } }
        assertClose(BlurFollower.smooth(keys: keys, vals: vals, fps: Fixture.d(sm["fps"])), Fixture.floats(sm["out"]), 1e-5, "smoothBoxes")
    }

    func testAPointFollowsAShift() throws {
        let root = try load()
        let pa = Flow.pyramid(gray(root, "a")), pb = Flow.pyramid(gray(root, "b"))
        // The second frame is the first shifted by (2.3, -1.4) and scaled 1.03: a box in the middle moves about that way.
        let r = BlurFollower.flowStep(pa, pb, cx: 48, cy: 36, bw: 30, bh: 36)
        let s = try XCTUnwrap(r)
        XCTAssertEqual(s.dx, 2.3, accuracy: 0.8)
        XCTAssertEqual(s.dy, -1.4, accuracy: 0.8)
    }
}
