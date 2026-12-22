// The video's sound as 16 kHz mono 16-bit samples in a temporary file (a long video does not fit in memory as floats),
// with its 20 ms dB envelope (the chunk plan snaps its cuts to the quietest places). Decoding goes through the ORIGINAL
// audio of the asset (never the bleeped one), and the 16 kHz conversion through SubsResampler (the reference's sinc).
import Foundation
import AVFoundation

enum SubsPcmError: Error {
    case noAudio
    case failed
}

final class SubsPcm {
    static let rate = 16000
    static let stepSamples = rate * SubsChunkPlan.stepMs / 1000

    let url: URL
    private(set) var samples: Int
    private(set) var env: [Float]

    var durationMs: Int { samples * 1000 / SubsPcm.rate }

    init(url: URL, samples: Int, env: [Float]) {
        self.url = url
        self.samples = samples
        self.env = env
    }

    /// Reads `count` samples from `start` as floats in -1...1 (fewer at the end).
    func read(start: Int, count: Int) throws -> [Float] {
        let s = max(0, min(start, samples))
        let n = max(0, min(count, samples - s))
        if n == 0 { return [] }
        let h = try FileHandle(forReadingFrom: url)
        defer { try? h.close() }
        try h.seek(toOffset: UInt64(s) * 2)
        guard let d = try h.read(upToCount: n * 2), d.count >= 2 else { return [] }
        let m = d.count / 2
        var out = [Float](repeating: 0, count: m)
        d.withUnsafeBytes { raw in
            for i in 0..<m {
                let v = raw.loadUnaligned(fromByteOffset: i * 2, as: Int16.self)
                out[i] = Float(Int16(littleEndian: v)) / 32768
            }
        }
        return out
    }

    func remove() {
        try? FileManager.default.removeItem(at: url)
    }

    /// Decodes the audio of `asset` into `url`. `isActive` is asked between buffers (false: CancellationError).
    static func decode(asset: AVAsset, to url: URL, isActive: @escaping () -> Bool, progress: @escaping (Double) -> Void) async throws -> SubsPcm {
        let tracks = try await asset.loadTracks(withMediaType: .audio)
        guard let track = tracks.first else { throw SubsPcmError.noAudio }
        let duration = (try? await asset.load(.duration).seconds) ?? 0
        var inRate = 44100
        if let fd = (try? await track.load(.formatDescriptions))?.first,
           let asbd = CMAudioFormatDescriptionGetStreamBasicDescription(fd) {
            inRate = max(8000, Int(asbd.pointee.mSampleRate))
        }
        return try await Task.detached(priority: .userInitiated) { () -> SubsPcm in
            try decodeSync(asset: asset, track: track, inRate: inRate, duration: duration, to: url, isActive: isActive, progress: progress)
        }.value
    }

    private static func decodeSync(asset: AVAsset, track: AVAssetTrack, inRate: Int, duration: Double, to url: URL,
                                   isActive: () -> Bool, progress: (Double) -> Void) throws -> SubsPcm {
        guard let reader = try? AVAssetReader(asset: asset) else { throw SubsPcmError.failed }
        let settings: [String: Any] = [
            AVFormatIDKey: kAudioFormatLinearPCM,
            AVLinearPCMBitDepthKey: 32,
            AVLinearPCMIsFloatKey: true,
            AVLinearPCMIsBigEndianKey: false,
            AVLinearPCMIsNonInterleaved: false,
            AVNumberOfChannelsKey: 1,
            AVSampleRateKey: inRate,
        ]
        let out = AVAssetReaderTrackOutput(track: track, outputSettings: settings)
        out.alwaysCopiesSampleData = false
        guard reader.canAdd(out) else { throw SubsPcmError.failed }
        reader.add(out)
        guard reader.startReading() else { throw SubsPcmError.failed }
        guard let rs = SubsResampler(inRate: inRate, outRate: rate) else { throw SubsPcmError.failed }
        FileManager.default.createFile(atPath: url.path, contents: nil)
        let file = try FileHandle(forWritingTo: url)
        defer { try? file.close() }
        var total = 0
        var env: [Float] = []
        var stepSum = 0.0
        var stepN = 0
        func write(_ f: [Float]) throws {
            if f.isEmpty { return }
            var bytes = [UInt8](repeating: 0, count: f.count * 2)
            for i in 0..<f.count {
                let c = max(-1, min(1, f[i]))
                let v = Int16((c * 32767).rounded())
                bytes[i * 2] = UInt8(truncatingIfNeeded: v)
                bytes[i * 2 + 1] = UInt8(truncatingIfNeeded: v >> 8)
                stepSum += Double(c) * Double(c)
                stepN += 1
                if stepN == stepSamples {
                    env.append(Float(10 * log10(max(stepSum / Double(stepSamples), 1e-10))))
                    stepSum = 0
                    stepN = 0
                }
            }
            total += f.count
            try file.write(contentsOf: Data(bytes))
        }
        while let sb = out.copyNextSampleBuffer() {
            if !isActive() {
                reader.cancelReading()
                throw CancellationError()
            }
            guard let block = CMSampleBufferGetDataBuffer(sb) else { continue }
            var length = 0
            var ptr: UnsafeMutablePointer<CChar>?
            guard CMBlockBufferGetDataPointer(block, atOffset: 0, lengthAtOffsetOut: nil, totalLengthOut: &length, dataPointerOut: &ptr) == kCMBlockBufferNoErr,
                  let p = ptr else { continue }
            let n = length / MemoryLayout<Float>.size
            let chunk = p.withMemoryRebound(to: Float.self, capacity: n) { Array(UnsafeBufferPointer(start: $0, count: n)) }
            try write(rs.push(chunk))
            if duration > 0 {
                progress(min(1, CMTimeGetSeconds(CMSampleBufferGetPresentationTimeStamp(sb)) / duration))
            }
        }
        if reader.status == .failed { throw SubsPcmError.failed }
        try write(rs.end())
        progress(1)
        if total == 0 { throw SubsPcmError.noAudio }
        return SubsPcm(url: url, samples: total, env: env)
    }
}
