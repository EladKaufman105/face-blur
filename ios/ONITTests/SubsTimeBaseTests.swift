import XCTest
import AVFoundation
@testable import ONIT

/// PRIVACY: the words' times (the 16 kHz decoder that feeds the recognizer, the speakers and the chunk plan), Cut's silence
/// envelope and the processed sound (where the bleeps land) must all be in the SOURCE's time base. A clip whose audio track
/// starts after 0 gets silence before it in every decoder, so a bleep lands on the word it was made for.
final class SubsTimeBaseTests: XCTestCase {
    private var made: [URL] = []

    override func tearDown() {
        for u in made { try? FileManager.default.removeItem(at: u) }
        made = []
        super.tearDown()
    }

    func testSilencePaddingRule() {
        XCTAssertEqual(SoundDecode.silencePadding(pts: 0, rate: 48000, have: 0), 0)
        XCTAssertEqual(SoundDecode.silencePadding(pts: 0.3, rate: 48000, have: 0), 14400)
        XCTAssertEqual(SoundDecode.silencePadding(pts: 1.0, rate: 1000, have: 400), 600, "a gap")
        XCTAssertEqual(SoundDecode.silencePadding(pts: 1.0, rate: 1000, have: 1000), 0, "back to back")
        XCTAssertEqual(SoundDecode.silencePadding(pts: 0.5, rate: 1000, have: 700), 0, "an overlap adds nothing")
        XCTAssertEqual(SoundDecode.silencePadding(pts: -1, rate: 1000, have: 0), 0)
        XCTAssertEqual(SoundDecode.silencePadding(pts: .nan, rate: 1000, have: 0), 0)
    }

    /// The amplitude of `hz` in `x` (sampled at `rate`) between `from` and `to` seconds (a single-bin DFT).
    private func amplitude(_ x: [Float], rate: Double, hz: Double, from: Double, to: Double) -> Double {
        let i0 = max(0, Int(from * rate)), i1 = min(x.count, Int(to * rate))
        if i1 <= i0 { return 0 }
        var c = 0.0, s = 0.0
        for i in i0..<i1 {
            let ph = 2 * Double.pi * hz * Double(i) / rate
            c += Double(x[i]) * cos(ph)
            s += Double(x[i]) * sin(ph)
        }
        return 2 * (c * c + s * s).squareRoot() / Double(i1 - i0)
    }

    private func rms(_ x: [Float], rate: Double, from: Double, to: Double) -> Double {
        let i0 = max(0, Int(from * rate)), i1 = min(x.count, Int(to * rate))
        if i1 <= i0 { return 0 }
        var a = 0.0
        for i in i0..<i1 { a += Double(x[i]) * Double(x[i]) }
        return (a / Double(i1 - i0)).squareRoot()
    }

    func testDelayedAudioKeepsTheSourceTimeBaseInEveryDecoder() async throws {
        let url = try await SoundTestClip.make(audioDelay: 0.3)
        made.append(url)
        let asset = AVURLAsset(url: url)
        let track = try XCTUnwrap(asset.tracks(withMediaType: .audio).first)
        let offset = CMTimeGetSeconds(track.timeRange.start)
        try XCTSkipIf(offset < 0.2, "this container reports no audio start offset (\(offset))")
        let burst = SoundTestClip.burst
        let hz = SoundTestClip.burstHz
        let seconds = CMTimeGetSeconds(asset.duration)

        // The processed sound's decoder.
        let dec = try await SoundDecode.planes(of: asset, seconds: seconds)
        let x = dec.planes[0]
        XCTAssertLessThan(rms(x, rate: dec.rate, from: 0.02, to: offset - 0.02), 0.001, "silence before the audio starts")
        let at = amplitude(x, rate: dec.rate, hz: hz, from: burst.start + offset, to: burst.end + offset)
        let early = amplitude(x, rate: dec.rate, hz: hz, from: burst.start, to: burst.end)
        XCTAssertGreaterThan(at, 4 * early, "the burst is at its source time in the sound")

        // The recognizer's 16 kHz decoder.
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("pcm-\(UUID().uuidString).raw")
        made.append(file)
        let pcm = try await SubsPcm.decode(asset: asset, to: file, isActive: { true }, progress: { _ in })
        let y = try pcm.read(start: 0, count: pcm.samples)
        let r = Double(SubsPcm.rate)
        XCTAssertLessThan(rms(y, rate: r, from: 0.02, to: offset - 0.02), 0.001, "silence before the audio starts")
        let at16 = amplitude(y, rate: r, hz: hz, from: burst.start + offset, to: burst.end + offset)
        let early16 = amplitude(y, rate: r, hz: hz, from: burst.start, to: burst.end)
        XCTAssertGreaterThan(at16, 4 * early16, "the burst is at its source time for the words")
        XCTAssertEqual(Double(pcm.samples) / r, offset + SoundTestClip.seconds, accuracy: 0.1)

        // Cut's 20 ms level envelope.
        let env = try CutAudioLevel.envelope(url: url, progress: { _ in }, isCancelled: { false })
        let step = CutSilence.step
        XCTAssertLessThan(env[Int((offset * 0.5) / step)], -60, "silence before the audio starts")
        XCTAssertGreaterThan(env[Int((offset + 0.4) / step)], -40, "the tone is where it is in the source")
    }
}
