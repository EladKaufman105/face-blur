// The analysis pipeline: decodes every frame of a video (AVAssetReader), finds hard cuts on a
// thumbnail of every frame, runs the face detector (FaceEngine) on the frames the gate picks (about
// 15 a second, every frame of a clip with fewer), then the offline tracker. Port of the web's
// analyze.worker.ts normal mode (sensitivity 0, CPU path, the device assumed to keep up).
import Foundation
import AVFoundation
import CoreMedia
import CoreVideo
import CoreGraphics

final class Analyzer: FaceAnalyzing {
    private let engine: FaceEngine
    /// One analysis at a time (the sessions and buffers are shared).
    private let queue = DispatchQueue(label: "onit.analyzer", qos: .userInitiated)
    /// Analyse only the first seconds of the video (tests); nil: all of it.
    let maxSeconds: Double?

    /// Loads both face models (Core ML, from the app bundle) once. Throws AnalyzeError.modelMissing.
    init(maxSeconds: Double? = nil) throws {
        engine = try FaceEngine()
        self.maxSeconds = maxSeconds
    }

    /// `progress` and `isCancelled` are called on a background thread.
    func analyze(url: URL,
                 progress: @escaping (AnalyzeProgress) -> Void,
                 isCancelled: @escaping () -> Bool) async throws -> Analysis {
        let asset = AVURLAsset(url: url)
        let tracks: [AVAssetTrack]
        let transform: CGAffineTransform
        let nominal: Float
        let duration: Double
        do {
            tracks = try await asset.loadTracks(withMediaType: .video)
            guard let vt = tracks.first else { throw AnalyzeError.noVideoTrack }
            transform = try await vt.load(.preferredTransform)
            nominal = try await vt.load(.nominalFrameRate)
            duration = try await asset.load(.duration).seconds
        } catch let e as AnalyzeError {
            throw e
        } catch {
            throw AnalyzeError.readFailed("\(error)")
        }
        let track = tracks[0]
        let limit = maxSeconds
        return try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Analysis, Error>) in
            queue.async {
                do {
                    let r = try self.process(asset: asset, track: track, transform: transform, nominal: nominal,
                                             duration: duration, limit: limit, progress: progress, isCancelled: isCancelled)
                    cont.resume(returning: r)
                } catch {
                    cont.resume(throwing: error)
                }
            }
        }
    }

    private func process(asset: AVURLAsset, track: AVAssetTrack, transform: CGAffineTransform, nominal: Float,
                         duration: Double, limit: Double?,
                         progress: @escaping (AnalyzeProgress) -> Void,
                         isCancelled: @escaping () -> Bool) throws -> Analysis {
        let (rotation, mirror) = Orientation.of(transform)
        let nominalFps: Double = nominal > 0 ? Double(nominal) : 30
        let rate = DetectPace.fullRate(nominalFps)
        let gate = DetectGate(oldMax: decimalDouble(DetectConst.RATE))
        let cutDetector = CutDetector()
        let total: Double = {
            let d = (duration.isFinite && duration > 0) ? duration : 1
            if let l = limit { return max(0.001, min(d, l)) }
            return d
        }()

        progress(AnalyzeProgress(stage: .preparing, fraction: 0))
        let reader: AVAssetReader
        do {
            reader = try AVAssetReader(asset: asset)
        } catch {
            throw AnalyzeError.readFailed("\(error)")
        }
        let settings: [String: Any] = [kCVPixelBufferPixelFormatTypeKey as String: Int(kCVPixelFormatType_32BGRA)]
        let output = AVAssetReaderTrackOutput(track: track, outputSettings: settings)
        output.alwaysCopiesSampleData = false
        guard reader.canAdd(output) else { throw AnalyzeError.readFailed("cannot read the video track") }
        reader.add(output)
        guard reader.startReading() else {
            throw AnalyzeError.readFailed(reader.error.map { "\($0)" } ?? "cannot start reading")
        }

        var times: [Double] = []
        var cutList: [Int] = []
        var dets: [Int: [Det]] = [:]
        var firstTs: Double? = nil
        var width = 0, height = 0
        var thumb: BGRAImage? = nil
        var thumbScratch: BGRAImage? = nil
        var fine: BGRAImage? = nil
        var fineScratch: BGRAImage? = nil
        var lastReported = 0.0
        var mostFaces = 0
        let turns = rotation == 90 || rotation == 270
        var done = false

        while !done {
            try autoreleasepool {
                if isCancelled() {
                    reader.cancelReading()
                    throw AnalyzeError.cancelled
                }
                guard let sb = output.copyNextSampleBuffer() else { done = true; return }
                guard let pb = CMSampleBufferGetImageBuffer(sb) else { return }
                let ts = CMSampleBufferGetPresentationTimeStamp(sb).seconds
                if !ts.isFinite { return }
                if firstTs == nil { firstTs = ts }
                let elapsed = ts - (firstTs ?? ts)
                if let l = limit, elapsed > l {
                    reader.cancelReading()
                    done = true
                    return
                }
                CVPixelBufferLockBaseAddress(pb, .readOnly)
                defer { CVPixelBufferUnlockBaseAddress(pb, .readOnly) }
                guard let base = CVPixelBufferGetBaseAddress(pb) else { return }
                let sw = CVPixelBufferGetWidth(pb), sh = CVPixelBufferGetHeight(pb)
                let stride = CVPixelBufferGetBytesPerRow(pb)

                if thumb == nil {
                    width = turns ? sh : sw
                    height = turns ? sw : sh
                    let tw = CutDetector.thumbWidth, th = CutDetector.thumbHeight
                    thumb = BGRAImage(width: tw, height: th)
                    thumbScratch = rotation == 0 ? nil : (turns ? BGRAImage(width: th, height: tw) : BGRAImage(width: tw, height: th))
                    // The fine pass's size: long side CPU_SIDE at most, each side a multiple of 32 (as the web decodes).
                    let side = Double(min(max(width, height), DetectConst.CPU_SIDE))
                    let s = side / Double(max(width, height))
                    let iw = max(32, Int((Double(width) * s / 32 + 0.5).rounded(.down)) * 32)
                    let ih = max(32, Int((Double(height) * s / 32 + 0.5).rounded(.down)) * 32)
                    fine = BGRAImage(width: iw, height: ih)
                    fineScratch = rotation == 0 ? nil : (turns ? BGRAImage(width: ih, height: iw) : BGRAImage(width: iw, height: ih))
                }
                let i = times.count
                times.append(ts)

                Resample.upright(src: base, srcW: sw, srcH: sh, srcRowBytes: stride, rotation: rotation, mirror: mirror,
                                 scratch: thumbScratch, dst: thumb!)
                let cut = cutDetector.isCut(bgra: UnsafePointer<UInt8>(thumb!.data))
                if cut { cutList.append(i) }
                if gate.take(ts, rate: rate, cut: cut, all: false) {
                    Resample.upright(src: base, srcW: sw, srcH: sh, srcRowBytes: stride, rotation: rotation, mirror: mirror,
                                     scratch: fineScratch, dst: fine!)
                    let got = try engine.detect(fine!)
                    dets[i] = got
                    var sure = 0
                    for d in got where d.score >= 0.5 { sure += 1 }
                    mostFaces = max(mostFaces, sure)
                }
                let f = min(0.95, 0.95 * elapsed / total)
                if f - lastReported >= 0.01 {
                    lastReported = f
                    progress(AnalyzeProgress(stage: .detecting, fraction: f, facesSoFar: mostFaces))
                }
            }
        }

        if reader.status == .failed {
            throw AnalyzeError.readFailed(reader.error.map { "\($0)" } ?? "reading failed")
        }
        if times.isEmpty { throw AnalyzeError.readFailed("the video has no frames") }
        if isCancelled() { throw AnalyzeError.cancelled }

        progress(AnalyzeProgress(stage: .tracking, fraction: 0.96, facesSoFar: mostFaces))
        let n = times.count
        var diffs: [Double] = []
        if n > 1 {
            for i in 1..<n where times[i] > times[i - 1] { diffs.append(times[i] - times[i - 1]) }
        }
        diffs.sort()
        let fps = min(240, max(5, diffs.isEmpty ? nominalFps : 1 / diffs[diffs.count >> 1]))
        let tracks = Tracker.track(n: n, dets: dets, cuts: cutList, fps: fps, aspect: Double(height) / Double(width))
        let low = LowConfidence.count(tracks: tracks, dets: dets)
        let result = Analysis(times: times, width: width, height: height, fps: fps, tracks: tracks,
                              cuts: cutList, lowConfidence: low, mode: "normal")
        progress(AnalyzeProgress(stage: .done, fraction: 1, facesSoFar: tracks.count))
        return result
    }
}
