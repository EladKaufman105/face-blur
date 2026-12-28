import XCTest
import AVFoundation
@testable import ONIT

/// What each export quality really gives: Android's QualityEstimateTest (and web/tests/quality.cjs), the same cases
/// and numbers.
final class ExportOptionsTests: XCTestCase {
    /// `source`: the video track's bitrate (the container's total is that plus the sound's 128 kbit/s; 0: unknown).
    private func info(_ w: Double, _ h: Double, _ fps: Double, _ source: Int, hevc: Bool, audio: Bool = true) -> ExportSourceInfo {
        ExportSourceInfo(width: w, height: h, durationMs: 60_000, bitrate: source > 0 ? source + 128_000 : 0, fps: fps,
                         isHevc: hevc, hasAudio: audio)
    }

    private func check(_ name: String, _ info: ExportSourceInfo, _ options: ExportOptions, _ durationMs: Int,
                       _ want: [(Int, Int64, Int, Bool)], file: StaticString = #filePath, line: UInt = #line) {
        let got = options.qualityEstimates(info, durationMs: durationMs)
        XCTAssertEqual(got.map { $0.quality }, ExportQuality.allCases, name, file: file, line: line)
        for (g, w) in zip(got, want) {
            XCTAssertEqual(g.bitrate, w.0, "\(name) \(g.quality) bitrate", file: file, line: line)
            XCTAssertLessThanOrEqual(abs(g.bytes - w.1), 1, "\(name) \(g.quality) bytes \(g.bytes)", file: file, line: line)
            XCTAssertEqual(g.percentOfOriginal, w.2, "\(name) \(g.quality) percent", file: file, line: line)
            XCTAssertEqual(g.sameAsOriginal, w.3, "\(name) \(g.quality) same", file: file, line: line)
        }
    }

    func testEachQualityInRealNumbers() {
        let full = ExportOptions()
        check("heavy 4K", info(2160, 3840, 30, 20_000_000, hevc: false), full, 60_000,
              [(20_000_000, 150_960_000, 100, false), (20_000_000, 150_960_000, 100, true), (10_000_000, 75_960_000, 50, false)])
        check("heavy 1080p", info(1920, 1080, 30, 20_000_000, hevc: false), full, 60_000,
              [(20_000_000, 150_960_000, 100, false), (8_087_040, 61_612_800, 41, false), (4_043_520, 31_286_400, 21, false)])
        check("light 1080p", info(1920, 1080, 30, 3_000_000, hevc: false), full, 60_000,
              [(3_000_000, 23_460_000, 100, false), (3_000_000, 23_460_000, 100, true), (1_500_000, 12_210_000, 52, false)])
        check("HEVC 1080p", info(1920, 1080, 30, 20_000_000, hevc: true), full, 60_000,
              [(20_000_000, 150_960_000, 100, false), (5_256_576, 40_384_320, 27, false), (2_628_288, 20_672_160, 14, false)])
        check("lowered to 720p", info(1920, 1080, 30, 20_000_000, hevc: false), ExportOptions(shortSide: 720), 60_000,
              [(8_888_889, 67_626_667, 100, false), (3_594_240, 27_916_800, 41, false), (1_797_120, 14_438_400, 21, false)])
        check("unknown bitrate", info(1920, 1080, 30, 0, hevc: false), full, 60_000,
              [(11_321_856, 85_873_920, 100, false), (8_087_040, 61_612_800, 72, false), (4_043_520, 31_286_400, 36, false)])
        check("half cut out", info(1920, 1080, 30, 20_000_000, hevc: false), full, 30_000,
              [(20_000_000, 75_480_000, 100, false), (8_087_040, 30_806_400, 41, false), (4_043_520, 15_643_200, 21, false)])
        check("60 to 30 fps", info(1920, 1080, 60, 30_000_000, hevc: false), ExportOptions(fps: 30), 60_000,
              [(19_792_619, 149_404_642, 100, false), (8_087_040, 61_612_800, 41, false), (4_043_520, 31_286_400, 21, false)])
    }

    func testAVideoWithoutSoundCountsNoSoundBytes() {
        let silent = info(1920, 1080, 30, 8_000_000, hevc: false, audio: false)
        XCTAssertEqual(ExportOptions().estimatedBytes(silent, durationMs: 60_000), 60_000_000)
        XCTAssertEqual(ExportOptions().estimatedBytes(silent, durationMs: 30_000), 30_000_000)
    }

