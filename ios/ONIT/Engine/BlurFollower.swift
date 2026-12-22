// Follows a blur placed by hand: port of web/src/workers/follow.worker.ts `follow` (the Android app's ManualTracker). The median optical
// flow (pyramidal Lucas-Kanade, Core/Flow.swift) of a grid of points inside the box gives its translation and scale, frame by frame on
// small gray frames; the box is pulled halfway onto any found face it overlaps (this stops drift). It stops when the points are lost, the
// box leaves the frame, at a cut, or after 20 seconds each way. The result is smoothed over frames (position 0.025 s, size 0.2 s).
import Foundation
import AVFoundation
import CoreMedia
import CoreVideo
import CoreGraphics

/// Which way from the start frame the blur is followed (web `dir`: 1, -1, 0).
enum FollowDirection {
    case forward, backward, both
}

/// The boxes of a followed blur, one per frame from `first` (4 floats each: cx, cy, w, h as fractions of the upright frame).
struct FollowResult: Equatable {
    var first: Int
    var boxes: [Float]
}

final class BlurFollower {
    static let maxSeconds = 20.0
    static let grid = 8
    static let minPoints = 8
    /// The long side of the gray frames the flow runs on.
    static let side = 320.0

    private let queue = DispatchQueue(label: "onit.follower", qos: .userInitiated)

    init() {}

    /// Follows the box `box` (cx, cy, w, h as fractions of the upright frame, with the size the person set) that is on frame `from`.
    /// `times`: every frame's time (Analysis.times), `fps`: the frame rate, `guides`: the faces found (tracks), to pull onto.
    /// Runs off the main thread; throws AnalyzeError.cancelled when `isCancelled` turns true. `progress`: 0...1, from a background thread.
    func follow(url: URL, times: [Double], fps: Double, from: Int, box: [Float], direction: FollowDirection = .both,
                guides: [Track] = [], progress: ((Double) -> Void)? = nil,
                isCancelled: @escaping () -> Bool = { false }) async throws -> FollowResult {
        precondition(box.count == 4, "a box is cx, cy, w, h")
        let asset = AVURLAsset(url: url)
        let track: AVAssetTrack
        let transform: CGAffineTransform
        let natural: CGSize
        do {
            let tracks = try await asset.loadTracks(withMediaType: .video)
            guard let vt = tracks.first else { throw AnalyzeError.noVideoTrack }
            track = vt
            transform = try await vt.load(.preferredTransform)
            natural = try await vt.load(.naturalSize)
        } catch let e as AnalyzeError {
            throw e
        } catch {
            throw AnalyzeError.readFailed("\(error)")
        }
        return try await withCheckedThrowingContinuation { (cont: CheckedContinuation<FollowResult, Error>) in
            queue.async {
                do {
                    let r = try BlurFollower.run(asset: asset, track: track, transform: transform, natural: natural, times: times, fps: fps,
                                                 from: from, box: box.map { Double($0) }, direction: direction, guides: guides,
                                                 progress: progress, isCancelled: isCancelled)
                    cont.resume(returning: r)
                } catch {
                    cont.resume(throwing: error)
                }
            }
        }
    }

    private static func jsRound(_ v: Double) -> Int { return Int((v + 0.5).rounded(.down)) }

