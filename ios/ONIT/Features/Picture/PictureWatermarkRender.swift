// Draws the watermark (a line of text or a logo) as web/src/lib/watermark.ts `drawWatermark`: CoreText for the text,
// CoreGraphics for the looks (shadow, outline, box). The drawing is a small transparent picture placed on the frame
// (cached per watermark and frame size: the render threads ask for it on every frame, behind a lock).
import Foundation
import CoreImage
import CoreText
import CoreGraphics

struct PictureWatermarkOverlay {
    /// In CoreImage's coordinates (bottom-left origin), at the frame's size.
    var image: CIImage
}

enum PictureWatermarkRender {
    private struct Key: Equatable {
        var wm: PictureWatermark
        var width: Int
        var height: Int
    }

    private static let lock = NSLock()
    private static var cached: [(key: Key, overlay: PictureWatermarkOverlay)] = []

    /// The overlay for `wm` on a `width` x `height` frame, or nil when there is nothing to draw.
    static func overlay(_ wm: PictureWatermark, width: Int, height: Int) -> PictureWatermarkOverlay? {
        guard wm.isOn, width > 0, height > 0 else { return nil }
        let key = Key(wm: wm, width: width, height: height)
        lock.lock()
        if let hit = cached.first(where: { $0.key == key }) { lock.unlock(); return hit.overlay }
        lock.unlock()
        guard let made = make(wm, width: width, height: height) else { return nil }
        lock.lock()
        cached.append((key, made))
        if cached.count > 3 { cached.removeFirst() }
        lock.unlock()
        return made
    }

    /// The overlay as a bitmap of the watermark's own area (with the frame's coordinates), for the tests as well.
    static func drawn(_ wm: PictureWatermark, width: Int, height: Int) -> (image: CGImage, origin: CGPoint)? {
        guard wm.isOn, width > 0, height > 0 else { return nil }
        let W = Double(width), H = Double(height)
        let opacity = min(1, max(0, wm.opacity))
        if let name = wm.image {
            guard let logo = PictureStore.cgImage(name), logo.width > 0, logo.height > 0 else { return nil }
            let r = PictureWatermarkLayout.logoRect(width: W, height: H, position: wm.position, size: wm.size,
                                                    logoWidth: Double(logo.width), logoHeight: Double(logo.height))
            let area = region(r.insetBy(dx: -2, dy: -2), width: W, height: H)
            return render(area: area) { ctx in
                ctx.setAlpha(CGFloat(opacity))
                ctx.interpolationQuality = .high
                ctx.saveGState()
                ctx.translateBy(x: r.minX, y: r.maxY)
                ctx.scaleBy(x: 1, y: -1)
                ctx.draw(logo, in: CGRect(x: 0, y: 0, width: r.width, height: r.height))
                ctx.restoreGState()
            }
        }
        let text = wm.text.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.isEmpty { return nil }
        let short = min(W, H)
        let fontSize = CGFloat(short * 0.04 * wm.size)
        let font = PictureFonts.ctFont(id: wm.font, weight: wm.weight, round: wm.round, size: fontSize)
        // The colour comes from the context (fill, or stroke for the outline pass), not from CoreText's own default.
        let attrs: [NSAttributedString.Key: Any] = [
            NSAttributedString.Key(kCTFontAttributeName as String): font,
            NSAttributedString.Key(kCTForegroundColorFromContextAttributeName as String): true,
        ]
        let line = CTLineCreateWithAttributedString(NSAttributedString(string: text, attributes: attrs))
        let tw = CTLineGetTypographicBounds(line, nil, nil, nil)
        let asc = Double(CTFontGetAscent(font)), desc = Double(CTFontGetDescent(font))
        let t = PictureWatermarkLayout.text(width: W, height: H, position: wm.position, size: wm.size, look: wm.look,
                                            tw: tw, asc: asc, desc: desc)
        let fs = t.fontSize
        // Everything that can be drawn: the text's area, the box, the shadow's and the outline's reach.
        let ink = CGRect(x: t.x - t.pad, y: t.baseline - asc - t.pad, width: tw + 2 * t.pad, height: asc + desc + 2 * t.pad)
        let area = region(ink.insetBy(dx: CGFloat(-fs * 0.6), dy: CGFloat(-fs * 0.6)), width: W, height: H)
        let col = PictureWatermarkLayout.rgb(wm.color)
        let contrast: (Double, Double, Double) = PictureWatermarkLayout.contrastIsBlack(wm.color) ? (0, 0, 0) : (1, 1, 1)
        return render(area: area) { ctx in
            ctx.setAlpha(CGFloat(opacity))
            let srgb = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
            func color(_ c: (Double, Double, Double), _ a: Double = 1) -> CGColor {
                CGColor(colorSpace: srgb, components: [CGFloat(c.0), CGFloat(c.1), CGFloat(c.2), CGFloat(a)]) ?? CGColor(gray: 1, alpha: 1)
            }
            ctx.textMatrix = CGAffineTransform(scaleX: 1, y: -1)
            ctx.textPosition = CGPoint(x: t.x, y: t.baseline)
            switch wm.look {
            case .shadow:
                ctx.setShadow(offset: CGSize(width: 0, height: -fs * 0.04), blur: CGFloat(fs * 0.24),
                              color: color((0, 0, 0), min(1, opacity * 0.8)))
            case .outline:
                ctx.setLineJoin(.round)
                ctx.setLineWidth(CGFloat(fs * 0.14))
                ctx.setStrokeColor(color(contrast))
                ctx.setTextDrawingMode(.stroke)
                CTLineDraw(line, ctx)
            case .box:
                if let b = t.box {
                    ctx.saveGState()
                    ctx.setAlpha(CGFloat(opacity * 0.6))
                    ctx.setFillColor(color(contrast))
                    let rad = CGFloat(t.radius)
                    ctx.addPath(CGPath(roundedRect: b, cornerWidth: min(rad, b.width / 2), cornerHeight: min(rad, b.height / 2), transform: nil))
                    ctx.fillPath()
                    ctx.restoreGState()
                }
            case .plain:
                break
            }
            ctx.setTextDrawingMode(.fill)
            ctx.setFillColor(color(col))
            ctx.textPosition = CGPoint(x: t.x, y: t.baseline)
            CTLineDraw(line, ctx)
        }
    }

