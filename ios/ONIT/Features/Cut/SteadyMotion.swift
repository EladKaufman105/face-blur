// The stabilizer's measurement: one pass over the video that finds, frame to frame, how far the camera moved
// (web/src/workers/picture.worker.ts: the median Lucas-Kanade flow of a 10 x 14 grid on a 320 px frame, checked both
// ways) and where the shots change (the hard-cut detector). Level-independent: the result is cached per video, and each
// strength's path is computed from it in a moment (SteadyMath).
import Foundation
import AVFoundation

struct SteadyMotion: Codable, Equatable {
    /// Presentation time of each frame, seconds.
    var times: [Double]
    /// (dx / width, dy / height) since the frame before, two numbers a frame.
    var motion: [Float]
    /// The first frames of the shots after the first.
    var cuts: [Int]
    var fps: Double
    /// The upright frame, pixels.
    var width: Int
    var height: Int
    /// Identifies the video file this was measured on (its size and date); another file's cache is not used.
    var key: String

    /// height / width.
    var aspect: Double { width > 0 ? Double(height) / Double(width) : 1 }
}

enum SteadyError: Error {
    case noVideo
    case cancelled
    case failed(String)
}

enum SteadyMeasure {
    static let motionSide = 320.0

    private static func jsRound(_ v: Double) -> Int { Int((v + 0.5).rounded(.down)) }

    /// The video's identity for the cache: size and modification time.
    static func key(of url: URL) -> String {
        let attrs = (try? FileManager.default.attributesOfItem(atPath: url.path)) ?? [:]
        let size = (attrs[.size] as? NSNumber)?.int64Value ?? 0
        let date = (attrs[.modificationDate] as? Date)?.timeIntervalSince1970 ?? 0
        return "\(size)-\(Int(date))"
    }

