import XCTest
import AVFoundation
@testable import ONIT

/// The export sheet's choices (frame rate, burned-in subtitles) and its privacy lines.
final class ExportChoicesTests: XCTestCase {

    private func analysis(mode: String = "normal", off: [Bool] = [false]) -> Analysis {
        let boxes: [Float] = [0.5, 0.5, 0.2, 0.2]
        let tracks = off.enumerated().map { i, o -> Track in
            var t = Track(id: i, first: 0, boxes: boxes, best: 0)
            t.off = o
            return t
        }
        var a = Analysis(times: [0, 0.1], width: 100, height: 200, fps: 10, tracks: tracks)
        a.mode = mode
        return a
    }

    func testPrefsOfAnOlderProjectTakeTheDefaults() throws {
        let p = try JSONDecoder().decode(ExportPrefs.self, from: Data(#"{"resolution":"p720","codec":"hevc"}"#.utf8))
        XCTAssertEqual(p.resolution, .p720)
        XCTAssertEqual(p.codec, .hevc)
        XCTAssertEqual(p.fps, 0)
        XCTAssertTrue(p.burnSubs)
        var q = p
        q.fps = 30
        q.burnSubs = false
        XCTAssertEqual(try JSONDecoder().decode(ExportPrefs.self, from: JSONEncoder().encode(q)), q)
    }

    func testFrameRatesAreAllBelowTheSource() {
        XCTAssertEqual(ExportPrefs.fpsChoices(source: 60), [50, 30, 25, 24])
        XCTAssertEqual(ExportPrefs.fpsChoices(source: 29.97), [25, 24])
        XCTAssertEqual(ExportPrefs.fpsChoices(source: 24), [])
    }

    func testFrameRateIsNeverRaised() {
        let c = AVMutableVideoComposition()
        c.frameDuration = CMTime(value: 1, timescale: 30)
        ExportModel.limitFrameRate(c, to: 60)
        XCTAssertEqual(c.frameDuration, CMTime(value: 1, timescale: 30))
        ExportModel.limitFrameRate(c, to: 0)
        XCTAssertEqual(c.frameDuration, CMTime(value: 1, timescale: 30))
        ExportModel.limitFrameRate(c, to: 24)
        XCTAssertEqual(c.frameDuration, CMTime(value: 1, timescale: 24))
    }

    func testDoneNotesSayWhatAFastDetectionMayMiss() {
        var e = EditModel()
        e.faces = FacesEdit(blurOn: true, analysis: analysis(mode: "fast"), look: Look.default)
        XCTAssertEqual(ExportDoneNotes.of(e), [ExportNote(text: FacesFeature.fastText(), strong: true)])
        e.faces = FacesEdit(blurOn: true, analysis: analysis(), look: Look.default)
        XCTAssertEqual(ExportDoneNotes.of(e).count, 1)
        XCTAssertFalse(ExportDoneNotes.of(e)[0].strong)
    }

    func testBleepNoteSaysWhenTheSubtitlesShowTheWords() {
        var e = EditModel()
        XCTAssertNil(ExportBleepNote.text(e, burned: true))
        var s = SubsEdit()
        s.words = [SubsWord(text: "a", start: 0, end: 1)]
        s.cues = [SubsCue(id: 1, start: 0, end: 1, text: "a", wi: [0])]
        s.bleeped = [0]
        e.subs = s
        XCTAssertEqual(ExportBleepNote.text(e, burned: true)?.shown, false)
        e.subs?.style.maskBleeped = false
        XCTAssertEqual(ExportBleepNote.text(e, burned: true)?.shown, true)
        XCTAssertEqual(ExportBleepNote.text(e, burned: false)?.shown, false)
    }

    func testFacesTurnedOffAreSaid() {
        var f = FacesEdit(blurOn: true, analysis: analysis(off: [false, true]), look: Look.default)
        XCTAssertEqual(FacesFeature.blurredPeople(f.tracks).blurred, 1)
        XCTAssertEqual(FacesFeature.blurredPeople(f.tracks).people, 2)
        XCTAssertTrue(FacesFeature.caveats(f).contains { $0.id == "faces-partial" })
        f.analysis = analysis(off: [false, false])
        XCTAssertFalse(FacesFeature.caveats(f).contains { $0.id == "faces-partial" })
    }
}
