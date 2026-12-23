import XCTest
import CoreImage
@testable import ONIT

/// The edit model: its JSON (round trip, an old project.json, unknown and missing keys), the export block while
/// blur is pending, undo and redo, the time map and the render stage.
final class EditModelTests: XCTestCase {

    private func decoder() -> JSONDecoder {
        let d = JSONDecoder()
        d.dateDecodingStrategy = .iso8601
        return d
    }

    private func encoder() -> JSONEncoder {
        let e = JSONEncoder()
        e.dateEncodingStrategy = .iso8601
        return e
    }

    private func sampleAnalysis() -> Analysis {
        let boxes: [Float] = [0.5, 0.5, 0.2, 0.2, 0.5, 0.5, 0.2, 0.2, 0.5, 0.5, 0.2, 0.2]
        let track = Track(id: 0, first: 0, boxes: boxes, best: 1)
        return Analysis(times: [0, 0.1, 0.2], width: 100, height: 200, fps: 10, tracks: [track])
    }

    // MARK: JSON

    func testEditModelRoundTrip() throws {
        var m = EditModel()
        m.faces = FacesEdit(blurOn: true, analysis: sampleAnalysis(), look: Look(mode: .pixelate, strength: 0.3, padding: 1.4))
        m.subs = SubsEdit()
        let data = try encoder().encode(m)
        let back = try decoder().decode(EditModel.self, from: data)
        XCTAssertEqual(back, m)
        XCTAssertNotNil(back.subs)
        XCTAssertNil(back.cut)
    }

    /// The format before the edit model: `analysis` and `look` at the top level.
    private let oldProject = """
    {"id":"7B1B6E2E-0B7E-4D5A-9E58-2F0A1E6B1C11","name":"old","created":"2026-11-01T10:00:00Z",
     "modified":"2026-11-02T10:00:00Z","videoFile":"video.mov","duration":4.5,"width":1080,"height":1920,
     "analysis":{"times":[0,0.0333,0.0667],"width":1080,"height":1920,"fps":30,
       "tracks":[{"id":0,"first":0,"boxes":[0.5,0.5,0.2,0.2,0.5,0.5,0.2,0.2,0.5,0.5,0.2,0.2],"best":1,
                  "manual":false,"scale":1,"edited":false,"off":true}],
       "cuts":[],"lowConfidence":0,"mode":"normal"},
     "look":{"mode":"solid","strength":0.6,"padding":1.8},
     "export":{"resolution":"p720","codec":"hevc"}}
    """

    func testOldProjectIsMigrated() throws {
        let p = try decoder().decode(Project.self, from: Data(oldProject.utf8))
        XCTAssertEqual(p.name, "old")
        XCTAssertEqual(p.export.resolution, .p720)
        XCTAssertEqual(p.export.codec, .hevc)
        XCTAssertTrue(p.edit.faces.blurOn)
        XCTAssertEqual(p.edit.faces.analysis?.tracks.count, 1)
        XCTAssertEqual(p.edit.faces.tracks.first?.off, true)
        XCTAssertEqual(p.edit.faces.look.mode, .solid)
        XCTAssertEqual(p.edit.faces.look.padding, 1.8, accuracy: 0.0001)
        XCTAssertFalse(p.edit.faces.faceBlurPending)
        // It is written in the new format from now on, and reads back the same.
        let data = try encoder().encode(p)
        let text = String(decoding: data, as: UTF8.self)
        XCTAssertTrue(text.contains("\"edit\""))
        let again = try decoder().decode(Project.self, from: data)
        XCTAssertEqual(again, p)
    }

