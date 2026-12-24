// The face detector: port of web/src/lib/detector.ts FaceDetector (CPU path) and web/src/lib/yunet.ts Yunet / YunetFull.
// RetinaFace fine pass + coarse pass, YuNet at 640, fusion, and the crop re-check ("verify") of uncertain faces; with a
// sensitivity above 0 the lower candidate pool's extra faces; in Extended the tiled fine pass at the frame's own size (tiles.ts);
// for Fast, YuNet at the frame's full size (FaceYuNetFull, the hybrid's stream). The models are the web's (models/), converted to Core ML float32
// by ios/scripts/convert_models.py (checked there against ONNX Runtime on the originals).
import Foundation
import Accelerate
import CoreML

final class FaceEngine {
    private static let steps: [Int] = [8, 16, 32]
    private static let minSizes: [[Double]] = [[16, 32], [64, 128], [256, 512]]
    private static let meanB: Float = 104, meanG: Float = 117, meanR: Float = 123

    private let retina: DualModel
    private let yunet: DualModel
    /// YuNet with open input sizes (Fast detection's stream), loaded when first needed.
    private var yunetFullModel: DualModel? = nil
    private var yunetFullTensor: UnsafeMutablePointer<Float>? = nil
    private var yunetFullCapacity = 0
    private var fineImage: BGRAImage? = nil
    private var tileImage: BGRAImage? = nil
    /// Tiles run (not flat) over the engine's life, for the stats.
    private(set) var tilesRun = 0
    /// Where the detections' time goes, summed over the engine's life (the statistics panel), in nanoseconds.
    struct Timing {
        var fine: UInt64 = 0, coarse: UInt64 = 0, yunet: UInt64 = 0, crop: UInt64 = 0
        var crops = 0
    }
    private(set) var timing = Timing()

    private var priorCache: [Int: [Float]] = [:]
    private var tensor: UnsafeMutablePointer<Float>
    private var tensorCapacity: Int
    private let yunetTensor: UnsafeMutablePointer<Float>
    private let yunetImage = BGRAImage(width: DetectConst.YUNET_SIDE, height: DetectConst.YUNET_SIDE)
    private let cropImage = BGRAImage(width: DetectConst.VERIFY_SIDE, height: DetectConst.VERIFY_SIDE)
    private var coarseImage: BGRAImage? = nil

    private let rfThreshold = DetectConst.RF_THRESHOLD
    private let ynThreshold = DetectConst.YUNET_THRESHOLD

    init() throws {
        guard let rfURL = Bundle.main.url(forResource: "FaceRetina", withExtension: "mlmodelc") else {
            throw AnalyzeError.modelMissing("FaceRetina")
        }
        guard let ynURL = Bundle.main.url(forResource: "FaceYuNet", withExtension: "mlmodelc") else {
            throw AnalyzeError.modelMissing("FaceYuNet")
        }
        let r: DualModel
        let y: DualModel
        do {
            // The CPU and the GPU; the CPU alone in the background (DualModel).
            r = try DualModel(contentsOf: rfURL)
            y = try DualModel(contentsOf: ynURL)
        } catch {
            throw AnalyzeError.readFailed("could not load the face models: \(error)")
        }
        retina = r
        yunet = y
        let capacity = 3 * 1024 * 1024
        tensorCapacity = capacity
        tensor = UnsafeMutablePointer<Float>.allocate(capacity: capacity)
        let ys = DetectConst.YUNET_SIDE
        yunetTensor = UnsafeMutablePointer<Float>.allocate(capacity: 3 * ys * ys)
    }

    deinit {
        tensor.deallocate()
        yunetTensor.deallocate()
        yunetFullTensor?.deallocate()
    }

    // MARK: detection

    /// What one detection is asked to do (web: the detector's side, sensitivity and tiling).
    struct Run {
        /// The fine pass's long side: a frame more than 5 % bigger is shrunk to it first (the CPU's 960; Fast's 640).
        var side: Int = DetectConst.CPU_SIDE
        /// 0...100 (steps of 5): above 0 the lower candidate pool's extra faces are found too.
        var sensitivity: Int = 0
        /// Extended detection: the same frame at its own size (1920 px at most), cut into tiles (Tiles.swift). Nil: no tiles.
        var native: BGRAImage? = nil
    }

