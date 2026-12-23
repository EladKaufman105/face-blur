// What a project's picture may show in the lists (A/project/ThumbPrivacy.kt, the web's `safeThumb`): a project with
// face blur, or with face blur asked for and not finished, never shows a bare or partly covered face. iOS covers the
// picture when it is drawn (the stored thumb.jpg is the first frame as it is, beside the video it came from).
import SwiftUI
import UIKit

enum ThumbUse: Equatable {
    /// The stored picture as it is: no blurs and no detection waiting.
    case picture
    /// The picture with every blur drawn on it.
    case covered([FaceEllipse])
    /// So coarse that no face in it can be seen.
    case coarse
    /// No picture at all.
    case placeholder
}

enum ThumbPrivacy {
    /// How many of the video's first frames' blurs are covered on the picture.
    static let frames = 30
    /// A blur that starts this soon after the picture's frame (time 0) still counts as covering it, seconds.
    static let lead = 0.15
    private static let cells = 4
    private static let grow: CGFloat = 1.15
    private static let coarseCells = 5
    private static let coarseWidth = 96

    /// `ellipses` are in fractions of the frame's width and height.
    static func use(_ faces: FacesEdit) -> ThumbUse {
        if faces.faceBlurPending { return .placeholder }
        guard let a = faces.analysis, !a.tracks.isEmpty else { return .picture }
        return complete(a) ? .covered(ellipses(a, look: faces.look)) : .coarse
    }

    /// Every blur that is on has a box on the picture's own frame or right after. All blurs off: not complete.
    static func complete(_ a: Analysis) -> Bool {
        let on = a.tracks.filter { !$0.off }
        if on.isEmpty { return a.tracks.isEmpty }
        let start = a.times.first ?? 0
        var leading: [Int] = []
        for (i, t) in a.times.enumerated() {
            if t - start > lead { break }
            leading.append(i)
        }
        return on.allSatisfy { t in leading.contains { t.box(at: $0) != nil } }
    }

    static func ellipses(_ a: Analysis, look: Look) -> [FaceEllipse] {
        var out: [FaceEllipse] = []
        for i in 0..<frames {
            // (In a frame of 1 x 1 the renderer's 2 px floor would swallow the picture: a large frame, then fractions.)
            let side: CGFloat = 10000
            for e in FaceBlurRenderer.ellipses(tracks: a.tracks, frame: i, look: look, width: side, height: side) {
                out.append(FaceEllipse(cx: e.cx / side, cy: e.cy / side, rx: e.rx / side, ry: e.ry / side))
            }
        }
        return out
    }

    /// The average colour of the pixels (0xAARRGGBB) in [x0, x1) x [y0, y1).
    private static func average(_ src: [UInt32], _ w: Int, _ x0: Int, _ y0: Int, _ x1: Int, _ y1: Int) -> UInt32 {
        var r = 0, g = 0, b = 0, n = 0
        for y in y0..<max(y0, y1) {
            for x in x0..<max(x0, x1) {
                let c = src[y * w + x]
                r += Int((c >> 16) & 0xff)
                g += Int((c >> 8) & 0xff)
                b += Int(c & 0xff)
                n += 1
            }
        }
        if n == 0 { return 0xff00_0000 }
        return 0xff00_0000 | UInt32(r / n) << 16 | UInt32(g / n) << 8 | UInt32(b / n)
    }

    /// Covers every ellipse (a little larger than asked) with a mosaic of at most `cells` blocks across.
    static func cover(_ pixels: inout [UInt32], width w: Int, height h: Int, faces: [FaceEllipse]) {
        if faces.isEmpty { return }
        let src = pixels
        for f in faces {
            let cx = f.cx * CGFloat(w), cy = f.cy * CGFloat(h)
            let rx = max(1, f.rx * CGFloat(w) * grow), ry = max(1, f.ry * CGFloat(h) * grow)
            let left = Int((cx - rx).rounded(.down)), top = Int((cy - ry).rounded(.down))
            let cell = max(1, Int((2 * max(rx, ry) / CGFloat(cells)).rounded(.up)))
            var by = top
            while CGFloat(by) < cy + ry {
                var bx = left
                while CGFloat(bx) < cx + rx {
                    let x0 = max(0, bx), y0 = max(0, by)
                    let x1 = min(w, bx + cell), y1 = min(h, by + cell)
                    if x0 < x1 && y0 < y1 {
                        let color = average(src, w, x0, y0, x1, y1)
                        for y in y0..<y1 {
                            for x in x0..<x1 {
                                let dx = (CGFloat(x) + 0.5 - cx) / rx, dy = (CGFloat(y) + 0.5 - cy) / ry
                                if dx * dx + dy * dy <= 1 { pixels[y * w + x] = color }
                            }
                        }
                    }
                    bx += cell
                }
                by += cell
            }
        }
    }

