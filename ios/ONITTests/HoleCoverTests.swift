import XCTest
import AVFoundation
import CoreGraphics
@testable import ONIT

/// Holes in the blur: the extra coverage (Core/HoleCover.swift) and every consumer of a track's guessed boxes, on the same
/// vectors as the web's tests/holes.cjs and the app's HolesTest (shared/vectors/tracker/holes.json).
final class HoleCoverTests: XCTestCase {
    private func vectors() throws -> [String: Any] {
        let data = try Data(contentsOf: SubsRepo.root.appendingPathComponent("shared/vectors/tracker/holes.json"))
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    func testTheSharedVectors() throws {
        let cases = try XCTUnwrap(try vectors()["bridge"] as? [[String: Any]])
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
            let tracks = FinalTracks.make(n: (c["n"] as! NSNumber).intValue, dets: dets, extra: [:],
                                          cuts: (c["cuts"] as! [NSNumber]).map { $0.intValue },
                                          fps: (c["fps"] as! NSNumber).doubleValue, aspect: (c["aspect"] as! NSNumber).doubleValue,
                                          sensitive: false, sensitivity: 0, softCuts: (c["soft"] as! [NSNumber]).map { $0.intValue })
            let want = c["expect"] as! [[String: Any]]
            XCTAssertEqual(tracks.count, want.count, name)
            for (t, e) in zip(tracks, want) {
                XCTAssertEqual(t.first, (e["first"] as! NSNumber).intValue, name)
                XCTAssertEqual(t.last, (e["last"] as! NSNumber).intValue, name)
                XCTAssertEqual(t.piece ?? false, (e["piece"] as? Bool) ?? false, name)
                let guess = (e["guess"] as! [[NSNumber]]).map { $0.map { $0.intValue } }
                XCTAssertEqual((t.guess ?? []).map { [$0.first, $0.last] }, guess, name)
            }
        }
    }

    func testTheCutDetectorsVectors() throws {
        let cases = try XCTUnwrap(try vectors()["cuts"] as? [[String: Any]])
        // One detector over the pictures in order, as the web's test: each is compared with the one before it.
        let d = CutDetector()
        for c in cases {
            func picture(_ p: [String: Any]) -> [UInt8] {
                let bg = (p["bg"] as! NSNumber).doubleValue
                let gain = (p["gain"] as? NSNumber)?.doubleValue ?? 1
                let lift = (p["lift"] as? NSNumber)?.doubleValue ?? 0
                let rects = (p["rects"] as! [[NSNumber]]).map { $0.map { $0.intValue } }
                var px = [UInt8](repeating: 255, count: 64 * 36 * 4)
                for i in 0..<(64 * 36) {
                    let x = i % 64, y = i / 64
                    var v = bg
                    for r in rects where x >= r[0] && x < r[0] + r[2] && y >= r[1] && y < r[1] + r[3] { v = Double(r[4]) }
                    let g = UInt8(min(255, (v * gain + lift).rounded(.down)))
                    px[i * 4] = g; px[i * 4 + 1] = g; px[i * 4 + 2] = g
                }
                return px
            }
            let px = picture(c)
            let cut = px.withUnsafeBufferPointer { d.isCut(bgra: $0.baseAddress!) }
            XCTAssertEqual(cut ? (d.soft ? 2 : 1) : 0, (c["expect"] as! NSNumber).intValue)
        }
    }

    // MARK: Consumers of the guessed boxes

    /// Own boxes on frames 0...2, a guessed box on frames 3...8.
    private func track(id: Int = 0) -> Track {
        var t = Track(id: id, first: 0, boxes: [Float]([[0.2, 0.2, 0.1, 0.1], [0.2, 0.2, 0.1, 0.1], [0.2, 0.2, 0.1, 0.1]].joined()), best: 0)
        t.guess = [BoxRun(first: 3, boxes: [Float]((0..<6).flatMap { _ in [Float(0.5), 0.5, 0.2, 0.15] }))]
        return t
    }

    func testTheRendererDrawsGuessedBoxesAndNotOfAnOffBlur() {
        var t = track()
        XCTAssertEqual(FaceBlurRenderer.ellipses(tracks: [t], frame: 5, look: .default, width: 100, height: 100).count, 1)
        t.off = true
        XCTAssertEqual(FaceBlurRenderer.ellipses(tracks: [t], frame: 5, look: .default, width: 100, height: 100).count, 0)
    }