    /// The faces of one frame: the default ones, and the extra ones (a sensitivity above 0, the tiles' faces), both re-checked on a crop.
    struct Found {
        var faces: [Det]
        var extras: [Det]
    }

    /// The faces on `src`, the frame already at the fine pass's size (long side CPU_SIDE at most, each side a
    /// multiple of 32): as fractions of the frame, uncertain ones re-checked on a crop.
    func detect(_ src: BGRAImage) throws -> [Det] {
        return try detect(src, run: Run()).faces
    }

    /// The faces on `frame` as web FaceDetector.detect finds them: the frame is shrunk to `run.side` when it is over 5 % bigger.
    func detect(_ frame: BGRAImage, run: Run) throws -> Found {
        let src = Double(max(frame.width, frame.height)) > Double(run.side) * 1.05 ? resize(frame, side: run.side) : frame
        let more = run.sensitivity > 0
        let ynThr: Float = more ? min(ynThreshold, DetectConst.POOL_YUNET) : ynThreshold
        var rfPool: [Det]? = more ? [] : nil
        var out: [Det] = []
        // Below ~800 px the fine pass's biggest anchors (512 px) already cover the biggest faces.
        let big = max(src.width, src.height) > 800
        var mark = DispatchTime.now().uptimeNanoseconds
        out.append(contentsOf: try runRetina(src, threshold: rfThreshold, minBox: 0, pool: &rfPool))
        timing.fine &+= DispatchTime.now().uptimeNanoseconds - mark
        if big {
            mark = DispatchTime.now().uptimeNanoseconds
            let coarse = shrink(src)
            out.append(contentsOf: try runRetina(coarse, threshold: rfThreshold, minBox: DetectConst.COARSE_MIN_BOX, pool: &rfPool))
            timing.coarse &+= DispatchTime.now().uptimeNanoseconds - mark
        }
        // Extended: the frame's own size in tiles (their faces are only ever extra detections).
        var tilePool: [Det] = []
        if let native = run.native {
            tilePool = try tilePass(native, fine: run.side,
                                    threshold: more ? min(rfThreshold, DetectConst.POOL_RF) : rfThreshold, ynThreshold: ynThr,
                                    yunetOnly: more ? DetectConst.POOL_YUNET_ONLY : DetectConst.FUSE_YUNET_ONLY)
        }
        let rf = Fusion.nmsIou(out, 0.4)
        mark = DispatchTime.now().uptimeNanoseconds
        let ynAll = try runYunet(src, threshold: ynThr)
        timing.yunet &+= DispatchTime.now().uptimeNanoseconds - mark
        let yn = more ? ynAll.filter { $0.score >= ynThreshold } : ynAll
        var kept = Fusion.fuse(rf, yn)
        // The uncertain ones (the tracker counts them from 0.4, but they aren't clear by themselves), the lowest scores first, at most 12.
        let cutF = DetectConst.DEFAULT_CUT, clear = DetectConst.CLEAR
        var idx: [Int] = []
        for (i, d) in kept.enumerated() where d.score >= cutF && d.score < clear { idx.append(i) }
        idx.sort { (a, b) -> Bool in
            if kept[a].score != kept[b].score { return kept[a].score < kept[b].score }
            return a < b
        }
        try verify(src, &kept, Array(idx.prefix(12)))
        var extras: [Det] = []
        if let pool = rfPool {
            let cut = Sensitivity.cut(fraction: Sensitivity.fraction(run.sensitivity))
            extras = Sensitivity.extras(kept: kept, pool: Fusion.fuse(pool, ynAll, yunetOnly: DetectConst.POOL_YUNET_ONLY), cut: cut)
            // Re-checked too: the default faces the tracker now counts (from the cut, under its own 0.4), and the likeliest extra ones.
            var low: [Int] = []
            for (i, d) in kept.enumerated() where Double(d.score) >= cut && d.score < cutF { low.append(i) }
            low.sort { (a, b) -> Bool in
                if kept[a].score != kept[b].score { return kept[a].score > kept[b].score }
                return a < b
            }
            try verify(src, &kept, Array(low.prefix(DetectConst.MAX_EXTRA_CHECKS)))
            try verify(src, &extras, Sensitivity.likeliest(extras, DetectConst.MAX_EXTRA_CHECKS))
        }
        // The tiles' faces that neither the default detection nor the pool has, re-checked on a crop of the frame at its own size.
        if let native = run.native, !tilePool.isEmpty {
            let cut = Sensitivity.cut(fraction: Sensitivity.fraction(run.sensitivity))
            var found = Tiles.extras(kept: kept, seen: extras, found: tilePool, cut: cut, same: Sensitivity.sameFaceIou)
            let likely = Sensitivity.likeliest(found, Tiles.maxChecks)
            var at = 0
            while at < likely.count {
                try verify(native, &found, Array(likely[at..<min(likely.count, at + 12)]))
                at += 12
            }
            extras.append(contentsOf: found)
        }
        return Found(faces: kept, extras: extras)
    }

