// Finding the people in a frame, as web/src/lib/seg.ts: PP-HumanSeg (Core ML, PeopleSeg.mlpackage) takes a 192 x 192
// square, so a wide (or tall) frame is covered by three overlapping square tiles blended with feathered edges. The masks
// of the sampled frames are then steadied over time by `PictureMaskSmoother` (seg.ts MaskSmoother: median of five, eased
// into the previous mask wherever the picture did not change).
import Foundation
import CoreML
import CoreGraphics

enum PicturePeopleMath {
    static let side = 192

    /// The model's person probability `p` (192 x 192) sampled bilinearly at (x, y) (seg.ts `sample`).
    static func sample(_ p: [Float], _ x0: Double, _ y0: Double) -> Double {
        let n = Double(side)
        let x = max(0, min(n - 1.001, x0))
        let y = max(0, min(n - 1.001, y0))
        let xi = Int(x), yi = Int(y)
        let fx = x - Double(xi), fy = y - Double(yi)
        let i = yi * side + xi
        return Double(p[i]) * (1 - fx) * (1 - fy) + Double(p[i + 1]) * fx * (1 - fy)
            + Double(p[i + side]) * (1 - fx) * fy + Double(p[i + side + 1]) * fx * fy
    }

    /// Each tile's weights along the tiling axis: 1 in the middle, falling to 0 over the outer quarter, except at the
    /// frame's edges (seg.ts `tileWeights`).
    static func tileWeights(side s: Int, tiles: Int) -> [[Float]] {
        func ramp(_ i: Int) -> Double { min(1, Double(min(i + 1, s - i)) / (Double(s) * 0.25)) }
        var out: [[Float]] = []
        for k in 0..<tiles {
            var v = [Float](repeating: 0, count: s)
            for i in 0..<s {
                let edge = (k == 0 && Double(i) < Double(s) / 2) || (k == tiles - 1 && Double(i) >= Double(s) / 2)
                v[i] = edge ? 1 : Float(ramp(i))
            }
            out.append(v)
        }
        return out
    }

    /// How many square looks cover a `w` x `h` frame (1 when nearly square, else 3).
    static func tileCount(w: Double, h: Double) -> Int {
        let s = min(w, h), long = max(w, h)
        return long < s * 1.2 ? 1 : 3
    }

    /// Person probability over the frame at `mw` x `mh` (the frame's shape): one look when it's nearly square, else
    /// three overlapping square tiles (seg.ts `people`). `infer(x, y, side)` is the model on the square of the frame
    /// at (x, y) of that side, in the frame's pixels: 192 x 192 probabilities.
    static func people(w: Double, h: Double, mw: Int, mh: Int, infer: (Double, Double, Double) -> [Float]) -> [Float] {
        var out = [Float](repeating: 0, count: mw * mh)
        let sd = min(w, h), long = max(w, h)
        let wide = w >= h
        let tiles = tileCount(w: w, h: h)
        let n = Double(side)
        if tiles == 1 {
            let p = infer((w - sd) / 2, (h - sd) / 2, sd)
            for y in 0..<mh {
                for x in 0..<mw {
                    out[y * mw + x] = Float(sample(p, (Double(x) + 0.5) / Double(mw) * n - 0.5, (Double(y) + 0.5) / Double(mh) * n - 0.5))
                }
            }
            return out
        }
        // In mask pixels: the tile's side and where each starts along the long axis.
        let mSide = wide ? mh : mw
        let mLong = wide ? mw : mh
        let ws = tileWeights(side: mSide, tiles: tiles)
        var sum = [Float](repeating: 0, count: mw * mh)
        for k in 0..<tiles {
            let off = PictureGeometry.jsRound(((long - sd) * Double(k)) / Double(tiles - 1))
            let p = infer(wide ? off : 0, wide ? 0 : off, sd)
            let mOff = Int(PictureGeometry.jsRound(Double((mLong - mSide) * k) / Double(tiles - 1)))
            let wk = ws[k]
            for j in 0..<mSide {
                for i in 0..<mSide {
                    let x = wide ? mOff + i : i
                    let y = wide ? j : mOff + j
                    if x < 0 || y < 0 || x >= mw || y >= mh { continue }
                    let along = wide ? i : j
                    let v = sample(p, (Double(i) + 0.5) / Double(mSide) * n - 0.5, (Double(j) + 0.5) / Double(mSide) * n - 0.5)
                    let q = y * mw + x
                    out[q] = Float(Double(out[q]) + v * Double(wk[along]))
                    sum[q] = Float(Double(sum[q]) + Double(wk[along]))
                }
            }
        }
        for i in 0..<out.count {
            out[i] = Float(Double(out[i]) / max(1e-6, Double(sum[i])))
        }
        return out
    }
}

