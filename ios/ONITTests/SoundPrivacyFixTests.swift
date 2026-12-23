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

    // MARK: The editor's player

    /// A project of the sound clip with `change` made to it.
    @MainActor
    private func project(_ store: ProjectStore, _ change: (inout SoundEdit) -> Void) async throws -> Project {
        let p = try await store.importVideo(from: try await clip(), name: "sound")
        store.update(p.id) { p in
            var s = p.edit.soundValue
            change(&s)
            p.edit.soundValue = s
        }
        return try XCTUnwrap(store.project(p.id))
    }

    @MainActor
    private func wait(_ what: String, _ done: () -> Bool) async throws {
        for _ in 0..<200 where !done() { try await Task.sleep(nanoseconds: 50_000_000) }
        XCTAssertTrue(done(), what)
    }

    private func audioTracks(_ model: EditorModel) -> Int {
        model.player.player.currentItem?.asset.tracks(withMediaType: .audio).count ?? 0
    }

    /// PRIVACY: a voice change keeps the player muted and without the original while there is no processed file, after a
    /// failed render and when the file disappears, until the edit no longer hides the voice.
    @MainActor
    func testThePlayerNeverHasTheOriginalVoice() async throws {
        let store = ProjectStore()
        let p = try await project(store) { $0.voice = .deep }
        defer { store.delete(p.id) }
        let model = EditorModel(project: p, store: store, tasks: TaskCenter())
        defer { model.close() }
        XCTAssertTrue(model.player.player.isMuted)
        XCTAssertEqual(audioTracks(model), 0)
        XCTAssertNil(model.soundKeyInMedia)
        let job = try XCTUnwrap(AudioPlan.make(edit: model.edit, timeMap: model.timeMap).job)
        let key = SoundCache.key(job, sourceURL: model.videoURL)

        // A failed render (the running one is stopped first, so it writes nothing over the state).
        SoundRenderer.shared.cancel(key)
        try await wait("the render did not stop") { SoundRenderer.shared.state(key) == .cancelled }
        SoundRenderer.shared.setStateForTesting(key, .failed("test"))
        model.reloadMedia()
        XCTAssertTrue(model.player.player.isMuted)
        XCTAssertEqual(audioTracks(model), 0)

        // Asked again: once the file is there the player has it, and it may sound.
        model.sound.retry()
        try await wait("the processed sound never reached the player") { model.soundKeyInMedia == key }
        XCTAssertFalse(model.player.player.isMuted)
        XCTAssertEqual(audioTracks(model), 1)

        // The file disappears: the media built from it goes too.
        SoundRenderer.shared.setStateForTesting(key, .failed("test"))
        try FileManager.default.removeItem(at: SoundCache.wavURL(key))
        NotificationCenter.default.post(name: SoundRenderer.changed, object: nil, userInfo: ["key": key])
        try await wait("the media still points at the deleted file") { model.soundKeyInMedia == nil }
        XCTAssertTrue(model.player.player.isMuted)
        XCTAssertEqual(audioTracks(model), 0)

        // The voice change is off: nothing to hide.
        model.mutate("voice") { $0.sound = nil }
        XCTAssertFalse(model.player.player.isMuted)
    }

    /// A ready file that can't be read: the first media does not hold it, whatever the key says.
    @MainActor
    func testAFirstMediaThatFailedDoesNotClaimTheSound() async throws {
        let store = ProjectStore()
        let p = try await project(store) { $0.sfx = [SoundSfxClip(id: 1, sound: "click", at: 0.5)] }
        defer { store.delete(p.id) }
        let job = try XCTUnwrap(AudioPlan.make(edit: p.edit, timeMap: TimeMap.identity(sourceDuration: p.duration)).job)
        let key = SoundCache.key(job, sourceURL: store.videoURL(p))
        try Data([0, 1, 2, 3]).write(to: SoundCache.wavURL(key))
        defer { try? FileManager.default.removeItem(at: SoundCache.wavURL(key)) }
        let model = EditorModel(project: p, store: store, tasks: TaskCenter())
        defer { model.close() }
        XCTAssertNil(model.soundKeyInMedia)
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