    /// `frame` shrunk to a long side of `side` (web FaceDetector.resize: each side a multiple of 32).
    private func resize(_ frame: BGRAImage, side: Int) -> BGRAImage {
        let w = Double(frame.width), h = Double(frame.height)
        let s = Double(side) / max(w, h)
        let cw = max(32, Int((w * s / 32 + 0.5).rounded(.down)) * 32)
        let ch = max(32, Int((h * s / 32 + 0.5).rounded(.down)) * 32)
        if fineImage == nil || fineImage!.width != cw || fineImage!.height != ch { fineImage = BGRAImage(width: cw, height: ch) }
        Resample.scale(frame, into: fineImage!)
        return fineImage!
    }

    /// The tiles of `native` (Tiles.plan for a fine pass of `fine` px), each at the frame's own size: RetinaFace and YuNet fused as a whole frame's are;
    /// their faces as fractions of the frame. A flat tile (letterbox bars, padding) is skipped.
    private func tilePass(_ native: BGRAImage, fine: Int, threshold: Float, ynThreshold: Float, yunetOnly: Float) throws -> [Det] {
        let fw = native.width, fh = native.height
        var out: [Det] = []
        for t in Tiles.plan(fw, fh, fine: fine) {
            let real = (w: min(t.w, fw - t.x), h: min(t.h, fh - t.y))
            if real.w < 1 || real.h < 1 { continue }
            if tileImage == nil || tileImage!.width != t.w || tileImage!.height != t.h { tileImage = BGRAImage(width: t.w, height: t.h) }
            let tile = tileImage!
            tile.clear()
            var lo = 255.0, hi = 0.0
            for y in 0..<real.h {
                let srcRow = native.data + (t.y + y) * native.rowBytes + t.x * 4
                let dstRow = tile.data + y * tile.rowBytes
                dstRow.update(from: srcRow, count: real.w * 4)
                var j = 0
                for _ in 0..<real.w {
                    let l = 0.299 * Double(srcRow[j + 2]) + 0.587 * Double(srcRow[j + 1]) + 0.114 * Double(srcRow[j])
                    if l < lo { lo = l }
                    if l > hi { hi = l }
                    j += 4
                }
            }
            if Tiles.isFlat(lo: lo, hi: hi) { continue }
            tilesRun += 1
            var noPool: [Det]? = nil
            let rf = try runRetina(tile, threshold: threshold, minBox: 0, pool: &noPool)
            let yn = try runYunet(tile, threshold: ynThreshold)
            out.append(contentsOf: Tiles.tileDets(Fusion.fuse(rf, yn, yunetOnly: yunetOnly), t, real: real, fw: fw, fh: fh))
        }
        return out
    }

    private func shrink(_ frame: BGRAImage) -> BGRAImage {
        let w = Double(frame.width), h = Double(frame.height)
        let s = Double(DetectConst.COARSE_SIDE) / max(w, h)
        let cw = max(32, Int((w * s / 32 + 0.5).rounded(.down)) * 32)
        let ch = max(32, Int((h * s / 32 + 0.5).rounded(.down)) * 32)
        if coarseImage == nil || coarseImage!.width != cw || coarseImage!.height != ch {
            coarseImage = BGRAImage(width: cw, height: ch)
        }
        let c = coarseImage!
        Resample.scale(frame, into: c)
        return c
    }

