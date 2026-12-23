import XCTest
import AVFoundation
@testable import ONIT

/// The embedding's pixel work and the grouping's run (frames, crops, stop); and, with the app's real models on a CI clip,
/// that the crops of one face come out alike.
final class ReidRunTests: XCTestCase {
    /// Gives every crop the same direction, or one by the box's side of the picture.
    private final class Fake: ReidEmbedding {
        var seen = 0
        func embed(frame: BGRAImage, box: [Float]) throws -> [Double]? {
            seen += 1
            var e = [Double](repeating: 0, count: ReidConst.dim)
            e[box[0] < 0.5 ? 0 : 1] = 1
            return e
        }
    }

    private func track(_ id: Int, first: Int, count: Int, cx: Float) -> Track {
        var boxes: [Float] = []
        for _ in 0..<count { boxes += [cx, 0.5, 0.3, 0.4] }
        return Track(id: id, first: first, boxes: boxes, best: first)
    }

    private func plan(_ tracks: [Track]) -> [ReidPick] {
        return tracks.flatMap { t in [t.first, t.first + 1].map { ReidPick(id: t.id, frame: $0, box: [t.boxes[0], 0.5, 0.3, 0.4]) } }
    }

    private func group(_ url: URL, _ tracks: [Track], _ plan: [ReidPick], fake: Fake, stopped: Bool = false) async -> [[Int]]? {
        let times = (0..<10).map { Double($0) / 10 }
        return await FacesReidRunner.group(url: url, tracks: tracks, plan: plan, times: times, width: 160, height: 120,
                                           embedder: { fake }, progress: { _ in }, isStopped: { stopped })
    }

    func testRunGroupsTheSameFaceAndNeverFacesOnScreenTogether() async throws {
        let url = try await TestClip.make()
        defer { try? FileManager.default.removeItem(at: url) }
        let apart = [track(0, first: 0, count: 3, cx: 0.2), track(1, first: 5, count: 3, cx: 0.2), track(2, first: 5, count: 3, cx: 0.8)]
        let fake = Fake()
        let groups = await group(url, apart, plan(apart), fake: fake)
        XCTAssertEqual(groups, [[0, 1]])
        XCTAssertEqual(fake.seen, 6)
        // Alike, but on screen together: two people.
        let together = [track(0, first: 0, count: 5, cx: 0.2), track(1, first: 2, count: 5, cx: 0.2)]
        let none = await group(url, together, plan(together), fake: Fake())
        XCTAssertEqual(none, [])
    }

    func testRunStoppedGivesNothingAndADeletedBlursCropsAreNotLent() async throws {
        let url = try await TestClip.make()
        defer { try? FileManager.default.removeItem(at: url) }
        let ts = [track(0, first: 0, count: 3, cx: 0.2), track(1, first: 5, count: 3, cx: 0.2)]
        let stopped = await group(url, ts, plan(ts), fake: Fake(), stopped: true)
        XCTAssertNil(stopped)
        // Blur 1's crops were taken of a face elsewhere (a new blur took a deleted one's id): not used.
        let old = [track(0, first: 0, count: 3, cx: 0.2), track(1, first: 5, count: 3, cx: 0.8)]
        let fake = Fake()
        let groups = await group(url, ts, plan(old), fake: fake)
        XCTAssertEqual(groups, [])
        XCTAssertEqual(fake.seen, 2)
    }

    func testWarpCopiesAndIsBlackOutside() {
        let src = BGRAImage(width: 4, height: 4)
        for i in 0..<64 { src.data[i] = UInt8(i * 3) }
        let same = BGRAImage(width: 4, height: 4)
        ReidPixels.warp(src, into: same, m: [1, 0, 0, 1, 0, 0])
        for i in 0..<16 {
            for c in 0..<3 { XCTAssertEqual(same.data[i * 4 + c], src.data[i * 4 + c]) }
        }
        let outside = BGRAImage(width: 4, height: 4)
        ReidPixels.warp(src, into: outside, m: [1, 0, 0, 1, 100, 100])
        for i in 0..<16 { XCTAssertEqual(outside.data[i * 4 + 1], 0) }
    }

