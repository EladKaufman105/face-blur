// The analysis pipeline: decodes every frame of a video (AVAssetReader), finds hard cuts on a thumbnail of every frame, runs the
// face detector on the frames the mode picks, then the offline tracker. Port of the web's analyze.worker.ts (CPU path, the device
// assumed to keep up: no pacing, never "reduced"):
//   normal   RetinaFace + YuNet at 960 px on about 15 frames a second (every frame of a slower clip).
//   extended every frame; frames bigger than the fine pass are also run in tiles at their own size (tiles.ts); extras from the tiles.
//   fast     the hybrid: YuNet at the frame's full size (1280 px at most) on every n-th frame + the fused pass at 640 px, 2.5 a second.
//   selfie   MediaPipe's BlazeFace full range on every frame, nothing else, frames at 640 px.
// A sensitivity above 0 lowers the thresholds and adds the lower candidate pool's faces (Core/Sensitivity.swift, FinalTracks.swift).
import Foundation
import AVFoundation
import CoreMedia
import CoreVideo
import CoreGraphics

final class Analyzer: ModeAnalyzing {
    private let engine: FaceEngine
    /// One analysis at a time (the sessions and buffers are shared).
    private let queue = DispatchQueue(label: "onit.analyzer", qos: .userInitiated)
    /// Analyse only the first seconds of the video (tests); nil: all of it.
    let maxSeconds: Double?

    /// Selfie detection's frames: the model sees 192 px, so more than this is wasted decoding (web SELFIE_FRAME_SIDE).
    static let selfieFrameSide = 640

    /// Loads both face models (Core ML, from the app bundle) once. Throws AnalyzeError.modelMissing.
    init(maxSeconds: Double? = nil) throws {
        engine = try FaceEngine()
        self.maxSeconds = maxSeconds
    }

    /// Normal detection at sensitivity 0 (`progress` and `isCancelled` are called on a background thread).
    func analyze(url: URL,
                 progress: @escaping (AnalyzeProgress) -> Void,
                 isCancelled: @escaping () -> Bool) async throws -> Analysis {
        return try await analyze(url: url, options: DetectOptions(), progress: progress, isCancelled: isCancelled)
    }

