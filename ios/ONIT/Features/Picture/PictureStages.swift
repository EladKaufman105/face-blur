// The Picture group's render stages (FrameEffectChain.standard, in this order):
//   PictureBackgroundStage   source frame, BEFORE face blur: people / green / blue screen kept, a blur, a color or a
//                            picture behind (web renderer.ts BG_FS; A/effects/BackgroundEffect.kt). The faces are blurred
//                            over the frame with its new background, never the original (docs/parity.md).
//   PictureFrameFormatStage  AFTER face blur: crops the frame to 9:16 / 1:1 / 4:5, the window following the faces
//                            (web camera.ts reframePath / viewRect). Changes the size: RenderPipeline.outputSize agrees.
//   PictureWatermarkStage    on the final picture.
// Stages are stateless; whatever they cache (masks, the colour cube, pictures, the camera path) is behind a lock.
import CoreImage
import CoreImage.CIFilterBuiltins
import CoreGraphics

// MARK: Background

struct PictureBackgroundStage: FrameEffect {
    /// A background that is on but cannot be drawn for this frame. Preview: the picture as shot. Export: the failure is
    /// recorded (the exporter then deletes the file) and the frame is black: the original picture never reaches the output.
    static func unavailable(_ image: CIImage, _ context: FrameContext) -> CIImage {
        guard context.resources.isExport else { return image }
        context.resources.fail(.background)
        return CIImage(color: CIColor(red: 0, green: 0, blue: 0)).cropped(to: image.extent)
    }

    func apply(_ image: CIImage, context: FrameContext) -> CIImage {
        guard let pic = context.edit.picture, pic.background.active else { return image }
        let extent = image.extent
        guard extent.width > 0, extent.height > 0, extent.width.isFinite else { return image }
        let bg = pic.background

        // The matte: what is kept (people, or all but the screen).
        let fg: CIImage        // the picture's kept part, premultiplied by the matte
        let matte: CIImage     // alpha = how much of each point is kept
        switch bg.key {
        case .person:
            // Without a usable matte the PREVIEW shows the picture as shot (the alert says why); an EXPORT fails closed:
            // the stage reports it, the exporter deletes the file and says so, and the frame it gets is black, never the
            // original (see `unavailable`). The masks are the render's own (pinned when an export starts).
            guard let key = pic.maskKey, let masks = context.resources.masks(forKey: key) else { return PictureBackgroundStage.unavailable(image, context) }
            let k = masks.nearest(to: context.sourceTime, cuts: PictureMasks.cutTimes(context.edit))
            if k < 0 && masks.count > 0 {
                // A shot with no mask of its own: nothing of the picture is taken for a person, so no original
                // background shows (another shot's mask could keep some).
                matte = CIImage(color: CIColor.clear).cropped(to: extent)
            } else {
                guard k >= 0, let m = PictureBackgroundMath.personMatte(masks: masks, index: k, extent: extent) else {
                    return PictureBackgroundStage.unavailable(image, context)
                }
                matte = m
            }
            fg = image
        case .green, .blue:
            guard let keyed = PictureBackgroundMath.keyed(image, key: bg.key, tolerance: bg.tolerance) else { return PictureBackgroundStage.unavailable(image, context) }
            fg = keyed
            matte = PictureBackgroundMath.alphaOnly(keyed)
        }

        let behind = PictureBackgroundMath.fill(bg, source: image, matte: matte, extent: extent)
        let out: CIImage
        if bg.key == .person {
            let blend = CIFilter.blendWithAlphaMask()
            blend.inputImage = fg
            blend.backgroundImage = behind
            blend.maskImage = matte
            out = blend.outputImage ?? image
        } else {
            out = fg.composited(over: behind)
        }
        return out.cropped(to: extent)
    }
}

enum PictureBackgroundMath {
    /// The mask's ramp: alpha = clamp((m - lo) / (hi - lo)) with web personAlpha's smoothstep(0.38, 0.62), here linear.
    static let rampLo = 0.38
    static let rampHi = 0.62

    private static let lock = NSLock()
    private static var cubes: [String: Data] = [:]
    private static var fills: [String: CIImage] = [:]

    private static func vec(_ x: Double, _ y: Double, _ z: Double, _ w: Double) -> CIVector {
        CIVector(x: CGFloat(x), y: CGFloat(y), z: CGFloat(z), w: CGFloat(w))
    }