    func testYunetLandmarksAreDecoded() {
        // One sure face in cell (row 2, column 3) of the stride 8 level of a 160 px input.
        let strides = [8, 16, 32]
        var cls = strides.map { [Float](repeating: 0, count: (160 / $0) * (160 / $0)) }
        var obj = cls
        let bbox = strides.map { [Float](repeating: 0, count: (160 / $0) * (160 / $0) * 4) }
        var kps = strides.map { [Float](repeating: 0, count: (160 / $0) * (160 / $0) * 10) }
        let i = 2 * 20 + 3
        cls[0][i] = 1
        obj[0][i] = 1
        for j in 0..<10 { kps[0][i * 10 + j] = Float(j) / 10 }
        let faces = ReidPixels.decodeYunetKps(cls: cls, obj: obj, bbox: bbox, kps: kps, w: 160, h: 160,
                                              threshold: 0.5, side: 160, sideH: 160)
        XCTAssertEqual(faces.count, 1)
        XCTAssertEqual(faces[0].det.cx, 24.0 / 160, accuracy: 1e-6)
        XCTAssertEqual(faces[0].det.cy, 16.0 / 160, accuracy: 1e-6)
        XCTAssertEqual(faces[0].kps[0], 24, accuracy: 1e-5)
        XCTAssertEqual(faces[0].kps[1], 16.8, accuracy: 1e-5)
        XCTAssertEqual(faces[0].kps[9], (2 + 0.9) * 8, accuracy: 1e-5)
    }

    /// The real models on the longest face of the test clip, through the grouping's own run: every crop gives 128 numbers
    /// of unit length, and enough of them for the track to be grouped at all. How alike the crops of one head-turning
    /// face are is only printed: the web has no threshold inside one track (`link` is between two tracks' means), and
    /// its own mean on this clip is 0.5 to 0.7 by the frames taken. Whether the numbers are right is the next test's.
    func testRealEmbeddingsOfOneFace() async throws {
        guard let url = TestResources.url("headpose", "mp4") else { throw XCTSkip("headpose.mp4 is not in the test bundle") }
        let analyzer = try Analyzer(maxSeconds: 6)
        let a = try await analyzer.analyze(url: url, progress: { _ in }, isCancelled: { false })
        let plan = try XCTUnwrap(a.reidPlan, "no crops planned")
        let longest = try XCTUnwrap(a.tracks.max(by: { $0.count < $1.count }))
        final class Keeping: ReidEmbedding {
            let real: FaceEmbedder
            var all: [[Double]] = []
            init() throws { real = try FaceEmbedder() }
            func embed(frame: BGRAImage, box: [Float]) throws -> [Double]? {
                let e = try real.embed(frame: frame, box: box)
                if let e = e { all.append(e) }
                return e
            }
        }
        let keeping = try Keeping()
        let groups = await FacesReidRunner.group(url: url, tracks: [longest], plan: plan, times: a.times, width: a.width, height: a.height,
                                                 embedder: { keeping }, progress: { _ in }, isStopped: { false })
        XCTAssertNotNil(groups)
        XCTAssertNotNil(FacesReid.trackEmbedding(keeping.all), "too few usable crops of the face")
        var sum = 0.0
        var pairs = 0
        for (i, x) in keeping.all.enumerated() {
            XCTAssertEqual(x.count, ReidConst.dim)
            XCTAssertEqual(FacesReid.cosine(x, x), 1, accuracy: 1e-4)
            for y in keeping.all.dropFirst(i + 1) {
                sum += FacesReid.cosine(x, y)
                pairs += 1
            }
        }
        if pairs > 0 { print("ONIT E2E reid: \(keeping.all.count) crops of one face, mean cosine \(sum / Double(pairs))") }
    }

    private struct Reference: Decodable {
        struct Face: Decodable {
            var frame: Int
            var person: Int
            var box: [Float]
            var kps: [Double]?
            var embedding: [Double]?
        }
        var width: Int
        var height: Int
        var frames: [Face]
    }

