import XCTest
import AVFoundation
import CoreMedia
import CoreVideo
@testable import ONIT

/// A clip WITH sound, made in the test: a solid-colour video and a mono 16-bit 44.1 kHz track of a 440 Hz tone with a
/// 1.7 kHz burst inside `burst`.
enum SoundTestClip {
    static let rate = 44100.0
    static let seconds = 2.0
    static let burst = TimeSpan(start: 0.8, end: 1.0)
    static let burstHz = 1700.0
    static let toneHz = 440.0

    static func samples() -> [Int16] {
        let n = Int(rate * seconds)
        return (0..<n).map { i in
            let t = Double(i) / rate
            var v = 0.3 * sin(2 * Double.pi * toneHz * t)
            if t >= burst.start && t < burst.end { v += 0.4 * sin(2 * Double.pi * burstHz * t) }
            return Int16(max(-32767, min(32767, (v * 32767).rounded())))
        }
    }

    private static func pcmBuffer(_ s: ArraySlice<Int16>, startFrame: Int) throws -> CMSampleBuffer {
        var asbd = AudioStreamBasicDescription(mSampleRate: rate, mFormatID: kAudioFormatLinearPCM,
                                               mFormatFlags: kLinearPCMFormatFlagIsSignedInteger | kLinearPCMFormatFlagIsPacked,
                                               mBytesPerPacket: 2, mFramesPerPacket: 1, mBytesPerFrame: 2,
                                               mChannelsPerFrame: 1, mBitsPerChannel: 16, mReserved: 0)
        var fd: CMAudioFormatDescription?
        CMAudioFormatDescriptionCreate(allocator: kCFAllocatorDefault, asbd: &asbd, layoutSize: 0, layout: nil,
                                       magicCookieSize: 0, magicCookie: nil, extensions: nil, formatDescriptionOut: &fd)
        let bytes = s.count * 2
        var bb: CMBlockBuffer?
        CMBlockBufferCreateWithMemoryBlock(allocator: kCFAllocatorDefault, memoryBlock: nil, blockLength: bytes,
                                           blockAllocator: kCFAllocatorDefault, customBlockSource: nil, offsetToData: 0,
                                           dataLength: bytes, flags: CMBlockBufferFlags(kCMBlockBufferAssureMemoryNowFlag), blockBufferOut: &bb)
        let block = try XCTUnwrap(bb)
        let array = Array(s)
        array.withUnsafeBytes { p in
            _ = CMBlockBufferReplaceDataBytes(with: p.baseAddress!, blockBuffer: block, offsetIntoDestination: 0, dataLength: bytes)
        }
        var sb: CMSampleBuffer?
        CMAudioSampleBufferCreateReadyWithPacketDescriptions(allocator: kCFAllocatorDefault, dataBuffer: block,
                                                             formatDescription: try XCTUnwrap(fd), sampleCount: s.count,
                                                             presentationTimeStamp: CMTime(value: CMTimeValue(startFrame), timescale: CMTimeScale(rate)),
                                                             packetDescriptions: nil, sampleBufferOut: &sb)
        return try XCTUnwrap(sb)
    }

