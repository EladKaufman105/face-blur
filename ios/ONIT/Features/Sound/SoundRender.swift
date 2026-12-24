// Making the processed sound: decode the source's audio to Float PCM, run the chain (cleanup, voice change, bleeps,
// effects) and write a WAV of the SAME length as the source, in SOURCE time. `SoundRenderer` runs the jobs in the
// background (one per cache key), keeps their state (busy / failed / cancelled) and tells the editor when one is done.
import Foundation
import AVFoundation
import CoreMedia

enum SoundRenderError: Error, Equatable {
    case undecodable
    case readerFailed(String)
    case writeFailed(String)
    case noSource
}

struct SoundRenderResult: Equatable {
    var url: URL
    var key: String
    var meta: SoundRenderMeta
}

// MARK: - the chain on arrays (pure: tested against the web's output)

enum SoundPipeline {
    struct Base {
        var planes: [[Float]]
        var rate: Double
        var lufs: Double?
        var gainDb: Double
    }

    /// Mono mix of the planes (the web decodes to mono the same way).
    static func downmix(_ planes: [[Float]]) -> [Float] {
        guard let first = planes.first else { return [] }
        if planes.count == 1 { return first }
        let ch = Float(planes.count)
        var mono = [Float](repeating: 0, count: first.count)
        for p in planes {
            let m = min(p.count, mono.count)
            for i in 0..<m { mono[i] += p[i] / ch }
        }
        return mono
    }

    /// Cleanup, voice change and bleeps (everything but the effects). A job that needs none of them leaves the
    /// planes as they are.
    static func base(planes: [[Float]], rate: Double, job: SoundJob, beat: SoundBeat? = nil,
                     progress: ((Double) -> Void)? = nil) throws -> Base {
        guard job.needsMono else { return Base(planes: planes, rate: rate, lufs: nil, gainDb: 0) }
        var mono = downmix(planes)
        var lufs: Double?
        var gainDb = 0.0
        if job.cleanup.isOn {
            let c = try SoundCleanup.cleanup(mono, rate: rate, job.cleanup, beat: beat)
            mono = c.data
            lufs = c.lufs
            gainDb = c.gainDb
        }
        progress?(0.6)
        // The bleeps' level is measured on the cleaned sound, as the web does (voice.ts is given cleanup's output).
        let data = try SoundVoice.process(mono, rate: rate, fx: job.voice, bleeps: job.bleeps, tone: job.tone, beat: beat)
        return Base(planes: [data], rate: rate, lufs: lufs, gainDb: gainDb)
    }

    /// The effects mixed into the base (a soft limit where they pile up).
    static func mixEffects(_ base: Base, sfx: [SoundSfxClip]) throws -> [[Float]] {
        var planes = base.planes
        if !sfx.isEmpty {
            let samples = try SoundLibrary.samples(for: sfx)
            SoundLibrary.mixInto(&planes, rate: base.rate, t0: 0, sounds: samples)
        }
        return planes
    }
}

// MARK: - reading the source's sound

enum SoundDecode {
    /// How many samples of silence go before a buffer that starts at `pts` seconds when `have` samples (at `rate`) are
    /// already placed: the source's time base is kept (audio that starts after 0, or after a gap, is not shifted
    /// earlier). Subtitles' 16 kHz decoder (SubsPcm) and Cut's level envelope use this very rule, so the words' times
    /// and the processed sound (the bleeps) agree. Overlaps and negative times add nothing.
    static func silencePadding(pts: Double, rate: Double, have: Int) -> Int {
        guard pts.isFinite, pts > 0, rate > 0 else { return 0 }
        let at = soundJSRound(pts * rate)
        return at > have ? at - have : 0
    }