/// The masks steadied over time (seg.ts `MaskSmoother`): the model looks at each frame on its own, so its masks shimmer
/// even when nothing moves. Each stored mask is the per-pixel median of its frame's and two neighbours on each side,
/// eased into the previous stored mask wherever the picture didn't change. A mask comes out two frames late; `flush`
/// gives the rest (at a cut, at the end).
final class PictureMaskSmoother {
    private static let half = 2
    private static let motion = 6.0
    private static let stillKeep = 0.95
    private static let movingKeep = 0.3

    private struct Pending {
        var index: Int
        var mask: [Float]
        var gray: [Float]
    }

    private var pending: [Pending] = []
    private var next = 0
    private var outPrev: [Float]?
    private var grayPrev: [Float]?
    private let n: Int
    private let onMask: (Int, [UInt8]) -> Void

    init(n: Int, onMask: @escaping (Int, [UInt8]) -> Void) {
        self.n = n
        self.onMask = onMask
    }

    func add(index: Int, mask: [Float], gray: [Float], newShot: Bool) {
        if newShot {
            flush()
            outPrev = nil
            grayPrev = nil
        }
        pending.append(Pending(index: index, mask: mask, gray: gray))
        while next + PictureMaskSmoother.half < pending.count {
            store(next)
            next += 1
        }
        while next > PictureMaskSmoother.half {
            pending.removeFirst()
            next -= 1
        }
    }

    func flush() {
        while next < pending.count {
            store(next)
            next += 1
        }
        pending = []
        next = 0
    }

    private func store(_ k: Int) {
        let f = pending[k]
        let lo = max(0, k - PictureMaskSmoother.half)
        let hi = min(pending.count - 1, k + PictureMaskSmoother.half)
        let m = hi - lo + 1
        var v = [Float](repeating: 0, count: m)
        var out = [UInt8](repeating: 0, count: n)
        var cur = [Float](repeating: 0, count: n)
        let prev = outPrev, gp = grayPrev
        for i in 0..<n {
            for j in 0..<m { v[j] = pending[lo + j].mask[i] }
            v.sort()
            var med: Double = m % 2 == 1 ? Double(v[m >> 1]) : (Double(v[m / 2 - 1]) + Double(v[m / 2])) / 2
            if let prev = prev, let gp = gp {
                let a = min(1, abs(Double(f.gray[i]) - Double(gp[i])) / PictureMaskSmoother.motion)
                let keep = PictureMaskSmoother.stillKeep * (1 - a) + PictureMaskSmoother.movingKeep * a
                med = med * (1 - keep) + Double(prev[i]) * keep
            }
            cur[i] = Float(med)
            out[i] = UInt8(max(0, min(255, PictureGeometry.jsRound(med * 255))))
        }
        outPrev = cur
        grayPrev = f.gray
        onMask(f.index, out)
    }
}

/// An 8-bit BGRA picture with no row padding (the frame as looked at, long side 576).
struct PicturePixels {
    var width: Int
    var height: Int
    var bgra: [UInt8]
}

enum PicturePeopleError: Error {
    case modelMissing
    case failed(String)
}

/// PP-HumanSeg on Core ML. One instance per run (the model is not shared between threads).
final class PicturePeopleFinder {
    private let model: MLModel
    private var input = [Float](repeating: 0, count: 3 * PicturePeopleMath.side * PicturePeopleMath.side)

    init() throws {
        guard let url = Bundle.main.url(forResource: "PeopleSeg", withExtension: "mlmodelc") else {
            throw PicturePeopleError.modelMissing
        }
        let config = MLModelConfiguration()
        // Float32 on the CPU and the GPU, as the face models (the Neural Engine runs half precision).
        config.computeUnits = .cpuAndGPU
        model = try MLModel(contentsOf: url, configuration: config)
    }

