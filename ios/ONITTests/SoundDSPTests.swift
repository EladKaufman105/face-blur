import XCTest
@testable import ONIT

/// The Sound group's DSP against the web's output (ios/scripts/make_fixtures_sound.mjs writes
/// Fixtures/sound_cases.json from web/src/lib/voice.ts, cleanup.ts and sfx.ts), the edit's JSON and the plan.
final class SoundDSPTests: XCTestCase {

    private func fixture() throws -> [String: Any] {
        return try TestResources.json("sound_cases") as! [String: Any]
    }

    private func floatsFromInts(_ any: Any?) -> [Float] {
        return (any as! [NSNumber]).map { Float($0.intValue) / 32768 }
    }

    private func energy(_ a: [Float]) -> Double {
        var e = 0.0
        for v in a { e += Double(v) * Double(v) }
        return e
    }

    /// The web fixture keeps every 4th sample of an output: compare those.
    private func assertSubsampled(_ got: [Float], _ expected: [Double], _ what: String, tol: Double,
                                  file: StaticString = #filePath, line: UInt = #line) {
        let want = expected.count
        let have = (got.count + 3) / 4
        XCTAssertEqual(have, want, "\(what): length", file: file, line: line)
        var worst = 0.0
        var at = 0
        for k in 0..<min(have, want) {
            let d = abs(Double(got[k * 4]) - expected[k])
            if d > worst { worst = d; at = k * 4 }
        }
        XCTAssertLessThan(worst, tol, "\(what): worst difference \(worst) at sample \(at)", file: file, line: line)
    }

    // MARK: constants

    func testConstantsAndPresetsMatchTheWeb() throws {
        let c = try fixture()["consts"] as! [String: Any]
        XCTAssertEqual(SoundVoice.bleepWindow, Fixture.d(c["window"]), accuracy: 1e-12)
        XCTAssertEqual(SoundVoice.bleepSpeechGain, Fixture.d(c["gain"]), accuracy: 1e-12)
        XCTAssertEqual(SoundVoice.bleepMinLevel, Fixture.d(c["min"]), accuracy: 1e-12)
        XCTAssertEqual(SoundVoice.bleepMaxLevel, Fixture.d(c["max"]), accuracy: 1e-12)
        XCTAssertEqual(SoundVoice.bleepPad, Fixture.d(c["pad"]), accuracy: 1e-12)
        XCTAssertEqual(SoundCleanup.targetLUFS, Fixture.d(c["target"]), accuracy: 1e-12)
        let presets = c["presets"] as! [[String: Any]]
        XCTAssertEqual(presets.count, SoundVoice.presets.count)
        for (web, mine) in zip(presets, SoundVoice.presets) {
            XCTAssertEqual(web["id"] as? String, mine.id.rawValue)
            XCTAssertEqual(Fixture.d(web["pitch"]), mine.pitch, accuracy: 1e-12, mine.id.rawValue)
            XCTAssertEqual(Fixture.d(web["ringHz"]), mine.ringHz, accuracy: 1e-12, mine.id.rawValue)
            XCTAssertEqual(Fixture.d(web["ringMix"]), mine.ringMix, accuracy: 1e-12, mine.id.rawValue)
        }
    }

    // MARK: voice change and bleeps

    func testVoiceChangeAndBleepsMatchTheWeb() throws {
        let f = try fixture()
        let rate = Fixture.d(f["rate"])
        let x = floatsFromInts(f["x1"])
        let bleeps = (f["bleeps"] as! [[String: Any]]).map { TimeSpan(start: Fixture.d($0["start"]), end: Fixture.d($0["end"])) }
        for c in f["voice"] as! [[String: Any]] {
            let fx = SoundVoiceFx(rawValue: c["fx"] as! String)!
            let tone = c["tone"] as! Bool
            let name = "\(fx.rawValue) tone=\(tone)"
            let y = try SoundVoice.process(x, rate: rate, fx: fx, bleeps: bleeps, tone: tone)
            XCTAssertEqual(y.count, Fixture.i(c["n"]), name)
            XCTAssertEqual(energy(y), Fixture.d(c["energy"]), accuracy: max(1e-3, Fixture.d(c["energy"]) * 2e-3), "\(name): energy")
            // The pitch shift's segment search can pick a neighbour on a near tie: the tolerance is the width of
            // that, tight enough to catch a wrong factor, window or fade.
            assertSubsampled(y, Fixture.doubles(c["out"]), name, tol: 2e-3)
        }
    }