    /// All of the source's first audio track as Float planes at its own rate, `frames` long (padded with silence or
    /// cut). A source with no sound gives silence at 48 kHz. Throws when the sound cannot be decoded: the chain must
    /// never export a sound it could not process.
    static func planes(of asset: AVAsset, seconds: Double,
                       progress: ((Double) -> Void)? = nil) async throws -> (planes: [[Float]], rate: Double) {
        let tracks = try await asset.loadTracks(withMediaType: .audio)
        guard let track = tracks.first else {
            return ([[Float](repeating: 0, count: Int((seconds * 48000).rounded(.up)))], 48000)
        }
        let decodable = try await track.load(.isDecodable)
        if !decodable { throw SoundRenderError.undecodable }
        let reader = try AVAssetReader(asset: asset)
        let output = AVAssetReaderTrackOutput(track: track, outputSettings: [
            AVFormatIDKey: kAudioFormatLinearPCM,
            AVLinearPCMBitDepthKey: 32,
            AVLinearPCMIsFloatKey: true,
            AVLinearPCMIsBigEndianKey: false,
            AVLinearPCMIsNonInterleaved: false,
        ])
        output.alwaysCopiesSampleData = false
        guard reader.canAdd(output) else { throw SoundRenderError.readerFailed("cannot add output") }
        reader.add(output)
        guard reader.startReading() else {
            throw SoundRenderError.readerFailed(reader.error?.localizedDescription ?? "cannot start")
        }
        var planes: [[Float]] = []
        var rate = 0.0
        var channels = 0
        var raw = [Float]()
        while let sb = output.copyNextSampleBuffer() {
            try Task.checkCancellation()
            if channels == 0 {
                guard let fd = CMSampleBufferGetFormatDescription(sb),
                      let asbd = CMAudioFormatDescriptionGetStreamBasicDescription(fd)?.pointee,
                      asbd.mChannelsPerFrame > 0, asbd.mSampleRate > 0 else {
                    throw SoundRenderError.readerFailed("no format")
                }
                channels = Int(asbd.mChannelsPerFrame)
                rate = asbd.mSampleRate
                planes = [[Float]](repeating: [], count: channels)
            }
            guard let bb = CMSampleBufferGetDataBuffer(sb) else { continue }
            let len = CMBlockBufferGetDataLength(bb)
            let frames = len / (4 * channels)
            if frames == 0 { continue }
            if raw.count < frames * channels { raw = [Float](repeating: 0, count: frames * channels) }
            let status = raw.withUnsafeMutableBytes { p -> OSStatus in
                guard let base = p.baseAddress else { return -1 }
                return CMBlockBufferCopyDataBytes(bb, atOffset: 0, dataLength: frames * channels * 4, destination: base)
            }
            if status != kCMBlockBufferNoErr { throw SoundRenderError.readerFailed("copy \(status)") }
            // Where the track starts after the start of the video, leave silence before it.
            let pts = CMTimeGetSeconds(CMSampleBufferGetPresentationTimeStamp(sb))
            let pad = SoundDecode.silencePadding(pts: pts, rate: rate, have: planes[0].count)
            if pad > 0 {
                for c in 0..<channels { planes[c].append(contentsOf: [Float](repeating: 0, count: pad)) }
            }
            for c in 0..<channels {
                var plane = [Float](repeating: 0, count: frames)
                for i in 0..<frames { plane[i] = raw[i * channels + c] }
                planes[c].append(contentsOf: plane)
            }
            if seconds > 0 { progress?(min(1, Double(planes[0].count) / (seconds * rate))) }
        }
        if reader.status == .failed {
            throw SoundRenderError.readerFailed(reader.error?.localizedDescription ?? "failed")
        }
        if channels == 0 {
            return ([[Float](repeating: 0, count: Int((seconds * 48000).rounded(.up)))], 48000)
        }
        let target = Int((seconds * rate).rounded(.up))
        for c in 0..<channels {
            if planes[c].count > target {
                planes[c].removeSubrange(target...)
            } else if planes[c].count < target {
                planes[c].append(contentsOf: [Float](repeating: 0, count: target - planes[c].count))
            }
        }
        return (planes, rate)
    }
}

// MARK: - writing

