import XCTest
@testable import ONIT

final class TilesTests: XCTestCase {
    private func load() throws -> [String: Any] { return try TestResources.json("tiles_cases") as! [String: Any] }

    func testPlanMatchesTheWeb() throws {
        for c in try load()["plans"] as! [[String: Any]] {
            let w = Fixture.i(c["w"]), h = Fixture.i(c["h"]), fine = Fixture.i(c["fine"])
            let want = (c["tiles"] as! [[String: Any]]).map { Tiles.Tile(x: Fixture.i($0["x"]), y: Fixture.i($0["y"]), w: Fixture.i($0["w"]), h: Fixture.i($0["h"])) }
            XCTAssertEqual(Tiles.plan(w, h, fine: fine), want, "\(w)x\(h) fine \(fine)")
        }
    }

    func testPlanCoversTheFrame() {
        // Random sizes: every pixel of the frame is in a tile, and no tile is bigger than the tile side.
        var seed: UInt64 = 12345
        func next(_ n: Int) -> Int { seed = seed &* 6364136223846793005 &+ 1442695040888963407; return Int((seed >> 33) % UInt64(n)) }
        for _ in 0..<100 {
            let w = 1000 + next(900), h = 500 + next(1400)
            let plan = Tiles.plan(w, h, fine: 960)
            if max(w, h) <= 1008 { XCTAssertTrue(plan.isEmpty); continue }
            XCTAssertFalse(plan.isEmpty)
            XCTAssertEqual(plan.map { $0.x + min($0.w, w - $0.x) }.max(), w)
            XCTAssertEqual(plan.map { $0.y + min($0.h, h - $0.y) }.max(), h)
            for t in plan { XCTAssertLessThanOrEqual(max(t.w, t.h), Tiles.side); XCTAssertEqual(t.w % 32, 0); XCTAssertEqual(t.h % 32, 0) }
        }
    }

    func testFlatMatchesTheWeb() throws {
        for c in try load()["flat"] as! [[String: Any]] {
            XCTAssertEqual(Tiles.isFlat(lo: Fixture.d(c["lo"]), hi: Fixture.d(c["hi"])), c["v"] as! Bool)
        }
    }

    func testTileDetsMatchTheWeb() throws {
        for (n, c) in (try load()["tileDets"] as! [[String: Any]]).enumerated() {
            let t = c["tile"] as! [String: Any], r = c["real"] as! [String: Any]
            let tile = Tiles.Tile(x: Fixture.i(t["x"]), y: Fixture.i(t["y"]), w: Fixture.i(t["w"]), h: Fixture.i(t["h"]))
            let got = Tiles.tileDets(Fixture.dets(c["dets"]), tile, real: (Fixture.i(r["w"]), Fixture.i(r["h"])), fw: Fixture.i(c["fw"]), fh: Fixture.i(c["fh"]))
            Fixture.assertSame(got, Fixture.dets(c["out"]), "tileDets case \(n)")
        }
    }

    func testTileExtrasMatchTheWeb() throws {
        for (n, c) in (try load()["tileExtras"] as! [[String: Any]]).enumerated() {
            let got = Tiles.extras(kept: Fixture.dets(c["kept"]), seen: Fixture.dets(c["seen"]), found: Fixture.dets(c["found"]), cut: Fixture.d(c["cut"]), same: 0.3)
            Fixture.assertSame(got, Fixture.dets(c["out"]), "tileExtras case \(n)")
        }
        XCTAssertEqual(Tiles.side, 640); XCTAssertEqual(Tiles.maxChecks, 36); XCTAssertEqual(Tiles.decodeSide, 1920)
    }
}

final class HybridTests: XCTestCase {
    private func load() throws -> [String: Any] { return try TestResources.json("hybrid_cases") as! [String: Any] }