    func testBleepLevelAndSpeechRms() throws {
        let f = try fixture()
        for c in f["levels"] as! [[String: Any]] {
            let rms: Double = (c["rms"] is NSNull) ? Double.nan : Fixture.d(c["rms"])
            XCTAssertEqual(SoundVoice.bleepLevel(rms), Fixture.d(c["level"]), accuracy: 1e-12, "rms \(rms)")
        }
        let x = floatsFromInts(f["x1"])
        for c in f["rms"] as! [[String: Any]] {
            let r = SoundVoice.speechRms(x, rate: Fixture.d(f["rate"]), start: Fixture.d(c["start"]), end: Fixture.d(c["end"]))
            XCTAssertEqual(r, Fixture.d(c["rms"]), accuracy: 1e-6)
        }
        XCTAssertEqual(SoundVoice.speechRms([], rate: 8000, start: 0, end: 1), 0)
    }

    /// PRIVACY: inside a bleep nothing of the original is left, with a tone or with silence.
    func testBleepDiscardsTheOriginalInsideTheSpan() throws {
        let rate = 8000.0
        // A loud 700 Hz "speech" everywhere.
        let x = (0..<8000).map { Float(0.5 * sin(2 * Double.pi * 700 * Double($0) / rate)) }
        let span = TimeSpan(start: 0.4, end: 0.6)
        for tone in [false, true] {
            let y = try SoundVoice.process(x, rate: rate, fx: .none, bleeps: [span], tone: tone)
            // From the padded span in (the fades are outside it): the sound is the beep or silence, never the speech.
            let a = Int((0.4 - SoundVoice.bleepPad) * rate) + 1, b = Int((0.6 + SoundVoice.bleepPad) * rate) - 1
            var speechLeft = 0.0
            for i in a..<b {
                // The 700 Hz component (project on the original).
                speechLeft += Double(y[i]) * Double(x[i])
            }
            speechLeft /= Double(b - a)
            XCTAssertLessThan(abs(speechLeft), 0.01, "tone=\(tone): the speech is still in the bleep")
            if !tone {
                for i in a..<b { XCTAssertEqual(y[i], 0, accuracy: 1e-7) }
            }
            // Outside the fades it is untouched.
            XCTAssertEqual(y[100], x[100], accuracy: 1e-7)
            XCTAssertEqual(y[7000], x[7000], accuracy: 1e-7)
        }
    }

    func testMuteIsSilentAndSameLength() throws {
        let x = [Float](repeating: 0.3, count: 1000)
        let y = try SoundVoice.process(x, rate: 8000, fx: .mute, bleeps: [], tone: true)
        XCTAssertEqual(y.count, 1000)
        XCTAssertEqual(y.max(), 0)
        XCTAssertEqual(y.min(), 0)
    }

    // MARK: cleanup

