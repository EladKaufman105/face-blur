import XCTest
import AVFoundation
import Vision
import CoreGraphics
@testable import ONIT

/// Runs the whole analysis on short clips (put in ios/ONITTests/Media by CI) and checks it against Apple Vision.
final class DetectorE2ETests: XCTestCase {
    /// The simulator runs the CPU only: analyse the first seconds of each clip (normal: 15; fast: 6, its full-size YuNet on every other
    /// frame; extended: 2, every frame and the tiles, which is slow; selfie: 6).
    private let maxSeconds = 15.0
    private let fastSeconds = 6.0
    private let extendedSeconds = 2.0

    func testClassroom() async throws { try await check("classroom") }
    func testWalk() async throws { try await check("walk") }
    func testHeadpose() async throws { try await check("headpose") }
    func testPortraitRot90() async throws { try await check("portrait_rot90") }

    func testClassroomFast() async throws { try await check("classroom", DetectOptions(mode: .fast), seconds: fastSeconds) }
    func testWalkFast() async throws { try await check("walk", DetectOptions(mode: .fast), seconds: fastSeconds) }
    func testHeadposeFast() async throws { try await check("headpose", DetectOptions(mode: .fast), seconds: fastSeconds) }
    func testPortraitRot90Fast() async throws { try await check("portrait_rot90", DetectOptions(mode: .fast), seconds: fastSeconds) }

    // Extended is slow on a CPU-only simulator (every frame, and the tiles): two clips, the first seconds.
    func testWalkExtended() async throws { try await check("walk", DetectOptions(mode: .extended), seconds: extendedSeconds) }
    func testPortraitRot90Extended() async throws { try await check("portrait_rot90", DetectOptions(mode: .extended), seconds: extendedSeconds) }

    /// A sensitivity above 0 in the normal mode finds the same faces and more, never fewer (the clip's first seconds).
    func testWalkSensitivity() async throws {
        guard let url = TestResources.url("walk", "mp4") else { throw XCTSkip("walk.mp4 is not in the test bundle") }
        let analyzer = try Analyzer(maxSeconds: extendedSeconds)
        let base = try await analyzer.analyze(url: url, progress: { _ in }, isCancelled: { false })
        let more = try await analyzer.analyze(url: url, options: DetectOptions(mode: .normal, sensitivity: 100), progress: { _ in }, isCancelled: { false })
        XCTAssertEqual(more.sensitivityPercent, 100)
        XCTAssertGreaterThanOrEqual(more.tracks.count, base.tracks.count)
        // Every box of the default run is still blurred (a box of the default run is inside one of the sensitive run on that frame).
        var missing = 0
        for t in base.tracks {
            for f in t.first...t.last {
                guard let b = t.box(at: f) else { continue }
                let covered = more.tracks.contains { m in
                    guard let c = m.box(at: f) else { return false }
                    return abs(c.cx - b.cx) <= max(c.w, b.w) && abs(c.cy - b.cy) <= max(c.h, b.h)
                }
                if !covered { missing += 1 }
            }
        }
        print("ONIT E2E walk sensitivity 100: tracks \(base.tracks.count) -> \(more.tracks.count), boxes of the default run with none near in the sensitive one: \(missing)")
        XCTAssertEqual(missing, 0)
    }

    /// Selfie (BlazeFace) on a talking head. Skipped when the model is not in the app (convert_models.py makes FaceBlaze.mlpackage).
    func testHeadposeSelfie() async throws {
        do {
            try await check("headpose", DetectOptions(mode: .selfie), seconds: fastSeconds, vision: false)
        } catch AnalyzeError.modelMissing(let m) {
            throw XCTSkip("the selfie model is not in the app: \(m)")
        }
    }

