// The filmstrip's thumbnails (A/ui/Thumbnails.kt): small squares of the ORIGINAL frames, as the Android app shows
// them (the source file, before blur, subtitles or cuts). They stay in memory, in this editor only.
//
// One frame at a time, off the main thread, at utility priority: slower while a search or recognition runs, not at all
// while the export sheet is up, and cancelled when the editor is left.
import AVFoundation
import CoreGraphics
import SwiftUI

final class TimelineThumbnails: ObservableObject {
    enum Throttle { case normal, slow, paused }

    /// A square's side in pixels (at most `TimelineMath.maxThumbs` of them).
    static let side = 96

    /// Bumped as thumbnails arrive.
    @Published private(set) var version = 0
    private(set) var step = 0.5
    private(set) var count = 1
    /// Read between two frames (main thread).
    var throttle = Throttle.normal

    private var images: [Int: CGImage] = [:]
    private var task: Task<Void, Never>?

    /// The nearest thumbnail there is to index `i`.
    func near(_ i: Int) -> CGImage? {
        let c = min(max(0, i), count - 1)
        if let img = images[c] { return img }
        var d = 1
        while d < count {
            if let img = images[c - d] ?? images[c + d] { return img }
            d += 1
        }
        return nil
    }

    func load(asset: AVAsset, duration: Double) {
        guard task == nil, duration > 0 else { return }
        let plan = TimelineMath.thumbPlan(duration: duration)
        step = plan.step
        count = plan.count
        let missing = TimelineMath.loadOrder(count: plan.count).filter { images[$0] == nil }
        if missing.isEmpty { return }
        let generator = AVAssetImageGenerator(asset: asset)
        generator.appliesPreferredTrackTransform = true
        // Twice the square's side: the short side of a 9:16 frame still covers it.
        generator.maximumSize = CGSize(width: TimelineThumbnails.side * 2, height: TimelineThumbnails.side * 2)
        let tolerance = CMTime(seconds: min(0.25, plan.step / 2), preferredTimescale: 600)
        generator.requestedTimeToleranceBefore = tolerance
        generator.requestedTimeToleranceAfter = tolerance
        let step = plan.step
        task = Task.detached(priority: .utility) { [weak self] in
            defer { generator.cancelAllCGImageGeneration() }
            for i in missing {
                var wait = await TimelineThumbnails.throttle(of: self)
                while wait == .paused && !Task.isCancelled {
                    try? await Task.sleep(nanoseconds: 300_000_000)
                    wait = await TimelineThumbnails.throttle(of: self)
                }
                if wait == .slow { try? await Task.sleep(nanoseconds: 250_000_000) }
                if Task.isCancelled { return }
                // A frame that can't be read is skipped: a neighbour stands in for it.
                guard let shot = try? await generator.image(at: CMTime(seconds: Double(i) * step, preferredTimescale: 600)),
                      let square = TimelineThumbnails.square(shot.image) else { continue }
                if Task.isCancelled { return }
                await TimelineThumbnails.deliver(square, at: i, to: self)
            }
        }
    }

    func cancel() {
        task?.cancel()
        task = nil
    }

    deinit {
        task?.cancel()
    }

    @MainActor
    private static func throttle(of t: TimelineThumbnails?) -> Throttle {
        return t?.throttle ?? .normal
    }

    @MainActor
    private static func deliver(_ image: CGImage, at i: Int, to t: TimelineThumbnails?) {
        t?.images[i] = image
        t?.version += 1
    }

    /// The middle square of a frame, scaled to `side`.
    private static func square(_ image: CGImage) -> CGImage? {
        let s = min(image.width, image.height)
        let rect = CGRect(x: (image.width - s) / 2, y: (image.height - s) / 2, width: s, height: s)
        guard s > 0, let cut = image.cropping(to: rect),
              let ctx = CGContext(data: nil, width: side, height: side, bitsPerComponent: 8, bytesPerRow: 0,
                                  space: CGColorSpaceCreateDeviceRGB(),
                                  bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else { return nil }
        ctx.interpolationQuality = .medium
        ctx.draw(cut, in: CGRect(x: 0, y: 0, width: side, height: side))
        return ctx.makeImage()
    }
}