    func testTheSizesOfferedAreBelowWhatTheFramesShapeGives() {
        let wide = info(1920, 1080, 30, 8_000_000, hevc: false)
        XCTAssertEqual(ExportOptions.resolutionChoices(wide), [720, 480])
        XCTAssertEqual(ExportOptions.resolutionChoices(wide, aspect: .vertical), [480])
    }

    func testAnEncoderThatGivesAnotherSizeIsNoticed() {
        XCTAssertEqual(encoderResizedTo(askedW: 2160, askedH: 3840, gotW: 3840, gotH: 2160), 0)
        XCTAssertEqual(encoderResizedTo(askedW: 1920, askedH: 1080, gotW: 1920, gotH: 1088), 0)
        XCTAssertEqual(encoderResizedTo(askedW: 2160, askedH: 3840, gotW: 1920, gotH: 1080), 1080)
        XCTAssertEqual(encoderResizedTo(askedW: 1920, askedH: 1080, gotW: -1, gotH: -1), 0)
    }

    func testCodecAndSizeFollowTheChoice() {
        let hevc = info(1920, 1080, 30, 20_000_000, hevc: true)
        XCTAssertTrue(ExportOptions().hevcOut(hevc))
        XCTAssertFalse(ExportOptions(codec: .h264).hevcOut(hevc))
        XCTAssertTrue(ExportOptions().canKeepHdr(hevc))
        XCTAssertFalse(ExportOptions(codec: .h264).canKeepHdr(hevc))
        XCTAssertEqual(ExportOptions(codec: .h264).qualityCase(hevc), .otherCodec)
        XCTAssertTrue(ExportOptions().comparesWithSource(hevc, durationMs: 60_000))
        XCTAssertFalse(ExportOptions().comparesWithSource(hevc, durationMs: 30_000))
        XCTAssertEqual(ExportWords.plainSize(150_960_000), "151 MB")
        XCTAssertEqual(ExportWords.plainSize(2_500_000), "2.5 MB")
        XCTAssertEqual(ExportWords.plainSize(1_250_000_000), "1.2 GB")
    }

    /// Projects saved before quality existed take Android's defaults.
    func testPrefsKeepAndDefaultTheNewChoices() throws {
        let old = try JSONDecoder().decode(ExportPrefs.self, from: Data(#"{"resolution":"p720"}"#.utf8))
        XCTAssertEqual(old.quality, .original)
        XCTAssertEqual(old.codec, .same)
        XCTAssertFalse(old.saveSrt)
        var p = old
        p.quality = .saver
        p.saveSrt = true
        XCTAssertEqual(try JSONDecoder().decode(ExportPrefs.self, from: JSONEncoder().encode(p)), p)
        XCTAssertEqual(ExportQuality.allCases.map { $0.rawValue }, ["original", "high", "saver"])
    }
}

/// The stats panel's numbers: Android's ExportStatsTest.
final class ExportStatsTests: XCTestCase {
    private let facts = ExportFacts(srcWidth: 1920, srcHeight: 1080, width: 1080, height: 1920, hevc: false, hardware: true,
                                    bitrate: 8_000_000, fps: 30, outFps: 30, totalFrames: 300, audio: [.copy])

    private func snap(_ atMs: Int, _ frames: Int) -> ExportSnapshot { ExportSnapshot(atMs: atMs, frames: frames, facts: facts) }

    func testNothingUntilTheFactsAreKnown() {
        var h = ExportHistory()
        XCTAssertNil(h.add(ExportSnapshot(atMs: 0, frames: 0, facts: nil)))
    }

    func testFramesASecondAreTheCurrentOnes() throws {
        var h = ExportHistory()
        var last: ExportStats?
        for i in 0...12 { last = h.add(snap(1000 + i * 250, Int(Double(i) * 7.5))) }
        let s = try XCTUnwrap(last)
        XCTAssertEqual(s.fps, 30, accuracy: 1.5)
        XCTAssertEqual(s.fpsAvg, 30, accuracy: 1.5)
        XCTAssertEqual(s.fpsHistory.values.count, 12)
        for v in s.fpsHistory.values { XCTAssertEqual(v, 30, accuracy: 3) }
    }

    func testALongExportStaysInViewByThinning() throws {
        var h = ExportHistory()
        var s: ExportStats?
        for i in 0...2000 { s = h.add(snap(i * 1000, i * i)) }
        let v = try XCTUnwrap(s).fpsHistory.values
        XCTAssertTrue((60...120).contains(v.count), "kept \(v.count)")
        XCTAssertEqual(v[0], 1, accuracy: 0.001)
        let steps = Set((1..<v.count).map { v[$0] - v[$0 - 1] })
        XCTAssertEqual(steps.count, 1, "evenly spread: \(steps)")
    }

    func testTimeLeftWaitsForEnoughAndCountsDown() {
        var eta = ExportEta()
        XCTAssertNil(eta.remainingMs(0, now: 0))
        XCTAssertNil(eta.remainingMs(0.01, now: 3000))
        XCTAssertEqual(eta.remainingMs(0.25, now: 4000), 12_000)
        XCTAssertEqual(eta.smooth(12_000, now: 4000), 12_000)
        XCTAssertEqual(eta.smooth(nil, now: 5000), 11_000)
    }
}

/// The automatic subtitle files never hold a bleeped word, whatever the video's mask says.
final class ExportSrtTests: XCTestCase {
    private func edit(mask: Bool) -> EditModel {
        var s = SubsEdit()
        s.words = [SubsWord(text: "hello", start: 0, end: 0.5), SubsWord(text: "secret", start: 0.5, end: 1)]
        s.cues = [SubsCue(id: 1, start: 0, end: 1, text: "hello secret", wi: [0, 1])]
        s.bleeped = [1]
        s.style.maskBleeped = mask
        var e = EditModel()
        e.subs = s
        return e
    }

    func testTheAutomaticFileHidesBleepedWordsEvenWithTheMaskOff() {
        for mask in [true, false] {
            let auto = ExportSrt.automatic(edit(mask: mask))
            XCTAssertFalse(auto.files.isEmpty)
            XCTAssertFalse(auto.files.contains { $0.text.contains("secret") })
        }
        XCTAssertTrue(ExportSrt.files(edit(mask: false), unmasked: false).contains { $0.text.contains("secret") })
    }

    func testSavingSaysWhatWasHidden() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("srt-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: dir) }
        let saved = ExportSrt.saveAutomatic(edit: edit(mask: false), base: "a/b", to: dir)
        XCTAssertEqual(saved.files, 1)
        XCTAssertTrue(saved.masked)
        XCTAssertFalse(saved.failed)
        let names = try FileManager.default.contentsOfDirectory(atPath: dir.path)
        XCTAssertEqual(names.count, 1)
        XCTAssertTrue(names[0].hasPrefix("a-b."), names[0])
        // Never over a file that is there.
        _ = ExportSrt.saveAutomatic(edit: edit(mask: true), base: "a/b", to: dir)
        XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: dir.path).count, 2)
    }
}