    private static func run(asset: AVURLAsset, track: AVAssetTrack, transform: CGAffineTransform, natural: CGSize, times: [Double], fps: Double,
                            from: Int, box startBox: [Double], direction: FollowDirection, guides: [Track],
                            progress: ((Double) -> Void)?, isCancelled: @escaping () -> Bool) throws -> FollowResult {
        if times.isEmpty || from < 0 || from >= times.count { return FollowResult(first: max(0, from), boxes: startBox.map { Float($0) }) }
        let (rotation, mirror) = Orientation.of(transform)
        let turns = rotation == 90 || rotation == 270
        let dw = Double(turns ? natural.height : natural.width), dh = Double(turns ? natural.width : natural.height)
        let s = side / max(dw, dh)
        let gw = max(2, jsRound(dw * s / 2) * 2), gh = max(2, jsRound(dh * s / 2) * 2)
        let limit = jsRound(maxSeconds * fps)
        let dir = direction == .forward ? 1 : (direction == .backward ? -1 : 0)
        let lo = dir <= 0 ? max(0, from - limit) : from
        let hi = dir >= 0 ? min(times.count - 1, from + limit) : from
        var raw: [Int: [Double]] = [from: startBox]

        let reader: AVAssetReader
        do { reader = try AVAssetReader(asset: asset) } catch { throw AnalyzeError.readFailed("\(error)") }
        let start = times[lo] - 1e-4, end = times[hi] + 1e-3
        reader.timeRange = CMTimeRange(start: CMTime(seconds: start, preferredTimescale: 90000),
                                       duration: CMTime(seconds: max(1e-3, end - start), preferredTimescale: 90000))
        let output = AVAssetReaderTrackOutput(track: track, outputSettings: [kCVPixelBufferPixelFormatTypeKey as String: Int(kCVPixelFormatType_32BGRA)])
        output.alwaysCopiesSampleData = false
        guard reader.canAdd(output) else { throw AnalyzeError.readFailed("cannot read the video track") }
        reader.add(output)
        guard reader.startReading() else { throw AnalyzeError.readFailed(reader.error.map { "\($0)" } ?? "cannot start reading") }
        defer { if reader.status == .reading { reader.cancelReading() } }

        let frame = BGRAImage(width: gw, height: gh)
        let scratch: BGRAImage? = rotation == 0 ? nil : (turns ? BGRAImage(width: gh, height: gw) : BGRAImage(width: gw, height: gh))
        let thumb = BGRAImage(width: CutDetector.thumbWidth, height: CutDetector.thumbHeight)
        let thumbScratch: BGRAImage? = rotation == 0 ? nil : (turns ? BGRAImage(width: CutDetector.thumbHeight, height: CutDetector.thumbWidth)
                                                                    : BGRAImage(width: CutDetector.thumbWidth, height: CutDetector.thumbHeight))
        let cuts = CutDetector()
        var cutAt = Set<Int>()
        // The frames before `from`, kept for following back (8-bit gray).
        var before: [Int: [UInt8]] = [:]
        var prev: [GrayImage]? = nil
        var box = startBox
        var last = -1
        var decoded = 0
        let total = Double(hi - lo + 1)
        var stop = false

        /// The box on the next frame, or nil when it is lost.
        func step(_ a: [GrayImage], _ c: [GrayImage], _ b: [Double], _ i: Int) -> [Double]? {
            return BlurFollower.stepBox(prev: a, cur: c, box: b, frame: i, gw: gw, gh: gh, guides: guides)
        }

        while !stop {
            var finished = false
            try autoreleasepool {
                if isCancelled() { reader.cancelReading(); throw AnalyzeError.cancelled }
                guard let sb = output.copyNextSampleBuffer() else { finished = true; return }
                guard let pb = CMSampleBufferGetImageBuffer(sb) else { return }
                let ts = CMSampleBufferGetPresentationTimeStamp(sb).seconds
                if !ts.isFinite { return }
                let i = Analysis.frameAt(times, ts)
                if i <= last || i < lo { return }
                if i > hi { finished = true; return }
                last = i
                CVPixelBufferLockBaseAddress(pb, .readOnly)
                defer { CVPixelBufferUnlockBaseAddress(pb, .readOnly) }
                guard let base = CVPixelBufferGetBaseAddress(pb) else { return }
                let sw = CVPixelBufferGetWidth(pb), sh = CVPixelBufferGetHeight(pb)
                let stride = CVPixelBufferGetBytesPerRow(pb)
                Resample.upright(src: base, srcW: sw, srcH: sh, srcRowBytes: stride, rotation: rotation, mirror: mirror, scratch: thumbScratch, dst: thumb)
                if cuts.isCut(bgra: UnsafePointer<UInt8>(thumb.data)) && i > lo { cutAt.insert(i) }
                Resample.upright(src: base, srcW: sw, srcH: sh, srcRowBytes: stride, rotation: rotation, mirror: mirror, scratch: scratch, dst: frame)
                decoded += 1
                if decoded % 10 == 0 { progress?(min(0.99, Double(decoded) / total)) }
                if i < from {
                    var g = [UInt8](repeating: 0, count: gw * gh)
                    let p = frame.data
                    for k in 0..<(gw * gh) {
                        // JS: (77 * r + 150 * g + 29 * b) >> 8, stored in a Uint8Array.
                        g[k] = UInt8(truncatingIfNeeded: (77 * Int(p[k * 4 + 2]) + 150 * Int(p[k * 4 + 1]) + 29 * Int(p[k * 4])) >> 8)
                    }
                    before[i] = g
                    return
                }
                let gray = Flow.pyramid(Flow.toGray(bgra: UnsafePointer<UInt8>(frame.data), w: gw, h: gh))
                if i == from {
                    if dir <= 0 {
                        // Back from the start frame, over the frames kept.
                        var p = gray
                        var b = startBox
                        var j = from - 1
                        while j >= lo {
                            if cutAt.contains(j + 1) { break }
                            guard let g = before[j] else { break }
                            let cur = Flow.pyramid(Flow.fromBytes(g, w: gw, h: gh))
                            guard let next = step(p, cur, b, j) else { break }
                            b = next
                            raw[j] = b
                            p = cur
                            j -= 1
                        }
                    }
                    before.removeAll()
                    if dir < 0 { finished = true; return }
                    prev = gray
                    return
                }
                // Forward, frame by frame as they come.
                guard let pv = prev, !cutAt.contains(i) else { finished = true; return }
                guard let next = step(pv, gray, box, i) else { finished = true; return }
                box = next
                raw[i] = box
                prev = gray
            }
            if finished { stop = true }
        }
        if isCancelled() { throw AnalyzeError.cancelled }
        if raw.count <= 1 { return FollowResult(first: from, boxes: startBox.map { Float($0) }) }
        let keys = raw.keys.sorted()
        let boxes = smooth(keys: keys, vals: keys.map { raw[$0]! }, fps: fps)
        return FollowResult(first: keys[0], boxes: boxes)
    }

