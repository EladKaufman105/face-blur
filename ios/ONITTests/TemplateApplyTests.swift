import XCTest
@testable import ONIT

/// A template applied to an EditModel (TemplateApply), the batch's export gate (BatchGate), and the JSON of the edit and the
/// project (an old file still loads).
final class TemplateApplyTests: XCTestCase {

    private func analysis() -> Analysis {
        let boxes: [Float] = [0.5, 0.5, 0.2, 0.2, 0.5, 0.5, 0.2, 0.2, 0.5, 0.5, 0.2, 0.2]
        let track = Track(id: 0, first: 0, boxes: boxes, best: 1)
        return Analysis(times: [0, 0.1, 0.2], width: 100, height: 200, fps: 10, tracks: [track])
    }

    private func blurredEdit() -> EditModel {
        var e = EditModel()
        e.faces = FacesEdit(blurOn: true, analysis: analysis(), look: Look(mode: .solid, strength: 0.3, padding: 1.2))
        return e
    }

    private func settings(_ t: Template, over base: TemplateSettings = TemplateSettings.neutral(hebrewUI: true)) -> TemplateSettings {
        return TemplateSettings.apply(t, to: base)
    }

    private func apply(_ t: Template, to edit: EditModel, included: Set<TemplateCategory>? = nil) -> (EditModel, ExportPrefs, TemplateApply.Outcome) {
        var e = edit
        var prefs = ExportPrefs()
        let out = TemplateApply.apply(settings(t), included: included, to: &e, export: &prefs)
        return (e, prefs, out)
    }

    // MARK: Face blur

    func testTemplateWithoutBlurNeverRemovesBlurThatIsThere() {
        var t = Template(id: "t", name: "t")
        t.voice = TemplateVoice(voice: .none, denoise: 1)
        let before = blurredEdit()
        let (after, _, _) = apply(t, to: before)
        XCTAssertEqual(after.faces, before.faces)
        XCTAssertTrue(after.faces.blurActive)
    }

    func testBlurOffTemplateLeavesFacesAlone() {
        var t = Template(id: "t", name: "t")
        t.blur = TemplateBlur(none: true, mode: .blur, strength: 0.9)
        let before = blurredEdit()
        let (after, _, _) = apply(t, to: before)
        XCTAssertEqual(after.faces, before.faces, "face blur OFF in a template is not a way to remove blur")
        XCTAssertEqual(after.faces.look.mode, .solid)
    }

    func testBlurTemplateSetsTheLookAndStartsNothingByItself() {
        var t = Template(id: "t", name: "t")
        t.blur = TemplateBlur(none: false, mode: .pixelate, strength: 0.8, padding: 1.9)
        let (after, _, _) = apply(t, to: EditModel())
        XCTAssertEqual(after.faces.look.mode, .pixelate)
        XCTAssertEqual(Double(after.faces.look.strength), 0.8, accuracy: 1e-6)
        XCTAssertEqual(Double(after.faces.look.padding), 1.9, accuracy: 1e-6)
        // the detection is the runner's job (a session): the pure mapping adds no analysis
        XCTAssertNil(after.faces.analysis)
    }

    func testDetectChoiceFollowsTheTemplate() {
        var t = Template(id: "t", name: "t")
        t.blur = TemplateBlur(none: false, sensitive: true, sensitivity: 0.4)
        var s = settings(t)
        XCTAssertEqual(TemplateApply.detectChoice(s), FacesDetectChoice(mode: .extended, sensitivity: 40))
        t.blur = TemplateBlur(none: false, fast: true)
        s = settings(t)
        XCTAssertEqual(TemplateApply.detectChoice(s).mode, .fast)
        t.blur = TemplateBlur(none: false, selfie: true)
        s = settings(t)
        XCTAssertEqual(TemplateApply.detectChoice(s).mode, .selfie)
    }

    // MARK: Other categories

    func testVoiceAndCleanupAreMapped() {
        var t = Template(id: "t", name: "t")
        t.voice = TemplateVoice(voice: .robot, denoise: 2, enhance: true, loud: true)
        let (e, _, _) = apply(t, to: EditModel())
        XCTAssertEqual(e.soundValue.voice, .robot)
        XCTAssertEqual(e.soundValue.denoise, 2)
        XCTAssertTrue(e.soundValue.enhance)
        XCTAssertTrue(e.soundValue.loud)
    }

    func testStabilizeIsClamped() {
        var t = Template(id: "t", name: "t")
        t.stabilize = 3
        let (e, _, _) = apply(t, to: EditModel())
        XCTAssertEqual(e.steadyLevel, 3)
    }

