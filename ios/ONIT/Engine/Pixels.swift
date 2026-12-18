// Pixel helpers of the detection engine: a tight BGRA image, vImage scaling and the rotation that
// makes a frame upright. Everything here is module-internal with unique names.
import Foundation
import Accelerate
import CoreGraphics

/// A BGRA 8-bit image with no row padding (rowBytes = width * 4).
final class BGRAImage {
    let width: Int
    let height: Int
    let data: UnsafeMutablePointer<UInt8>

    var rowBytes: Int { return width * 4 }

    init(width: Int, height: Int) {
        self.width = width
        self.height = height
        data = UnsafeMutablePointer<UInt8>.allocate(capacity: max(1, width * height * 4))
        data.initialize(repeating: 0, count: max(1, width * height * 4))
    }

    deinit {
        data.deallocate()
    }

    func clear() {
        data.update(repeating: 0, count: width * height * 4)
    }
}

enum Orientation {
    /// How to turn the stored frame upright: clockwise quarter turns (0, 90, 180, 270), then an optional horizontal mirror.
    /// From the video track's preferredTransform.
    static func of(_ t: CGAffineTransform) -> (rotation: Int, mirror: Bool) {
        let a = Double(t.a), b = Double(t.b), c = Double(t.c), d = Double(t.d)
        let mirror = a * d - b * c < 0
        let deg = mirror ? atan2(b, -a) * 180 / Double.pi : atan2(b, a) * 180 / Double.pi
        var q = Int((deg / 90).rounded()) * 90
        q = ((q % 360) + 360) % 360
        return (q, mirror)
    }
}

enum Resample {
    /// Scales a BGRA region to another with vImage (Lanczos). Returns false on a vImage error.
    @discardableResult
    static func scale(src: UnsafeMutableRawPointer, srcW: Int, srcH: Int, srcRowBytes: Int,
                      dst: UnsafeMutableRawPointer, dstW: Int, dstH: Int, dstRowBytes: Int) -> Bool {
        if srcW < 1 || srcH < 1 || dstW < 1 || dstH < 1 { return false }
        var s = vImage_Buffer(data: src, height: vImagePixelCount(srcH), width: vImagePixelCount(srcW), rowBytes: srcRowBytes)
        var d = vImage_Buffer(data: dst, height: vImagePixelCount(dstH), width: vImagePixelCount(dstW), rowBytes: dstRowBytes)
        let err = vImageScale_ARGB8888(&s, &d, nil, vImage_Flags(kvImageHighQualityResampling))
        return err == vImage_Error(kvImageNoError)
    }

    /// `src` stretched to the size of `dst`.
    static func scale(_ src: BGRAImage, into dst: BGRAImage) {
        scale(src: UnsafeMutableRawPointer(src.data), srcW: src.width, srcH: src.height, srcRowBytes: src.rowBytes,
              dst: UnsafeMutableRawPointer(dst.data), dstW: dst.width, dstH: dst.height, dstRowBytes: dst.rowBytes)
    }

    /// Writes `src` (stored orientation) to `dst` (upright, outW x outH): scaled, then turned by `rotation`
    /// clockwise quarter turns and mirrored if asked. `scratch` receives the scaled picture before the turn.
    static func upright(src: UnsafeMutableRawPointer, srcW: Int, srcH: Int, srcRowBytes: Int,
                        rotation: Int, mirror: Bool, scratch: BGRAImage?, dst: BGRAImage) {
        if rotation == 0 {
            scale(src: src, srcW: srcW, srcH: srcH, srcRowBytes: srcRowBytes,
                  dst: UnsafeMutableRawPointer(dst.data), dstW: dst.width, dstH: dst.height, dstRowBytes: dst.rowBytes)
        } else if let sc = scratch {
            scale(src: src, srcW: srcW, srcH: srcH, srcRowBytes: srcRowBytes,
                  dst: UnsafeMutableRawPointer(sc.data), dstW: sc.width, dstH: sc.height, dstRowBytes: sc.rowBytes)
            turn(sc, rotation: rotation, into: dst)
        }
        if mirror { mirrorRows(dst) }
    }

    /// Clockwise quarter turns of `s` into `d` (d's size must be s's, swapped for 90 and 270).
    private static func turn(_ s: BGRAImage, rotation: Int, into d: BGRAImage) {
        let sw = s.width, sh = s.height
        let sp = UnsafeMutableRawPointer(s.data).assumingMemoryBound(to: UInt32.self)
        let dp = UnsafeMutableRawPointer(d.data).assumingMemoryBound(to: UInt32.self)
        switch rotation {
        case 90:
            // upright (x, y) comes from stored (sx = y, sy = sh - 1 - x)
            let dw = sh, dh = sw
            for y in 0..<dh {
                let drow = y * dw
                for x in 0..<dw {
                    dp[drow + x] = sp[(sh - 1 - x) * sw + y]
                }
            }
        case 270:
            // upright (x, y) comes from stored (sx = sw - 1 - y, sy = x)
            let dw = sh, dh = sw
            for y in 0..<dh {
                let drow = y * dw
                let sx = sw - 1 - y
                for x in 0..<dw {
                    dp[drow + x] = sp[x * sw + sx]
                }
            }
        default:
            // 180
            for y in 0..<sh {
                let srow = (sh - 1 - y) * sw
                let drow = y * sw
                for x in 0..<sw {
                    dp[drow + x] = sp[srow + (sw - 1 - x)]
                }
            }
        }
    }

    private static func mirrorRows(_ img: BGRAImage) {
        let w = img.width
        let p = UnsafeMutableRawPointer(img.data).assumingMemoryBound(to: UInt32.self)
        for y in 0..<img.height {
            let row = y * w
            var a = 0, b = w - 1
            while a < b {
                let t = p[row + a]
                p[row + a] = p[row + b]
                p[row + b] = t
                a += 1
                b -= 1
            }
        }
    }
}