    /// The box on the next frame (cx, cy, w, h as fractions), or nil when it is lost: the flow step, pulled halfway onto a found face it overlaps.
    static func stepBox(prev: [GrayImage], cur: [GrayImage], box b: [Double], frame i: Int, gw: Int, gh: Int, guides: [Track]) -> [Double]? {
        let gwd = Double(gw), ghd = Double(gh)
        var cx = b[0] * gwd, cy = b[1] * ghd, bw = b[2] * gwd, bh = b[3] * ghd
        guard let st = flowStep(prev, cur, cx: cx, cy: cy, bw: bw, bh: bh) else { return nil }
        cx += st.dx; cy += st.dy; bw *= st.scale; bh *= st.scale
        // Pulled halfway onto a found face it overlaps.
        let tracked = [cx / gwd, cy / ghd, bw / gwd, bh / ghd]
        var best: [Double]? = nil
        var bestIou = 0.25
        for g in guides {
            let k = i - g.first
            if k < 0 || k * 4 >= g.boxes.count { continue }
            let d = [Double(g.boxes[k * 4]), Double(g.boxes[k * 4 + 1]), Double(g.boxes[k * 4 + 2]), Double(g.boxes[k * 4 + 3])]
            let ratio = max(d[2], tracked[2]) / max(1e-6, min(d[2], tracked[2]))
            let u = iou(d, tracked)
            if ratio < 1.6 && u > bestIou { bestIou = u; best = d }
        }
        if let bb = best {
            cx = (cx + bb[0] * gwd) / 2; cy = (cy + bb[1] * ghd) / 2
            bw = (bw + bb[2] * gwd) / 2; bh = (bh + bb[3] * ghd) / 2
        }
        if cx < 0 || cy < 0 || cx > gwd || cy > ghd || bw < 4 || bh < 4 || bw > gwd * 1.5 { return nil }
        return [cx / gwd, cy / ghd, bw / gwd, bh / ghd]
    }