/// The written file is what the choice says.
final class VideoExportSessionTests: XCTestCase {
    private func export(_ prefs: ExportPrefs, edit: EditModel = EditModel()) async throws -> (VideoExportSession, URL) {
        let src = try await TestClip.make(frames: 30, width: 640, height: 480)
        defer { try? FileManager.default.removeItem(at: src) }
        let plan = ExportPlan.make(sourceURL: src, name: "clip", edit: edit, prefs: prefs,
                                   uprightSize: CGSize(width: 640, height: 480), sourceDuration: 3)
        let (session, out) = try ExportModel.makeSession(plan: plan)
        await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
            session.exportAsynchronously { cont.resume() }
        }
        return (session, out)
    }

    private func video(_ url: URL) async throws -> (codec: FourCharCode, size: CGSize, frames: Int) {
        let asset = AVURLAsset(url: url)
        let tracks = try await asset.loadTracks(withMediaType: .video)
        let track = try XCTUnwrap(tracks.first)
        let (formats, size) = try await track.load(.formatDescriptions, .naturalSize)
        let reader = try AVAssetReader(asset: asset)
        let output = AVAssetReaderTrackOutput(track: track, outputSettings: nil)
        reader.add(output)
        XCTAssertTrue(reader.startReading())
        var frames = 0
        while let s = output.copyNextSampleBuffer() { frames += CMSampleBufferGetNumSamples(s) }
        return (CMFormatDescriptionGetMediaSubType(try XCTUnwrap(formats.first)), size, frames)
    }

    func testCodecSizeAndFrameRateAreTheChosenOnes() async throws {
        var prefs = ExportPrefs()
        prefs.codec = .h264
        prefs.fps = 5
        let (session, out) = try await export(prefs)
        defer { try? FileManager.default.removeItem(at: out) }
        XCTAssertEqual(session.status, .completed, "\(String(describing: session.error))")
        XCTAssertEqual(out.pathExtension, "mp4")
        XCTAssertTrue(out.lastPathComponent.hasPrefix("clip_blur_"))
        let v = try await video(out)
        XCTAssertEqual(v.codec, kCMVideoCodecType_H264)
        XCTAssertEqual(v.size, CGSize(width: 640, height: 480))
        XCTAssertTrue((14...16).contains(v.frames), "\(v.frames) frames")

        prefs.codec = .hevc
        prefs.fps = 0
        let (second, hevc) = try await export(prefs)
        defer { try? FileManager.default.removeItem(at: hevc) }
        XCTAssertEqual(second.status, .completed, "\(String(describing: second.error))")
        let w = try await video(hevc)
        XCTAssertEqual(w.codec, second.hevc ? kCMVideoCodecType_HEVC : kCMVideoCodecType_H264)
        XCTAssertEqual(w.frames, 30)
    }

    func testACancelledExportEndsCancelled() async throws {
        let src = try await TestClip.make()
        defer { try? FileManager.default.removeItem(at: src) }
        let plan = ExportPlan.make(sourceURL: src, name: "c", edit: EditModel(), prefs: ExportPrefs(),
                                   uprightSize: CGSize(width: 160, height: 120), sourceDuration: 1)
        let (session, out) = try ExportModel.makeSession(plan: plan)
        defer { try? FileManager.default.removeItem(at: out) }
        session.cancelExport()
        await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
            session.exportAsynchronously { cont.resume() }
        }
        XCTAssertEqual(session.status, .cancelled)
    }
}