    func testBackgroundAndAspectAreMapped() {
        var t = Template(id: "t", name: "t")
        var bg = TemplateBackground()
        bg.fill = .color
        bg.key = .green
        bg.color = "#00b140"
        bg.tolerance = 0.3
        t.background = bg
        var ex = TemplateExport()
        ex.aspect = .square
        t.export = ex
        let (e, _, _) = apply(t, to: EditModel())
        XCTAssertEqual(e.pic.background.fill, .color)
        XCTAssertEqual(e.pic.background.key, .green)
        XCTAssertEqual(e.pic.background.color, "#00b140")
        XCTAssertEqual(e.pic.aspect, .square)
    }

    func testExportResolutionAndCodec() {
        func prefs(_ side: Int, _ codec: TemplateVideoCodec) -> ExportPrefs {
            var t = Template(id: "t", name: "t")
            var ex = TemplateExport()
            ex.shortSide = side
            ex.codec = codec
            t.export = ex
            return apply(t, to: EditModel()).1
        }
        XCTAssertEqual(prefs(0, .same).resolution, .original)
        XCTAssertEqual(prefs(720, .same).resolution, .p720)
        XCTAssertEqual(prefs(1080, .same).resolution, .p1080)
        XCTAssertEqual(prefs(1440, .same).resolution, .p1440)
        XCTAssertEqual(prefs(2160, .same).resolution, .p2160)
        XCTAssertEqual(prefs(0, .hevc).codec, .hevc)
        XCTAssertEqual(prefs(0, .avc).codec, .h264)
        XCTAssertEqual(prefs(0, .same).codec, ExportPrefs().codec)
    }

    /// Prefs that are NOT the defaults, through "Save as template" and back onto other ones.
    func testExportChoicesRoundTripFromAnyPrefs() {
        for (codec, quality, srt) in [(ExportCodec.same, ExportQuality.saver, true), (.h264, .high, false),
                                      (.hevc, .original, true)] {
            var from = ExportPrefs()
            from.codec = codec
            from.quality = quality
            from.saveSrt = srt
            let saved = TemplateApply.current(of: EditModel(), export: from, hebrewUI: true)
            let t = saved.template(id: "t", name: "t", keep: Set(TemplateCategory.allCases))
            var to = ExportPrefs()
            to.codec = codec == .hevc ? .h264 : .hevc
            to.quality = quality == .high ? .saver : .high
            to.saveSrt = !srt
            var e = EditModel()
            _ = TemplateApply.apply(settings(t), included: nil, to: &e, export: &to)
            XCTAssertEqual(to.codec, codec)
            XCTAssertEqual(to.quality, quality)
            XCTAssertEqual(to.saveSrt, srt)
        }
    }

    @MainActor func testATemplateWithoutACodecKeepsAsTheSource() {
        var t = Template(id: "t", name: "t")
        var ex = TemplateExport()
        ex.shortSide = 720
        t.export = ex
        var prefs = ExportPrefs()
        prefs.quality = .saver
        var e = EditModel()
        let s = TemplateSession.settings(for: t, over: e, export: prefs)
        _ = TemplateApply.apply(s, included: [.export], to: &e, export: &prefs)
        XCTAssertEqual(prefs.codec, .same)
        XCTAssertEqual(prefs.quality, .saver)
    }

    func testOnlyIncludedCategoriesAreTouched() {
        var t = Template(id: "t", name: "t")
        t.blur = TemplateBlur(none: false, mode: .pixelate, strength: 0.8)
        t.voice = TemplateVoice(voice: .deep)
        let (e, _, _) = apply(t, to: EditModel(), included: [.voice])
        XCTAssertEqual(e.soundValue.voice, .deep)
        XCTAssertEqual(e.faces.look, EditModel().faces.look, "the blur category was not included")
    }

    func testSubtitleStyleIsKeptNotCreated() {
        // a template with subtitles sets the style; the subtitles themselves are the runner's work
        let (e, _, _) = apply(TemplateBuiltIn.all[0], to: EditModel())
        XCTAssertNotNil(e.subs)
        XCTAssertTrue(e.subs?.cues.isEmpty ?? true)
    }

    // MARK: The gate

    func testGateFailsClosedWhenBlurIsNotActive() {
        let s = settings(TemplateBuiltIn.all[0])
        XCTAssertFalse(s.blurOff)
        XCTAssertFalse(BatchGate.missingProtection(settings: s, edit: EditModel()).isEmpty, "blur wanted, no analysis")
        var pending = EditModel()
        pending.faces = FacesEdit(blurOn: true, analysis: nil, look: Look.default)
        XCTAssertFalse(BatchGate.missingProtection(settings: s, edit: pending).isEmpty)
        XCTAssertTrue(BatchGate.missingProtection(settings: s, edit: blurredEdit()).isEmpty)
    }