    /// A copy of `img` with its alpha = `a * alpha + bias`, colour channels zero.
    static func alphaFrom(_ img: CIImage, scale a: Double, bias: Double, fromRed: Bool) -> CIImage {
        let f = CIFilter.colorMatrix()
        f.inputImage = img
        f.rVector = vec(0, 0, 0, 0)
        f.gVector = vec(0, 0, 0, 0)
        f.bVector = vec(0, 0, 0, 0)
        f.aVector = fromRed ? vec(a, 0, 0, 0) : vec(0, 0, 0, a)
        f.biasVector = vec(0, 0, 0, bias)
        return f.outputImage ?? img
    }

    /// Only the alpha of `img` (colour zero).
    static func alphaOnly(_ img: CIImage) -> CIImage {
        alphaFrom(img, scale: 1, bias: 0, fromRed: false)
    }

    /// The people's matte at the frame's size: the mask (nearest in time) stretched over the frame, then the ramp.
    static func personMatte(masks: PictureMasks, index: Int, extent: CGRect) -> CIImage? {
        let data = masks.mask(index)
        let small = CIImage(bitmapData: data, bytesPerRow: masks.w, size: CGSize(width: masks.w, height: masks.h),
                            format: .R8, colorSpace: nil)
        let sx = extent.width / CGFloat(masks.w), sy = extent.height / CGFloat(masks.h)
        let big = small.clampedToExtent()
            .transformed(by: CGAffineTransform(scaleX: sx, y: sy))
            .transformed(by: CGAffineTransform(translationX: extent.minX, y: extent.minY))
            .cropped(to: extent)
        let k = 1 / (rampHi - rampLo)
        let ramp = alphaFrom(big, scale: k, bias: -rampLo * k, fromRed: true)
        let clamp = CIFilter.colorClamp()
        clamp.inputImage = ramp
        clamp.minComponents = CIVector(x: 0, y: 0, z: 0, w: 0)
        clamp.maxComponents = CIVector(x: 1, y: 1, z: 1, w: 1)
        return clamp.outputImage
    }

    // MARK: Green / blue screen

    /// The screen colour's CbCr (renderer.ts: [kr, kg, kb] = blue ? [0.1, 0.25, 0.85] : [0.15, 0.75, 0.2]).
    static func keyCbCr(_ key: PictureBgKey) -> (Double, Double) {
        let (kr, kg, kb) = key == .blue ? (0.1, 0.25, 0.85) : (0.15, 0.75, 0.2)
        return (-0.168736 * kr - 0.331264 * kg + 0.5 * kb, 0.5 * kr - 0.418688 * kg - 0.081312 * kb)
    }

    static func smoothstep(_ e0: Double, _ e1: Double, _ x: Double) -> Double {
        let t = min(1, max(0, (x - e0) / (e1 - e0)))
        return t * t * (3 - 2 * t)
    }

    /// How much of a point of colour (r, g, b) is kept in front of the screen: web fgAlpha, 0 on the screen's colour.
    static func screenAlpha(r: Double, g: Double, b: Double, key: PictureBgKey, tolerance: Double) -> Double {
        let cb = -0.168736 * r - 0.331264 * g + 0.5 * b
        let cr = 0.5 * r - 0.418688 * g - 0.081312 * b
        let (kb, kr) = keyCbCr(key)
        let dist = ((cb - kb) * (cb - kb) + (cr - kr) * (cr - kr)).squareRoot()
        let tol = 0.08 + 0.22 * tolerance
        return smoothstep(tol, tol + 0.08, dist)
    }

    /// The screen's colour reflected on the subject is taken out (renderer.ts "Spill").
    static func despill(r: Double, g: Double, b: Double, key: PictureBgKey) -> (Double, Double, Double) {
        if key == .green { return (r, min(g, max(r, b)), b) }
        return (r, g, min(b, max(r, g)))
    }

    static let cubeSize = 64

    /// A colour cube (r fastest, then g, then b) of premultiplied RGBA floats: the kept colour with the screen's spill
    /// taken out, times how much of it is kept.
    static func cubeData(key: PictureBgKey, tolerance: Double) -> Data {
        let n = cubeSize
        var floats = [Float](repeating: 0, count: n * n * n * 4)
        var o = 0
        for bi in 0..<n {
            for gi in 0..<n {
                for ri in 0..<n {
                    let r = Double(ri) / Double(n - 1), g = Double(gi) / Double(n - 1), b = Double(bi) / Double(n - 1)
                    let a = screenAlpha(r: r, g: g, b: b, key: key, tolerance: tolerance)
                    let (dr, dg, db) = despill(r: r, g: g, b: b, key: key)
                    floats[o] = Float(dr * a)
                    floats[o + 1] = Float(dg * a)
                    floats[o + 2] = Float(db * a)
                    floats[o + 3] = Float(a)
                    o += 4
                }
            }
        }
        return floats.withUnsafeBufferPointer { Data(buffer: $0) }
    }

