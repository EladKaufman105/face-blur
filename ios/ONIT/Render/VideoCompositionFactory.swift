import AVFoundation
import CoreImage
import CoreGraphics

/// What the render handler reads for each frame: the edit and the editor's view switch. It is read from
/// AVFoundation's render threads and written from the main thread, so it is locked. Editing it changes the
/// picture at once, with no new player item.
final class RenderState {
    struct Snapshot {
        var edit: EditModel
        /// true: show the video untouched (the editor's "outlines" view).
        var outlinesOnly: Bool
    }

    private let lock = NSLock()
    private var snap: Snapshot
    /// The masks and the stabilizer's path this render reads, and the failures its stages report (see RenderResources).
    let resources: RenderResources

    init(edit: EditModel, outlinesOnly: Bool = false, resources: RenderResources = RenderResources.detached) {
        snap = Snapshot(edit: edit, outlinesOnly: outlinesOnly)
        self.resources = resources
    }

    func snapshot() -> Snapshot {
        lock.lock()
        defer { lock.unlock() }
        return snap
    }

    func set(edit: EditModel) {
        lock.lock()
        snap.edit = edit
        lock.unlock()
    }

    func set(outlinesOnly: Bool) {
        lock.lock()
        snap.outlinesOnly = outlinesOnly
        lock.unlock()
    }

    private var facesComposed: ((Double) -> Void)?

    /// `done` is called on a render thread, with the frame's output time, after every frame composed with the faces
    /// blurred, until `stopAwaitingFaces`.
    func whenFacesComposed(_ done: @escaping (Double) -> Void) {
        lock.lock()
        facesComposed = done
        lock.unlock()
    }

    func stopAwaitingFaces() {
        lock.lock()
        facesComposed = nil
        lock.unlock()
    }

    /// The composition made a frame of output time `time` from `used`.
    func composed(_ used: Snapshot, at time: Double) {
        // (The outlines view shows the faces unblurred: such a frame ends no wait.)
        guard used.edit.faces.blurActive, !used.outlinesOnly else { return }
        lock.lock()
        let done = facesComposed
        lock.unlock()
        done?(time)
    }
}

enum VideoCompositionFactory {
    /// A composition whose frames are the video's frames run through `chain`. `asset` is what the TimeMap's kept
    /// ranges were assembled into (the source itself when nothing is cut). `outputSize` is the final picture's
    /// size in pixels (the format, then the export's resolution); nil keeps the chain's own size.
    static func make(asset: AVAsset, state: RenderState, timeMap: TimeMap,
                     chain: [FrameEffect] = FrameEffectChain.standard(),
                     outputSize: CGSize? = nil) -> AVMutableVideoComposition {
        let composition = AVMutableVideoComposition(asset: asset, applyingCIFiltersWithHandler: { request in
            let snap = state.snapshot()
            let source = request.sourceImage
            let extent = source.extent
            var out = source
            if extent.width > 0, extent.height > 0, extent.width.isFinite {
                let raw = CMTimeGetSeconds(request.compositionTime)
                let time = raw.isFinite ? max(0, raw) : 0
                let sourceTime = timeMap.sourceTime(forOutput: time)
                let frame: Int
                if let a = snap.edit.faces.analysis {
                    frame = a.frame(at: sourceTime)
                } else {
                    frame = Int((sourceTime * 30).rounded(.down))
                }
                let ctx = FrameContext(time: time, sourceTime: sourceTime, frameIndex: frame,
                                       uprightSize: extent.size, renderSize: request.renderSize,
                                       edit: snap.edit, outlinesOnly: snap.outlinesOnly,
                                       resources: state.resources)
                for stage in chain {
                    out = stage.apply(out, context: ctx)
                }
            }
            // The handler's output has to match the render size (a smaller export, a changed format).
            let rs = request.renderSize
            let e = out.extent
            if e.width > 0, e.height > 0, e.width.isFinite, rs.width > 0, rs.height > 0 {
                if abs(e.minX) > 0.001 || abs(e.minY) > 0.001 {
                    out = out.transformed(by: CGAffineTransform(translationX: -e.minX, y: -e.minY))
                }
                let sx = rs.width / e.width
                let sy = rs.height / e.height
                if abs(sx - 1) > 0.002 || abs(sy - 1) > 0.002 {
                    out = out.transformed(by: CGAffineTransform(scaleX: sx, y: sy))
                }
            }
            // No GPU in the background: the software renderer draws there (RenderContexts).
            request.finish(with: out, context: RenderContexts.context(softwareOnly: state.resources.softwareOnly))
            let shownAt = CMTimeGetSeconds(request.compositionTime)
            if shownAt.isFinite { state.composed(snap, at: max(0, shownAt)) }
        })
        if let size = outputSize, size.width > 0, size.height > 0 {
            composition.renderSize = size
        }
        return composition
    }

    /// The export size for a resolution choice: the short side capped at it (never enlarged), both sides even.
    static func exportSize(upright: CGSize, resolution: ExportResolution) -> CGSize {
        if resolution == .original { return evenSize(upright) }
        let cap = CGFloat(resolution.shortSide)
        let short = min(upright.width, upright.height)
        if short <= cap { return evenSize(upright) }
        let k = cap / short
        return evenSize(CGSize(width: upright.width * k, height: upright.height * k))
    }

    private static func evenSize(_ s: CGSize) -> CGSize {
        CGSize(width: max(2, (s.width / 2).rounded() * 2), height: max(2, (s.height / 2).rounded() * 2))
    }
}