    /// An old project whose analysis never finished: blur was asked for, so it is pending (not exported un-blurred).
    func testOldProjectWithoutAnalysisIsPending() throws {
        let json = """
        {"id":"7B1B6E2E-0B7E-4D5A-9E58-2F0A1E6B1C12","name":"x","created":"2026-11-01T10:00:00Z",
         "modified":"2026-11-01T10:00:00Z","videoFile":"video.mov","duration":1,"width":10,"height":10,
         "look":{"mode":"blur","strength":0.6,"padding":1.6},"export":{"resolution":"original","codec":"h264"}}
        """
        let p = try decoder().decode(Project.self, from: Data(json.utf8))
        XCTAssertTrue(p.edit.faces.faceBlurPending)
        XCTAssertFalse(Features.exportBlockers(p.edit).isEmpty)
    }

    func testUnknownKeysAreIgnoredAndMissingKeysDefault() throws {
        let json = """
        {"id":"7B1B6E2E-0B7E-4D5A-9E58-2F0A1E6B1C13","videoFile":"v.mov","future":{"a":1},
         "edit":{"faces":{"blurOn":true,"somethingNew":[1,2,3]},"hologram":{"x":1},"subs":{"lines":5}}}
        """
        let p = try decoder().decode(Project.self, from: Data(json.utf8))
        XCTAssertTrue(p.edit.faces.blurOn)
        XCTAssertNil(p.edit.faces.analysis)
        XCTAssertEqual(p.edit.faces.look, Look.default)
        XCTAssertNotNil(p.edit.subs)
        XCTAssertNil(p.edit.sound)
        XCTAssertEqual(p.duration, 0)
        XCTAssertEqual(p.export, ExportPrefs())
    }

    // MARK: Export blocked

    func testExportIsBlockedWhilePending() async throws {
        var edit = EditModel()
        edit.faces.blurOn = true
        XCTAssertTrue(edit.faces.faceBlurPending)
        let plan = ExportPlan.make(sourceURL: URL(fileURLWithPath: "/nonexistent.mov"), name: "p", edit: edit,
                                   prefs: ExportPrefs(), uprightSize: CGSize(width: 100, height: 100), sourceDuration: 1)
        XCTAssertTrue(plan.isBlocked)
        XCTAssertEqual(plan.blockers.first?.id, "faces-pending")
        // The exporter refuses it too (fail closed): no session, no file.
        let exporter = ExportModel()
        await exporter.start(plan: plan)
        if case .failed = exporter.phase {} else { XCTFail("the export of a pending project must fail, got \(exporter.phase)") }
        XCTAssertNil(exporter.outputURL)
    }

    func testExportIsFreeAfterTheDetectionOrNoFaceBlur() {
        var edit = EditModel()
        edit.faces.blurOn = true
        edit.faces.analysis = sampleAnalysis()
        XCTAssertTrue(Features.exportBlockers(edit).isEmpty)
        var none = EditModel()
        none.faces.blurOn = true
        none.faces.blurOn = false      // "No face blur"
        XCTAssertTrue(Features.exportBlockers(none).isEmpty)
        XCTAssertTrue(Features.exportBlockers(EditModel()).isEmpty)
    }

    // MARK: Undo and redo

    private func makeEditor() async throws -> (EditorModel, ProjectStore, Project) {
        let clip = try await TestClip.make()
        let store = ProjectStore()
        let project = try await store.importVideo(from: clip, name: "undo")
        let model = EditorModel(project: project, store: store, tasks: TaskCenter())
        return (model, store, project)
    }

