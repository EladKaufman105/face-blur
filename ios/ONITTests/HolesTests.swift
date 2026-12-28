import XCTest
@testable import ONIT

/// The suspected holes (Core/Holes.swift) on the same vectors, and the same way, as the web's tests/holes.cjs and the app's
/// HolesTest (shared/vectors/tracker/holes.json).
final class HolesTests: XCTestCase {
    private func vectors() throws -> [String: Any] {
        let data = try Data(contentsOf: SubsRepo.root.appendingPathComponent("shared/vectors/tracker/holes.json"))
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private func num(_ v: Any?) -> Double { return (v as! NSNumber).doubleValue }
    private func int(_ v: Any?) -> Int { return (v as! NSNumber).intValue }
    private func ints(_ v: Any?) -> [Int] { return (v as! [NSNumber]).map { $0.intValue } }

    /// A run of `count` boxes going from one box to another.
    private func run(_ t: [String: Any]) -> BoxRun {
        let count = int(t["count"])
        let from = (t["from"] as! [NSNumber]).map { $0.doubleValue }, to = (t["to"] as! [NSNumber]).map { $0.doubleValue }
        var boxes: [Float] = []
        for k in 0..<count {
            for j in 0..<4 { boxes.append(Float(from[j] + (to[j] - from[j]) * Double(k) / Double(max(1, count - 1)))) }
        }
        return BoxRun(first: int(t["first"]), boxes: boxes)
    }

    /// A blur standing still on one box.
    private func still(_ t: [String: Any], id: Int) -> Track {
        let box = (t["box"] as! [NSNumber]).map { $0.floatValue }
        let boxes = (0..<int(t["count"])).flatMap { _ in box }
        var r = Track(id: id, first: int(t["first"]), boxes: boxes, best: int(t["first"]))
        r.manual = (t["manual"] as? Bool) ?? false
        return r
    }

    private func still(_ list: Any?) -> [Track] {
        return (list as! [[String: Any]]).enumerated().map { still($1, id: $0) }
    }

    func testTheSharedCases() throws {
        let cases = try XCTUnwrap(try vectors()["holes"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(cases.count, 15)
        for c in cases {
            let tracks = (c["tracks"] as! [[String: Any]]).enumerated().map { id, t -> Track in
                let own = run(t)
                var r = Track(id: id, first: own.first, boxes: own.boxes, best: own.first)
                r.manual = (t["manual"] as? Bool) ?? false
                r.guess = (t["guess"] as? [[String: Any]])?.map { run($0) }
                return r
            }
            let fps = num(c["fps"])
            let holes = Holes.find(tracks, cuts: ints(c["cuts"]), fps: fps, aspect: num(c["aspect"]))
            XCTAssertEqual(Holes.places(holes, fps: fps).map { $0.frame }, ints(c["expect"]), c["name"] as! String)
        }
    }

    /// The places gone to, as the editor keeps them.
    private final class Visit {
        var tracks: [Track]
        var seen: [[Int]] = []
        var at = -1
        let fps: Double, aspect: Double

        init(_ tracks: [Track], fps: Double, aspect: Double) {
            self.tracks = tracks
            self.fps = fps
            self.aspect = aspect
        }

        var all: [Hole] { return Holes.find(tracks, cuts: [], fps: fps, aspect: aspect) }
        func said(_ s: [[Int]]? = nil) -> [Int] { return Holes.unseen(all, seen: s ?? seen, fps: fps).map { $0.frame } }
        func forget() { seen = Holes.stillThere(seen, all) }

        func tap() -> Int? {
            guard let to = Holes.nextPlace(Holes.unseen(all, seen: seen, fps: fps), after: at) else { return nil }
            at = to.frame
            seen.append(to.keys)
            return to.frame
        }
    }

    func testTheMiddlePlaceFixedBetweenTheTapsSkipsNone() {
        let fps = 30.0
        func hole(_ frame: Int, _ x: Double = 0.5) -> Hole {
            return Hole(frame: frame, x: x, y: 0.5, size: 0.1, key: frame * 4096 + Int(x * 63))
        }
        var now = [hole(60), hole(160), hole(260)]
        var seen: [[Int]] = []
        var at = -1
        func open() -> [Int] { return Holes.unseen(now, seen: seen, fps: fps).map { $0.frame } }
        func tap() -> Int {
            let to = Holes.nextPlace(Holes.unseen(now, seen: seen, fps: fps), after: at)!
            at = to.frame
            seen.append(to.keys)
            return to.frame
        }
        XCTAssertEqual(tap(), 60)
        now = [hole(160), hole(260)]
        seen = Holes.stillThere(seen, now)
        XCTAssertEqual(tap(), 160)
        now = [hole(260)]
        seen = Holes.stillThere(seen, now)
        XCTAssertEqual(tap(), 260)
        XCTAssertEqual(open(), [])
        // A place brought back is said again.
        now = [hole(60), hole(260)]
        XCTAssertEqual(open(), [60])
        // A hole beside one seen, within a second: its own.
        now = [hole(60, 0.2), hole(84, 0.8)]
        seen = [[now[0].key]]
        XCTAssertEqual(open(), [84])
        now = [now[1]]
        seen = Holes.stillThere(seen, now)
        XCTAssertEqual(open(), [84])
    }

    func testHolesOneAfterAnotherNeverChainIntoOnePlace() throws {
        let c = try XCTUnwrap(try vectors()["chain"] as? [String: Any])
        let v = Visit(still(c["tracks"]), fps: num(c["fps"]), aspect: num(c["aspect"]))
        let expect = ints(c["expect"])
        XCTAssertEqual(Holes.places(v.all, fps: v.fps).map { $0.frame }, expect)
        var got = [v.tap()]
        v.tracks.append(still(c["fix"] as! [String: Any], id: 99))
        v.forget()
        XCTAssertEqual(v.said(), Array(expect.dropFirst()))
        while got.count < 20, let f = v.tap() { got.append(f) }
        XCTAssertEqual(got.compactMap { $0 }, expect)
    }

    func testSeveralHolesInOnePlace() throws {
        let visit = try XCTUnwrap(try vectors()["visit"] as? [String: Any])
        let fps = num(visit["fps"]), aspect = num(visit["aspect"])
        for c in visit["cases"] as! [[String: Any]] {
            let name = c["name"] as! String
            let before = still(c["tracks"])
            let fix = still(c["fix"] as! [String: Any], id: 99)
            let stops = ints(c["stops"]), after = ints(c["after"]), undone = ints(c["undone"])
            let v = Visit(before, fps: fps, aspect: aspect)
            XCTAssertEqual(v.said(), [stops[0]], name)
            // Nothing fixed: tap by tap to the end, then quiet.
            var got: [Int] = []
            while got.count < 10, let f = v.tap() {
                got.append(f)
                XCTAssertLessThanOrEqual(v.said().count, 1, name)
            }
            XCTAssertEqual(got, stops, name)
            XCTAssertEqual(v.said(Holes.stillThere(v.seen, v.all)), [], name)
            // The fix after the first tap, also after saving and loading what was seen.
            v.seen = []
            v.at = -1
            _ = v.tap()
            let saved = try JSONDecoder().decode([[Int]].self, from: try JSONEncoder().encode(v.seen))
            v.tracks = before + [fix]
            for s in [v.seen, saved] { XCTAssertEqual(v.said(Holes.stillThere(s, v.all)), after, name) }
            v.forget()
            XCTAssertEqual(v.tap(), after[0], name)
            XCTAssertEqual(v.said(), [], name)
            v.tracks = before
            v.forget()
            XCTAssertEqual(v.said(), undone, name)
            // Closed: each hole on its own, so a fix of one brings back nothing.
            v.seen = v.all.map { [$0.key] }
            v.tracks = before + [fix]
            XCTAssertEqual(v.said(Holes.stillThere(v.seen, v.all)), [], name)
        }
    }

    /// A person beside the lost face never silences it: whole detection to notice.
    func testAPersonBesideTheLostFace() throws {
        let beside = try XCTUnwrap(try vectors()["beside"] as? [String: Any])
        let fps = num(beside["fps"]), aspect = num(beside["aspect"]), w = num(beside["w"]), h = num(beside["h"])
        for c in beside["cases"] as! [[String: Any]] {
            let gap = Int((num(c["gap"]) * fps).rounded()), n = 200 + gap
            var dets: [Int: [Det]] = [:]
            for f in 0..<n {
                var l = [Det([0.3 + num(c["beside"]) * h * aspect, 0.4, w, h, 0.9, 0.9])]
                if f < 100 || f >= 100 + gap { l.append(Det([0.3, 0.4, w, h, 0.9, 0.9])) }
                dets[f] = l
            }
            let tracks = FinalTracks.make(n: n, dets: dets, extra: [:], cuts: [], fps: fps, aspect: aspect,
                                          sensitive: false, sensitivity: 0, softCuts: [])
            let places = Holes.places(Holes.find(tracks, cuts: [], fps: fps, aspect: aspect), fps: fps)
            XCTAssertEqual(places.map { $0.frame }, ints(c["expect"]), "beside \(c["beside"]!), \(c["gap"]!) s")
        }
    }

    // MARK: The analysis

    private func lost(cuts: [Int] = [], soft: [Int]? = nil) -> Analysis {
        let box: [Float] = [0.5, 0.4, 0.08, 0.08]
        let boxes = (0..<60).flatMap { _ in box }
        var a = Analysis(times: (0..<200).map { Double($0) / 30 }, width: 1080, height: 1920, fps: 30,
                         tracks: [Track(id: 0, first: 0, boxes: boxes, best: 0), Track(id: 1, first: 100, boxes: boxes, best: 100)])
        a.cuts = cuts
        a.softCuts = soft
        return a
    }

    /// Only hard cuts end a shot; a project made before the soft ones were kept treats every cut as hard. A blur turned
    /// off covers nothing and says nothing.
    func testSoftCutsAndOffBlurs() {
        XCTAssertEqual(FacesHoles.of(lost(), padding: 1.6).map { $0.frame }, [60])
        XCTAssertEqual(FacesHoles.of(lost(cuts: [80]), padding: 1.6), [])
        XCTAssertEqual(FacesHoles.of(lost(cuts: [80], soft: [80]), padding: 1.6).map { $0.frame }, [60])
        var a = lost()
        a.tracks[1].off = true
        XCTAssertEqual(FacesHoles.of(a, padding: 1.6), [])
    }

    func testClosingMarksOnlyWhatWasSaid() {
        let fps = 30.0
        func hole(_ frame: Int) -> Hole { return Hole(frame: frame, x: 0.5, y: 0.5, size: 0.1, key: frame * 4096) }
        let holes = [hole(60), hole(160), hole(260)]
        // The third came after the notice was drawn.
        let n = FacesHoles.closing(FacesNotices(), holes: holes, shown: [holes[0].key, holes[1].key], fps: fps)
        XCTAssertEqual(FacesHoles.open(holes, seen: n.seenHoles, fps: fps).keys, [holes[2].key])
        XCTAssertFalse(n.checkDone)
        XCTAssertTrue(FacesHoles.closing(FacesNotices(), holes: holes, shown: [], fps: fps).checkDone)
    }

    /// What was closed is saved with the project; a project from before reads with nothing closed.
    func testTheNoticesAreSaved() throws {
        var f = FacesEdit()
        f.notices.checkDone = true
        f.notices.okDone = true
        f.notices.seenHoles = [[1, 2], [3]]
        f.notices.lighterNoteClosed = true
        let back = try JSONDecoder().decode(FacesEdit.self, from: try JSONEncoder().encode(f))
        XCTAssertEqual(back.notices, f.notices)
        let old = try JSONDecoder().decode(FacesEdit.self, from: Data("{\"blurOn\":true}".utf8))
        XCTAssertEqual(old.notices, FacesNotices())
    }
}