/// File names, the leftovers of exports and imports, and the sound that is really written.
final class ExportFilesTests: XCTestCase {
    private func folder() throws -> URL {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("names-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    func testALongProjectNameStillMakesFiles() throws {
        let long = String(repeating: "\u{05D0}", count: 200)
        let stem = ExportModel.fileName(long, at: Date())
        XCTAssertLessThanOrEqual(stem.utf8.count, 160 + 21)
        XCTAssertTrue(stem.contains("_blur_"))
        let dir = try folder()
        defer { try? FileManager.default.removeItem(at: dir) }
        try Data([0]).write(to: dir.appendingPathComponent(stem + ".mp4"))
        let srt = [SubsSrtFile(tag: "he", text: "x")]
        XCTAssertEqual(ExportSrt.write(srt, base: stem, to: dir).count, 1)
        let second = ExportSrt.write(srt, base: stem, to: dir)
        XCTAssertEqual(second.count, 1)
        XCTAssertTrue(second[0].hasPrefix(stem + "."), "the time is kept")
        // The sound-only file and the subtitle list's unmasked one.
        let cut = soundSafeFileName(long)
        XCTAssertEqual(cut, String(repeating: "\u{05D0}", count: 100))
        try Data([0]).write(to: dir.appendingPathComponent(cut + ".m4a"))
        try Data([0]).write(to: dir.appendingPathComponent(cut + "-unmasked.he.srt"))
        // A cut between characters, never inside one.
        XCTAssertEqual(soundSafeFileName("ab\u{05D0}", maxBytes: 3), "ab")
        XCTAssertEqual(soundSafeFileName("\u{05D0}", maxBytes: 1), "ONIT")
    }

    func testTheUnmaskedMarkStaysOnALongName() throws {
        let dir = try folder()
        defer { try? FileManager.default.removeItem(at: dir) }
        let long = String(repeating: "\u{05D0}", count: 200)
        let srt = [SubsSrtFile(tag: "he", text: "x")]
        let names = ExportSrt.write(srt, base: long, mark: "-unmasked", to: dir)
        XCTAssertEqual(names.count, 1)
        XCTAssertTrue(names.first?.hasSuffix("-unmasked.he.srt") ?? false, "\(names)")
        XCTAssertLessThanOrEqual(names.first?.utf8.count ?? 999, 255)
    }

    func testDiscardRemovesTheExportsFolder() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("ONIT-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let out = dir.appendingPathComponent("a.mp4")
        try Data([0]).write(to: out)
        ExportModel.discard(out)
        XCTAssertFalse(FileManager.default.fileExists(atPath: dir.path))
    }

    func testTheInboxSweepKeepsWhatIsNewOrBeingImported() throws {
        let dir = try folder()
        defer { try? FileManager.default.removeItem(at: dir) }
        let old = dir.appendingPathComponent("old.mov"), taken = dir.appendingPathComponent("taken.mov")
        try Data([0]).write(to: old)
        try Data([0]).write(to: taken)
        let keep: Set<String> = [taken.resolvingSymlinksInPath().standardizedFileURL.path]
        OpenedVideo.sweep(inbox: dir, keeping: keep)
        XCTAssertTrue(FileManager.default.fileExists(atPath: old.path), "it came in just now")
        OpenedVideo.sweep(inbox: dir, keeping: keep, now: Date().addingTimeInterval(OpenedVideo.inboxGrace + 5))
        XCTAssertFalse(FileManager.default.fileExists(atPath: old.path))
        XCTAssertTrue(FileManager.default.fileExists(atPath: taken.path))
    }

    func testOnlyTheDevicesFailuresAreNotTriedAgain() {
        let full = NSError(domain: AVFoundationErrorDomain, code: AVError.Code.diskFull.rawValue)
        let wrapped = NSError(domain: AVFoundationErrorDomain, code: AVError.Code.unknown.rawValue,
                              userInfo: [NSUnderlyingErrorKey: NSError(domain: NSPOSIXErrorDomain, code: Int(ENOSPC))])
        XCTAssertTrue(ExportModel.failedFromOutside(full))
        XCTAssertTrue(ExportModel.failedFromOutside(wrapped))
        XCTAssertFalse(ExportModel.failedFromOutside(NSError(domain: AVFoundationErrorDomain, code: AVError.Code.unknown.rawValue)))
        XCTAssertFalse(ExportModel.failedFromOutside(nil))
    }
}

/// The sound in the written MP4.
final class ExportSoundTests: XCTestCase {
    private var oldSpans: ((EditModel) -> [TimeSpan])!
    private var oldTone: ((EditModel) -> Bool)!