    /// Re-checks the faces `dets[i]` for the `indices` (in that order) on a centered square crop twice the face's size, 192 px:
    /// sets their `verify` to the best RetinaFace score of a face found near the crop's center.
    private func verify(_ frame: BGRAImage, _ dets: inout [Det], _ indices: [Int]) throws {
        if indices.isEmpty { return }
        let S = DetectConst.VERIFY_SIDE
        let w = Double(frame.width), h = Double(frame.height)
        let started = DispatchTime.now().uptimeNanoseconds
        defer {
            timing.crop &+= DispatchTime.now().uptimeNanoseconds - started
            timing.crops += indices.count
        }
        for i in indices {
            let d = dets[i]
            let cx = Double(d.cx) * w, cy = Double(d.cy) * h
            let r = max(Double(d.w) * w, Double(d.h) * h)
            drawCrop(frame, x0: cx - r, y0: cy - r, size: 2 * r)
            let px = S * S
            ensureTensor(3 * px)
            fillPlanarBGR(tensor, cropImage, subtractMean: true)
            let (loc, conf) = try inferRetina(count: 3 * px, height: S, width: S)
            let found = decodeRetina(loc: loc, conf: conf, iw: S, ih: S, threshold: 0.05, minBox: 0)
            var best: Float = 0
            let Sd = Double(S)
            for v in found {
                if abs(Double(v.cx) * Sd - Sd / 2) < Sd * 0.25 && abs(Double(v.cy) * Sd - Sd / 2) < Sd * 0.25 && Double(v.w) * Sd > Sd * 0.2 {
                    best = max(best, v.score)
                }
            }
            dets[i].verify = best
        }
    }

    /// The square at (x0, y0) of side `size` of `frame` drawn into the crop image, black where it is outside the frame.
    private func drawCrop(_ frame: BGRAImage, x0: Double, y0: Double, size: Double) {
        cropImage.clear()
        let S = cropImage.width
        let k = Double(S) / size
        let ix0 = max(0, Int(floor(x0))), ix1 = min(frame.width, Int(ceil(x0 + size)))
        let iy0 = max(0, Int(floor(y0))), iy1 = min(frame.height, Int(ceil(y0 + size)))
        if ix1 <= ix0 || iy1 <= iy0 { return }
        let dx0 = max(0, min(S, Int(((Double(ix0) - x0) * k).rounded())))
        let dx1 = max(0, min(S, Int(((Double(ix1) - x0) * k).rounded())))
        let dy0 = max(0, min(S, Int(((Double(iy0) - y0) * k).rounded())))
        let dy1 = max(0, min(S, Int(((Double(iy1) - y0) * k).rounded())))
        if dx1 <= dx0 || dy1 <= dy0 { return }
        let srcPtr = UnsafeMutableRawPointer(frame.data + iy0 * frame.rowBytes + ix0 * 4)
        let dstPtr = UnsafeMutableRawPointer(cropImage.data + dy0 * cropImage.rowBytes + dx0 * 4)
        Resample.scale(src: srcPtr, srcW: ix1 - ix0, srcH: iy1 - iy0, srcRowBytes: frame.rowBytes,
                       dst: dstPtr, dstW: dx1 - dx0, dstH: dy1 - dy0, dstRowBytes: cropImage.rowBytes)
    }

    // MARK: RetinaFace

    private func ensureTensor(_ count: Int) {
        if count <= tensorCapacity { return }
        tensor.deallocate()
        tensorCapacity = count
        tensor = UnsafeMutablePointer<Float>.allocate(capacity: tensorCapacity)
    }

    /// The image's pixels as the model's planar BGR minus the mean (or as they are for YuNet).
    private func fillPlanarBGR(_ out: UnsafeMutablePointer<Float>, _ img: BGRAImage, subtractMean: Bool) {
        let n = img.width * img.height
        let p = img.data
        let mb: Float = subtractMean ? FaceEngine.meanB : 0
        let mg: Float = subtractMean ? FaceEngine.meanG : 0
        let mr: Float = subtractMean ? FaceEngine.meanR : 0
        var j = 0
        for i in 0..<n {
            out[i] = Float(p[j]) - mb
            out[n + i] = Float(p[j + 1]) - mg
            out[2 * n + i] = Float(p[j + 2]) - mr
            j += 4
        }
    }

