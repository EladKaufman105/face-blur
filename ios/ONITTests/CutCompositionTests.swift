import XCTest
import AVFoundation
import CoreImage
@testable import ONIT

/// A cut video: the output is the kept time (video AND audio), and what reaches the render chain is the SOURCE time and the
/// SOURCE frame index (face blur looks its blurs up by them).
final class CutCompositionTests: XCTestCase {

    /// Records what each frame's context says.
    private final class Probe: FrameEffect {
        private let lock = NSLock()
        private var list: [(time: Double, source: Double, frame: Int)] = []
        func apply(_ image: CIImage, context: FrameContext) -> CIImage {
            lock.lock()
            list.append((context.time, context.sourceTime, context.frameIndex))
            lock.unlock()
            return image
        }
        var seen: [(time: Double, source: Double, frame: Int)] {
            lock.lock()
            defer { lock.unlock() }
            return list
        }
    }

    private func makeTone(seconds: Double) throws -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("tone-\(UUID().uuidString).caf")
        let format = try XCTUnwrap(AVAudioFormat(standardFormatWithSampleRate: 44100, channels: 1))
        let frames = AVAudioFrameCount(44100 * seconds)
        let buffer = try XCTUnwrap(AVAudioPCMBuffer(pcmFormat: format, frameCapacity: frames))
        buffer.frameLength = frames
        let p = try XCTUnwrap(buffer.floatChannelData)[0]
        for i in 0..<Int(frames) { p[i] = Float(0.3 * sin(Double(i) * 0.05)) }
        do {
            let file = try AVAudioFile(forWriting: url, settings: format.settings)
            try file.write(from: buffer)
        }
        return url
    }

    /// 3 seconds: 10 frames a second of video and a tone, as one asset with a video and an audio track.
    private func makeSource() async throws -> AVMutableComposition {
        let clip = try await TestClip.make(frames: 30)
        let tone = try makeTone(seconds: 3)
        let v = AVURLAsset(url: clip), a = AVURLAsset(url: tone)
        let comp = AVMutableComposition()
        let vt = try XCTUnwrap(comp.addMutableTrack(withMediaType: .video, preferredTrackID: kCMPersistentTrackID_Invalid))
        let at = try XCTUnwrap(comp.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid))
        let srcV = try XCTUnwrap(v.tracks(withMediaType: .video).first)
        let srcA = try XCTUnwrap(a.tracks(withMediaType: .audio).first)
        try vt.insertTimeRange(CMTimeRange(start: .zero, duration: v.duration), of: srcV, at: .zero)
        try at.insertTimeRange(CMTimeRange(start: .zero, duration: CMTime(seconds: 3, preferredTimescale: 600)), of: srcA, at: .zero)
        return comp
    }

    private func cutEdit() -> EditModel {
        var e = EditModel()
        // Cut 0...0.5 and 1.0...2.0 of 3 s: kept 0.5...1.0 and 2.0...3.0 = 1.5 s.
        CutOps.set(&e, [TimeSpan(start: 0, end: 0.5), TimeSpan(start: 1.0, end: 2.0)])
        let times = (0..<30).map { Double($0) / 10 }
        e.faces = FacesEdit(blurOn: true, analysis: Analysis(times: times, width: 160, height: 120, fps: 10, tracks: []), look: Look.default)
        return e
    }

    /// A sound track the source has switched off is not in what is exported or played, cut or not (it would be heard, or
    /// mixed in a second time).
    func testASoundTrackThatIsSwitchedOffStaysOut() async throws {
        let source = try await makeSource()
        let tone = AVURLAsset(url: try makeTone(seconds: 3))
        let extra = try XCTUnwrap(source.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid))
        try extra.insertTimeRange(CMTimeRange(start: .zero, duration: CMTime(seconds: 3, preferredTimescale: 600)),
                                  of: try XCTUnwrap(tone.tracks(withMediaType: .audio).first), at: .zero)
        extra.isEnabled = false
        XCTAssertEqual(source.tracks(withMediaType: .audio).count, 2)

        let whole = try CompositionBuilder.buildWithMix(asset: source, timeMap: TimeMap.identity(sourceDuration: 3), mix: nil,
                                                        always: true).asset
        XCTAssertFalse(whole === source)
        XCTAssertEqual(whole.tracks(withMediaType: .audio).count, 1)
        XCTAssertEqual(whole.tracks(withMediaType: .video).count, 1)
        XCTAssertEqual(whole.duration.seconds, 3, accuracy: 0.05)

        let cut = try CompositionBuilder.build(asset: source, timeMap: TimeMap.make(edit: cutEdit(), sourceDuration: 3))
        XCTAssertEqual(cut.tracks(withMediaType: .audio).count, 1)
    }

    func testOutputIsTheKeptTimeWithVideoAndAudio() async throws {
        let source = try await makeSource()
        let e = cutEdit()
        let map = TimeMap.make(edit: e, sourceDuration: 3)
        XCTAssertEqual(map.outputDuration, 1.5, accuracy: 1e-9)
        let built = try CompositionBuilder.build(asset: source, timeMap: map)
        XCTAssertEqual(CMTimeGetSeconds(built.duration), 1.5, accuracy: 0.02)
        let v = built.tracks(withMediaType: .video), a = built.tracks(withMediaType: .audio)
        XCTAssertEqual(v.count, 1)
        XCTAssertEqual(a.count, 1)
        XCTAssertEqual(CMTimeGetSeconds(v[0].timeRange.duration), 1.5, accuracy: 0.02)
        XCTAssertEqual(CMTimeGetSeconds(a[0].timeRange.duration), 1.5, accuracy: 0.02)
        // Nothing cut: the source itself.
        let same = try CompositionBuilder.build(asset: source, timeMap: TimeMap.identity(sourceDuration: 3))
        XCTAssertTrue(same === source)
    }

    func testThePipelineCutsTheMedia() async throws {
        let source = try await makeSource()
        let e = cutEdit()
        let state = RenderState(edit: e)
        let media = try RenderPipeline.prepare(source: source, edit: e, sourceDuration: 3, state: state,
                                               upright: CGSize(width: 160, height: 120))
        XCTAssertEqual(media.duration, 1.5, accuracy: 1e-9)
        XCTAssertEqual(CMTimeGetSeconds(media.asset.duration), 1.5, accuracy: 0.02)
        XCTAssertEqual(media.asset.tracks(withMediaType: .audio).count, 1)
        XCTAssertEqual(media.asset.tracks(withMediaType: .video).count, 1)
    }

    /// The picture of the first frame after a cut seam, rendered through the whole chain, is the source's frame there.
    func testTheFirstFrameAfterASeamShowsTheRightPicture() async throws {
        let source = try await makeSource()
        let e = cutEdit()
        let media = try RenderPipeline.prepare(source: source, edit: e, sourceDuration: 3, state: RenderState(edit: e),
                                               upright: CGSize(width: 160, height: 120))
        /// The grey level in the middle of the frame at `t` (a solid-colour clip: each frame has its own).
        func grey(_ asset: AVAsset, _ composition: AVVideoComposition?, at t: Double) throws -> Int {
            let g = AVAssetImageGenerator(asset: asset)
            g.videoComposition = composition
            g.requestedTimeToleranceBefore = .zero
            g.requestedTimeToleranceAfter = .zero
            let image = try g.copyCGImage(at: CMTime(seconds: t, preferredTimescale: 600), actualTime: nil)
            var px = [UInt8](repeating: 0, count: 4)
            px.withUnsafeMutableBytes { p in
                let ctx = CGContext(data: p.baseAddress, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4,
                                    space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
                ctx?.draw(image, in: CGRect(x: -image.width / 2, y: -image.height / 2, width: image.width, height: image.height))
            }
            return Int(px[1])
        }
        // Output 0.5 is source 2.0; source 1.0 (the first cut frame) is far from it.
        let kept = try grey(source, nil, at: 2.0), cut = try grey(source, nil, at: 1.0)
        XCTAssertGreaterThan(abs(kept - cut), 50, "the frames can't be told apart")
        let shown = try grey(media.asset, media.videoComposition, at: 0.5)
        XCTAssertLessThan(abs(shown - kept), 20, "after the seam: \(shown), source 2.0: \(kept), the cut frame: \(cut)")
    }

    func testTheRenderChainGetsTheSourceTimeAndFrame() async throws {
        let source = try await makeSource()
        let e = cutEdit()
        let map = TimeMap.make(edit: e, sourceDuration: 3)
        let built = try CompositionBuilder.build(asset: source, timeMap: map)
        let probe = Probe()
        let vc = VideoCompositionFactory.make(asset: built, state: RenderState(edit: e), timeMap: map, chain: [probe])
        let reader = try AVAssetReader(asset: built)
        let output = AVAssetReaderVideoCompositionOutput(videoTracks: built.tracks(withMediaType: .video),
                                                         videoSettings: [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA])
        output.videoComposition = vc
        XCTAssertTrue(reader.canAdd(output))
        reader.add(output)
        XCTAssertTrue(reader.startReading(), "\(String(describing: reader.error))")
        var frames = 0
        while output.copyNextSampleBuffer() != nil { frames += 1 }
        XCTAssertGreaterThanOrEqual(frames, 14)
        XCTAssertLessThanOrEqual(frames, 16)
        let seen = probe.seen.sorted { $0.time < $1.time }
        XCTAssertFalse(seen.isEmpty)
        func at(_ t: Double) -> (time: Double, source: Double, frame: Int)? {
            seen.min { abs($0.time - t) < abs($1.time - t) }.flatMap { abs($0.time - t) < 0.011 ? $0 : nil }
        }
        // The first output frame is the source's frame 5 (0.5 s).
        let first = try XCTUnwrap(at(0))
        XCTAssertEqual(first.source, 0.5, accuracy: 0.011)
        XCTAssertEqual(first.frame, 5)
        // Output 0.4 is the last frame before the seam: source 0.9, frame 9.
        let before = try XCTUnwrap(at(0.4))
        XCTAssertEqual(before.source, 0.9, accuracy: 0.011)
        XCTAssertEqual(before.frame, 9)
        // Output 0.5 is the first frame after the seam: SOURCE 2.0, frame 20 (not 10, not a frame of the cut stretch).
        let after = try XCTUnwrap(at(0.5))
        XCTAssertEqual(after.source, 2.0, accuracy: 0.011)
        XCTAssertEqual(after.frame, 20)
        let last = try XCTUnwrap(at(1.4))
        XCTAssertEqual(last.frame, 29)
        // Every frame the chain saw is a kept one, never one of the cut stretches.
        for s in seen {
            XCTAssertFalse(CutMap(e.cutRanges).isCut(s.source + 1e-6), "frame at source \(s.source) is cut")
        }
    }
}