    func testUndoRedoOneStepPerAction() async throws {
        let (model, store, project) = try await makeEditor()
        defer { store.delete(project.id) }
        XCTAssertFalse(model.canUndo)
        model.mutate("blur") { $0.faces.blurOn = true }
        XCTAssertTrue(model.edit.faces.blurOn)
        XCTAssertEqual(model.undoCount, 1)
        // A drag is ONE step.
        model.beginGesture("strength")
        model.mutateLive { $0.faces.look.strength = 0.1 }
        model.mutateLive { $0.faces.look.strength = 0.2 }
        model.mutateLive { $0.faces.look.strength = 0.3 }
        model.endGesture()
        XCTAssertEqual(model.undoCount, 2)
        XCTAssertEqual(model.edit.faces.look.strength, 0.3, accuracy: 0.0001)
        model.undo()
        XCTAssertEqual(model.edit.faces.look.strength, Look.default.strength, accuracy: 0.0001)
        XCTAssertTrue(model.edit.faces.blurOn)
        model.undo()
        XCTAssertFalse(model.edit.faces.blurOn)
        XCTAssertFalse(model.canUndo)
        model.redo()
        XCTAssertTrue(model.edit.faces.blurOn)
        model.redo()
        XCTAssertEqual(model.edit.faces.look.strength, 0.3, accuracy: 0.0001)
        XCTAssertFalse(model.canRedo)
        // A new change drops the redo history.
        model.undo()
        model.mutate("mode") { $0.faces.look.mode = .solid }
        XCTAssertFalse(model.canRedo)
        // A gesture that changed nothing is no step.
        let before = model.undoCount
        model.beginGesture("nothing")
        model.endGesture()
        XCTAssertEqual(model.undoCount, before)
        model.close()
    }

    /// The faces a detection found are in every snapshot that wanted blur: undo never brings the pending state back.
    func testAdoptedAnalysisReachesTheUndoHistory() async throws {
        let (model, store, project) = try await makeEditor()
        defer { store.delete(project.id) }
        model.mutate("blur") { $0.faces.blurOn = true }
        model.mutate("mode") { $0.faces.look.mode = .pixelate }
        let a = sampleAnalysis()
        model.mutateEverywhere { e in
            if e.faces.blurOn && e.faces.analysis == nil { e.faces.analysis = a }
        }
        XCTAssertNotNil(model.edit.faces.analysis)
        model.undo()
        XCTAssertNotNil(model.edit.faces.analysis)
        XCTAssertTrue(model.edit.faces.blurOn)
        model.undo()
        XCTAssertFalse(model.edit.faces.blurOn)
        model.close()
    }

    @MainActor
    func testAFailedSaveIsToldAndWrittenAgain() async throws {
        let clip = try await TestClip.make()
        let store = ProjectStore()
        let project = try await store.importVideo(from: clip, name: "save")
        defer { store.delete(project.id) }
        let folder = store.folder(project.id)
        let aside = folder.appendingPathExtension("aside")
        try FileManager.default.moveItem(at: folder, to: aside)
        defer { try? FileManager.default.removeItem(at: aside) }
        // A file where the folder was: nothing can be written into it.
        try Data().write(to: URL(fileURLWithPath: folder.path))
        store.update(project.id) { $0.name = "renamed" }
        store.saveNow(project.id)
        XCTAssertTrue(store.saveFailed)
        try FileManager.default.removeItem(at: folder)
        try FileManager.default.moveItem(at: aside, to: folder)
        store.flushPendingSaves()
        let file = folder.appendingPathComponent("project.json")
        var saved = ""
        for _ in 0..<100 where !saved.contains("renamed") {
            try await Task.sleep(nanoseconds: 50_000_000)
            saved = (try? String(contentsOf: file, encoding: .utf8)) ?? ""
        }
        XCTAssertTrue(saved.contains("renamed"), "the change that failed to save was lost")
    }

    /// A file that can't be imported is left where it was.
    @MainActor
    func testAFailedImportKeepsTheFile() async throws {
        let bad = FileManager.default.temporaryDirectory.appendingPathComponent("bad-\(UUID().uuidString).mov")
        try Data([0, 1, 2, 3]).write(to: bad)
        defer { try? FileManager.default.removeItem(at: bad) }
        let store = ProjectStore()
        do {
            let p = try await store.importVideo(from: bad, name: "bad")
            store.delete(p.id)
            XCTFail("a broken file was imported")
        } catch {
            XCTAssertTrue(FileManager.default.fileExists(atPath: bad.path))
        }
    }

