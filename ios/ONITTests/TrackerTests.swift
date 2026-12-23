import XCTest
@testable import ONIT

final class TrackerTests: XCTestCase {
    private struct ExpectedTrack: Decodable {
        var id: Int
        var first: Int
        var count: Int
        var best: Int
        var boxes: [Float]
    }

    private struct Expected: Decodable {
        var n: Int
        var fps: Double
        var aspect: Double
        var tracks: [ExpectedTrack]
    }

    func testTrackerMatchesTheWeb() throws {
        guard let input = try TestResources.json("tracker_input") as? [String: Any] else { return XCTFail("bad input") }
        let n = input["n"] as! Int
        let fps = (input["fps"] as! NSNumber).doubleValue
        let aspect = (input["aspect"] as! NSNumber).doubleValue
        let cuts = (input["cuts"] as! [NSNumber]).map { $0.intValue }
        var dets: [Int: [Det]] = [:]
        for (k, v) in input["dets"] as! [String: Any] {
            dets[Int(k)!] = (v as! [[NSNumber]]).map { Det($0.map { $0.doubleValue }) }
        }
        let expected = try JSONDecoder().decode(Expected.self, from: try TestResources.data("tracker_expected", "json"))
        XCTAssertEqual(expected.n, n)

        let tracks = Tracker.track(n: n, dets: dets, cuts: cuts, fps: fps, aspect: aspect, sensitive: false)
        XCTAssertEqual(tracks.count, expected.tracks.count, "number of tracks")
        for (t, e) in zip(tracks, expected.tracks) {
            XCTAssertEqual(t.id, e.id)
            XCTAssertEqual(t.first, e.first, "first of track \(e.id)")
            XCTAssertEqual(t.count, e.count, "count of track \(e.id)")
            XCTAssertEqual(t.best, e.best, "best of track \(e.id)")
            XCTAssertEqual(t.boxes.count, e.boxes.count)
            var worst: Float = 0
            for k in 0..<min(t.boxes.count, e.boxes.count) { worst = max(worst, abs(t.boxes[k] - e.boxes[k])) }
            XCTAssertLessThan(worst, 1e-3, "boxes of track \(e.id)")
            XCTAssertFalse(t.manual)
        }
    }

    func testEmptyInput() {
        XCTAssertTrue(Tracker.track(n: 0, dets: [:], cuts: [], fps: 30, aspect: 0.5625).isEmpty)
        XCTAssertTrue(Tracker.track(n: 100, dets: [:], cuts: [], fps: 30, aspect: 0.5625).isEmpty)
    }

    func testOneSteadyFaceIsOneTrackHeldAtBothEnds() {
        var dets: [Int: [Det]] = [:]
        for i in 10..<40 { dets[i] = [Det(cx: 0.5, cy: 0.5, w: 0.1, h: 0.15, score: 0.9, verify: 0)] }
        let tracks = Tracker.track(n: 100, dets: dets, cuts: [], fps: 30, aspect: 0.5625)
        XCTAssertEqual(tracks.count, 1)
        XCTAssertEqual(tracks[0].first, 10 - 8)     // held 0.25 s before
        XCTAssertEqual(tracks[0].last, 39 + 8)      // and after
    }
}

/// Holes in the blur, on the same vectors as the web's tests/holes.cjs and the app's HolesTest (shared/vectors/tracker/holes.json): a face
/// lost for a moment is bridged, never over a hard cut, out through the frame's edge or into another face.
final class TrackerHolesTests: XCTestCase {
    func testAFaceLostForAMomentIsBridged() throws {
        let data = try Data(contentsOf: SubsRepo.root.appendingPathComponent("shared/vectors/tracker/holes.json"))
        let json = try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        let cases = try XCTUnwrap(json["bridge"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(cases.count, 10)
        for c in cases {
            let name = c["name"] as! String
            var dets: [Int: [Det]] = [:]
            for f in c["faces"] as! [[String: Any]] {
                func v(_ k: String) -> Double { (f[k] as! NSNumber).doubleValue }
                for i in Int(v("from"))...Int(v("to")) {
                    let k = Double(i) - v("from")
                    dets[i, default: []].append(Det([v("cx") + v("dx") * k, v("cy") + v("dy") * k, v("w"), v("h"), v("score"), v("verify")]))
                }
            }
            let cuts = (c["cuts"] as! [NSNumber]).map { $0.intValue }
            let tracks = Tracker.track(n: (c["n"] as! NSNumber).intValue, dets: dets, cuts: cuts, fps: (c["fps"] as! NSNumber).doubleValue,
                                       aspect: (c["aspect"] as! NSNumber).doubleValue, sensitive: false)
            XCTAssertEqual(tracks.count, (c["tracks"] as! NSNumber).intValue, name)
            for cut in cuts {
                XCTAssertFalse(tracks.contains { $0.first < cut && $0.first + $0.count > cut }, "\(name): a blur crosses a cut")
            }
        }
    }
}
