import CoreImage
import CoreImage.CIFilterBuiltins
import CoreGraphics

/// The ellipse that hides a face, in pixels with the origin at the TOP-left of the frame
/// (web/src/lib/renderer.ts ellipseFor).
struct FaceEllipse: Equatable {
    var cx: CGFloat
    var cy: CGFloat
    var rx: CGFloat
    var ry: CGFloat
}

/// Draws a frame with every blur of the project on it. The same function drives the preview
/// and the export, so what you see is what you save.
enum FaceBlurRenderer {
    static let maskInner: CGFloat = 0.7
    static let maskOuter: CGFloat = 1.15
    /// Pixelate and solid have a hard edge (the web's 0.96...1.02).
    static let hardInner: CGFloat = 0.96
    static let hardOuter: CGFloat = 1.02

    /// The ellipse for a face box (fractions of the frame) in a frame of `width` x `height` pixels.
    static func ellipse(box: (cx: Float, cy: Float, w: Float, h: Float),
                        width: CGFloat, height: CGFloat, padding: Float, scale: Float) -> FaceEllipse {
        let cx = CGFloat(box.cx) * width
        let cy = (CGFloat(box.cy) - 0.06 * CGFloat(box.h)) * height
        let k = CGFloat(padding) * CGFloat(scale)
        let rx = CGFloat(box.w) * width / 2 * k
        let ry = CGFloat(box.h) * height / 2 * k * 1.18
        return FaceEllipse(cx: cx, cy: cy, rx: max(2, rx), ry: max(2, ry))
    }

    /// Every enabled track's ellipse at `frame`, top-left pixels.
    static func ellipses(tracks: [Track], frame: Int, look: Look, width: CGFloat, height: CGFloat) -> [FaceEllipse] {
        var list: [FaceEllipse] = []
        for t in tracks where !t.off {
            for b in t.blurBoxes(at: frame) {
                list.append(ellipse(box: b, width: width, height: height, padding: look.padding, scale: t.scale))
            }
        }
        return list
    }

    /// `source` is the upright frame. Returns it with all enabled tracks hidden at `frame`.
    static func render(source: CIImage, tracks: [Track], frame: Int, look: Look) -> CIImage {
        let extent = source.extent
        guard extent.width > 0, extent.height > 0, extent.width.isFinite else { return source }
        let list = ellipses(tracks: tracks, frame: frame, look: look, width: extent.width, height: extent.height)
        if list.isEmpty { return source }
        var out = source
        for e in list {
            out = hide(face: e, source: source, onto: out, extent: extent, look: look)
        }
        return out.cropped(to: extent)
    }

    private static func hide(face e: FaceEllipse, source: CIImage, onto background: CIImage,
                             extent: CGRect, look: Look) -> CIImage {
        // To CoreImage's bottom-left origin.
        let cx = extent.minX + e.cx
        let cy = extent.maxY - e.cy
        let rx = e.rx, ry = e.ry
        let r = max(rx, ry)
        let size = 2 * r
        let strength = CGFloat(look.strength)

        var sigma: CGFloat = 0
        var block: CGFloat = 0
        switch look.mode {
        case .blur: sigma = size * (0.035 + 0.075 * strength)
        case .pixelate: block = max(2, size / (16 - 9 * strength))
        case .solid: break
        }

        let reach = r * maskOuter + 3 * sigma + block + 2
        let roi = CGRect(x: cx - reach, y: cy - reach, width: 2 * reach, height: 2 * reach).intersection(extent)
        if roi.isEmpty { return background }

        // The hiding layer.
        let effect: CIImage
        switch look.mode {
        case .blur:
            let blur = CIFilter.gaussianBlur()
            blur.inputImage = source.clampedToExtent()
            blur.radius = Float(max(0.5, sigma))
            guard let blurred = blur.outputImage else { return background }
            effect = blurred.cropped(to: roi)
        case .pixelate:
            let pix = CIFilter.pixellate()
            pix.inputImage = source
            pix.center = CGPoint(x: cx, y: cy)
            pix.scale = Float(block)
            guard let p = pix.outputImage else { return background }
            effect = p.cropped(to: roi)
        case .solid:
            effect = CIImage(color: CIColor(red: 0.067, green: 0.067, blue: 0.067)).cropped(to: roi)
        }

        // The soft elliptical mask. The web hides with 1 - smoothstep(inner, outer, e) (renderer.ts COMP_FS). Here the
        // alpha falls linearly from full at inner + 0.2 * (outer - inner) to none at outer: at every e that covers at
        // least as much as the web's curve (any start from 0.12 of the way does), so iOS is never weaker. Alpha
        // only, so no colour management touches the mask.
        let edge0 = (look.mode == .blur ? maskInner : hardInner) * r
        let outer = (look.mode == .blur ? maskOuter : hardOuter) * r
        let inner = edge0 + 0.2 * (outer - edge0)
        let grad = CIFilter.radialGradient()
        grad.center = CGPoint(x: 0, y: 0)
        grad.radius0 = Float(inner)
        grad.radius1 = Float(outer)
        grad.color0 = CIColor(red: 1, green: 1, blue: 1, alpha: 1)
        grad.color1 = CIColor(red: 0, green: 0, blue: 0, alpha: 0)
        guard let g = grad.outputImage else { return background }
        let t = CGAffineTransform(translationX: cx, y: cy).scaledBy(x: rx / r, y: ry / r)
        let mask = g.transformed(by: t).cropped(to: roi)

        let blend = CIFilter.blendWithAlphaMask()
        blend.inputImage = effect
        blend.backgroundImage = background
        blend.maskImage = mask
        guard let result = blend.outputImage else { return background }
        return result
    }
}