    func testCleanupMatchesTheWeb() throws {
        let f = try fixture()
        let rate = Fixture.d(f["rate"])
        let x = floatsFromInts(f["x2"])
        for c in f["cleanups"] as! [[String: Any]] {
            let s = SoundCleanupSettings(denoise: Fixture.i(c["denoise"]), enhance: c["enhance"] as! Bool, loud: c["loud"] as! Bool)
            let name = "denoise \(s.denoise) enhance \(s.enhance) loud \(s.loud)"
            let r = try SoundCleanup.cleanup(x, rate: rate, s)
            XCTAssertEqual(r.data.count, Fixture.i(c["n"]), name)
            XCTAssertEqual(r.gainDb, Fixture.d(c["gainDb"]), accuracy: 1e-3, "\(name): gain")
            if c["lufs"] is NSNull {
                XCTAssertNil(r.lufs, name)
            } else {
                XCTAssertEqual(try XCTUnwrap(r.lufs), Fixture.d(c["lufs"]), accuracy: 1e-3, "\(name): lufs")
            }
            XCTAssertEqual(energy(r.data), Fixture.d(c["energy"]), accuracy: max(1e-3, Fixture.d(c["energy"]) * 2e-3), "\(name): energy")
            assertSubsampled(r.data, Fixture.doubles(c["out"]), name, tol: 1e-3)
        }
    }

    func testLoudnessMatchesTheWeb() throws {
        let f = try fixture()
        let l = f["loudness"] as! [String: Any]
        let x = Fixture.floats(f["loud"])
        XCTAssertEqual(try XCTUnwrap(SoundCleanup.measureLoudness(x, rate: 8000, channels: 1)), Fixture.d(l["lufs"]), accuracy: 1e-4)
        XCTAssertEqual(try XCTUnwrap(SoundCleanup.measureLoudness(x, rate: 8000, channels: 2)), Fixture.d(l["lufs2"]), accuracy: 1e-4)
        XCTAssertNil(SoundCleanup.measureLoudness([Float](repeating: 0, count: 100), rate: 8000, channels: 1))
        XCTAssertEqual(SoundCleanup.loudnessGain(-30), 16, accuracy: 1e-12)
        XCTAssertEqual(SoundCleanup.loudnessGain(-60), 20, accuracy: 1e-12)
        XCTAssertEqual(SoundCleanup.loudnessGain(0), -12, accuracy: 1e-12)
    }

    func testFFTMatchesTheWeb() throws {
        let f = try fixture()["fft"] as! [String: Any]
        var re = Fixture.floats(f["re0"]), im = Fixture.floats(f["im0"])
        SoundCleanup.fft(&re, &im, inverse: false)
        let fwd = f["fwd"] as! [String: Any]
        for (a, b) in zip(re, Fixture.floats(fwd["re"])) { XCTAssertEqual(a, b, accuracy: 1e-5) }
        for (a, b) in zip(im, Fixture.floats(fwd["im"])) { XCTAssertEqual(a, b, accuracy: 1e-5) }
        SoundCleanup.fft(&re, &im, inverse: true)
        let back = f["back"] as! [String: Any]
        for (a, b) in zip(re, Fixture.floats(back["re"])) { XCTAssertEqual(a, b, accuracy: 1e-5) }
        for (a, b) in zip(im, Fixture.floats(back["im"])) { XCTAssertEqual(a, b, accuracy: 1e-5) }
    }

    func testCleanupKeepsTheLengthAndNeverClips() throws {
        let x = (0..<6000).map { Float(0.95 * sin(2 * Double.pi * 300 * Double($0) / 8000)) }
        let r = try SoundCleanup.cleanup(x, rate: 8000, SoundCleanupSettings(denoise: 3, enhance: true, loud: true))
        XCTAssertEqual(r.data.count, x.count)
        XCTAssertLessThanOrEqual(r.data.map { abs($0) }.max() ?? 0, 1)
    }

    // MARK: effects