    /// The tool sheet on a short phone: with tall strips the video gives way, and the parts fit the screen.
    func testTheEditorFitsAShortScreenWithTallStrips() {
        let roomy = EditorSheetSpec(height: 750, strips: 0)
        XCTAssertFalse(roomy.tight)
        XCTAssertEqual(roomy.stageMin, roomy.videoMin)
        let short = EditorSheetSpec(height: 500, strips: 210)
        XCTAssertTrue(short.tight)
        XCTAssertLessThan(short.stageMin, short.videoMin)
        let parts = short.stageMin + EditorSheetSpec.transport + EditorSheetSpec.mini + short.strips
            + EditorSheetSpec.peek + EditorSheetSpec.gap * 4
        XCTAssertLessThanOrEqual(parts, short.height)
    }

    // MARK: Time and the render stage

    func testIdentityTimeMap() {
        let m = TimeMap.identity(sourceDuration: 10)
        XCTAssertTrue(m.isIdentity)
        XCTAssertEqual(m.outputDuration, 10, accuracy: 1e-9)
        XCTAssertEqual(m.sourceTime(forOutput: 3.5), 3.5, accuracy: 1e-9)
        XCTAssertEqual(m.outputTime(forSource: 3.5) ?? -1, 3.5, accuracy: 1e-9)
        XCTAssertEqual(TimeMap.make(edit: EditModel(), sourceDuration: 10), m)
    }

    func testTimeMapWithCuts() {
        let m = TimeMap(sourceDuration: 10, kept: [TimeRange(start: 0, end: 2), TimeRange(start: 5, end: 8)])
        XCTAssertFalse(m.isIdentity)
        XCTAssertEqual(m.outputDuration, 5, accuracy: 1e-9)
        XCTAssertEqual(m.sourceTime(forOutput: 1), 1, accuracy: 1e-9)
        XCTAssertEqual(m.sourceTime(forOutput: 2.5), 5.5, accuracy: 1e-9)
        XCTAssertEqual(m.sourceTime(forOutput: 99), 8, accuracy: 1e-9)
        XCTAssertEqual(m.outputTime(forSource: 6) ?? -1, 3, accuracy: 1e-9)
        XCTAssertNil(m.outputTime(forSource: 3))
        let span = m.outputSpan(forSourceStart: 1, end: 6)
        XCTAssertEqual(span?.start ?? -1, 1, accuracy: 1e-9)
        XCTAssertEqual(span?.end ?? -1, 3, accuracy: 1e-9)
        XCTAssertNil(m.outputSpan(forSourceStart: 3, end: 4))
    }

    private func context(_ edit: EditModel, outlines: Bool = false) -> FrameContext {
        FrameContext(time: 0, sourceTime: 0, frameIndex: 0, uprightSize: CGSize(width: 64, height: 64),
                     renderSize: CGSize(width: 64, height: 64), edit: edit, outlinesOnly: outlines)
    }

    func testFaceBlurStageDrawsOnlyWhenActive() {
        let image = CIImage(color: CIColor(red: 0.2, green: 0.4, blue: 0.6)).cropped(to: CGRect(x: 0, y: 0, width: 64, height: 64))
        let boxes: [Float] = [0.5, 0.5, 0.4, 0.4]
        let a = Analysis(times: [0], width: 64, height: 64, fps: 10, tracks: [Track(id: 0, first: 0, boxes: boxes, best: 0)])
        let stage = FaceBlurStage()

        var pending = EditModel()
        pending.faces.blurOn = true
        XCTAssertTrue(stage.apply(image, context: context(pending)) === image, "pending: nothing is drawn")

        var active = EditModel()
        active.faces = FacesEdit(blurOn: true, analysis: a, look: Look.default)
        XCTAssertTrue(stage.apply(image, context: context(active, outlines: true)) === image, "outlines view: untouched")
        let out = stage.apply(image, context: context(active))
        XCTAssertFalse(out === image)
        XCTAssertEqual(out.extent, image.extent)
    }
}