    /// `image` with the screen taken out (premultiplied: colour times how much is kept, and that alpha).
    static func keyed(_ image: CIImage, key: PictureBgKey, tolerance: Double) -> CIImage? {
        let id = "\(key.rawValue)-\(Int((tolerance * 100).rounded()))"
        lock.lock()
        var data = cubes[id]
        lock.unlock()
        if data == nil {
            let made = cubeData(key: key, tolerance: Double(Int((tolerance * 100).rounded())) / 100)
            lock.lock()
            if cubes.count > 4 { cubes.removeAll() }
            cubes[id] = made
            lock.unlock()
            data = made
        }
        guard let cube = data else { return nil }
        let f = CIFilter.colorCubeWithColorSpace()
        f.inputImage = image
        f.cubeDimension = Float(cubeSize)
        f.cubeData = cube
        f.colorSpace = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        return f.outputImage
    }

    // MARK: What goes behind

    static func fill(_ bg: PictureBackground, source: CIImage, matte: CIImage, extent: CGRect) -> CIImage {
        switch bg.fill {
        case .color:
            return solid(bg.color, extent: extent)
        case .image:
            if let name = bg.image, let pic = picture(name, extent: extent) { return pic }
            return solid(bg.color, extent: extent)
        case .blur, .none:
            return blurred(source: source, matte: matte, extent: extent)
        }
    }

    static func solid(_ hex: String, extent: CGRect) -> CIImage {
        let (r, g, b) = PictureWatermarkLayout.rgb(hex)
        return CIImage(color: CIColor(red: CGFloat(r), green: CGFloat(g), blue: CGFloat(b))).cropped(to: extent)
    }

    /// The picked picture covering the frame, centred (renderer.ts: scale = max(w / bgW, h / bgH)).
    static func picture(_ name: String, extent: CGRect) -> CIImage? {
        let id = "\(name)-\(Int(extent.width))x\(Int(extent.height))"
        lock.lock()
        if let hit = fills[id] { lock.unlock(); return hit }
        lock.unlock()
        guard let cg = PictureStore.cgImage(name), cg.width > 0, cg.height > 0 else { return nil }
        let bw = CGFloat(cg.width), bh = CGFloat(cg.height)
        let s = max(extent.width / bw, extent.height / bh)
        let tx = extent.minX + (extent.width - bw * s) / 2, ty = extent.minY + (extent.height - bh * s) / 2
        let img = CIImage(cgImage: cg)
            .transformed(by: CGAffineTransform(scaleX: s, y: s))
            .transformed(by: CGAffineTransform(translationX: tx, y: ty))
            .cropped(to: extent)
        lock.lock()
        if fills.count > 3 { fills.removeAll() }
        fills[id] = img
        lock.unlock()
        return img
    }

    /// The picture blurred with the kept part taken out of the average (renderer.ts: "a disc of samples from the
    /// background only, so the person leaves no halo"): the source weighted by 0.03 + 0.97 * (1 - kept), blurred as
    /// premultiplied colour (so the blur averages the weighted colour and the weights alike) and divided back.
    static func blurred(source: CIImage, matte: CIImage, extent: CGRect) -> CIImage {
        let weight = alphaFrom(matte, scale: -0.97, bias: 1, fromRed: false)
        let clear = CIImage(color: CIColor(red: 0, green: 0, blue: 0, alpha: 0)).cropped(to: extent)
        let blend = CIFilter.blendWithAlphaMask()
        blend.inputImage = source
        blend.backgroundImage = clear
        blend.maskImage = weight
        guard let weighted = blend.outputImage else { return source }
        let blur = CIFilter.gaussianBlur()
        blur.inputImage = weighted.clampedToExtent()
        // The web's disc is 3% of the width in radius: about a Gaussian of half that.
        blur.radius = Float(max(1, 0.015 * Double(extent.width)))
        guard let blurred = blur.outputImage else { return source }
        // CIColorMatrix works on unpremultiplied colour (divides by the summed weights) and the alpha is set to 1.
        let opaque = CIFilter.colorMatrix()
        opaque.inputImage = blurred.cropped(to: extent)
        opaque.rVector = vec(1, 0, 0, 0)
        opaque.gVector = vec(0, 1, 0, 0)
        opaque.bVector = vec(0, 0, 1, 0)
        opaque.aVector = vec(0, 0, 0, 0)
        opaque.biasVector = vec(0, 0, 0, 1)
        return opaque.outputImage ?? source
    }
}