    /// `pool` set (a sensitivity above 0): also gets the faces from the pool's lower threshold, decoded from the same run.
    private func runRetina(_ img: BGRAImage, threshold: Float, minBox: Float, pool: inout [Det]?) throws -> [Det] {
        let w = img.width, h = img.height
        ensureTensor(3 * w * h)
        fillPlanarBGR(tensor, img, subtractMean: true)
        let (loc, conf) = try inferRetina(count: 3 * w * h, height: h, width: w)
        let dets = decodeRetina(loc: loc, conf: conf, iw: w, ih: h, threshold: threshold, minBox: minBox)
        if pool != nil {
            pool!.append(contentsOf: decodeRetina(loc: loc, conf: conf, iw: w, ih: h, threshold: min(threshold, DetectConst.POOL_RF), minBox: minBox))
        }
        return dets
    }

    private func inferRetina(count: Int, height: Int, width: Int) throws -> ([Float], [Float]) {
        precondition(height % 32 == 0 && width % 32 == 0, "RetinaFace needs sides that are multiples of 32")
        do {
            let outputs = try FaceEngine.predict(retina, tensor, height: height, width: width)
            guard let locV = outputs.featureValue(for: "loc")?.multiArrayValue,
                  let confV = outputs.featureValue(for: "conf")?.multiArrayValue else {
                throw AnalyzeError.readFailed("RetinaFace outputs missing")
            }
            return (FaceEngine.floats(locV), FaceEngine.floats(confV))
        } catch let e as AnalyzeError {
            throw e
        } catch {
            throw AnalyzeError.readFailed("RetinaFace failed: \(error)")
        }
    }

    /// Runs `model` on the planar float32 tensor at `data` (1 x 3 x height x width, not copied).
    static func predict(_ model: DualModel, _ data: UnsafeMutablePointer<Float>, height: Int, width: Int) throws -> MLFeatureProvider {
        let shape: [NSNumber] = [1, 3, NSNumber(value: height), NSNumber(value: width)]
        let strides: [NSNumber] = [NSNumber(value: 3 * height * width), NSNumber(value: height * width), NSNumber(value: width), 1]
        let array = try MLMultiArray(dataPointer: UnsafeMutableRawPointer(data), shape: shape, dataType: .float32,
                                     strides: strides, deallocator: nil)
        let input = try MLDictionaryFeatureProvider(dictionary: ["input": MLFeatureValue(multiArray: array)])
        return try model.prediction(from: input)
    }

    /// The elements of `a` in row-major order of its shape, whatever its strides or element type.
    static func floats(_ a: MLMultiArray) -> [Float] {
        let shape = a.shape.map { $0.intValue }
        let strides = a.strides.map { $0.intValue }
        let count = shape.reduce(1, *)
        var out = [Float](repeating: 0, count: count)
        if count == 0 { return out }
        // Contiguous row-major strides?
        var contiguous = true
        var expect = 1
        for d in stride(from: shape.count - 1, through: 0, by: -1) {
            if shape[d] > 1 && strides[d] != expect { contiguous = false; break }
            expect *= shape[d]
        }
        if a.dataType == .float32 {
            let p = a.dataPointer.assumingMemoryBound(to: Float.self)
            if contiguous {
                out.withUnsafeMutableBufferPointer { dst in
                    dst.baseAddress!.update(from: p, count: count)
                }
                return out
            }
            var idx = [Int](repeating: 0, count: shape.count)
            for k in 0..<count {
                var off = 0
                for d in 0..<shape.count { off += idx[d] * strides[d] }
                out[k] = p[off]
                var d = shape.count - 1
                while d >= 0 {
                    idx[d] += 1
                    if idx[d] < shape[d] { break }
                    idx[d] = 0
                    d -= 1
                }
            }
            return out
        }
        // Other element types (not expected from these float32 models): one element at a time.
        var idx = [Int](repeating: 0, count: shape.count)
        for k in 0..<count {
            out[k] = a[idx.map { NSNumber(value: $0) }].floatValue
            var d = shape.count - 1
            while d >= 0 {
                idx[d] += 1
                if idx[d] < shape[d] { break }
                idx[d] = 0
                d -= 1
            }
        }
        return out
    }