    /// The camera's motion, frame by frame, of the whole video. Runs on the calling thread (call it off the main one).
    static func run(url: URL, progress: @escaping (Double) -> Void, isCancelled: @escaping () -> Bool) throws -> SteadyMotion {
        let asset = AVURLAsset(url: url)
        guard let track = asset.tracks(withMediaType: .video).first else { throw SteadyError.noVideo }
        let (rotation, mirror) = Orientation.of(track.preferredTransform)
        let turns = rotation == 90 || rotation == 270
        let duration = max(0.001, CMTimeGetSeconds(asset.duration))
        let nominal = track.nominalFrameRate > 0 ? Double(track.nominalFrameRate) : 30
        let reader: AVAssetReader
        do { reader = try AVAssetReader(asset: asset) } catch { throw SteadyError.failed("\(error)") }
        let settings: [String: Any] = [kCVPixelBufferPixelFormatTypeKey as String: Int(kCVPixelFormatType_32BGRA)]
        let output = AVAssetReaderTrackOutput(track: track, outputSettings: settings)
        output.alwaysCopiesSampleData = false
        guard reader.canAdd(output) else { throw SteadyError.failed("cannot read the video track") }
        reader.add(output)
        guard reader.startReading() else { throw SteadyError.failed(reader.error.map { "\($0)" } ?? "cannot start reading") }

        let cutDetector = CutDetector()
        var times: [Double] = []
        var motion: [Float] = []
        var cuts: [Int] = []
        var width = 0, height = 0
        var thumb: BGRAImage? = nil
        var thumbScratch: BGRAImage? = nil
        var small: BGRAImage? = nil
        var smallScratch: BGRAImage? = nil
        var grid: [Float] = []
        var prev: [GrayImage]? = nil
        var lastReported = 0.0
        var done = false

        while !done {
            if isCancelled() {
                reader.cancelReading()
                throw SteadyError.cancelled
            }
            autoreleasepool { () -> Void in
                guard let sb = output.copyNextSampleBuffer() else { done = true; return }
                guard let pb = CMSampleBufferGetImageBuffer(sb) else { return }
                let ts = CMSampleBufferGetPresentationTimeStamp(sb).seconds
                if !ts.isFinite { return }
                CVPixelBufferLockBaseAddress(pb, .readOnly)
                defer { CVPixelBufferUnlockBaseAddress(pb, .readOnly) }
                guard let base = CVPixelBufferGetBaseAddress(pb) else { return }
                let sw = CVPixelBufferGetWidth(pb), sh = CVPixelBufferGetHeight(pb)
                let stride = CVPixelBufferGetBytesPerRow(pb)
                if small == nil {
                    width = turns ? sh : sw
                    height = turns ? sw : sh
                    let tw = CutDetector.thumbWidth, th = CutDetector.thumbHeight
                    thumb = BGRAImage(width: tw, height: th)
                    thumbScratch = rotation == 0 ? nil : (turns ? BGRAImage(width: th, height: tw) : BGRAImage(width: tw, height: th))
                    let long = Double(max(width, height))
                    let mwD: Double = Double(width) * motionSide / long
                    let mhD: Double = Double(height) * motionSide / long
                    let mw: Int = max(16, jsRound(mwD))
                    let mh: Int = max(16, jsRound(mhD))
                    small = BGRAImage(width: mw, height: mh)
                    smallScratch = rotation == 0 ? nil : (turns ? BGRAImage(width: mh, height: mw) : BGRAImage(width: mw, height: mh))
                    // 10 x 14 points over the whole frame (the median follows the background).
                    for j in 0..<14 {
                        for i in 0..<10 {
                            let gx: Double = 0.06 + 0.88 * Double(i) / 9.0
                            let gy: Double = 0.06 + 0.88 * Double(j) / 13.0
                            grid.append(Float(Double(mw) * gx))
                            grid.append(Float(Double(mh) * gy))
                        }
                    }
                }
                guard let th = thumb, let sm = small else { return }
                let i = times.count
                times.append(ts)
                Resample.upright(src: base, srcW: sw, srcH: sh, srcRowBytes: stride, rotation: rotation, mirror: mirror,
                                 scratch: thumbScratch, dst: th)
                let cut = cutDetector.isCut(bgra: UnsafePointer<UInt8>(th.data)) && i > 0
                if cut { cuts.append(i) }
                Resample.upright(src: base, srcW: sw, srcH: sh, srcRowBytes: stride, rotation: rotation, mirror: mirror,
                                 scratch: smallScratch, dst: sm)
                let gray = Flow.pyramid(Flow.toGray(bgra: UnsafePointer<UInt8>(sm.data), w: sm.width, h: sm.height))
                var dx = 0.0, dy = 0.0
                if let p = prev, !cut {
                    let r = Flow.lkChecked(p, gray, grid)
                    var xs: [Double] = [], ys: [Double] = []
                    for k in 0..<r.ok.count where r.ok[k] {
                        xs.append(Double(r.out[2 * k]) - Double(grid[2 * k]))
                        ys.append(Double(r.out[2 * k + 1]) - Double(grid[2 * k + 1]))
                    }
                    if xs.count >= 12 {
                        dx = Flow.median(xs) / Double(sm.width)
                        dy = Flow.median(ys) / Double(sm.height)
                    }
                }
                motion.append(Float(dx))
                motion.append(Float(dy))
                prev = gray
                let f = min(0.99, ts / duration)
                if f - lastReported >= 0.01 {
                    lastReported = f
                    progress(f)
                }
            }
        }
        if reader.status == .failed { throw SteadyError.failed(reader.error.map { "\($0)" } ?? "reading failed") }
        if times.isEmpty { throw SteadyError.failed("the video has no frames") }
        var diffs: [Double] = []
        for q in 1..<max(1, times.count) where times[q] > times[q - 1] { diffs.append(times[q] - times[q - 1]) }
        diffs.sort()
        let fps = min(240, max(5, diffs.isEmpty ? nominal : 1 / diffs[diffs.count >> 1]))
        progress(1)
        return SteadyMotion(times: times, motion: motion, cuts: cuts, fps: fps, width: width, height: height, key: key(of: url))
    }
}