enum SoundWav {
    /// Writes 16-bit PCM WAV (clipped to full scale).
    static func write(planes: [[Float]], rate: Double, to url: URL) throws {
        let ch = planes.count
        let n = planes.first?.count ?? 0
        guard ch > 0, let format = AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: rate,
                                                 channels: AVAudioChannelCount(ch), interleaved: false) else {
            throw SoundRenderError.writeFailed("format")
        }
        try? FileManager.default.removeItem(at: url)
        let settings: [String: Any] = [
            AVFormatIDKey: kAudioFormatLinearPCM,
            AVSampleRateKey: rate,
            AVNumberOfChannelsKey: ch,
            AVLinearPCMBitDepthKey: 16,
            AVLinearPCMIsFloatKey: false,
            AVLinearPCMIsBigEndianKey: false,
            AVLinearPCMIsNonInterleaved: false,
        ]
        let chunk = 16384
        guard let buf = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: AVAudioFrameCount(chunk)) else {
            throw SoundRenderError.writeFailed("buffer")
        }
        let file = try AVAudioFile(forWriting: url, settings: settings, commonFormat: .pcmFormatFloat32, interleaved: false)
        var pos = 0
        while pos < n {
            let m = min(chunk, n - pos)
            buf.frameLength = AVAudioFrameCount(m)
            guard let data = buf.floatChannelData else { throw SoundRenderError.writeFailed("channels") }
            for c in 0..<ch {
                let dst = data[c]
                let plane = planes[c]
                for i in 0..<m { dst[i] = max(-1, min(1, plane[pos + i])) }
            }
            try file.write(from: buf)
            pos += m
            try Task.checkCancellation()
        }
    }
}

// MARK: - the renderer

enum SoundRenderState: Equatable {
    case busy(Double)
    case failed(String)
    /// The user cancelled it: not started again by itself.
    case cancelled
}

final class SoundRenderer {
    static let shared = SoundRenderer()
    /// Posted on the main queue whenever a job's state changes (userInfo "key").
    static let changed = Notification.Name("ONITSoundRenderChanged")

    private let lock = NSLock()
    private var states: [String: SoundRenderState] = [:]
    private var tasks: [String: Task<Void, Never>] = [:]
    private var userCancelled = Set<String>()
    private var lastPosted: [String: Double] = [:]
    /// The last result before the effects, so moving an effect does not run the noise reduction again.
    private var baseCache: (key: String, base: SoundPipeline.Base)?

    func state(_ key: String) -> SoundRenderState? {
        lock.lock()
        defer { lock.unlock() }
        return states[key]
    }

    /// Starts making the file for `job` unless it is there, running, failed or cancelled (those are left as they
    /// are: a failure is not retried in a loop). `delay` lets a quick series of edits (a drag) settle first.
    @discardableResult
    func begin(job: SoundJob, sourceURL: URL, delay: Double = 0.35) -> String {
        let key = SoundCache.key(job, sourceURL: sourceURL)
        lock.lock()
        if SoundCache.readyFile(key) != nil || states[key] != nil {
            lock.unlock()
            return key
        }
        states[key] = .busy(0)
        userCancelled.remove(key)
        let task = Task.detached(priority: .userInitiated) { [weak self] in
            do {
                if delay > 0 { try await Task.sleep(nanoseconds: UInt64(delay * 1_000_000_000)) }
                _ = try await SoundRenderer.render(job: job, sourceURL: sourceURL, progress: { p in
                    self?.setProgress(key, p)
                })
                self?.finish(key, error: nil)
            } catch {
                self?.finish(key, error: error)
            }
        }
        tasks[key] = task
        lock.unlock()
        post(key)
        return key
    }

    /// The user's Cancel: the job stays cancelled until asked for again.
    func cancel(_ key: String) {
        lock.lock()
        userCancelled.insert(key)
        let t = tasks[key]
        lock.unlock()
        t?.cancel()
    }

    /// Stops the jobs the edit has moved on from (no sticky state: coming back to them starts them again).
    func supersede(except key: String?) {
        lock.lock()
        let running = tasks.filter { $0.key != key }
        lock.unlock()
        for (_, t) in running { t.cancel() }
    }

    func stopAll() {
        lock.lock()
        let running = tasks
        lock.unlock()
        for (_, t) in running { t.cancel() }
    }

    /// Forgets a FAILED state of `key` (the edit came back to it, or the user asked again), so it can be made again.
    /// A running or cancelled job is left as it is.
    func clearFailed(_ key: String) {
        lock.lock()
        if case .failed = states[key] ?? .cancelled { states[key] = nil }
        lock.unlock()
    }

    /// Tests only: puts the state of `key` where a render would have left it.
    func setStateForTesting(_ key: String, _ state: SoundRenderState?) {
        lock.lock()
        states[key] = state
        lock.unlock()
    }