    /// RetinaFace anchors, order: level, row, column, size (as detector.ts priors).
    private func priors(h: Int, w: Int) -> [Float] {
        let key = w * 100_000 + h
        if let p = priorCache[key] { return p }
        var list: [Float] = []
        let wd = Double(w), hd = Double(h)
        for k in 0..<FaceEngine.steps.count {
            let step = FaceEngine.steps[k]
            let sd = Double(step)
            let fh = Int(ceil(hd / sd)), fw = Int(ceil(wd / sd))
            for i in 0..<fh {
                for j in 0..<fw {
                    for ms in FaceEngine.minSizes[k] {
                        list.append(Float((Double(j) + 0.5) * sd / wd))
                        list.append(Float((Double(i) + 0.5) * sd / hd))
                        list.append(Float(ms / wd))
                        list.append(Float(ms / hd))
                    }
                }
            }
        }
        priorCache[key] = list
        return list
    }

    private func decodeRetina(loc: [Float], conf: [Float], iw: Int, ih: Int, threshold: Float, minBox: Float) -> [Det] {
        let pri = priors(h: ih, w: iw)
        let n = pri.count / 4
        if loc.count < n * 4 || conf.count < n * 2 { return [] }
        let thr = decimalDouble(threshold)
        let minB = Double(minBox)
        let iwd = Double(iw), ihd = Double(ih)
        var raw: [Det] = []
        for i in 0..<n {
            let score = Double(conf[i * 2 + 1])
            if score < thr { continue }
            let px = Double(pri[i * 4]), py = Double(pri[i * 4 + 1]), pw = Double(pri[i * 4 + 2]), ph = Double(pri[i * 4 + 3])
            let cx = px + Double(loc[i * 4]) * 0.1 * pw
            let cy = py + Double(loc[i * 4 + 1]) * 0.1 * ph
            let bw = pw * exp(Double(loc[i * 4 + 2]) * 0.2)
            let bh = ph * exp(Double(loc[i * 4 + 3]) * 0.2)
            if min(bw * iwd, bh * ihd) < minB { continue }
            raw.append(Det(cx: Float(cx), cy: Float(cy), w: Float(bw), h: Float(bh), score: conf[i * 2 + 1], verify: 0))
        }
        return Fusion.nmsIou(raw, 0.4)
    }

    // MARK: YuNet

    /// YuNet on `frame` (the app runs it at 640 px at most): the frame in the top left corner of a black 640 x 640 input.
    private func runYunet(_ frame: BGRAImage, threshold: Float) throws -> [Det] {
        let S = DetectConst.YUNET_SIDE
        let s = min(1.0, Double(S) / Double(max(frame.width, frame.height)))
        let w = max(16, Int((Double(frame.width) * s + 0.5).rounded(.down)))
        let h = max(16, Int((Double(frame.height) * s + 0.5).rounded(.down)))
        yunetImage.clear()
        if w == frame.width && h == frame.height {
            // At its own size (a tile, a small frame): the pixels as they are, as the web's canvas draws them.
            for y in 0..<h {
                (yunetImage.data + y * yunetImage.rowBytes).update(from: frame.data + y * frame.rowBytes, count: w * 4)
            }
        } else {
            Resample.scale(src: UnsafeMutableRawPointer(frame.data), srcW: frame.width, srcH: frame.height, srcRowBytes: frame.rowBytes,
                           dst: UnsafeMutableRawPointer(yunetImage.data), dstW: w, dstH: h, dstRowBytes: yunetImage.rowBytes)
        }
        fillPlanarBGR(yunetTensor, yunetImage, subtractMean: false)
        let names = ["cls_8", "cls_16", "cls_32", "obj_8", "obj_16", "obj_32", "bbox_8", "bbox_16", "bbox_32"]
        do {
            let outputs = try FaceEngine.predict(yunet, yunetTensor, height: S, width: S)
            var arrays: [String: [Float]] = [:]
            for n in names {
                guard let v = outputs.featureValue(for: n)?.multiArrayValue else { throw AnalyzeError.readFailed("YuNet output \(n) missing") }
                arrays[n] = FaceEngine.floats(v)
            }
            let levels = Fusion.YunetLevels(
                cls: [arrays["cls_8"]!, arrays["cls_16"]!, arrays["cls_32"]!],
                obj: [arrays["obj_8"]!, arrays["obj_16"]!, arrays["obj_32"]!],
                bbox: [arrays["bbox_8"]!, arrays["bbox_16"]!, arrays["bbox_32"]!])
            return Fusion.decodeYunet(levels, w: w, h: h, threshold: threshold)
        } catch let e as AnalyzeError {
            throw e
        } catch {
            throw AnalyzeError.readFailed("YuNet failed: \(error)")
        }
    }

