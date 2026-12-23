// Port of web/src/lib/flow.ts: pyramidal Lucas-Kanade optical flow on small grayscale frames (OpenCV's calcOpticalFlowPyrLK in the
// Android app), for following a hand-placed blur (Engine/BlurFollower.swift). Float32 images like the web's Float32Array.
import Foundation

/// A grayscale image, values 0...255.
struct GrayImage {
    var w: Int
    var h: Int
    var d: [Float]
}

enum Flow {
    /// Gray from BGRA pixels (Rec. 601 weights), as the web's `toGray` does from RGBA.
    static func toGray(bgra px: UnsafePointer<UInt8>, w: Int, h: Int) -> GrayImage {
        var d = [Float](repeating: 0, count: w * h)
        for i in 0..<(w * h) {
            // JS: 0.299 * r + 0.587 * g + 0.114 * b in Double, stored as Float32.
            let v = 0.299 * Double(px[i * 4 + 2]) + 0.587 * Double(px[i * 4 + 1]) + 0.114 * Double(px[i * 4])
            d[i] = Float(v)
        }
        return GrayImage(w: w, h: h, d: d)
    }

    /// Gray from 8-bit gray.
    static func fromBytes(_ b: [UInt8], w: Int, h: Int) -> GrayImage {
        return GrayImage(w: w, h: h, d: b.map { Float($0) })
    }

    /// The image and `levels - 1` halvings of it (each a 2x2 average).
    static func pyramid(_ g: GrayImage, levels: Int = 3) -> [GrayImage] {
        var out = [g]
        if levels > 1 {
            for _ in 1..<levels {
                let p = out[out.count - 1]
                let w = p.w >> 1, h = p.h >> 1
                if w < 16 || h < 16 { break }
                var d = [Float](repeating: 0, count: w * h)
                for y in 0..<h {
                    let r0 = 2 * y * p.w, r1 = r0 + p.w
                    for x in 0..<w {
                        let a = r0 + 2 * x, b = r1 + 2 * x
                        // (p[a] + p[a+1] + p[b] + p[b+1]) * 0.25 in Float32 arithmetic order: JS adds in Double then stores Float32.
                        let s = Double(p.d[a]) + Double(p.d[a + 1]) + Double(p.d[b]) + Double(p.d[b + 1])
                        d[y * w + x] = Float(s * 0.25)
                    }
                }
                out.append(GrayImage(w: w, h: h, d: d))
            }
        }
        return out
    }

    /// Bilinear sample at (x, y), clamped to the image.
    @inline(__always)
    private static func at(_ g: GrayImage, _ xIn: Double, _ yIn: Double) -> Double {
        var x = xIn, y = yIn
        let maxX = Double(g.w) - 1.001, maxY = Double(g.h) - 1.001
        if x < 0 { x = 0 } else if x > maxX { x = maxX }
        if y < 0 { y = 0 } else if y > maxY { y = maxY }
        let x0 = Int(x), y0 = Int(y)
        let fx = x - Double(x0), fy = y - Double(y0)
        let i = y0 * g.w + x0
        let a = Double(g.d[i]), b = Double(g.d[i + 1]), c = Double(g.d[i + g.w]), e = Double(g.d[i + g.w + 1])
        return a + (b - a) * fx + (c - a) * fy + (a - b - c + e) * fx * fy
    }

    /// Where each point (x, y pairs, level-0 pixels) of `prev` went in `cur`. `half`: half the window (7: 15x15). Points that can't be followed get ok = false.
    static func lk(_ prev: [GrayImage], _ cur: [GrayImage], _ pts: [Float], half: Int = 7, iters: Int = 12) -> (out: [Float], ok: [Bool]) {
        let n = pts.count / 2
        var out = [Float](repeating: 0, count: pts.count)
        var ok = [Bool](repeating: false, count: n)
        let levels = min(prev.count, cur.count)
        let side = 2 * half + 1
        var ix = [Float](repeating: 0, count: side * side)
        var iy = [Float](repeating: 0, count: side * side)
        var iv = [Float](repeating: 0, count: side * side)
        for k in 0..<n {
            var gx = 0.0, gy = 0.0
            var good = true
            var l = levels - 1
            while l >= 0 {
                defer { l -= 1 }
                let s = 1.0 / Double(1 << l)
                let P = prev[l], C = cur[l]
                let px = Double(pts[2 * k]) * s, py = Double(pts[2 * k + 1]) * s
                var a11 = 0.0, a12 = 0.0, a22 = 0.0
                var m = 0
                for dy in -half...half {
                    for dx in -half...half {
                        let x = px + Double(dx), y = py + Double(dy)
                        let v = at(P, x, y)
                                                // (The sums use the Double values, as the web's do; only the stored arrays are Float32.)
                        let gxv = (at(P, x + 1, y) - at(P, x - 1, y)) * 0.5
                        let gyv = (at(P, x, y + 1) - at(P, x, y - 1)) * 0.5
                        ix[m] = Float(gxv); iy[m] = Float(gyv); iv[m] = Float(v)
                        a11 += gxv * gxv; a12 += gxv * gyv; a22 += gyv * gyv
                        m += 1
                    }
                }
                let det = a11 * a22 - a12 * a12
                let minEig = (a11 + a22 - ((a11 - a22) * (a11 - a22) + 4 * a12 * a12).squareRoot()) / 2 / Double(side * side)
                if det < 1e-6 || minEig < 1e-3 { good = false; break }
                var vx = 0.0, vy = 0.0
                for _ in 0..<iters {
                    var b1 = 0.0, b2 = 0.0
                    m = 0
                    for dy in -half...half {
                        for dx in -half...half {
                            let diff = Double(iv[m]) - at(C, px + Double(dx) + gx + vx, py + Double(dy) + gy + vy)
                            b1 += diff * Double(ix[m]); b2 += diff * Double(iy[m])
                            m += 1
                        }
                    }
                    let ex = (a22 * b1 - a12 * b2) / det
                    let ey = (a11 * b2 - a12 * b1) / det
                    vx += ex; vy += ey
                    if ex * ex + ey * ey < 0.0004 { break }
                }
                if l > 0 { gx = 2 * (gx + vx); gy = 2 * (gy + vy) } else { gx += vx; gy += vy }
            }
            let x = Double(pts[2 * k]) + gx, y = Double(pts[2 * k + 1]) + gy
            out[2 * k] = Float(x)
            out[2 * k + 1] = Float(y)
            ok[k] = good && x >= 0 && y >= 0 && x < Double(prev[0].w) && y < Double(prev[0].h)
        }
        return (out, ok)
    }

    /// Followed both ways: points whose way back lands within a pixel of where they began.
    static func lkChecked(_ prev: [GrayImage], _ cur: [GrayImage], _ pts: [Float]) -> (out: [Float], ok: [Bool]) {
        var fwd = lk(prev, cur, pts)
        let back = lk(cur, prev, fwd.out)
        let n = pts.count / 2
        for k in 0..<n {
            if !fwd.ok[k] || !back.ok[k] { fwd.ok[k] = false; continue }
            let dx = Double(back.out[2 * k]) - Double(pts[2 * k]), dy = Double(back.out[2 * k + 1]) - Double(pts[2 * k + 1])
            if dx * dx + dy * dy >= 1 { fwd.ok[k] = false }
        }
        return fwd
    }

    static func median(_ v: [Double]) -> Double {
        if v.isEmpty { return 0 }
        let s = v.sorted()
        let n = s.count
        return n % 2 == 1 ? s[n >> 1] : (s[n / 2 - 1] + s[n / 2]) / 2
    }
}