    /// `audioDelay`: the audio track's first sample is at this presentation time (seconds): the tone and the burst are
    /// that much later than in the video.
    static func make(audioDelay: Double = 0) async throws -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("sound-clip-\(UUID().uuidString).mov")
        try? FileManager.default.removeItem(at: url)
        let width = 160, height = 120, fps = 10
        let writer = try AVAssetWriter(outputURL: url, fileType: .mov)
        let video = AVAssetWriterInput(mediaType: .video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: width, AVVideoHeightKey: height,
        ])
        video.expectsMediaDataInRealTime = false
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: video, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: width, kCVPixelBufferHeightKey as String: height,
        ])
        let audio = AVAssetWriterInput(mediaType: .audio, outputSettings: [
            AVFormatIDKey: kAudioFormatLinearPCM, AVSampleRateKey: rate, AVNumberOfChannelsKey: 1,
            AVLinearPCMBitDepthKey: 16, AVLinearPCMIsFloatKey: false, AVLinearPCMIsBigEndianKey: false,
            AVLinearPCMIsNonInterleaved: false,
        ])
        audio.expectsMediaDataInRealTime = false
        writer.add(video)
        writer.add(audio)
        XCTAssertTrue(writer.startWriting(), "\(String(describing: writer.error))")
        writer.startSession(atSourceTime: .zero)
        let all = samples()
        let delayFrames = Int((audioDelay * rate).rounded())
        let perStep = Int(rate) / fps
        func waitReady(_ input: AVAssetWriterInput) async throws {
            var waited = 0
            while !input.isReadyForMoreMediaData {
                try await Task.sleep(nanoseconds: 5_000_000)
                waited += 1
                if waited > 2000 { throw NSError(domain: "SoundTestClip", code: 1) }
            }
        }
        for i in 0..<(Int(seconds) * fps) {
            var pb: CVPixelBuffer?
            CVPixelBufferCreate(nil, width, height, kCVPixelFormatType_32BGRA, nil, &pb)
            let buffer = try XCTUnwrap(pb)
            CVPixelBufferLockBaseAddress(buffer, [])
            if let base = CVPixelBufferGetBaseAddress(buffer) {
                memset(base, Int32(60 + i * 5), CVPixelBufferGetHeight(buffer) * CVPixelBufferGetBytesPerRow(buffer))
            }
            CVPixelBufferUnlockBaseAddress(buffer, [])
            try await waitReady(video)
            XCTAssertTrue(adaptor.append(buffer, withPresentationTime: CMTime(value: CMTimeValue(i), timescale: CMTimeScale(fps))))
            try await waitReady(audio)
            let from = i * perStep
            XCTAssertTrue(audio.append(try pcmBuffer(all[from..<(from + perStep)], startFrame: from + delayFrames)))
        }
        video.markAsFinished()
        audio.markAsFinished()
        await writer.finishWriting()
        XCTAssertEqual(writer.status, .completed, "\(String(describing: writer.error))")
        return url
    }
}

/// The audio chain end to end on a clip with sound: the processed sound is made, has the source's length, and the
/// original is gone where it must be (PRIVACY).
final class SoundE2ETests: XCTestCase {
    private var oldSpans: ((EditModel) -> [TimeSpan])!
    private var oldTone: ((EditModel) -> Bool)!
    private var made: [URL] = []

    override func setUp() {
        super.setUp()
        oldSpans = FeatureBridge.bleepSpans
        oldTone = FeatureBridge.bleepTone
    }

    override func tearDown() {
        FeatureBridge.bleepSpans = oldSpans
        FeatureBridge.bleepTone = oldTone
        for u in made { try? FileManager.default.removeItem(at: u) }
        made = []
        super.tearDown()
    }

    private func clip() async throws -> URL {
        let u = try await SoundTestClip.make()
        made.append(u)
        return u
    }

    /// The amplitude of `hz` in `x` between `from` and `to` seconds (a single-bin DFT).
    private func amplitude(_ x: [Float], rate: Double, hz: Double, from: Double, to: Double) -> Double {
        let i0 = max(0, Int(from * rate)), i1 = min(x.count, Int(to * rate))
        if i1 <= i0 { return 0 }
        var c = 0.0, s = 0.0
        for i in i0..<i1 {
            let w = 2 * Double.pi * hz * Double(i) / rate
            c += Double(x[i]) * cos(w)
            s += Double(x[i]) * sin(w)
        }
        return 2 * (c * c + s * s).squareRoot() / Double(i1 - i0)
    }

    private func decode(_ url: URL, seconds: Double) async throws -> (planes: [[Float]], rate: Double) {
        return try await SoundDecode.planes(of: AVURLAsset(url: url), seconds: seconds)
    }

    private func render(_ edit: EditModel, source: URL) async throws -> SoundRenderResult {
        let plan = AudioPlan.make(edit: edit, timeMap: TimeMap.identity(sourceDuration: SoundTestClip.seconds))
        let job = try XCTUnwrap(plan.job)
        return try await SoundRenderer.render(job: job, sourceURL: source)
    }

