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

    /// The real models on a talking head: 128 numbers of unit length, and the crops of one face alike (a wrong channel
    /// order or alignment would not be).
    func testRealEmbeddingsOfOneFaceAreAlike() async throws {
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
        XCTAssertGreaterThanOrEqual(keeping.all.count, ReidConst.minSamples, "no usable crop of the face")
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
        if pairs > 0 {
            print("ONIT E2E reid: \(keeping.all.count) crops, mean cosine \(sum / Double(pairs))")
            XCTAssertGreaterThan(sum / Double(pairs), ReidConst.link)
        }
    }
}