    override func setUp() {
        super.setUp()
        oldSpans = FeatureBridge.bleepSpans
        oldTone = FeatureBridge.bleepTone
    }

    override func tearDown() {
        FeatureBridge.bleepSpans = oldSpans
        FeatureBridge.bleepTone = oldTone
        super.tearDown()
    }

    private func plan(_ url: URL) -> ExportPlan {
        ExportPlan.make(sourceURL: url, name: "s", edit: EditModel(), prefs: ExportPrefs(),
                        uprightSize: CGSize(width: 160, height: 120), sourceDuration: SoundTestClip.seconds)
    }

    private func export(_ plan: ExportPlan) async throws -> (VideoExportSession, URL) {
        let (session, out) = try ExportModel.makeSession(plan: plan)
        await withCheckedContinuation { (c: CheckedContinuation<Void, Never>) in session.exportAsynchronously { c.resume() } }
        XCTAssertEqual(session.status, .completed, "\(String(describing: session.error))")
        return (session, out)
    }

    /// The amplitude of the burst's tone inside the burst (a single-bin DFT).
    private func burst(_ url: URL) async throws -> Double {
        let pcm = try await SoundDecode.planes(of: AVURLAsset(url: url), seconds: SoundTestClip.seconds)
        let x = pcm.planes[0]
        let i0 = Int(0.83 * pcm.rate), i1 = min(x.count, Int(0.97 * pcm.rate))
        var re = 0.0, im = 0.0
        for i in i0..<i1 {
            let a = 2 * Double.pi * SoundTestClip.burstHz * Double(i) / pcm.rate
            re += Double(x[i]) * cos(a)
            im += Double(x[i]) * sin(a)
        }
        return 2 * (re * re + im * im).squareRoot() / Double(max(1, i1 - i0))
    }

    func testAnAACSourceIsCopiedOnlyWhenNothingIsDoneToItsSound() async throws {
        // (The clip's sound is PCM: a first export makes the AAC source.)
        let pcm = try await SoundTestClip.make()
        defer { try? FileManager.default.removeItem(at: pcm) }
        let (first, aac) = try await export(plan(pcm))
        defer { ExportModel.discard(aac) }
        XCTAssertFalse(first.usedPassthrough)
        let before = try await burst(aac)
        XCTAssertGreaterThan(before, 0.2)

        let (copied, copy) = try await export(plan(aac))
        defer { ExportModel.discard(copy) }
        XCTAssertTrue(copied.usedPassthrough)

        FeatureBridge.bleepSpans = { _ in [SoundTestClip.burst] }
        FeatureBridge.bleepTone = { _ in false }
        let bleeped = plan(aac)
        let job = try XCTUnwrap(bleeped.audio.job)
        _ = try await SoundRenderer.render(job: job, sourceURL: aac)
        let (session, out) = try await export(bleeped)
        defer { ExportModel.discard(out) }
        XCTAssertFalse(session.usedPassthrough)
        let after = try await burst(out)
        XCTAssertLessThan(after, 0.01)
    }
}