    /// `options`: the mode and the sensitivity. Throws AnalyzeError.modelMissing("selfie") when the selfie model is not in the app
    /// (Fast needs "FaceYuNetFull" the same way).
    func analyze(url: URL,
                 options: DetectOptions,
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
                                             duration: duration, limit: limit, options: options, progress: progress, isCancelled: isCancelled)
                    cont.resume(returning: r)
                } catch {
                    cont.resume(throwing: error)
                }
            }
        }
    }

    /// A target size's image, and the scratch the turn needs (stored orientation) when the track is rotated.
    private final class Plane {
        let image: BGRAImage
        let scratch: BGRAImage?
        init(width: Int, height: Int, rotation: Int, turns: Bool) {
            image = BGRAImage(width: width, height: height)
            scratch = rotation == 0 ? nil : (turns ? BGRAImage(width: height, height: width) : BGRAImage(width: width, height: height))
        }
    }

    private static func jsRound(_ v: Double) -> Int { return Int((v + 0.5).rounded(.down)) }

    private func process(asset: AVURLAsset, track: AVAssetTrack, transform: CGAffineTransform, nominal: Float,
                         duration: Double, limit: Double?, options: DetectOptions,
                         progress: @escaping (AnalyzeProgress) -> Void,
                         isCancelled: @escaping () -> Bool) throws -> Analysis {
        let (rotation, mirror) = Orientation.of(transform)
        let nominalFps: Double = nominal > 0 ? Double(nominal) : 30
        let mode = options.mode
        let sensitivity = options.quantized
        let extended = mode == .extended, fast = mode == .fast, selfie = mode == .selfie
        // The models the mode needs, before the video is read.
        var blaze: BlazeFaceEngine? = nil
        if selfie { blaze = try BlazeFaceEngine() }
        if fast { try engine.loadYunetFull() }

        // Which frames get a detection: normal at the full rate beside the old gate (15 a second at most); extended every frame (the rate follows the
        // measured frame rate); fast the fused pass at 2.5 a second, no old gate (the YuNet stream runs on every n-th frame beside it); selfie every frame.
        var maxRate = extended ? nominalFps : (fast ? Hybrid.fusedRate(streamAlive: true) : DetectPace.fullRate(nominalFps))
        var rate = maxRate
        var all = extended
        let gate = DetectGate(oldMax: fast ? nil : (extended ? nominalFps : decimalDouble(DetectConst.RATE)))
        var frameMeter = FrameRateMeter(nominal: nominalFps)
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
        var softList: [Int] = []
        var dets: [Int: [Det]] = [:]
        var extraDets: [Int: [Det]] = [:]
        var firstTs: Double? = nil
        var width = 0, height = 0
        var thumb: BGRAImage? = nil
        var thumbScratch: BGRAImage? = nil
        var main: Plane? = nil
        var native: Plane? = nil
        var lastReported = 0.0
        var mostFaces = 0
        let turns = rotation == 90 || rotation == 270
        var done = false
        // The statistics panel's counters. (The engine's own run over its life: this pass's are the difference.)
        let engineStart = engine.timing
        var detections = 0
        var detectNs: UInt64 = 0, frameNs: UInt64 = 0
        var side = 0
        var lastStats: UInt64 = 0

        while !done {
            let frameStart = DispatchTime.now().uptimeNanoseconds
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
                    // The detection frames' size: the mode's long side at most, each side a multiple of 32 (as the web decodes).
                    let long = Double(max(width, height))
                    let startSide = selfie ? Analyzer.selfieFrameSide : (fast ? DetectConst.GPU_SIDE : DetectConst.CPU_SIDE)
                    let s = Double(min(max(width, height), startSide)) / long
                    let iw = max(32, Analyzer.jsRound(Double(width) * s / 32) * 32)
                    let ih = max(32, Analyzer.jsRound(Double(height) * s / 32) * 32)
                    main = Plane(width: iw, height: ih, rotation: rotation, turns: turns)
                    // Extended: a second decode at the frame's own size (1920 px at most) when the tiles will cut it (tiles.ts): a frame bigger
                    // than the main one and a plan with tiles at the fine pass's side.
                    if extended {
                        let nside = Double(min(max(width, height), Tiles.decodeSide))
                        let nw = max(32, Analyzer.jsRound(Double(width) * nside / long / 32) * 32)
                        let nh = max(32, Analyzer.jsRound(Double(height) * nside / long / 32) * 32)
                        if max(nw, nh) > max(iw, ih) && !Tiles.plan(nw, nh, fine: DetectConst.CPU_SIDE).isEmpty {
                            native = Plane(width: nw, height: nh, rotation: rotation, turns: turns)
                        }
                    }
                }
                let i = times.count
                times.append(ts)

                Resample.upright(src: base, srcW: sw, srcH: sh, srcRowBytes: stride, rotation: rotation, mirror: mirror,
                                 scratch: thumbScratch, dst: thumb!)
                let cut = cutDetector.isCut(bgra: UnsafePointer<UInt8>(thumb!.data))
                if cut {
                    cutList.append(i)
                    if cutDetector.soft { softList.append(i) }
                }
                frameMeter.add(ts)
                if extended { (maxRate, rate, all) = FrameRateMeter.follow(fps: frameMeter.fps, maxRate: maxRate, rate: rate) }
                let m = main!
                if selfie {
                    Resample.upright(src: base, srcW: sw, srcH: sh, srcRowBytes: stride, rotation: rotation, mirror: mirror,
                                     scratch: m.scratch, dst: m.image)
                    let detectStart = DispatchTime.now().uptimeNanoseconds
                    let found = try blaze!.detect(m.image, withExtras: sensitivity > 0)
                    detectNs &+= DispatchTime.now().uptimeNanoseconds - detectStart
                    detections += 1
                    side = max(m.image.width, m.image.height)
                    dets[i] = found.faces
                    if !found.extras.isEmpty { extraDets[i] = found.extras }
                    mostFaces = max(mostFaces, found.faces.count)
                } else {
                    let take = gate.take(ts, rate: rate, cut: cut, all: all)
                    // Fast: the YuNet stream on every n-th frame and on every frame the fused pass runs on.
                    let stream = fast && Hybrid.streamFrame(i, stride: Hybrid.baseStride(frameMeter.fps), fused: take)
                    if take || stream {
                        Resample.upright(src: base, srcW: sw, srcH: sh, srcRowBytes: stride, rotation: rotation, mirror: mirror,
                                         scratch: m.scratch, dst: m.image)
                    }
                    var fused: [Det]? = nil
                    let detectStart = DispatchTime.now().uptimeNanoseconds
                    if take {
                        if let n = native {
                            Resample.upright(src: base, srcW: sw, srcH: sh, srcRowBytes: stride, rotation: rotation, mirror: mirror,
                                             scratch: n.scratch, dst: n.image)
                        }
                        var run = FaceEngine.Run()
                        run.sensitivity = sensitivity
                        if fast { run.side = DetectConst.LOW_SIDE }
                        run.native = native?.image
                        let found = try engine.detect(m.image, run: run)
                        fused = found.faces
                        if !found.extras.isEmpty { extraDets[i] = found.extras }
                    }
                    var streamDets: [Det]? = nil
                    if stream {
                        streamDets = Hybrid.streamDets(try engine.yunetFull(m.image, threshold: Hybrid.yunetThreshold))
                    }
                    if take || stream {
                        detectNs &+= DispatchTime.now().uptimeNanoseconds - detectStart
                        detections += 1
                        side = min(max(m.image.width, m.image.height), fast ? DetectConst.LOW_SIDE : DetectConst.CPU_SIDE)
                    }
                    if let f = fused, let y = streamDets { dets[i] = Hybrid.mergeStreams(f, y) }
                    else if let f = fused { dets[i] = f }
                    else if let y = streamDets { dets[i] = y }
                    if let f = fused {
                        var sure = 0
                        for d in f where d.score >= 0.5 { sure += 1 }
                        mostFaces = max(mostFaces, sure)
                    }
                }
                let f = min(0.95, 0.95 * elapsed / total)
                let now = DispatchTime.now().uptimeNanoseconds
                frameNs &+= now - frameStart
                // Every 1 %, and about twice a second for the statistics on a long video.
                if f - lastReported >= 0.01 || now - lastStats >= 500_000_000 {
                    if f - lastReported >= 0.01 { lastReported = f }
                    lastStats = now
                    let t = engine.timing
                    let stats = StatsSnapshot(atMs: Int(now / 1_000_000), frames: times.count, frameMs: Int(frameNs / 1_000_000),
                                              detections: detections, detectMs: Int(detectNs / 1_000_000),
                                              fineUs: Int((t.fine - engineStart.fine) / 1000),
                                              coarseUs: Int((t.coarse - engineStart.coarse) / 1000),
                                              yunetUs: Int((t.yunet - engineStart.yunet) / 1000),
                                              cropUs: Int((t.crop - engineStart.crop) / 1000),
                                              crops: t.crops - engineStart.crops,
                                              background: AppFront.shared.inBackground, side: side,
                                              mode: mode.rawValue, sensitivity: sensitivity, width: width, height: height,
                                              fps: nominalFps)
                    progress(AnalyzeProgress(stage: .detecting, fraction: f, facesSoFar: mostFaces, stats: stats))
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
        let fps = FinalTracks.trackFps(times, nominal: nominalFps)
        let tracks = FinalTracks.make(n: n, dets: dets, extra: extraDets, cuts: cutList, fps: fps, aspect: Double(height) / Double(width),
                                      sensitive: extended, sensitivity: sensitivity, selfie: selfie, softCuts: softList)
        let low = LowConfidence.count(tracks: tracks, dets: dets)
        var result = Analysis(times: times, width: width, height: height, fps: fps, tracks: tracks,
                              cuts: cutList, lowConfidence: low, mode: mode.rawValue)
        result.sensitivity = sensitivity
        result.reduced = false
        result.softCuts = softList.isEmpty ? nil : softList
        // The crops for grouping the faces into people (the last step of the search, FacesSession).
        let plan = FacesReid.planOf(tracks, dets: dets, width: width, height: height)
        result.reidPlan = plan.isEmpty ? nil : plan
        progress(AnalyzeProgress(stage: .done, fraction: 1, facesSoFar: tracks.count))
        return result
    }
}