    /// (dx, dy, scale) in frame pixels, or nil when the points are lost.
    static func flowStep(_ prev: [GrayImage], _ cur: [GrayImage], cx: Double, cy: Double, bw: Double, bh: Double) -> (dx: Double, dy: Double, scale: Double)? {
        let g = grid
        var pts = [Float](repeating: 0, count: g * g * 2)
        var n = 0
        for j in 0..<g {
            for k in 0..<g {
                pts[n] = Float(cx - bw / 2 + bw * (0.1 + 0.8 * Double(k) / Double(g - 1))); n += 1
                pts[n] = Float(cy - bh / 2 + bh * (0.1 + 0.8 * Double(j) / Double(g - 1))); n += 1
            }
        }
        let r = Flow.lkChecked(prev, cur, pts)
        var ga: [Double] = [], gb: [Double] = []
        for k in 0..<(g * g) where r.ok[k] {
            ga.append(Double(pts[2 * k])); ga.append(Double(pts[2 * k + 1]))
            gb.append(Double(r.out[2 * k])); gb.append(Double(r.out[2 * k + 1]))
        }
        let m = ga.count / 2
        if m < minPoints { return nil }
        var dxs: [Double] = [], dys: [Double] = []
        for k in 0..<m { dxs.append(gb[2 * k] - ga[2 * k]); dys.append(gb[2 * k + 1] - ga[2 * k + 1]) }
        // Scale from point pairs far apart (short baselines are mostly noise).
        var ratios: [Double] = []
        let minBase = max(2, 0.25 * bw)
        for k in 0..<m {
            for off in [max(1, m >> 2), max(1, m / 3), max(1, m >> 1)] {
                let l = (k + off) % m
                if l == k { continue }
                let d0 = hypot(ga[2 * k] - ga[2 * l], ga[2 * k + 1] - ga[2 * l + 1])
                if d0 < minBase { continue }
                ratios.append(hypot(gb[2 * k] - gb[2 * l], gb[2 * k + 1] - gb[2 * l + 1]) / d0)
            }
        }
        let sc = ratios.isEmpty ? 1.0 : min(1.1, max(0.9, Flow.median(ratios)))
        return (Flow.median(dxs), Flow.median(dys), sc)
    }

    private static func iou(_ a: [Double], _ b: [Double]) -> Double {
        let x0 = max(a[0] - a[2] / 2, b[0] - b[2] / 2), x1 = min(a[0] + a[2] / 2, b[0] + b[2] / 2)
        let y0 = max(a[1] - a[3] / 2, b[1] - b[3] / 2), y1 = min(a[1] + a[3] / 2, b[1] + b[3] / 2)
        let inter = max(0, x1 - x0) * max(0, y1 - y0)
        let u = a[2] * a[3] + b[2] * b[3] - inter
        return u > 0 ? inter / u : 0
    }

    /// Gaussian smoothing over frames: the position lightly, the size more (the app's 0.025 s and 0.2 s).
    static func smooth(keys: [Int], vals: [[Double]], fps: Double) -> [Float] {
        let sig = [0.025, 0.025, 0.2, 0.2].map { $0 * fps }
        var out = [Float](repeating: 0, count: keys.count * 4)
        for i in 0..<keys.count {
            for c in 0..<4 {
                let reach = 3 * sig[c] + 0.5
                let s = max(sig[c], 0.5)
                var acc = 0.0, tw = 0.0
                var j = i
                while j >= 0 && Double(keys[i] - keys[j]) <= reach {
                    let d = Double(keys[i] - keys[j]) / s, w = exp(-0.5 * d * d)
                    acc += vals[j][c] * w; tw += w
                    j -= 1
                }
                j = i + 1
                while j < keys.count && Double(keys[j] - keys[i]) <= reach {
                    let d = Double(keys[j] - keys[i]) / s, w = exp(-0.5 * d * d)
                    acc += vals[j][c] * w; tw += w
                    j += 1
                }
                out[i * 4 + c] = Float(acc / tw)
            }
        }
        return out
    }
}