    func testTheClipHasTheSoundWeMade() async throws {
        let url = try await clip()
        let src = try await decode(url, seconds: SoundTestClip.seconds)
        XCTAssertEqual(src.rate, SoundTestClip.rate)
        XCTAssertEqual(src.planes.count, 1)
        XCTAssertEqual(src.planes[0].count, Int(SoundTestClip.rate * SoundTestClip.seconds))
        XCTAssertEqual(amplitude(src.planes[0], rate: src.rate, hz: SoundTestClip.toneHz, from: 0.1, to: 0.6), 0.3, accuracy: 0.02)
        XCTAssertEqual(amplitude(src.planes[0], rate: src.rate, hz: SoundTestClip.burstHz, from: 0.82, to: 0.98), 0.4, accuracy: 0.03)
    }

    /// PRIVACY: a bleep span with silence: the burst (and the speech) inside it is gone; outside it is the source.
    func testBleepWithSilenceDiscardsTheOriginalInsideTheSpan() async throws {
        let url = try await clip()
        FeatureBridge.bleepSpans = { _ in [SoundTestClip.burst] }
        FeatureBridge.bleepTone = { _ in false }
        let result = try await render(EditModel(), source: url)
        let out = try await decode(result.url, seconds: SoundTestClip.seconds)
        let src = try await decode(url, seconds: SoundTestClip.seconds)

        // The same length as the source (the cuts' time map applies to the file unchanged).
        XCTAssertEqual(out.planes[0].count, src.planes[0].count)
        let fileDuration = CMTimeGetSeconds(AVURLAsset(url: result.url).duration)
        let sourceDuration = CMTimeGetSeconds(AVURLAsset(url: url).duration)
        XCTAssertEqual(fileDuration, sourceDuration, accuracy: 0.03)

        let r = out.rate
        XCTAssertLessThan(amplitude(out.planes[0], rate: r, hz: SoundTestClip.burstHz, from: 0.82, to: 0.98), 0.002, "the burst is still audible")
        XCTAssertLessThan(amplitude(out.planes[0], rate: r, hz: SoundTestClip.toneHz, from: 0.82, to: 0.98), 0.002, "the speech is still audible")
        // Before and after the bleep the sound is the source's.
        XCTAssertEqual(amplitude(out.planes[0], rate: r, hz: SoundTestClip.toneHz, from: 0.1, to: 0.7), 0.3, accuracy: 0.02)
        XCTAssertEqual(amplitude(out.planes[0], rate: r, hz: SoundTestClip.toneHz, from: 1.2, to: 1.9), 0.3, accuracy: 0.02)
        XCTAssertEqual(amplitude(out.planes[0], rate: r, hz: SoundTestClip.burstHz, from: 0.1, to: 0.7), 0, accuracy: 0.01)
    }

    /// PRIVACY: a bleep with a tone: the burst's frequency is gone, a 1 kHz beep (never louder than the maximum) is there.
    func testBleepWithToneReplacesTheOriginal() async throws {
        let url = try await clip()
        FeatureBridge.bleepSpans = { _ in [SoundTestClip.burst] }
        FeatureBridge.bleepTone = { _ in true }
        let result = try await render(EditModel(), source: url)
        let out = try await decode(result.url, seconds: SoundTestClip.seconds)
        let r = out.rate
        XCTAssertLessThan(amplitude(out.planes[0], rate: r, hz: SoundTestClip.burstHz, from: 0.82, to: 0.98), 0.002)
        XCTAssertLessThan(amplitude(out.planes[0], rate: r, hz: SoundTestClip.toneHz, from: 0.82, to: 0.98), 0.01)
        let beep = amplitude(out.planes[0], rate: r, hz: 1000, from: 0.82, to: 0.98)
        XCTAssertGreaterThan(beep, SoundVoice.bleepMinLevel * 0.8)
        XCTAssertLessThanOrEqual(beep, SoundVoice.bleepMaxLevel * 1.05)
    }