    /// The same frames and boxes as the web's own embedding (Fixtures/reid_headpose.json, made by
    /// scripts/make_fixtures_reid.mjs): iOS's numbers must be nearly the web's, both from the web's landmarks (alignment
    /// and SFace alone) and from its own (the whole step); and the clip's two people stay two.
    func testRealEmbeddingsMatchTheWebs() async throws {
        guard let url = TestResources.url("headpose", "mp4") else { throw XCTSkip("headpose.mp4 is not in the test bundle") }
        let ref = try JSONDecoder().decode(Reference.self, from: try TestResources.data("reid_headpose", "json"))
        /// Asked about a reference face, by its box: embeds it both ways and compares.
        final class Comparing: ReidEmbedding {
            let real: FaceEmbedder
            let faces: [Reference.Face]
            var aligned: [Double] = []
            var full: [Double] = []
            var mine: [Int: [[Double]]] = [:]
            var seen = 0
            init(_ faces: [Reference.Face]) throws {
                real = try FaceEmbedder()
                self.faces = faces
            }
            func embed(frame: BGRAImage, box: [Float]) throws -> [Double]? {
                guard let f = faces.first(where: { $0.box == box }) else { return nil }
                seen += 1
                let found = try real.landmarks(frame, box: box)
                let e = try real.embed(frame: frame, box: box)
                if let e = e { mine[f.person, default: []].append(e) }
                var line = "ONIT E2E reid: frame \(f.frame) person \(f.person)"
                if let kps = f.kps, let want = f.embedding {
                    if let a = try real.embed(frame: frame, kps: kps) {
                        aligned.append(FacesReid.cosine(a, want))
                        line += ", from the web's landmarks \(aligned[aligned.count - 1])"
                    }
                    if let e = e {
                        full.append(FacesReid.cosine(e, want))
                        line += ", whole step \(full[full.count - 1])"
                    }
                    if let l = found {
                        let off = (0..<5).map { (i: Int) -> Double in hypot(l.kps[2 * i] - kps[2 * i], l.kps[2 * i + 1] - kps[2 * i + 1]) }
                        line += ", landmarks off by \(off.max() ?? 0) px at most"
                    }
                }
                print(line + (e == nil ? ", not used by iOS" : "") + (f.embedding == nil ? ", not used by the web" : ""))
                return e
            }
        }
        let comparing = try Comparing(ref.frames)
        // Each person as one blur over the whole clip, its box in a frame the reference's nearest one.
        let count = (ref.frames.map { $0.frame }.max() ?? 0) + 1
        let tracks: [Track] = [0, 1].map { person in
            let own = ref.frames.filter { $0.person == person }
            var boxes: [Float] = []
            for i in 0..<count { boxes += own.min(by: { abs($0.frame - i) < abs($1.frame - i) })?.box ?? [0, 0, 0, 0] }
            return Track(id: person, first: 0, boxes: boxes, best: 0)
        }
        let plan = ref.frames.map { ReidPick(id: $0.person, frame: $0.frame, box: $0.box) }
        let times = (0..<count).map { Double($0) / 12 }
        let groups = await FacesReidRunner.group(url: url, tracks: tracks, plan: plan, times: times, width: ref.width, height: ref.height,
                                                 embedder: { comparing }, progress: { _ in }, isStopped: { false })
        XCTAssertNotNil(groups)
        XCTAssertEqual(comparing.seen, ref.frames.count)
        let usable = ref.frames.filter { $0.embedding != nil }.count
        XCTAssertEqual(comparing.aligned.count, usable)
        XCTAssertGreaterThanOrEqual(comparing.full.count, usable - 4, "iOS found no face where the web did")
        // Another decoder and resampler than the web's cost about 0.01; swapped colour channels cost 0.1 to 0.2.
        print("ONIT E2E reid: against the web, from its landmarks min \(comparing.aligned.min() ?? -1), whole step min \(comparing.full.min() ?? -1)")
        XCTAssertGreaterThanOrEqual(comparing.aligned.min() ?? -1, 0.95)
        XCTAssertGreaterThanOrEqual(comparing.full.min() ?? -1, 0.9)
        // A man and a woman (the web's two means are 0.50 alike): as two blurs one after the other, never one person.
        let people = [0, 1].map { p in ReidItem(id: p, first: p * 10, last: p * 10 + 5, samples: comparing.mine[p] ?? []) }
        if let x = FacesReid.trackEmbedding(people[0].samples), let y = FacesReid.trackEmbedding(people[1].samples) {
            print("ONIT E2E reid: the two people's means, cosine \(FacesReid.cosine(x, y))")
        }
        XCTAssertEqual(FacesReid.groupTracks(people), [])
    }
}