    /// The model on a 192 x 192 planar RGB tensor (x / 127.5 - 1) already in `input`; the person channel's probabilities.
    private func run() throws -> [Float] {
        let s = PicturePeopleMath.side
        let n = s * s
        let shape: [NSNumber] = [1, 3, NSNumber(value: s), NSNumber(value: s)]
        let array = try MLMultiArray(shape: shape, dataType: .float32)
        let dst = array.dataPointer.assumingMemoryBound(to: Float.self)
        input.withUnsafeBufferPointer { src in dst.update(from: src.baseAddress!, count: 3 * n) }
        let provider = try MLDictionaryFeatureProvider(dictionary: ["x": MLFeatureValue(multiArray: array)])
        let result = try model.prediction(from: provider)
        guard let out = result.featureValue(for: "mask")?.multiArrayValue else {
            throw PicturePeopleError.failed("no output")
        }
        // 1 x 2 x 192 x 192: channel 1 is "person" (after the model's softmax). Read through the strides.
        let st = out.strides.map { $0.intValue }
        guard st.count == 4, out.shape.count == 4 else { throw PicturePeopleError.failed("shape") }
        var person = [Float](repeating: 0, count: n)
        if out.dataType == .float32 {
            let p = out.dataPointer.assumingMemoryBound(to: Float.self)
            for y in 0..<s { for x in 0..<s { person[y * s + x] = p[st[1] + y * st[2] + x * st[3]] } }
        } else {
            for y in 0..<s { for x in 0..<s {
                person[y * s + x] = out[[0, 1, NSNumber(value: y), NSNumber(value: x)]].floatValue
            } }
        }
        return person
    }

    /// The model on the square of `px` at (x, y) of side `side` (the picture's pixels): the square is resampled to
    /// 192 x 192 (averaging a few bilinear samples per target pixel when it shrinks) and fed as RGB, (v / 255 - 0.5) / 0.5.
    func infer(_ px: PicturePixels, x: Double, y: Double, side: Double) throws -> [Float] {
        let s = PicturePeopleMath.side
        let n = s * s
        let k = side / Double(s)
        let sub = max(1, min(4, Int(k.rounded(.up))))
        let w = px.width, h = px.height
        px.bgra.withUnsafeBufferPointer { buf in
            for j in 0..<s {
                for i in 0..<s {
                    var r = 0.0, g = 0.0, b = 0.0
                    for sj in 0..<sub {
                        for si in 0..<sub {
                            let fx = x + (Double(i) + (Double(si) + 0.5) / Double(sub)) * k - 0.5
                            let fy = y + (Double(j) + (Double(sj) + 0.5) / Double(sub)) * k - 0.5
                            let cx = min(Double(w - 1), max(0, fx)), cy = min(Double(h - 1), max(0, fy))
                            let x0 = Int(cx), y0 = Int(cy)
                            let x1 = min(w - 1, x0 + 1), y1 = min(h - 1, y0 + 1)
                            let ax = cx - Double(x0), ay = cy - Double(y0)
                            let w00 = (1 - ax) * (1 - ay), w10 = ax * (1 - ay), w01 = (1 - ax) * ay, w11 = ax * ay
                            let o00 = (y0 * w + x0) * 4, o10 = (y0 * w + x1) * 4, o01 = (y1 * w + x0) * 4, o11 = (y1 * w + x1) * 4
                            b += w00 * Double(buf[o00]) + w10 * Double(buf[o10]) + w01 * Double(buf[o01]) + w11 * Double(buf[o11])
                            g += w00 * Double(buf[o00 + 1]) + w10 * Double(buf[o10 + 1]) + w01 * Double(buf[o01 + 1]) + w11 * Double(buf[o11 + 1])
                            r += w00 * Double(buf[o00 + 2]) + w10 * Double(buf[o10 + 2]) + w01 * Double(buf[o01 + 2]) + w11 * Double(buf[o11 + 2])
                        }
                    }
                    let c = Double(sub * sub)
                    let q = j * s + i
                    input[q] = Float(r / c / 127.5 - 1)
                    input[n + q] = Float(g / c / 127.5 - 1)
                    input[2 * n + q] = Float(b / c / 127.5 - 1)
                }
            }
        }
        return try run()
    }

    /// Person probability over the picture at `mw` x `mh` (the picture's shape).
    func people(_ px: PicturePixels, mw: Int, mh: Int) throws -> [Float] {
        var failure: Error?
        let out = PicturePeopleMath.people(w: Double(px.width), h: Double(px.height), mw: mw, mh: mh) { x, y, side in
            do { return try self.infer(px, x: x, y: y, side: side) } catch {
                failure = error
                return [Float](repeating: 0, count: PicturePeopleMath.side * PicturePeopleMath.side)
            }
        }
        if let f = failure { throw f }
        return out
    }
}