    /// PRIVACY: with the voice changed, the output is not the input and holds no copy of it.
    func testVoiceChangeLeavesNoCopyOfTheOriginal() async throws {
        let url = try await clip()
        FeatureBridge.bleepSpans = { _ in [] }
        let src = try await decode(url, seconds: SoundTestClip.seconds)
        for fx in [SoundVoiceFx.deep, .high, .robot, .disguise] {
            var e = EditModel()
            e.soundValue.voice = fx
            let result = try await render(e, source: url)
            let out = try await decode(result.url, seconds: SoundTestClip.seconds)
            XCTAssertEqual(out.planes[0].count, src.planes[0].count, fx.rawValue)
            let a = src.planes[0], b = out.planes[0]
            XCTAssertNotEqual(a, b)
            // The strongest normalized correlation over lags of up to 1 ms (a copy would show here).
            var energyA = 0.0, energyB = 0.0
            for i in 0..<a.count { energyA += Double(a[i]) * Double(a[i]); energyB += Double(b[i]) * Double(b[i]) }
            XCTAssertGreaterThan(energyB, 1e-3, "\(fx.rawValue): the output is silent")
            var best = 0.0
            for lag in -40...40 {
                var c = 0.0
                let lo = max(0, -lag), hi = min(a.count, a.count - lag)
                var i = lo
                while i < hi {
                    c += Double(a[i]) * Double(b[i + lag])
                    i += 4
                }
                best = max(best, abs(4 * c) / (energyA * energyB).squareRoot())
            }
            XCTAssertLessThan(best, 0.35, "\(fx.rawValue): the output still holds the original (correlation \(best))")
        }
    }

    func testMuteIsSilence() async throws {
        let url = try await clip()
        FeatureBridge.bleepSpans = { _ in [] }
        var e = EditModel()
        e.soundValue.voice = .mute
        let result = try await render(e, source: url)
        let out = try await decode(result.url, seconds: SoundTestClip.seconds)
        XCTAssertEqual(out.planes[0].map { abs($0) }.max() ?? 1, 0, accuracy: 1e-4)
    }

    func testEffectIsMixedAtItsTimeAndTheRestIsUntouched() async throws {
        let url = try await clip()
        FeatureBridge.bleepSpans = { _ in [] }
        var e = EditModel()
        e.soundValue.sfx = [SoundSfxClip(id: 1, sound: "click", at: 1.5, gain: 1)]
        let result = try await render(e, source: url)
        let out = try await decode(result.url, seconds: SoundTestClip.seconds)
        let src = try await decode(url, seconds: SoundTestClip.seconds)
        XCTAssertEqual(out.planes[0].count, src.planes[0].count)
        var before = 0.0
        for i in 0..<Int(1.45 * out.rate) { before = max(before, abs(Double(out.planes[0][i] - src.planes[0][i]))) }
        XCTAssertLessThan(before, 0.002, "the sound before the effect changed")
        var after = 0.0
        for i in Int(1.5 * out.rate)..<Int(1.7 * out.rate) { after = max(after, abs(Double(out.planes[0][i] - src.planes[0][i]))) }
        XCTAssertGreaterThan(after, 0.005, "the effect is not in the sound")
    }

    /// What the preview and the export get: an asset whose ONLY audio is the processed file.
    func testPrepareGivesTheProcessedSoundAsTheOnlyAudio() async throws {
        let url = try await clip()
        FeatureBridge.bleepSpans = { _ in [] }
        var e = EditModel()
        e.soundValue.voice = .deep
        let plan = AudioPlan.make(edit: e, timeMap: TimeMap.identity(sourceDuration: SoundTestClip.seconds))
        let job = try XCTUnwrap(plan.job)
        _ = try await SoundRenderer.render(job: job, sourceURL: url)
        let prepared = try plan.prepare(source: AVURLAsset(url: url))
        XCTAssertEqual(prepared.asset.tracks(withMediaType: .audio).count, 1)
        XCTAssertEqual(prepared.asset.tracks(withMediaType: .video).count, 1)
        XCTAssertEqual(CMTimeGetSeconds(prepared.asset.duration), SoundTestClip.seconds, accuracy: 0.1)
        // It is the processed file, not the source's sound.
        let pcm = try await SoundDecode.planes(of: prepared.asset, seconds: SoundTestClip.seconds)
        let tone = amplitude(pcm.planes[0], rate: pcm.rate, hz: SoundTestClip.toneHz, from: 0.1, to: 0.6)
        XCTAssertLessThan(tone, 0.05, "the original 440 Hz voice is in the output")
    }

