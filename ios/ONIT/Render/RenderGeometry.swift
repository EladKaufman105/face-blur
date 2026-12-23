// Where a point of the SOURCE frame ends up in the OUTPUT picture, with exactly the transforms the render chain applies to
// the frame: the stabilizer's move and zoom (SteadyStage; skipped in the editor's outline view, as the stage skips it), then
// the frame format's crop window (PictureFrameFormatStage: PictureGeometry.pixelRect at PictureFramePath's centre for the
// frame). The faces' overlay (outlines, taps, drags) uses this and its inverse, so a blur is drawn, hit and placed where the
// picture really shows that face. Pixel space, top-left origin, y down (the faces' fractions times the upright size).
import Foundation
import CoreGraphics

extension RenderPipeline {
    /// The pure core: the stabilizer's shift (nil: none) and the format's crop window centre (fractions of the frame).
    /// Steadying: p' = c + z * (p - c + d) with d = (sx * W, sy * H) (SteadyStage.move); format: p' - (window's top-left).
    static func sourceToOutput(upright: CGSize, aspect: PictureAspect, center: (Double, Double),
                               steady: (sx: Double, sy: Double, zoom: Double)?) -> CGAffineTransform {
        let w = Double(upright.width), h = Double(upright.height)
        guard w > 0, h > 0 else { return .identity }
        var t = CGAffineTransform.identity
        if let s = steady {
            let z = CGFloat(max(1, s.zoom))
            t = CGAffineTransform(translationX: CGFloat(-w / 2), y: CGFloat(-h / 2))
                .concatenating(CGAffineTransform(translationX: CGFloat(s.sx * w), y: CGFloat(s.sy * h)))
                .concatenating(CGAffineTransform(scaleX: z, y: z))
                .concatenating(CGAffineTransform(translationX: CGFloat(w / 2), y: CGFloat(h / 2)))
        }
        if aspect != .original {
            let (ow, oh) = PictureGeometry.outputSize(w: w, h: h, aspect: aspect)
            let crop = PictureGeometry.cropFraction(w: w, h: h, ratio: aspect.ratio)
            let r = PictureGeometry.pixelRect(w: w, h: h, outW: ow, outH: oh, crop: crop, center: center)
            t = t.concatenating(CGAffineTransform(translationX: -r.minX, y: -r.minY))
        }
        return t
    }

    /// The transform of source frame `frame` / `sourceTime` for this edit. `resources` is the SAME object the stage's render
    /// reads the stabilizer from (the editor's `renderState.resources`), so the overlay and the picture can never disagree about
    /// whether the stabilizer applies; `outlinesOnly` is the editor's outline view (no stabilizer, as in the stage).
    static func sourceToOutput(edit: EditModel, upright: CGSize, frame: Int, sourceTime: Double, outlinesOnly: Bool,
                               resources: RenderResources) -> CGAffineTransform {
        let aspect = edit.picture?.aspect ?? .original
        var center = (0.5, 0.5)
        if aspect != .original, upright.width > 0, upright.height > 0 {
            center = PictureFramePath.center(analysis: edit.faces.analysis, frame: frame, aspect: aspect,
                                             width: Int(upright.width), height: Int(upright.height))
        }
        var shift: (sx: Double, sy: Double, zoom: Double)?
        let level = edit.steadyLevel
        if level > 0 && !outlinesOnly {
            shift = SteadyStage.shift(resources.steady(level: level), sourceTime: sourceTime)
        }
        return sourceToOutput(upright: upright, aspect: aspect, center: center, steady: shift)
    }

    /// Source pixels -> the stage's points: the source -> output transform, then the output picture's size onto `rect`
    /// (where the picture is inside the stage).
    static func sourceToStage(_ toOutput: CGAffineTransform, output: CGSize, rect: CGRect) -> CGAffineTransform {
        guard output.width > 0, output.height > 0 else { return .identity }
        return toOutput
            .concatenating(CGAffineTransform(scaleX: rect.width / output.width, y: rect.height / output.height))
            .concatenating(CGAffineTransform(translationX: rect.minX, y: rect.minY))
    }
}

/// The faces overlay's mapping for one frame: source pixels <-> stage points.
struct StageMap {
    var toStage: CGAffineTransform
    var source: CGSize

    private var hasInverse: Bool {
        abs(toStage.a * toStage.d - toStage.b * toStage.c) > 1e-9
    }

    /// A stage point as a source point in FRACTIONS of the frame, or nil when it is outside the source frame (a tap there
    /// puts nothing).
    func sourceFraction(ofStage p: CGPoint) -> CGPoint? {
        guard source.width > 0, source.height > 0, hasInverse else { return nil }
        let s = p.applying(toStage.inverted())
        let u = s.x / source.width, v = s.y / source.height
        guard u >= 0, u <= 1, v >= 0, v <= 1 else { return nil }
        return CGPoint(x: u, y: v)
    }

    /// A stage point as source PIXELS (outside the frame too: a blur's ellipse can reach past the edge).
    func sourcePixels(ofStage p: CGPoint) -> CGPoint? {
        guard hasInverse else { return nil }
        return p.applying(toStage.inverted())
    }

    /// A drag of `d` stage points as a move of the source in fractions of the frame.
    func sourceDelta(ofStage d: CGSize) -> CGSize? {
        guard source.width > 0, source.height > 0, hasInverse else { return nil }
        let inv = toStage.inverted()
        let dx = d.width * inv.a + d.height * inv.c
        let dy = d.width * inv.b + d.height * inv.d
        return CGSize(width: dx / source.width, height: dy / source.height)
    }

    /// A source ellipse (centre and radii in source pixels) on the stage.
    func stageEllipse(cx: CGFloat, cy: CGFloat, rx: CGFloat, ry: CGFloat) -> CGRect {
        let c = CGPoint(x: cx, y: cy).applying(toStage)
        let sx = abs(toStage.a), sy = abs(toStage.d)
        return CGRect(x: c.x - rx * sx, y: c.y - ry * sy, width: 2 * rx * sx, height: 2 * ry * sy)
    }
}