    /// `rect` inside the frame, whole pixels.
    private static func region(_ rect: CGRect, width: Double, height: Double) -> CGRect {
        let r = rect.intersection(CGRect(x: 0, y: 0, width: width, height: height))
        if r.isNull || r.isEmpty { return CGRect(x: 0, y: 0, width: 1, height: 1) }
        let x0 = floor(r.minX), y0 = floor(r.minY), x1 = ceil(r.maxX), y1 = ceil(r.maxY)
        return CGRect(x: x0, y: y0, width: max(1, x1 - x0), height: max(1, y1 - y0))
    }

    /// Runs `draw` in a transparent bitmap covering `area` (top-left frame coordinates), with the frame's own
    /// top-left coordinates as the drawing's (y down).
    private static func render(area: CGRect, draw: (CGContext) -> Void) -> (image: CGImage, origin: CGPoint)? {
        let w = Int(area.width), h = Int(area.height)
        guard w > 0, h > 0, w <= 16384, h <= 16384 else { return nil }
        let space = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        guard let ctx = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: 0, space: space,
                                  bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return nil }
        ctx.setAllowsAntialiasing(true)
        ctx.setShouldAntialias(true)
        ctx.setShouldSmoothFonts(false)
        // Frame coordinates (y down) -> this bitmap (y up).
        ctx.translateBy(x: -area.minX, y: CGFloat(h) + area.minY)
        ctx.scaleBy(x: 1, y: -1)
        draw(ctx)
        guard let img = ctx.makeImage() else { return nil }
        return (img, area.origin)
    }

    private static func make(_ wm: PictureWatermark, width: Int, height: Int) -> PictureWatermarkOverlay? {
        guard let d = drawn(wm, width: width, height: height) else { return nil }
        // To CoreImage's coordinates: the bitmap's lower-left corner.
        let originY = Double(height) - Double(d.origin.y) - Double(d.image.height)
        let ci = CIImage(cgImage: d.image).transformed(by: CGAffineTransform(translationX: d.origin.x, y: CGFloat(originY)))
        return PictureWatermarkOverlay(image: ci)
    }
}