    func testStridesMatchTheWeb() throws {
        for c in try load()["stride"] as! [[String: Any]] {
            let fps = Fixture.d(c["fps"])
            XCTAssertEqual(Hybrid.baseStride(fps), Fixture.i(c["base"]), "baseStride \(fps)")
            XCTAssertEqual(Hybrid.baseStride(fps, rate: 2.5), Fixture.i(c["baseFused"]), "baseStride fused \(fps)")
            XCTAssertEqual(Hybrid.strideFor(fps, rate: 15), Fixture.i(c["for15"]), "strideFor 15 \(fps)")
            XCTAssertEqual(Hybrid.strideFor(fps, rate: 5), Fixture.i(c["for5"]), "strideFor 5 \(fps)")
            XCTAssertEqual(Hybrid.strideRate(fps, Hybrid.baseStride(fps)), Fixture.d(c["rate"]), accuracy: 1e-12)
            let reduced = (c["reduced"] as! [Bool])
            for (k, s) in [1, 2, 3, 4, 8].enumerated() { XCTAssertEqual(Hybrid.streamReduced(fps, s), reduced[k], "reduced \(fps) \(s)") }
        }
    }

    func testFusedRateAndStreamFramesMatchTheWeb() throws {
        for c in try load()["fused"] as! [[String: Any]] {
            let fps = Fixture.d(c["fps"])
            XCTAssertEqual(Hybrid.fusedRate(streamAlive: true, streamRealRate: Hybrid.strideRate(fps, Hybrid.baseStride(fps)), fps: fps), Fixture.d(c["alive"]), "alive \(fps)")
            XCTAssertEqual(Hybrid.fusedRate(streamAlive: false, streamRealRate: 99, fps: fps), Fixture.d(c["dead"]), "dead \(fps)")
            XCTAssertEqual(Hybrid.fusedRate(streamAlive: true, streamRealRate: 3, fps: fps), Fixture.d(c["slow"]), "slow \(fps)")
        }
        for c in try load()["frames"] as! [[String: Any]] {
            let stride = Fixture.i(c["stride"])
            let want = c["v"] as! [[Bool]]
            for i in 0..<want.count {
                XCTAssertEqual(Hybrid.streamFrame(i, stride: stride, fused: false), want[i][0], "stride \(stride) frame \(i)")
                XCTAssertEqual(Hybrid.streamFrame(i, stride: stride, fused: true), want[i][1])
            }
        }
    }

    func testScoresAndMergeMatchTheWeb() throws {
        for c in try load()["score"] as! [[String: Any]] {
            XCTAssertEqual(Hybrid.score(Fixture.d(c["s"])), Fixture.d(c["v"]), accuracy: 1e-12)
        }
        XCTAssertEqual(Hybrid.score(0.3), 0.4, accuracy: 1e-9)
        for (n, c) in (try load()["merge"] as! [[String: Any]]).enumerated() {
            let mapped = Hybrid.streamDets(Fixture.dets(c["yn"]))
            Fixture.assertSame(mapped, Fixture.dets(c["mapped"]), "streamDets case \(n)", tol: 1e-6)
            // The stream's scores are never below the web's Double scores (so never fewer faces).
            for (m, w) in zip(mapped, Fixture.dets(c["mapped"])) { XCTAssertGreaterThanOrEqual(Double(m.score), Double(w.score) - 1e-7) }
            let got = Hybrid.mergeStreams(Fixture.dets(c["fused"]), mapped)
            Fixture.assertSame(got, Fixture.dets(c["out"]), "mergeStreams case \(n)", tol: 1e-5)
        }
    }

    func testFrameRateMeterAndFollow() {
        var m = FrameRateMeter(nominal: 30)
        XCTAssertEqual(m.fps, 30)
        for i in 0..<20 { m.add(Double(i) / 29.9) }
        XCTAssertEqual(m.fps, 30)            // within 3 % of the nominal rate: the nominal one
        var slow = FrameRateMeter(nominal: 30)
        for i in 0..<20 { slow.add(Double(i) / 15) }
        XCTAssertEqual(slow.fps, 15, accuracy: 1e-9)
        let f = FrameRateMeter.follow(fps: 25, maxRate: 30, rate: 30)
        XCTAssertEqual(f.maxRate, 25); XCTAssertEqual(f.rate, 25); XCTAssertTrue(f.all)
        let g = FrameRateMeter.follow(fps: 30, maxRate: 30, rate: 10)
        XCTAssertEqual(g.rate, 10); XCTAssertFalse(g.all)
    }
}