    /// PRIVACY: while the processed sound is made the picture has NO sound, and when it failed `prepare` throws.
    func testNeverTheOriginalWhileMakingOrAfterAFailure() async throws {
        FeatureBridge.bleepSpans = { _ in [] }
        let url = try await clip()
        // A source the chain cannot process: a real file that is not media.
        let bad = FileManager.default.temporaryDirectory.appendingPathComponent("bad-\(UUID().uuidString).mov")
        try Data([0, 1, 2, 3]).write(to: bad)
        made.append(bad)
        var e = EditModel()
        e.soundValue.voice = .high
        let plan = AudioPlan.make(edit: e, timeMap: TimeMap.identity(sourceDuration: 1))
        let job = try XCTUnwrap(plan.job)
        let key = SoundCache.key(job, sourceURL: bad)

        // Being made: no audio at all (never the source's).
        let first = try plan.prepare(source: AVURLAsset(url: url))
        XCTAssertTrue(first.asset.tracks(withMediaType: .audio).isEmpty, "the original sound is played while the processed one is made")

        // Failed: prepare throws.
        _ = SoundRenderer.shared.begin(job: job, sourceURL: bad, delay: 0)
        var failed = false
        for _ in 0..<200 {
            if let st = SoundRenderer.shared.state(key), case .failed = st { failed = true; break }
            try await Task.sleep(nanoseconds: 50_000_000)
        }
        XCTAssertTrue(failed, "the render of a broken file did not fail")
        XCTAssertThrowsError(try plan.prepare(source: AVURLAsset(url: bad)))
        // and the export is blocked, with a way to try again.
        let old = SoundCache.activeSource
        SoundCache.activeSource = bad
        defer { SoundCache.activeSource = old }
        let blockers = SoundFeature.audioBlockers(e)
        XCTAssertFalse(blockers.isEmpty)
        XCTAssertFalse(blockers.first?.actions.isEmpty ?? true)
        SoundRenderer.shared.cancel(key)
        SoundRenderer.shared.stopAll()
    }

    /// Sound only: an .m4a with the processed sound, through the same plan, with no location or device metadata.
    func testSoundOnlyExportIsAnM4AOfTheProcessedSound() async throws {
        let url = try await clip()
        FeatureBridge.bleepSpans = { _ in [SoundTestClip.burst] }
        FeatureBridge.bleepTone = { _ in false }
        let e = EditModel()
        let plan0 = ExportPlan.make(kind: .soundOnly, sourceURL: url, name: "My clip", edit: e, prefs: ExportPrefs(),
                                    uprightSize: CGSize(width: 160, height: 120), sourceDuration: SoundTestClip.seconds)
        let job = try XCTUnwrap(plan0.audio.job)
        _ = try await SoundRenderer.render(job: job, sourceURL: url)
        let (session, out) = try SoundOnlyExport.makeSession(plan: plan0)
        XCTAssertEqual(out.pathExtension, "m4a")
        await withCheckedContinuation { (c: CheckedContinuation<Void, Never>) in session.exportAsynchronously { c.resume() } }
        XCTAssertEqual(session.status, .completed, "\(String(describing: session.error))")
        made.append(out.deletingLastPathComponent())
        let asset = AVURLAsset(url: out)
        XCTAssertEqual(asset.tracks(withMediaType: .audio).count, 1)
        XCTAssertTrue(asset.tracks(withMediaType: .video).isEmpty)
        XCTAssertEqual(CMTimeGetSeconds(asset.duration), SoundTestClip.seconds, accuracy: 0.15)
        let leaks = await ExportModel.privacyViolations(in: out)
        XCTAssertTrue(leaks.isEmpty, "\(leaks)")
        // The bleeped stretch is silent in the file that is saved.
        let pcm = try await SoundDecode.planes(of: asset, seconds: SoundTestClip.seconds)
        XCTAssertLessThan(amplitude(pcm.planes[0], rate: pcm.rate, hz: SoundTestClip.burstHz, from: 0.82, to: 0.98), 0.01)
        XCTAssertLessThan(amplitude(pcm.planes[0], rate: pcm.rate, hz: SoundTestClip.toneHz, from: 0.82, to: 0.98), 0.01)
    }
}