// MARK: Frame format

/// The virtual camera operator's path, per project (the render threads ask for a frame's centre; the path is made once
/// per analysis and format and kept behind a lock).
enum PictureFramePath {
    private struct Entry {
        var analysis: Analysis
        var aspect: PictureAspect
        var width: Int
        var height: Int
        var path: (x: [Float], y: [Float])
    }

    private static let lock = NSLock()
    /// A few entries (the most recent first): several projects (a batch, an export beside the editor) each keep theirs, so
    /// none evicts the others on every frame. An entry is used only for the very analysis, format and size it was made for.
    private static var entries: [Entry] = []
    private static let maxEntries = 4

    /// The crop window's centre (fractions of the frame) at source frame `frame`. No analysis, no faces: the middle.
    static func center(analysis: Analysis?, frame: Int, aspect: PictureAspect, width: Int, height: Int) -> (Double, Double) {
        guard let a = analysis, !a.times.isEmpty, aspect != .original else { return (0.5, 0.5) }
        lock.lock()
        defer { lock.unlock() }
        if let i = entries.firstIndex(where: { $0.aspect == aspect && $0.width == width && $0.height == height && $0.analysis == a }) {
            if i != 0 { entries.insert(entries.remove(at: i), at: 0) }
            return at(entries[0].path, frame)
        }
        let crop = PictureGeometry.cropFraction(w: Double(width), h: Double(height), ratio: aspect.ratio)
        let path = PictureGeometry.reframePath(n: a.times.count, tracks: a.tracks, cuts: a.cuts, fps: a.fps, cropW: crop.0, cropH: crop.1)
        entries.insert(Entry(analysis: a, aspect: aspect, width: width, height: height, path: path), at: 0)
        if entries.count > maxEntries { entries.removeLast(entries.count - maxEntries) }
        return at(path, frame)
    }

    private static func at(_ p: (x: [Float], y: [Float]), _ frame: Int) -> (Double, Double) {
        guard !p.x.isEmpty else { return (0.5, 0.5) }
        let i = min(max(0, frame), p.x.count - 1)
        return (Double(p.x[i]), Double(p.y[i]))
    }
}

struct PictureFrameFormatStage: FrameEffect {
    func apply(_ image: CIImage, context: FrameContext) -> CIImage {
        let aspect = context.edit.picture?.aspect ?? .original
        let extent = image.extent
        guard aspect != .original, extent.width > 0, extent.height > 0, extent.width.isFinite else { return image }
        let w = Double(extent.width), h = Double(extent.height)
        let (ow, oh) = PictureGeometry.outputSize(w: w, h: h, aspect: aspect)
        let crop = PictureGeometry.cropFraction(w: w, h: h, ratio: aspect.ratio)
        let c = PictureFramePath.center(analysis: context.edit.faces.analysis, frame: context.frameIndex, aspect: aspect,
                                        width: Int(w), height: Int(h))
        let r = PictureGeometry.pixelRect(w: w, h: h, outW: ow, outH: oh, crop: crop, center: c)
        // To CoreImage's bottom-left origin; the crop is exactly the output size (edge pixels fill a 1 px rounding gap).
        let ci = CGRect(x: extent.minX + CGFloat(r.minX), y: extent.maxY - CGFloat(r.maxY), width: CGFloat(ow), height: CGFloat(oh))
        return image.clampedToExtent().cropped(to: ci)
            .transformed(by: CGAffineTransform(translationX: -ci.minX, y: -ci.minY))
    }
}

// MARK: Watermark

struct PictureWatermarkStage: FrameEffect {
    func apply(_ image: CIImage, context: FrameContext) -> CIImage {
        guard let wm = context.edit.picture?.watermark, wm.isOn else { return image }
        let extent = image.extent
        guard extent.width >= 1, extent.height >= 1, extent.width.isFinite else { return image }
        guard let overlay = PictureWatermarkRender.overlay(wm, width: Int(extent.width.rounded()), height: Int(extent.height.rounded())) else { return image }
        let moved = overlay.image.transformed(by: CGAffineTransform(translationX: extent.minX, y: extent.minY))
        return moved.composited(over: image).cropped(to: extent)
    }
}