    func testMixIntoMatchesTheWeb() throws {
        let f = try fixture()["mix"] as! [String: Any]
        let n = Fixture.i(f["n"])
        let ins = (f["planesIn"] as! [[NSNumber]]).map { $0.map { Float($0.intValue) / 32768 } }
        var planes = ins
        XCTAssertEqual(planes[0].count, n)
        let a = Fixture.floats(f["sfxA"]), b = Fixture.floats(f["sfxB"])
        let meta = f["sounds"] as! [[String: Any]]
        let sounds = [
            SoundSfxSamples(at: Fixture.d(meta[0]["at"]), gain: Fixture.d(meta[0]["gain"]), rate: Fixture.d(meta[0]["rate"]), data: a),
            SoundSfxSamples(at: Fixture.d(meta[1]["at"]), gain: Fixture.d(meta[1]["gain"]), rate: Fixture.d(meta[1]["rate"]), data: b),
        ]
        SoundLibrary.mixInto(&planes, rate: 8000, t0: 0, sounds: sounds)
        let want = f["out"] as! [[NSNumber]]
        for c in 0..<2 {
            assertSubsampled(planes[c], want[c].map { $0.doubleValue }, "channel \(c)", tol: 1e-4)
        }
        // Nothing to mix: untouched.
        var same = ins
        SoundLibrary.mixInto(&same, rate: 8000, t0: 0, sounds: [])
        XCTAssertEqual(same, ins)
    }

    // MARK: the edit and the plan

    func testSoundEditRoundTripAndOldProjects() throws {
        var s = SoundEdit()
        s.voice = .disguise
        s.denoise = 2
        s.enhance = true
        s.loud = true
        s.sfx = [SoundSfxClip(id: 3, sound: "whoosh", at: 1.5, gain: 0.8), SoundSfxClip(id: 5, sound: "user:Mine", at: 0.2, gain: 2)]
        s.nextClipID = 6
        var m = EditModel()
        m.sound = s
        let data = try JSONEncoder().encode(m)
        let back = try JSONDecoder().decode(EditModel.self, from: data)
        XCTAssertEqual(back, m)
        XCTAssertEqual(back.sound, s)

        // A project written before the sound feature: no key, and an empty object, both load with the defaults.
        let old = try JSONDecoder().decode(EditModel.self, from: Data("{\"faces\":{}}".utf8))
        XCTAssertNil(old.sound)
        XCTAssertEqual(old.soundValue, SoundEdit())
        let empty = try JSONDecoder().decode(SoundEdit.self, from: Data("{}".utf8))
        XCTAssertEqual(empty, SoundEdit())
        // Missing keys take defaults, unknown keys are ignored, values are kept in range, the next id stays above the clips'.
        let odd = try JSONDecoder().decode(SoundEdit.self, from: Data("{\"denoise\":9,\"extra\":1,\"sfx\":[{\"id\":4,\"sound\":\"pop\",\"at\":-3,\"gain\":9}]}".utf8))
        XCTAssertEqual(odd.denoise, 3)
        XCTAssertEqual(odd.sfx.first?.at, 0)
        XCTAssertEqual(odd.sfx.first?.gain, 2)
        XCTAssertEqual(odd.nextClipID, 5)
    }

    /// PRIVACY: a voice this version does not know hides the speaker completely, never leaves the voice as it is.
    func testUnknownVoiceFailsClosed() throws {
        let s = try JSONDecoder().decode(SoundEdit.self, from: Data("{\"voice\":\"alien\"}".utf8))
        XCTAssertEqual(s.voice, .mute)
    }

    func testDefaultSoundEditStoresNothing() {
        var m = EditModel()
        m.soundValue.denoise = 1
        XCTAssertNotNil(m.sound)
        m.soundValue.denoise = 0
        XCTAssertNil(m.sound)
    }

    func testPlanFromTheEdit() {
        let map = TimeMap.identity(sourceDuration: 10)
        let none = AudioPlan.make(edit: EditModel(), timeMap: map)
        XCTAssertTrue(none.isIdentity)
        XCTAssertFalse(none.replacesOriginal)

        var e = EditModel()
        e.soundValue.denoise = 2
        let cleanup = AudioPlan.make(edit: e, timeMap: map)
        XCTAssertFalse(cleanup.isIdentity)
        XCTAssertFalse(cleanup.replacesOriginal, "cleanup alone does not hide anyone")

        e.soundValue.voice = .high
        let voice = AudioPlan.make(edit: e, timeMap: map)
        XCTAssertTrue(voice.replacesOriginal)
        XCTAssertEqual(voice.job?.voice, .high)

        var fx = EditModel()
        fx.soundValue.sfx = [SoundSfxClip(id: 1, sound: "pop", at: 1)]
        let effects = AudioPlan.make(edit: fx, timeMap: map)
        XCTAssertFalse(effects.isIdentity)
        XCTAssertFalse(effects.replacesOriginal)
        XCTAssertFalse(effects.job?.needsMono ?? true, "effects alone keep the source's channels")
    }

