import AVFoundation
import CoreImage
import CoreGraphics

/// What the render handler reads for each frame: the tracks, the look and the frame times. It is
/// read from AVFoundation's render threads and written from the main thread, so it is locked.
/// Editing it changes the picture at once, with no new player item.
final class RenderState {
    struct Snapshot {
        var tracks: [Track]
        var look: Look
        var times: [Double]
        /// false: show the video untouched (the editor's "outlines" view).
        var blurEnabled: Bool
    }

    private let lock = NSLock()
    private var snap: Snapshot

    init(tracks: [Track], look: Look, times: [Double], blurEnabled: Bool = true) {
        snap = Snapshot(tracks: tracks, look: look, times: times, blurEnabled: blurEnabled)
    }

    func snapshot() -> Snapshot {
        lock.lock()
        defer { lock.unlock() }
        return snap
    }

    func set(tracks: [Track]) {
        lock.lock()
        snap.tracks = tracks
        lock.unlock()
    }

    func set(look: Look) {
        lock.lock()
        snap.look = look
        lock.unlock()
    }

    func set(blurEnabled: Bool) {
        lock.lock()
        snap.blurEnabled = blurEnabled
        lock.unlock()
    }
}

enum VideoCompositionFactory {
    /// A composition whose frames are the video's frames with the project's blurs drawn on them.
    /// `outputSize` (the upright size, scaled) is for the export's resolution choice; nil keeps the
    /// video's own size.
    static func make(asset: AVAsset, state: RenderState, outputSize: CGSize? = nil) -> AVMutableVideoComposition {
        let composition = AVMutableVideoComposition(asset: asset, applyingCIFiltersWithHandler: { request in
            let snap = state.snapshot()
            let source = request.sourceImage
            let extent = source.extent
            var out = source
            if snap.blurEnabled, extent.width > 0, extent.height > 0 {
                let time = CMTimeGetSeconds(request.compositionTime)
                let frame = Analysis.frameAt(snap.times, time.isFinite ? time : 0)
                out = FaceBlurRenderer.render(source: source, tracks: snap.tracks, frame: frame, look: snap.look)
            }
            // When the export is smaller than the source, the handler's output has to match the render size.
            let rs = request.renderSize
            if extent.width > 0, extent.height > 0, rs.width > 0, rs.height > 0 {
                let sx = rs.width / extent.width
                let sy = rs.height / extent.height
                if abs(sx - 1) > 0.002 || abs(sy - 1) > 0.002 {
                    out = out.transformed(by: CGAffineTransform(scaleX: sx, y: sy))
                }
            }
            request.finish(with: out, context: nil)
        })
        if let size = outputSize, size.width > 0, size.height > 0 {
            composition.renderSize = size
        }
        return composition
    }

    /// The export size for a resolution choice: the short side capped at 1080 or 720 (never enlarged),
    /// both sides even.
    static func exportSize(upright: CGSize, resolution: ExportResolution) -> CGSize {
        let cap: CGFloat
        switch resolution {
        case .original: return evenSize(upright)
        case .p1080: cap = 1080
        case .p720: cap = 720
        }
        let short = min(upright.width, upright.height)
        if short <= cap { return evenSize(upright) }
        let k = cap / short
        return evenSize(CGSize(width: upright.width * k, height: upright.height * k))
    }

    private static func evenSize(_ s: CGSize) -> CGSize {
        CGSize(width: max(2, (s.width / 2).rounded() * 2), height: max(2, (s.height / 2).rounded() * 2))
    }
}