    func testGateNeedsTheVoiceInTheEdit() {
        var t = Template(id: "t", name: "t")
        t.voice = TemplateVoice(voice: .robot)
        let s = settings(t)
        var e = blurredEdit()
        XCTAssertFalse(BatchGate.missingProtection(settings: s, edit: e).isEmpty)
        var snd = e.soundValue
        snd.voice = .robot
        e.soundValue = snd
        XCTAssertTrue(BatchGate.missingProtection(settings: s, edit: e).isEmpty)
    }

    func testGateNeedsThePeopleMasks() {
        var t = Template(id: "t", name: "t")
        var bg = TemplateBackground()
        bg.fill = .blur
        bg.key = .person
        t.background = bg
        var s = settings(t)
        s.blurOff = true
        XCTAssertFalse(BatchGate.missingProtection(settings: s, edit: EditModel()).isEmpty)
    }

    func testBlurOffTemplateHasNothingToGate() {
        var t = Template(id: "t", name: "t")
        t.blur = TemplateBlur(none: true)
        let s = settings(t)
        XCTAssertTrue(s.blurOff)
        XCTAssertTrue(BatchGate.missingProtection(settings: s, edit: EditModel()).isEmpty)
    }

    func testNoFacesVideoIsNotSavedUnlessSomethingElseChanges() {
        let blurOnly = settings(TemplateBuiltIn.all[0].only([.blur]))
        XCTAssertTrue(BatchGate.isNoFacesOnly(settings: blurOnly, noFaces: true))
        XCTAssertFalse(BatchGate.isNoFacesOnly(settings: blurOnly, noFaces: false))
        var withVoice = Template(id: "v", name: "v")
        withVoice.blur = TemplateBlur(none: false)
        withVoice.voice = TemplateVoice(voice: .deep)
        XCTAssertFalse(BatchGate.isNoFacesOnly(settings: settings(withVoice), noFaces: true))
    }

    func testBatchSettingsStartWithBlurOnUnlessTheTemplateSaysNone() {
        var t = Template(id: "t", name: "t")
        t.voice = TemplateVoice(voice: .deep)
        XCTAssertFalse(BatchRunner.settings(of: t).blurOff, "a template with no blur part: blur stays on in a batch (stricter than leaving it)")
        t.blur = TemplateBlur(none: true)
        XCTAssertTrue(BatchRunner.settings(of: t).blurOff)
    }

    // MARK: JSON that must still load

    func testEditModelRoundTrip() throws {
        var e = blurredEdit()
        var s = e.soundValue
        s.voice = .deep
        e.soundValue = s
        let data = try JSONEncoder().encode(e)
        let back = try JSONDecoder().decode(EditModel.self, from: data)
        XCTAssertEqual(back, e)
    }

    func testOldProjectJsonLoadsWithoutABatch() throws {
        let id = UUID().uuidString
        let old = "{\"id\":\"\(id)\",\"videoFile\":\"video.mov\",\"name\":\"Old\",\"duration\":3}"
        let dec = JSONDecoder()
        dec.dateDecodingStrategy = .iso8601
        let p = try dec.decode(Project.self, from: Data(old.utf8))
        XCTAssertNil(p.batch)
        XCTAssertEqual(p.name, "Old")
    }

    func testProjectBatchRoundTrips() throws {
        let enc = JSONEncoder()
        enc.dateEncodingStrategy = .iso8601
        let dec = JSONDecoder()
        dec.dateDecodingStrategy = .iso8601
        let when = Date(timeIntervalSince1970: 1_700_000_000)
        var p = Project(id: UUID(), name: "p", created: when, modified: when, videoFile: "video.mov", duration: 1, width: 10, height: 10,
                        edit: EditModel(), export: ExportPrefs())
        p.batch = ProjectBatch(id: UUID(), name: "Folder", at: when)
        let back = try dec.decode(Project.self, from: try enc.encode(p))
        XCTAssertEqual(back.batch, p.batch)
        XCTAssertEqual(back, p)
    }

    func testBatchRecordRoundTripsAndKeepsItsTemplate() throws {
        let t = TemplateBuiltIn.all[1]
        let r = BatchRecord(id: UUID(), name: "b", at: Date(timeIntervalSince1970: 1_700_000_000), templateName: "x",
                            templateJSON: TemplateCodec.encode(t), items: [BatchItem(name: "a", tempFile: "a.mov", duration: 4)])
        let enc = JSONEncoder()
        enc.dateEncodingStrategy = .iso8601
        let dec = JSONDecoder()
        dec.dateDecodingStrategy = .iso8601
        let back = try dec.decode(BatchRecord.self, from: try enc.encode(r))
        XCTAssertEqual(back, r)
        XCTAssertEqual(back.template.map { TemplateCodec.toJSON($0) }, TemplateCodec.toJSON(t))
    }
}