    func testEditsActOnTheGuessedBoxes() {
        let t = track()
        XCTAssertEqual(TrackEdits.shift(t, dx: 0.1, dy: 0).blurBoxes(at: 5).first?.cx ?? 0, 0.6, accuracy: 1e-5)
        XCTAssertEqual(TrackEdits.setEnd(t, 4).blurBoxes(at: 4).count, 2)     // the held box and the guess
        XCTAssertEqual(TrackEdits.setEnd(t, 4).blurBoxes(at: 7).count, 1)     // moved outwards: no guessed box is lost
        XCTAssertEqual(TrackEdits.setEnd(t, 1).blurBoxes(at: 4).count, 0)
        XCTAssertEqual(TrackEdits.setStart(t, 2).blurBoxes(at: 5).count, 1)
        let parts = TrackEdits.split(t, at: 2, newId: 1)
        XCTAssertNotNil(parts)
        XCTAssertNil(parts?.0.guess)
        XCTAssertEqual(parts?.1.blurBoxes(at: 5).count, 1)
        let res = FollowResult(first: 4, boxes: [0.7, 0.7, 0.1, 0.1, 0.7, 0.7, 0.1, 0.1])
        let f = FacesFollow.apply(t, from: 4, res: res, dir: 0)
        XCTAssertEqual(f.blurBoxes(at: 4).count, 1)     // followed there: the guess gives way
        XCTAssertEqual(f.blurBoxes(at: 7).count, 1)     // not followed there: the guess stays
    }

    func testARerunNeverTurnsACoveredFrameOff() {
        // An automatic blur that was on, and beside it a turned-off one that shares only its first frames with what comes now.
        let on = track(id: 0)
        var off = Track(id: 1, first: 3, boxes: [Float]((0..<6).flatMap { _ in [Float(0.5), 0.5, 0.2, 0.15] }), best: 3)
        off.off = true
        let m = FacesRerun.merge(existing: [on, off], found: [], mode: .replace)
        for f in 3...8 {
            XCTAssertTrue(m.tracks.contains { !$0.off && !$0.blurBoxes(at: f).isEmpty }, "frame \(f)")
        }
        let moved = FacesRerun.resample(on, from: (0..<9).map { Double($0) / 10 }, to: (0..<18).map { Double($0) / 20 })
        XCTAssertFalse(moved.blurBoxes(at: 12).isEmpty)
    }

    func testAProjectWithoutGuessesDecodesAndTheyAreKept() throws {
        let old = #"{"id":0,"first":0,"boxes":[0.5,0.5,0.1,0.1],"best":0,"manual":false,"scale":1,"edited":false,"off":false}"#
        XCTAssertNil(try JSONDecoder().decode(Track.self, from: Data(old.utf8)).guess)
        let t = track()
        XCTAssertEqual(try JSONDecoder().decode(Track.self, from: JSONEncoder().encode(t)), t)
    }

    /// The saved file hides a guessed box. The track's own boxes are a speck in a corner; the guess covers the middle.
    func testTheExportHidesAGuessedBox() async throws {
        guard let url = TestResources.url("portrait_rot90", "mp4") else {
            throw XCTSkip("portrait_rot90.mp4 is not in the test bundle")
        }
        var analysis = try await Analyzer().analyze(url: url, progress: { _ in }, isCancelled: { false })
        let n = analysis.times.count
        var t = Track(id: 0, first: 0, boxes: [Float]((0..<n).flatMap { _ in [Float(0.05), 0.05, 0.02, 0.02] }), best: 0)
        t.guess = [BoxRun(first: 0, boxes: [Float]((0..<n).flatMap { _ in [Float(0.5), 0.5, 0.5, 0.3] }))]
        analysis.tracks = [t]
        var look = Look.default
        look.mode = .solid
        var edit = EditModel()
        edit.faces = FacesEdit(blurOn: true, analysis: analysis, look: look)
        var prefs = ExportPrefs()
        prefs.resolution = .p720
        let asset = AVURLAsset(url: url)
        let duration = try await asset.load(.duration)
        let plan = ExportPlan.make(sourceURL: url, name: "guess", edit: edit, prefs: prefs,
                                   uprightSize: CGSize(width: analysis.width, height: analysis.height),
                                   sourceDuration: CMTimeGetSeconds(duration))
        XCTAssertTrue(plan.blockers.isEmpty)
        let (session, out) = try ExportModel.makeSession(plan: plan)
        defer { try? FileManager.default.removeItem(at: out) }
        await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
            session.exportAsynchronously { cont.resume() }
        }
        XCTAssertEqual(session.status, .completed, "\(String(describing: session.error))")
        let exported = AVAssetImageGenerator(asset: AVURLAsset(url: out))
        exported.appliesPreferredTrackTransform = true
        exported.requestedTimeToleranceBefore = .zero
        exported.requestedTimeToleranceAfter = .zero
        for i in stride(from: 0, to: n, by: 10) {
            let image = try exported.copyCGImage(at: CMTime(seconds: analysis.times[i] + 0.01, preferredTimescale: 600), actualTime: nil)
            var px = [UInt8](repeating: 0, count: 4)
            // The middle pixel.
            let middle = try XCTUnwrap(image.cropping(to: CGRect(x: image.width / 2, y: image.height / 2, width: 1, height: 1)))
            px.withUnsafeMutableBytes { p in
                let ctx = CGContext(data: p.baseAddress, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4,
                                    space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
                ctx?.draw(middle, in: CGRect(x: 0, y: 0, width: 1, height: 1))
            }
            XCTAssertLessThan(Int(max(px[0], px[1], px[2])), 60, "frame \(i): the guessed box is not hidden")
        }
    }
}
