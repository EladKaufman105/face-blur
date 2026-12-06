import XCTest
import AVFoundation
import Vision
import CoreGraphics
@testable import ONIT

/// Runs the whole analysis on short clips (put in ios/ONITTests/Media by CI) and checks it against Apple Vision.
final class DetectorE2ETests: XCTestCase {
    /// The simulator runs the CPU only: analyse the first seconds of each clip.
    private let maxSeconds = 15.0

    func testClassroom() async throws { try await check("classroom") }
    func testWalk() async throws { try await check("walk") }
    func testHeadpose() async throws { try await check("headpose") }
    func testPortraitRot90() async throws { try await check("portrait_rot90") }

    private func check(_ name: String) async throws {
        guard let url = TestResources.url(name, "mp4") else {
            throw XCTSkip("\(name).mp4 is not in the test bundle")
        }
        let analyzer = try Analyzer(maxSeconds: maxSeconds)
        let t0 = Date()
        let analysis = try await analyzer.analyze(url: url, progress: { _ in }, isCancelled: { false })
        let took = Date().timeIntervalSince(t0)
        let videoSeconds = max(0.001, (analysis.times.last ?? 0) - (analysis.times.first ?? 0))

        XCTAssertGreaterThan(analysis.times.count, 1, name)
        XCTAssertGreaterThanOrEqual(analysis.tracks.count, 1, "\(name): no face track found")
        XCTAssertEqual(analysis.mode, "normal")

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

        // Independent cross-check with Apple Vision, every 0.25 s.
        let generator = AVAssetImageGenerator(asset: asset)
        generator.appliesPreferredTrackTransform = true
        generator.requestedTimeToleranceBefore = .zero
        generator.requestedTimeToleranceAfter = .zero
        let start = analysis.times.first ?? 0
        var checked = 0, misses = 0, visionAll = 0, samples = 0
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
            }
        }
        let rate = took / videoSeconds
        print("ONIT E2E \(name): \(analysis.width)x\(analysis.height), \(analysis.times.count) frames, tracks \(analysis.tracks.count), cuts \(analysis.cuts.count), low confidence \(analysis.lowConfidence); frames sampled \(samples), Vision faces \(visionAll), checked \(checked), misses \(misses); analysis \(String(format: "%.2f", rate)) s per video second")
        if checked > 0 {
            XCTAssertLessThanOrEqual(Double(misses), 0.1 * Double(checked), "\(name): \(misses) of \(checked) Vision faces are not under a blur")
        }
    }

    /// Whether a non-off track at `frame` covers the pixel (px, py) inside its blur ellipse (the renderer's, padding 1.6).
    private func covered(_ a: Analysis, _ frame: Int, _ px: Double, _ py: Double) -> Bool {
        let W = Double(a.width), H = Double(a.height)
        let pad = 1.6
        for t in a.tracks where !t.off {
            guard let b = t.box(at: frame) else { continue }
            let cx = Double(b.cx) * W
            let cy = (Double(b.cy) - 0.06 * Double(b.h)) * H
            let rx = Double(b.w) * W / 2 * pad
            let ry = Double(b.h) * H / 2 * pad * 1.18
            let dx = (px - cx) / rx, dy = (py - cy) / ry
            if dx * dx + dy * dy <= 1 { return true }
        }
        return false
    }
}