    // MARK: YuNet at the frame's full size (Fast detection's stream)

    /// Loads the full-size YuNet if it is not loaded yet (Fast detection asks first, so a missing model fails before the video is read).
    /// Throws AnalyzeError.modelMissing("FaceYuNetFull") when the model is not in the app.
    func loadYunetFull() throws {
        if yunetFullModel != nil { return }
        guard let url = Bundle.main.url(forResource: "FaceYuNetFull", withExtension: "mlmodelc") else {
            throw AnalyzeError.modelMissing("FaceYuNetFull")
        }
        do {
            yunetFullModel = try DualModel(contentsOf: url)
        } catch {
            throw AnalyzeError.readFailed("could not load the full-size YuNet: \(error)")
        }
    }

    /// YuNet on `frame` at its own size, nothing scaled (web YunetFull): the frame in the top left corner of an input padded to a
    /// multiple of 32 with black, as OpenCV's FaceDetectorYN pads it. Faces as fractions of the frame, scores from `threshold`.
    func yunetFull(_ frame: BGRAImage, threshold: Float) throws -> [Det] {
        try loadYunetFull()
        let w = frame.width, h = frame.height
        let pw = max(32, (w + 31) / 32 * 32), ph = max(32, (h + 31) / 32 * 32)
        let need = 3 * pw * ph
        if yunetFullTensor == nil || yunetFullCapacity < need {
            yunetFullTensor?.deallocate()
            yunetFullTensor = UnsafeMutablePointer<Float>.allocate(capacity: need)
            yunetFullCapacity = need
        }
        let t = yunetFullTensor!
        t.initialize(repeating: 0, count: need)
        let plane = pw * ph
        for y in 0..<h {
            let row = frame.data + y * frame.rowBytes
            var j = 0
            for x in 0..<w {
                let o = y * pw + x
                t[o] = Float(row[j])
                t[plane + o] = Float(row[j + 1])
                t[2 * plane + o] = Float(row[j + 2])
                j += 4
            }
        }
        let names = ["cls_8", "cls_16", "cls_32", "obj_8", "obj_16", "obj_32", "bbox_8", "bbox_16", "bbox_32"]
        do {
            let outputs = try FaceEngine.predict(yunetFullModel!, t, height: ph, width: pw)
            var arrays: [String: [Float]] = [:]
            for n in names {
                guard let v = outputs.featureValue(for: n)?.multiArrayValue else { throw AnalyzeError.readFailed("YuNet output \(n) missing") }
                arrays[n] = FaceEngine.floats(v)
            }
            let levels = Fusion.YunetLevels(
                cls: [arrays["cls_8"]!, arrays["cls_16"]!, arrays["cls_32"]!],
                obj: [arrays["obj_8"]!, arrays["obj_16"]!, arrays["obj_32"]!],
                bbox: [arrays["bbox_8"]!, arrays["bbox_16"]!, arrays["bbox_32"]!])
            return Fusion.decodeYunet(levels, w: w, h: h, threshold: threshold, side: pw, sideH: ph)
        } catch let e as AnalyzeError {
            throw e
        } catch {
            throw AnalyzeError.readFailed("YuNet (full size) failed: \(error)")
        }
    }
}