    func testBleepsFromSubtitlesMakeThePlanReplaceTheOriginal() {
        let oldSpans = FeatureBridge.bleepSpans, oldTone = FeatureBridge.bleepTone
        defer { FeatureBridge.bleepSpans = oldSpans; FeatureBridge.bleepTone = oldTone }
        FeatureBridge.bleepSpans = { _ in [TimeSpan(start: 1, end: 1.5)] }
        FeatureBridge.bleepTone = { _ in false }
        let plan = AudioPlan.make(edit: EditModel(), timeMap: TimeMap.identity(sourceDuration: 10))
        XCTAssertTrue(plan.replacesOriginal)
        XCTAssertEqual(plan.job?.bleeps, [TimeSpan(start: 1, end: 1.5)])
        XCTAssertEqual(plan.job?.tone, false)
    }

    func testCacheKeyFollowsTheJob() throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("key-\(UUID().uuidString).mov")
        try Data([1, 2, 3]).write(to: url)
        defer { try? FileManager.default.removeItem(at: url) }
        let j1 = SoundJob(voice: .deep, cleanup: SoundCleanupSettings(), bleeps: [], tone: true, sfx: [])
        var j2 = j1
        j2.voice = .high
        var j3 = j1
        j3.sfx = [SoundSfxClip(id: 1, sound: "pop", at: 1)]
        XCTAssertEqual(SoundCache.key(j1, sourceURL: url), SoundCache.key(j1, sourceURL: url))
        XCTAssertNotEqual(SoundCache.key(j1, sourceURL: url), SoundCache.key(j2, sourceURL: url))
        XCTAssertNotEqual(SoundCache.key(j1, sourceURL: url), SoundCache.key(j3, sourceURL: url))
        // Moving an effect does not change the part before the effects.
        XCTAssertEqual(SoundCache.baseKey(j1, sourceURL: url), SoundCache.baseKey(j3, sourceURL: url))
    }

    /// PRIVACY: with the voice changed and no processed file, the export is blocked (never the original sound).
    func testExportIsBlockedWhileTheProcessedSoundIsNotThere() {
        let old = SoundCache.activeSource
        defer { SoundCache.activeSource = old }
        SoundCache.activeSource = nil
        var e = EditModel()
        XCTAssertTrue(SoundFeature.audioBlockers(e).isEmpty)
        e.soundValue.voice = .robot
        XCTAssertFalse(SoundFeature.audioBlockers(e).isEmpty)
        XCTAssertFalse(Features.exportBlockers(e).isEmpty)
        let plan = ExportPlan.make(sourceURL: URL(fileURLWithPath: "/nonexistent.mov"), name: "x", edit: e, prefs: ExportPrefs(),
                                   uprightSize: CGSize(width: 100, height: 100), sourceDuration: 1)
        XCTAssertTrue(plan.isBlocked)
    }

    func testEveryBundledSoundIsThereAndReadable() throws {
        var total = 0
        for g in SoundLibrary.groups {
            for s in g.sounds {
                total += 1
                XCTAssertNotNil(SoundLibrary.bundledURL(s.id), "no bundled file for \(s.id)")
            }
        }
        XCTAssertEqual(total, 51)
        let pop = try SoundLibrary.samples("pop")
        XCTAssertGreaterThan(pop.data.count, 1000)
        XCTAssertGreaterThan(SoundLibrary.duration("pop"), 0.05)
    }
}