    /// The picture from a grid `coarseCells` wide, enlarged smoothly: colours, and nothing to recognize.
    static func coarse(_ src: [UInt32], width w: Int, height h: Int) -> (pixels: [UInt32], width: Int, height: Int) {
        let gw = min(coarseCells, w)
        let gh = min(h, max(1, Int((Double(gw) * Double(h) / Double(w)).rounded())))
        var grid = [UInt32](repeating: 0, count: gw * gh)
        for i in 0..<grid.count {
            let x = i % gw, y = i / gw
            grid[i] = average(src, w, x * w / gw, y * h / gh, (x + 1) * w / gw, (y + 1) * h / gh)
        }
        let outW = coarseWidth
        let outH = max(1, Int((Double(outW) * Double(h) / Double(w)).rounded()))
        var out = [UInt32](repeating: 0, count: outW * outH)
        for y in 0..<outH {
            let gy = min(Double(gh - 1), max(0, (Double(y) + 0.5) * Double(gh) / Double(outH) - 0.5))
            let y0 = Int(gy), y1 = min(gh - 1, Int(gy) + 1)
            for x in 0..<outW {
                let gx = min(Double(gw - 1), max(0, (Double(x) + 0.5) * Double(gw) / Double(outW) - 0.5))
                let x0 = Int(gx), x1 = min(gw - 1, Int(gx) + 1)
                var c: UInt32 = 0xff00_0000
                for shift in [UInt32(16), 8, 0] {
                    func at(_ i: Int, _ j: Int) -> Double { Double((grid[j * gw + i] >> shift) & 0xff) }
                    let a = at(x0, y0) + (at(x1, y0) - at(x0, y0)) * (gx - Double(x0))
                    let b = at(x0, y1) + (at(x1, y1) - at(x0, y1)) * (gx - Double(x0))
                    c |= UInt32((a + (b - a) * (gy - Double(y0))).rounded()) << shift
                }
                out[y * outW + x] = c
            }
        }
        return (out, outW, outH)
    }

    private static let bitmapInfo = CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue

    private static func pixels(of image: CGImage) -> [UInt32]? {
        let w = image.width, h = image.height
        guard w > 0, h > 0 else { return nil }
        var out = [UInt32](repeating: 0, count: w * h)
        let ok = out.withUnsafeMutableBytes { raw -> Bool in
            guard let c = CGContext(data: raw.baseAddress, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4,
                                    space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: bitmapInfo) else { return false }
            c.draw(image, in: CGRect(x: 0, y: 0, width: w, height: h))
            return true
        }
        return ok ? out : nil
    }

    private static func picture(_ pixels: [UInt32], width w: Int, height h: Int) -> UIImage? {
        var copy = pixels
        let image = copy.withUnsafeMutableBytes { raw -> CGImage? in
            CGContext(data: raw.baseAddress, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4,
                      space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: bitmapInfo)?.makeImage()
        }
        return image.map { UIImage(cgImage: $0) }
    }

    /// The picture as it may be shown. Anything that goes wrong: no picture (never the bare one).
    static func image(_ raw: UIImage, use: ThumbUse) -> UIImage? {
        switch use {
        case .picture: return raw
        case .placeholder: return nil
        case .covered(let faces):
            guard let cg = raw.cgImage, var px = pixels(of: cg) else { return nil }
            cover(&px, width: cg.width, height: cg.height, faces: faces)
            return picture(px, width: cg.width, height: cg.height)
        case .coarse:
            guard let cg = raw.cgImage, let px = pixels(of: cg) else { return nil }
            let c = coarse(px, width: cg.width, height: cg.height)
            return picture(c.pixels, width: c.width, height: c.height)
        }
    }

    /// Reads the stored picture and makes it safe, off the main thread. A project that is not known: nothing.
    static func load(_ url: URL, faces: FacesEdit?) async -> UIImage? {
        guard let faces = faces else { return nil }
        return await Task.detached(priority: .utility) { () -> UIImage? in
            let use = ThumbPrivacy.use(faces)
            guard use != .placeholder, let data = try? Data(contentsOf: url), let raw = UIImage(data: data) else { return nil }
            return ThumbPrivacy.image(raw, use: use)
        }.value
    }
}

/// A project's picture as it may be shown (a film icon when there is none). A picture made for other blurs than the
/// project has now is never shown, not even while the new one is made.
struct ProjectThumb: View {
    let url: URL?
    let faces: FacesEdit?
    @State private var made: Made?

    private struct Key: Equatable {
        var url: URL?
        var use: ThumbUse?
    }

    private struct Made {
        var key: Key
        var image: UIImage?
    }

    var body: some View {
        let key = Key(url: url, use: faces.map { ThumbPrivacy.use($0) })
        Group {
            if let m = made, m.key == key, let image = m.image {
                Image(uiImage: image).resizable().scaledToFill()
            } else {
                Image(systemName: "film").foregroundColor(Pal.muted)
            }
        }
        .task(id: key) {
            guard let u = key.url else { return }
            made = Made(key: key, image: await ThumbPrivacy.load(u, faces: faces))
        }
    }
}
