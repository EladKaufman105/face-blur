// The grouping's run (web lib/reid-run.ts `groupFromPlan`): the frames of the plan's crops are decoded once, in time
// order, each crop is embedded on the device and the tracks are grouped (FacesReid.groupTracks). It only finds groups;
// the caller labels `Track.person`. Frames are counted exactly as the analysis counts them (Engine/Analyzer.swift), so a
// frame index of the plan is the same picture here.
import Foundation
import AVFoundation
import CoreMedia
import CoreVideo

/// The comparison's time budget, counting only time the app was at work: a gap between two polls longer than `maxGap`
/// (the app was suspended) counts as `maxGap`. Safe from any thread.
final class ActiveTimeBudget: @unchecked Sendable {
    private let lock = NSLock()
    private let seconds: Double
    private let maxGap: Double
    private let now: () -> Double
    private var used = 0.0
    private var last: Double

    init(seconds: Double, maxGap: Double = 5, now: @escaping () -> Double = { ProcessInfo.processInfo.systemUptime }) {
        self.seconds = seconds
        self.maxGap = maxGap
        self.now = now
        last = now()
    }

    func isSpent() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        let t = now()
        used += min(maxGap, max(0, t - last))
        last = t
        return used > seconds
    }
}

enum FacesReidRunner {
    /// The groups of track ids that are one person, or nil when it did not run to its end (stopped, no model, the video
    /// could not be read): then nothing is to be labelled. `progress` (0...1) and `isStopped` are called off the main thread.
    static func group(url: URL, tracks: [Track], plan: [ReidPick], times: [Double], width: Int, height: Int,
                      embedder: (() throws -> ReidEmbedding)? = nil,
                      progress: @escaping (Double) -> Void, isStopped: @escaping () -> Bool) async -> [[Int]]? {
        let chosen = FacesReid.chosenOf(tracks)
        var byID: [Int: Track] = [:]
        for t in chosen { byID[t.id] = t }
        // The plan is checked against the tracks as they are now: the track exists, covers the frame and has that face.
        var byFrame: [Int: [ReidPick]] = [:]
        for p in plan where p.frame < times.count {
            if let t = byID[p.id], FacesReid.keepPick(t, frame: p.frame, box: p.box) { byFrame[p.frame, default: []].append(p) }
        }
        if byFrame.isEmpty { return [] }
        if isStopped() { return nil }
        let asset = AVURLAsset(url: url)
        do {
            guard let track = try await asset.loadTracks(withMediaType: .video).first else { return nil }
            let transform = try await track.load(.preferredTransform)
            let wanted = byFrame
            return try await withCheckedThrowingContinuation { (cont: CheckedContinuation<[[Int]]?, Error>) in
                DispatchQueue.global(qos: .userInitiated).async {
                    do {
                        let model: ReidEmbedding
                        if let make = embedder { model = try make() } else { model = try FaceEmbedder() }
                        let samples = try read(asset: asset, track: track, transform: transform, wanted: wanted,
                                               width: width, height: height, embedder: model,
                                               progress: progress, isStopped: isStopped)
                        guard let s = samples else {
                            cont.resume(returning: nil)
                            return
                        }
                        let items = chosen.map { t in ReidItem(id: t.id, first: t.first, last: t.last, samples: s[t.id] ?? [], piece: t.piece ?? false) }
                        cont.resume(returning: FacesReid.groupTracks(items))
                    } catch {
                        cont.resume(throwing: error)
                    }
                }
            }
        } catch {
            NSLog("[ONIT] grouping the faces failed: \(error)")
            return nil
        }
    }

    /// The embeddings of each track's crops, or nil when stopped.
    private static func read(asset: AVURLAsset, track: AVAssetTrack, transform: CGAffineTransform,
                             wanted: [Int: [ReidPick]], width: Int, height: Int, embedder: ReidEmbedding,
                             progress: (Double) -> Void, isStopped: () -> Bool) throws -> [Int: [[Double]]]? {
        let (rotation, mirror) = Orientation.of(transform)
        let turns = rotation == 90 || rotation == 270
        let dw = FacesReid.decodeWidth(width, height)
        let dh = max(1, Int((Double(height) * Double(dw) / Double(max(1, width)) + 0.5).rounded(.down)))
        let image = BGRAImage(width: dw, height: dh)
        let scratch: BGRAImage? = rotation == 0 ? nil : (turns ? BGRAImage(width: dh, height: dw) : BGRAImage(width: dw, height: dh))

        let reader = try AVAssetReader(asset: asset)
        let settings: [String: Any] = [kCVPixelBufferPixelFormatTypeKey as String: Int(kCVPixelFormatType_32BGRA)]
        let output = AVAssetReaderTrackOutput(track: track, outputSettings: settings)
        output.alwaysCopiesSampleData = false
        guard reader.canAdd(output) else { throw AnalyzeError.readFailed("cannot read the video track") }
        reader.add(output)
        guard reader.startReading() else { throw AnalyzeError.readFailed("cannot start reading") }
        defer { reader.cancelReading() }

        var samples: [Int: [[Double]]] = [:]
        var index = 0
        var done = 0
        var ended = false
        var stopped = false
        while !ended && !stopped && done < wanted.count {
            try autoreleasepool {
                if isStopped() {
                    stopped = true
                    return
                }
                guard let sb = output.copyNextSampleBuffer() else {
                    ended = true
                    return
                }
                guard let pb = CMSampleBufferGetImageBuffer(sb) else { return }
                if !CMSampleBufferGetPresentationTimeStamp(sb).seconds.isFinite { return }
                CVPixelBufferLockBaseAddress(pb, .readOnly)
                defer { CVPixelBufferUnlockBaseAddress(pb, .readOnly) }
                guard let base = CVPixelBufferGetBaseAddress(pb) else { return }
                let i = index
                index += 1
                guard let picks = wanted[i] else { return }
                Resample.upright(src: base, srcW: CVPixelBufferGetWidth(pb), srcH: CVPixelBufferGetHeight(pb),
                                 srcRowBytes: CVPixelBufferGetBytesPerRow(pb), rotation: rotation, mirror: mirror,
                                 scratch: scratch, dst: image)
                for p in picks {
                    if isStopped() {
                        stopped = true
                        return
                    }
                    if let e = try embedder.embed(frame: image, box: p.box) { samples[p.id, default: []].append(e) }
                }
                done += 1
                progress(Double(done) / Double(wanted.count))
            }
        }
        if stopped { return nil }
        if reader.status == .failed { throw AnalyzeError.readFailed("reading failed") }
        return samples
    }
}
