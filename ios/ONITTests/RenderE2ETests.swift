import XCTest
import AVFoundation
import Vision
import CoreGraphics
@testable import ONIT

/// The whole way from a clip to the saved file: analyze, export with the blurs, and look at the exported frames.
final class RenderE2ETests: XCTestCase {
    /// Every face Apple Vision finds in the source is hidden at the same place and time in the export. The "solid" style,
    /// so a hidden pixel is told from a face by its darkness alone (the shape, the place and the time are the blur's).
    func testEveryFaceOfARotatedClipIsHiddenInTheExport() async throws {
        guard let url = TestResources.url("portrait_rot90", "mp4") else {
            throw XCTSkip("portrait_rot90.mp4 is not in the test bundle")
        }
        let analyzer = try Analyzer()
        let analysis = try await analyzer.analyze(url: url, progress: { _ in }, isCancelled: { false })
        var look = Look.default
        look.mode = .solid
        var edit = EditModel()
        edit.faces = FacesEdit(blurOn: true, analysis: analysis, look: look)
        var prefs = ExportPrefs()
        prefs.resolution = .p720
        let asset = AVURLAsset(url: url)
        let duration = try await asset.load(.duration)
        let plan = ExportPlan.make(sourceURL: url, name: "e2e", edit: edit, prefs: prefs,
                                   uprightSize: CGSize(width: analysis.width, height: analysis.height),
                                   sourceDuration: CMTimeGetSeconds(duration))
        XCTAssertTrue(plan.blockers.isEmpty)
        let (session, out) = try ExportModel.makeSession(plan: plan)
        defer { try? FileManager.default.removeItem(at: out) }
        await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
            session.exportAsynchronously { cont.resume() }
        }
        XCTAssertEqual(session.status, .completed, "\(String(describing: session.error))")

        let source = generator(asset), exported = generator(AVURLAsset(url: out))
        var faces = 0, shown = 0
        for i in stride(from: 0, to: analysis.times.count, by: 3) {
            // Just inside the frame.
            let t = CMTime(seconds: analysis.times[i] + 0.01, preferredTimescale: 600)
            let before = try source.copyCGImage(at: t, actualTime: nil)
            let after = try exported.copyCGImage(at: t, actualTime: nil)
            XCTAssertLessThan(after.width, after.height, "the export is not upright")
            let request = VNDetectFaceRectanglesRequest()
            try VNImageRequestHandler(cgImage: before, options: [:]).perform([request])
            for f in request.results ?? [] where f.confidence >= 0.5 && f.boundingBox.width >= 0.02 {
                faces += 1
                // The middle 80 % of Vision's box (its origin is the bottom left).
                let b = f.boundingBox.insetBy(dx: f.boundingBox.width * 0.1, dy: f.boundingBox.height * 0.1)
                let box = CGRect(x: b.minX, y: 1 - b.maxY, width: b.width, height: b.height)
                XCTAssertLessThan(darkShare(before, box), 0.5, "frame \(i): the face is too dark for this check")
                if darkShare(after, box) < 1 { shown += 1 }
            }
        }
        XCTAssertGreaterThan(faces, 0, "Vision found no face: the check says nothing")
        XCTAssertEqual(shown, 0, "\(shown) of \(faces) faces show in the export")
    }

    private func generator(_ asset: AVAsset) -> AVAssetImageGenerator {
        let g = AVAssetImageGenerator(asset: asset)
        g.appliesPreferredTrackTransform = true
        g.requestedTimeToleranceBefore = .zero
        g.requestedTimeToleranceAfter = .zero
        return g
    }

    /// The share of dark points (the solid cover is near black) on a grid over `box` (fractions, top-left origin).
    private func darkShare(_ image: CGImage, _ box: CGRect) -> Double {
        let w = image.width, h = image.height
        var data = [UInt8](repeating: 0, count: w * h * 4)
        data.withUnsafeMutableBytes { p in
            let ctx = CGContext(data: p.baseAddress, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4,
                                space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
            ctx?.draw(image, in: CGRect(x: 0, y: 0, width: w, height: h))
        }
        let n = 9
        var dark = 0
        for gy in 0..<n {
            for gx in 0..<n {
                let x = min(w - 1, max(0, Int((box.minX + box.width * (CGFloat(gx) + 0.5) / CGFloat(n)) * CGFloat(w))))
                let y = min(h - 1, max(0, Int((box.minY + box.height * (CGFloat(gy) + 0.5) / CGFloat(n)) * CGFloat(h))))
                let o = (y * w + x) * 4
                if data[o] < 60 && data[o + 1] < 60 && data[o + 2] < 60 { dark += 1 }
            }
        }
        return Double(dark) / Double(n * n)
    }
}