    private func check(_ name: String, _ options: DetectOptions = DetectOptions(), seconds: Double? = nil, vision: Bool = true) async throws {
        guard let url = TestResources.url(name, "mp4") else {
            throw XCTSkip("\(name).mp4 is not in the test bundle")
        }
        let analyzer = try Analyzer(maxSeconds: seconds ?? maxSeconds)
        let t0 = Date()
        let analysis = try await analyzer.analyze(url: url, options: options, progress: { _ in }, isCancelled: { false })
        let took = Date().timeIntervalSince(t0)
        let videoSeconds = max(0.001, (analysis.times.last ?? 0) - (analysis.times.first ?? 0))

        XCTAssertGreaterThan(analysis.times.count, 1, name)
        XCTAssertGreaterThanOrEqual(analysis.tracks.count, 1, "\(name): no face track found")
        XCTAssertEqual(analysis.mode, options.mode.rawValue)
        XCTAssertEqual(analysis.sensitivityPercent, options.quantized)
        XCTAssertEqual(analysis.needsFaceCheck, analysis.lowConfidence > 0 || options.mode == .fast || options.mode == .selfie)

        // Upright size: the track's size turned by its preferredTransform.
        let asset = AVURLAsset(url: url)
        let vt = try await asset.loadTracks(withMediaType: .video)
        let track = try XCTUnwrap(vt.first)
        let size = try await track.load(.naturalSize)
        let transform = try await track.load(.preferredTransform)
        let turned = size.applying(transform)
        let ew = Int(abs(turned.width).rounded()), eh = Int(abs(turned.height).rounded())
        XCTAssertLessThanOrEqual(abs(analysis.width - ew), 2, "\(name): upright width \(analysis.width) vs \(ew)")
        XCTAssertLessThanOrEqual(abs(analysis.height - eh), 2, "\(name): upright height \(analysis.height) vs \(eh)")
        if name == "portrait_rot90" {
            XCTAssertGreaterThan(analysis.height, analysis.width, "portrait_rot90 must come out upright (portrait)")
        }

        if !vision {
            print("ONIT E2E \(name) [\(options.mode.rawValue)]: \(analysis.width)x\(analysis.height), \(analysis.times.count) frames, tracks \(analysis.tracks.count), cuts \(analysis.cuts.count), low confidence \(analysis.lowConfidence); analysis \(String(format: "%.2f", took / videoSeconds)) s per video second")
            return
        }
        // Independent cross-check with Apple Vision, every 0.25 s.
        let generator = AVAssetImageGenerator(asset: asset)
        generator.appliesPreferredTrackTransform = true
        generator.requestedTimeToleranceBefore = .zero
        generator.requestedTimeToleranceAfter = .zero
        let start = analysis.times.first ?? 0
        var checked = 0, misses = 0, partly = 0, visionAll = 0, samples = 0
        var t = 0.0
        while t <= videoSeconds {
            defer { t += 0.25 }
            let request = CMTime(seconds: start + t, preferredTimescale: 600)
            var actual = CMTime.zero
            guard let image = try? generator.copyCGImage(at: request, actualTime: &actual) else { continue }
            samples += 1
            let frame = analysis.frame(at: actual.seconds)
            let handler = VNImageRequestHandler(cgImage: image, options: [:])
            let faces = VNDetectFaceRectanglesRequest()
            try handler.perform([faces])
            for f in faces.results ?? [] {
                visionAll += 1
                if f.confidence < 0.5 || f.boundingBox.width < 0.02 { continue }
                checked += 1
                // Vision's origin is the bottom left.
                let px = Double(f.boundingBox.midX) * Double(analysis.width)
                let py = (1 - Double(f.boundingBox.midY)) * Double(analysis.height)
                if !covered(analysis, frame, px, py) { misses += 1 }
                // The whole of Vision's box under the full part of a blur (e <= 0.79): counted and printed, not yet required.
                let box = f.boundingBox
                let whole = [box.minX, box.midX, box.maxX].allSatisfy { x in
                    [box.minY, box.midY, box.maxY].allSatisfy { y in
                        covered(analysis, frame, Double(x) * Double(analysis.width), (1 - Double(y)) * Double(analysis.height), within: 0.79)
                    }
                }
                if !whole { partly += 1 }
            }
        }
        let rate = took / videoSeconds
        print("ONIT E2E \(name) [\(options.mode.rawValue)\(options.quantized > 0 ? " \(options.quantized) %" : "")]: \(analysis.width)x\(analysis.height), \(analysis.times.count) frames, tracks \(analysis.tracks.count), cuts \(analysis.cuts.count), low confidence \(analysis.lowConfidence); frames sampled \(samples), Vision faces \(visionAll), checked \(checked), misses \(misses), boxes not wholly covered \(partly); analysis \(String(format: "%.2f", rate)) s per video second")
        // Every clip has had no miss on CI: any one is a face that shows.
        XCTAssertEqual(misses, 0, "\(name): \(misses) of \(checked) Vision faces are not under a blur")
    }

    /// Whether a non-off track at `frame` covers the pixel (px, py) inside its blur ellipse (the renderer's, padding 1.6),
    /// or inside the part `within` of its radius.
    private func covered(_ a: Analysis, _ frame: Int, _ px: Double, _ py: Double, within e: Double = 1) -> Bool {
        let W = Double(a.width), H = Double(a.height)
        let pad = 1.6
        for t in a.tracks where !t.off {
            guard let b = t.box(at: frame) else { continue }
            let cx = Double(b.cx) * W
            let cy = (Double(b.cy) - 0.06 * Double(b.h)) * H
            let rx = Double(b.w) * W / 2 * pad
            let ry = Double(b.h) * H / 2 * pad * 1.18
            let dx = (px - cx) / rx, dy = (py - cy) / ry
            if dx * dx + dy * dy <= e * e { return true }
        }
        return false
    }
}
