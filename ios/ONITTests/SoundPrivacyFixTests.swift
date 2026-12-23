import XCTest
import AVFoundation
@testable import ONIT

/// The audio privacy rules of the editor's player and the sound cache: a plan that hides the original voice or words
/// never gets the source's own audio, a failed render can be asked for again, and one missing effect does not fail it.
final class SoundPrivacyFixTests: XCTestCase {
    private var made: [URL] = []

    override func tearDown() {
        SoundRenderer.shared.stopAll()
        for u in made { try? FileManager.default.removeItem(at: u) }
        made = []
        super.tearDown()
    }

    private func clip() async throws -> URL {
        let u = try await SoundTestClip.make()
        made.append(u)
        return u
    }

    private func bleepJob() -> SoundJob {
        SoundJob(voice: .none, cleanup: SoundCleanupSettings(denoise: 0, enhance: false, loud: false),
                 bleeps: [TimeSpan(start: 0.8, end: 1.0)], tone: true, sfx: [])
    }

    func testSilentFallbackKeepsThePictureAndHasNoAudio() async throws {
        let url = try await clip()
        let source = AVURLAsset(url: url)
        XCTAssertFalse(source.tracks(withMediaType: .audio).isEmpty, "the test clip has sound")
        let silent = AudioPlan.silentFallback(source: source)
        XCTAssertTrue(silent.tracks(withMediaType: .audio).isEmpty, "never the original voice")
        XCTAssertEqual(silent.tracks(withMediaType: .video).count, 1)
    }

    func testFailedRenderThrowsThenIsRetryable() async throws {
        let url = try await clip()
        let source = AVURLAsset(url: url)
        let job = bleepJob()
        let plan = AudioPlan(replacesOriginal: true, job: job)
        let key = SoundCache.key(job, sourceURL: url)
        SoundRenderer.shared.setStateForTesting(key, .failed("test"))
        XCTAssertThrowsError(try plan.prepare(source: source), "a failed processed sound never falls back to the original")
        // The failed state is forgotten when the edit comes back to it (undo / redo) or on "try again".
        SoundRenderer.shared.clearFailed(key)
        XCTAssertNil(SoundRenderer.shared.state(key))
        let prepared = try plan.prepare(source: source)
        XCTAssertTrue(prepared.asset.tracks(withMediaType: .audio).isEmpty, "picture only while it is made again")
        SoundRenderer.shared.cancel(key)
        // A running job is not touched by clearFailed.
        // (Another key: the render cancelled above ends on its own thread and writes its own state.)
        let other = key + "-busy"
        SoundRenderer.shared.setStateForTesting(other, .busy(0.5))
        SoundRenderer.shared.clearFailed(other)
        XCTAssertEqual(SoundRenderer.shared.state(other), .busy(0.5))
        SoundRenderer.shared.setStateForTesting(other, nil)
    }

    func testUnrenderableSourceKeepsTheMuteGuardTrue() async throws {
        let url = try await clip()
        let job = bleepJob()
        let plan = AudioPlan(replacesOriginal: true, job: job)
        // Nothing made: the player stays muted. Nothing to hide (no job): it may play.
        XCTAssertFalse(plan.processedReady(sourceURL: url))
        XCTAssertTrue(AudioPlan().processedReady(sourceURL: url))
    }

    func testEvictKeepsAnotherKeysPartialFile() throws {
        let dir = SoundCache.directory
        let src = "TESTSRC\(UUID().uuidString.prefix(6))"
        let keep = src + "-keep", other = src + "-other"
        let fm = FileManager.default
        let stale = dir.appendingPathComponent(other + ".wav")
        let partial = dir.appendingPathComponent(other + ".partial.wav")
        let kept = dir.appendingPathComponent(keep + ".wav")
        for f in [stale, partial, kept] { fm.createFile(atPath: f.path, contents: Data([0])) }
        defer { for f in [stale, partial, kept] { try? fm.removeItem(at: f) } }
        SoundCache.evict(keeping: keep)
        XCTAssertFalse(fm.fileExists(atPath: stale.path), "an old finished result goes")
        XCTAssertTrue(fm.fileExists(atPath: partial.path), "a running render's partial file stays")
        XCTAssertTrue(fm.fileExists(atPath: kept.path))
    }

    func testAMissingBundledEffectIsSkippedLikeAMissingUserSound() throws {
        var skipped: [String] = []
        let clips = [SoundSfxClip(id: 1, sound: "no-such-sound-from-a-newer-version", at: 0),
                     SoundSfxClip(id: 2, sound: "user:gone-\(UUID().uuidString)", at: 1)]
        let out = try SoundLibrary.samples(for: clips, skipped: { skipped.append($0) })
        XCTAssertTrue(out.isEmpty)
        XCTAssertEqual(skipped.count, 2)
    }

    func testOnlyAnEffectThisVersionLacksIsUnavailable() {
        let clips = [SoundSfxClip(id: 1, sound: "click", at: 0),
                     SoundSfxClip(id: 2, sound: "no-such-sound-from-a-newer-version", at: 1),
                     SoundSfxClip(id: 3, sound: "user:gone-\(UUID().uuidString)", at: 1)]
        XCTAssertEqual(SoundLibrary.unavailable(clips).map { $0.id }, [2])
    }

    func testTheJobHashIsNeverTheHashOfNothing() {
        var a = bleepJob()
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("x-\(UUID().uuidString).mov")
        let k1 = SoundCache.key(a, sourceURL: url)
        a.bleeps = [TimeSpan(start: 0.1, end: 0.2)]
        XCTAssertNotEqual(k1, SoundCache.key(a, sourceURL: url))
    }
}
