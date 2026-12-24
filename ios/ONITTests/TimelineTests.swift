// The pure parts of the timeline: what an edit puts on it, the lanes of each density, the density for a sheet
// position and height, and the filmstrip's squares for a zoom and a cut video.
import XCTest
@testable import ONIT

final class TimelineTests: XCTestCase {

    private func track(_ id: Int, first: Int, count: Int, manual: Bool = false) -> Track {
        let boxes = [Float](repeating: 0.2, count: count * 4)
        return Track(id: id, first: first, boxes: boxes, best: first, manual: manual)
    }

    private func edit() -> EditModel {
        var e = EditModel()
        let times = (0..<100).map { Double($0) / 10 }
        var off = track(2, first: 60, count: 20, manual: true)
        off.off = true
        let analysis = Analysis(times: times, width: 100, height: 100, fps: 10,
                                tracks: [track(0, first: 0, count: 30), track(1, first: 10, count: 30), off])
        e.faces = FacesEdit(blurOn: true, analysis: analysis, look: Look.default)
        var subs = SubsEdit()
        subs.words = [SubsWord(text: "שלום", start: 1, end: 1.5)]
        subs.cues = [SubsCue(id: 7, start: 1, end: 2, text: "שלום")]
        subs.bleeped = [0]
        e.subs = subs
        var sound = SoundEdit()
        sound.sfx = [SoundSfxClip(id: 3, sound: "pop", at: 4)]
        e.sound = sound
        var cut = CutEdit()
        cut.ranges = [TimeSpan(start: 3, end: 5)]
        e.cut = cut
        return e
    }

    func testAnEditGivesItsLanesAndMarks() {
        let c = TimelineContent.make(edit: edit(), soundLength: { _ in 0.5 })
        // Blurs that overlap go on two rows; the one after them shares the first.
        XCTAssertEqual(c.rows.map { $0.map { $0.id } }, [["0", "2"], ["1"]])
        XCTAssertEqual(c.rows[0][0].end, 3, accuracy: 1e-9)
        XCTAssertTrue(c.rows[0][1].off)
        XCTAssertTrue(c.rows[0][1].manual)
        XCTAssertEqual(c.cues.map { $0.label }, ["שלום"])
        XCTAssertEqual(c.bleeps.count, 1)
        XCTAssertEqual(c.sounds.map { $0.id }, ["3"])
        XCTAssertEqual(c.sounds[0].end, 4.5, accuracy: 1e-9)
        XCTAssertEqual(c.cuts, [TimeSpan(start: 3, end: 5)])
    }

    func testNoBlursWithoutFaceBlur() {
        var e = edit()
        e.faces.blurOn = false
        XCTAssertTrue(TimelineContent.make(edit: e, soundLength: { _ in 0 }).rows.isEmpty)
    }

    func testLanesOfEachDensity() {
        func lanes(_ d: TimelineDensity, _ o: TimelineOpenLane) -> TimelineLanes {
            TimelineLanes.make(density: d, open: o, hasSubs: true, hasSfx: true, rows: 2, fitRows: true)
        }
        let full = lanes(.full, .blur)
        XCTAssertNotNil(full.subsTop)
        XCTAssertNotNil(full.sfxTop)
        XCTAssertEqual(full.visibleRows, 2)
        XCTAssertEqual(full.height, TimelineLanes.fullHeight(subs: true, sfx: true, rows: 2))
        let blur = lanes(.compact, .blur)
        XCTAssertNil(blur.subsTop)
        XCTAssertNil(blur.sfxTop)
        XCTAssertEqual(blur.visibleRows, 1)
        XCTAssertEqual(blur.height, 98)
        XCTAssertNotNil(lanes(.compact, .subs).subsTop)
        XCTAssertNil(lanes(.compact, .subs).sfxTop)
        XCTAssertNotNil(lanes(.compact, .sound).subsTop)
        XCTAssertNotNil(lanes(.compact, .sound).sfxTop)
        let mini = lanes(.mini, .subs)
        XCTAssertNil(mini.subsTop)
        XCTAssertFalse(mini.showRows)
        XCTAssertEqual(mini.stripH, 40)
        XCTAssertEqual(mini.height, 48)
        XCTAssertEqual(TimelineLanes.fullHeight(subs: false, sfx: false, rows: 1), 106)
    }

    func testDensityOfEachSheetPosition() {
        let s = EditorSheetSpec(height: 751, extra: 0, tlFull: 134)
        XCTAssertNotNil(s.half)
        XCTAssertEqual(s.timeline(sheetHeight: s.points(.peek)).density, .full)
        XCTAssertEqual(s.timeline(sheetHeight: s.points(.half)).density, .compact)
        XCTAssertEqual(s.timeline(sheetHeight: s.points(.full)).density, .mini)
        XCTAssertEqual(s.timeline(sheetHeight: s.points(.half)).height, 98, accuracy: 0.01)
        // Half open, the video keeps well over its minimum.
        XCTAssertGreaterThan(751 - s.fixed - s.points(.half) - 98, s.videoMin + 40)
        // Tall strips: the timeline gives way before the video does.
        let tall = EditorSheetSpec(height: 640, extra: 200, tlFull: 160)
        XCTAssertNotEqual(tall.density(sheetHeight: tall.points(.peek), snap: .peek), .full)
    }

    func testFilmstripSquaresFollowTheZoomAndKeepSourceFramesAcrossACut() {
        // 10 s at 44 pt a second, time 0 at x 100: ten squares, each with the frame at its middle.
        let tiles = TimelineMath.tiles(width: 1000, originX: 100, pxPerSec: 44, cell: 44, duration: 10, step: 0.5, count: 21)
        XCTAssertEqual(tiles.count, 10)
        XCTAssertEqual(tiles.map { $0.index }, (0..<10).map { $0 * 2 + 1 })
        XCTAssertEqual(tiles[0].x, 100)
        // Zoomed in twice, scrolled left: only the squares in view, still by source time (a cut moves nothing).
        let zoomed = TimelineMath.tiles(width: 200, originX: -300, pxPerSec: 88, cell: 44, duration: 10, step: 0.5, count: 21)
        XCTAssertEqual(zoomed.first?.x, -36)
        XCTAssertEqual(zoomed.first?.index, 6)
        XCTAssertLessThan(zoomed.last?.x ?? 999, 200)
        XCTAssertLessThanOrEqual(TimelineMath.thumbPlan(duration: 3600).count, TimelineMath.maxThumbs)
    }

    func testACutMomentShowsTheSeam() {
        let map = TimeMap(sourceDuration: 10, kept: [TimeRange(start: 0, end: 3), TimeRange(start: 5, end: 10)])
        XCTAssertEqual(TimelineMath.keptOutput(map, source: 4), 3, accuracy: 1e-9)
        XCTAssertEqual(TimelineMath.keptOutput(map, source: 6), 4, accuracy: 1e-9)
        XCTAssertEqual(TimelineMath.rulerLabel(12.5), "0:12.5")
    }
}