    /// Clears a failed or cancelled state and starts the job again.
    @discardableResult
    func retry(job: SoundJob, sourceURL: URL) -> String {
        let key = SoundCache.key(job, sourceURL: sourceURL)
        lock.lock()
        if case .busy = states[key] ?? .cancelled {
            lock.unlock()
            return key
        }
        states[key] = nil
        userCancelled.remove(key)
        lock.unlock()
        return begin(job: job, sourceURL: sourceURL, delay: 0)
    }

    func forgetMemory() {
        lock.lock()
        baseCache = nil
        lock.unlock()
    }

    private func setProgress(_ key: String, _ p: Double) {
        lock.lock()
        guard case .busy = states[key] ?? .cancelled else {
            lock.unlock()
            return
        }
        states[key] = .busy(p)
        let last = lastPosted[key] ?? -1
        let send = p - last >= 0.02
        if send { lastPosted[key] = p }
        lock.unlock()
        if send { post(key) }
    }

    private func finish(_ key: String, error: Error?) {
        lock.lock()
        tasks[key] = nil
        lastPosted[key] = nil
        if let error = error {
            if error is CancellationError || (error as NSError).code == NSURLErrorCancelled {
                states[key] = userCancelled.contains(key) ? .cancelled : nil
            } else {
                states[key] = .failed(String(describing: error))
            }
        } else {
            states[key] = nil
        }
        lock.unlock()
        post(key)
    }

    private func post(_ key: String) {
        DispatchQueue.main.async {
            NotificationCenter.default.post(name: SoundRenderer.changed, object: nil, userInfo: ["key": key])
        }
    }

    // MARK: the work

    /// Makes the file for `job` (or finds it) and returns it. Cancellable (the surrounding Task).
    static func render(job: SoundJob, sourceURL: URL, progress: ((Double) -> Void)? = nil) async throws -> SoundRenderResult {
        let key = SoundCache.key(job, sourceURL: sourceURL)
        if let u = SoundCache.readyFile(key), let m = SoundCache.meta(key) {
            return SoundRenderResult(url: u, key: key, meta: m)
        }
        let beat: SoundBeat = { try Task.checkCancellation() }
        let asset = AVURLAsset(url: sourceURL)
        let duration = try await asset.load(.duration)
        let seconds = CMTimeGetSeconds(duration)
        guard seconds.isFinite, seconds > 0 else { throw SoundRenderError.noSource }
        let baseKey = SoundCache.baseKey(job, sourceURL: sourceURL)

        var base: SoundPipeline.Base
        if let cached = shared.cachedBase(baseKey) {
            base = cached
            progress?(0.9)
        } else {
            var decoded = try await SoundDecode.planes(of: asset, seconds: seconds, progress: { progress?($0 * 0.3) })
            try beat()
            // Handed over, not copied: a job that goes through the mono chain keeps only the mix while it runs (a long
            // video's channels are big).
            let rate = decoded.rate
            let planes = job.needsMono ? [SoundPipeline.downmix(decoded.planes)] : decoded.planes
            decoded.planes = []
            base = try SoundPipeline.base(planes: planes, rate: rate, job: job, beat: beat,
                                          progress: { progress?(0.3 + $0 * 0.6) })
            shared.storeBase(baseKey, base)
        }
        try beat()
        let planes = try SoundPipeline.mixEffects(base, sfx: job.sfx)
        progress?(0.95)
        let meta = SoundRenderMeta(lufs: base.lufs, gainDb: base.gainDb, seconds: seconds)
        let partial = SoundCache.partialURL(key)
        try SoundWav.write(planes: planes, rate: base.rate, to: partial)
        try beat()
        if let data = try? JSONEncoder().encode(meta) { try? data.write(to: SoundCache.metaURL(key), options: .atomic) }
        let final = SoundCache.wavURL(key)
        try? FileManager.default.removeItem(at: final)
        try FileManager.default.moveItem(at: partial, to: final)
        SoundCache.evict(keeping: key)
        progress?(1)
        return SoundRenderResult(url: final, key: key, meta: meta)
    }

    private func cachedBase(_ key: String) -> SoundPipeline.Base? {
        lock.lock()
        defer { lock.unlock() }
        if let c = baseCache, c.key == key { return c.base }
        return nil
    }

    private func storeBase(_ key: String, _ base: SoundPipeline.Base) {
        lock.lock()
        baseCache = (key, base)
        lock.unlock()
    }
}
