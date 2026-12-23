// The stabilizer as a render stage. It sits AFTER the face blur in FrameEffectChain.standard(): the blur is drawn on the
// unmoved frame (source coordinates, the source frame's detections) and the whole blurred picture is then moved and
// zoomed, so a face stays covered by exactly the blur that was drawn on it, whatever the shift. (Moving first would need
// every blur box to be moved and zoomed the same way, and a mistake there would uncover a face.) It sits before the frame
// format, which crops inside the steadied picture, as the web does.
//
// While the transforms are not ready (the motion is still being measured) the picture is shown unsteadied; the export is
// blocked then (CutFeature.exportBlockers), so a half-applied state is never exported.
import Foundation
import CoreImage

/// The measured result for a level: a path, or "nothing to steady" (the camera barely moves).
enum SteadyResult: Equatable {
    case path(SteadyPath)
    case nothing
}

/// What the render threads read, PER PROJECT (the key is the project's id string; "" when a render belongs to none): the frame
/// times of the video and the result per level (locked; written from the main thread). Several projects can be open or exported
/// at once (a batch), and one never reads, resets or cancels another's measure.
final class SteadyStore {
    static let shared = SteadyStore()

    private struct Entry {
        var times: [Double] = []
        var results: [Int: SteadyResult] = [:]
    }

    private let lock = NSLock()
    private var entries: [String: Entry] = [:]

    func reset(key: String = "", times: [Double]) {
        lock.lock()
        entries[key] = Entry(times: times, results: [:])
        lock.unlock()
    }

    func set(key: String = "", level: Int, _ r: SteadyResult) {
        lock.lock()
        var e = entries[key] ?? Entry()
        e.results[level] = r
        entries[key] = e
        lock.unlock()
    }

    func result(key: String = "", level: Int) -> (times: [Double], result: SteadyResult)? {
        lock.lock()
        defer { lock.unlock() }
        guard let e = entries[key], let r = e.results[level] else { return nil }
        return (e.times, r)
    }

    /// Whether the level's result is there (a path, or "nothing to steady"). A level of 0 is always ready.
    func isReady(key: String = "", level: Int) -> Bool {
        if level <= 0 { return true }
        lock.lock()
        defer { lock.unlock() }
        return entries[key]?.results[level] != nil
    }

    func remove(key: String) {
        lock.lock()
        entries[key] = nil
        lock.unlock()
    }
}

struct SteadyStage: FrameEffect {
    func apply(_ image: CIImage, context: FrameContext) -> CIImage {
        let level = context.edit.steadyLevel
        // The editor's outline view shows the picture as it is, so the outlines drawn over it sit where the faces are.
        if level <= 0 || context.outlinesOnly { return image }
        guard let sh = SteadyStage.shift(context.resources.steady(level: level), sourceTime: context.sourceTime) else { return image }
        return SteadyStage.move(image, sx: sh.sx, sy: sh.sy, zoom: sh.zoom)
    }

    /// The move and zoom a result gives at `sourceTime` (nil: nothing to do). The one place both the stage and the faces'
    /// overlay (RenderPipeline.sourceToOutput) read it from.
    static func shift(_ r: (times: [Double], result: SteadyResult)?, sourceTime: Double) -> (sx: Double, sy: Double, zoom: Double)? {
        guard let r = r, case .path(let p) = r.result, !r.times.isEmpty, !p.sx.isEmpty else { return nil }
        let i = min(max(0, Analysis.frameAt(r.times, sourceTime)), p.sx.count - 1)
        if i < 0 || i >= p.sy.count { return nil }
        return (Double(p.sx[i]), Double(p.sy[i]), p.zoom)
    }

    /// The picture moved by (sx * width, sy * height) (right and down, as the web's and Android's stabilizers) and enlarged by
    /// `zoom` about its center; the result has exactly the picture's own extent (the edges are extended, never transparent).
    static func move(_ image: CIImage, sx: Double, sy: Double, zoom: Double) -> CIImage {
        let e = image.extent
        guard e.width > 0, e.height > 0, e.width.isFinite, e.height.isFinite else { return image }
        let z = max(1, zoom)
        let dx = sx * Double(e.width)
        // CoreImage's y runs up.
        let dy = -sy * Double(e.height)
        let cx = Double(e.midX), cy = Double(e.midY)
        let t = CGAffineTransform(a: CGFloat(z), b: 0, c: 0, d: CGFloat(z),
                                  tx: CGFloat(cx * (1 - z) + z * dx), ty: CGFloat(cy * (1 - z) + z * dy))
        // The edge pixels are extended before the move (a moved, enlarged picture can leave a sliver of the frame
        // uncovered), then the result is cut back to exactly the picture's own extent: no transparent edge, same size.
        return image.clampedToExtent().transformed(by: t).cropped(to: e)
    }
}
