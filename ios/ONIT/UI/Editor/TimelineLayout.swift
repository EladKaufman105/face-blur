// The pure parts of the timeline and of the phone editor's layout, as the Android app has them
// (A/ui/EditorScreen.kt `Timeline`, A/ui/EditorSheet.kt `SheetSpec` / `sheetLayout`): the densities, the lane
// positions, what an edit puts on the timeline, the filmstrip's tiles and the tool sheet's heights.
//
// The timeline's clock is SOURCE time: a cut stretch stays where it was, shaded (the player skips it).
import Foundation
import CoreGraphics

/// How much of the timeline shows: all of it, the open tool's lane under the ruler and the filmstrip, or the
/// filmstrip with thin marks.
enum TimelineDensity: Equatable { case full, compact, mini }

/// The lane that belongs to the open tool (the compact timeline shows only that one).
enum TimelineOpenLane: Equatable { case blur, subs, sound }

/// Where the lanes are, for one density and content (points, from the timeline's top).
struct TimelineLanes: Equatable {
    static let strip: CGFloat = 44
    static let miniStrip: CGFloat = 40
    static let ruler: CGFloat = 16
    static let subsH: CGFloat = 22
    static let sfxH: CGFloat = 18
    static let rowH: CGFloat = 28
    static let rowPitch: CGFloat = 32
    static let compact: CGFloat = 98
    static let mini: CGFloat = 48
    /// The most the full timeline takes (two rows of blurs always show whole, so both lanes pass it by a row).
    static let fullCap: CGFloat = 160

    var rulerH: CGFloat
    var stripTop: CGFloat
    var stripH: CGFloat
    /// The subtitles' lane, nil when it is not shown.
    var subsTop: CGFloat?
    var sfxTop: CGFloat?
    var rowsTop: CGFloat
    /// The blur rows are drawn (the full timeline, or the compact one with a blur tool open).
    var showRows: Bool
    var visibleRows: Int
    var height: CGFloat

    private static func fixed(_ subs: Bool, _ sfx: Bool) -> CGFloat {
        return ruler + 2 + strip + (subs ? 28 : 0) + (sfx ? 23 : 0) + 12
    }

    /// How many rows of blurs the phone's full timeline shows: as many as there are (at least one), as many as fit
    /// whole under `fullCap`, and never fewer than 2 where there are 2.
    static func fullRows(subs: Bool, sfx: Bool, rows: Int) -> Int {
        let most = max(2, Int((fullCap - fixed(subs, sfx)) / rowPitch))
        return min(max(rows, 1), most)
    }

    /// The phone's full timeline's height for what it holds.
    static func fullHeight(subs: Bool, sfx: Bool, rows: Int) -> CGFloat {
        return fixed(subs, sfx) + CGFloat(fullRows(subs: subs, sfx: sfx, rows: rows)) * rowPitch
    }

    /// `fitRows`: the phone (only as many rows as there are). Without it (a tablet) there is room for four.
    static func make(density: TimelineDensity, open: TimelineOpenLane, hasSubs: Bool, hasSfx: Bool,
                     rows: Int, fitRows: Bool) -> TimelineLanes {
        let mini = density == .mini
        let stripH = mini ? miniStrip : strip
        let rulerH: CGFloat = mini ? 0 : ruler
        let stripTop: CGFloat = mini ? 4 : rulerH + 2
        let subs = hasSubs && (density == .full || (density == .compact && (open == .subs || open == .sound)))
        let sfx = hasSfx && (density == .full || (density == .compact && open == .sound))
        var end = stripTop + stripH
        var subsTop: CGFloat?
        if subs {
            subsTop = end + 6
            end += 6 + TimelineLanes.subsH
        }
        var sfxTop: CGFloat?
        if sfx {
            sfxTop = end + 5
            end += 5 + TimelineLanes.sfxH
        }
        let rowsTop = end + 8
        let showRows = density == .full || (density == .compact && open == .blur)
        let visible: Int
        if density != .full { visible = showRows ? 1 : 0 }
        else if fitRows { visible = fullRows(subs: subs, sfx: sfx, rows: rows) }
        else { visible = 4 }
        let height: CGFloat
        switch density {
        case .full: height = rowsTop + CGFloat(visible) * rowPitch + 4
        case .compact: height = TimelineLanes.compact
        case .mini: height = TimelineLanes.mini
        }
        return TimelineLanes(rulerH: rulerH, stripTop: stripTop, stripH: stripH, subsTop: subsTop, sfxTop: sfxTop,
                             rowsTop: rowsTop, showRows: showRows, visibleRows: visible, height: height)
    }
}

/// One piece on the timeline, in SOURCE seconds.
struct TimelineClip: Equatable {
    var id: String
    var start: Double
    var end: Double
    var label: String = ""
    /// A blur switched off.
    var off = false
    /// A blur placed by hand.
    var manual = false
    /// Who says a subtitle (0: nobody).
    var speaker = 0
    /// A sound effect's volume.
    var gain = 1.0
}

/// Everything an edit puts on the timeline.
struct TimelineContent: Equatable {
    /// The blurs in rows that never overlap; a person seen in several stretches has a row of its own.
    var rows: [[TimelineClip]] = []
    var cues: [TimelineClip] = []
    /// The bleeped stretches of the sound.
    var bleeps: [TimeSpan] = []
    var sounds: [TimelineClip] = []
    var cuts: [TimeSpan] = []

    /// The bundled sounds' lengths, read once (the timeline is drawn many times a second while playing). Main thread.
    private static var lengths: [String: Double] = [:]

    static func length(of sound: String) -> Double {
        if let d = lengths[sound] { return d }
        let d = SoundLibrary.duration(sound)
        // An imported sound can be removed and another take its name: asked every time.
        if d > 0 && !sound.hasPrefix(SoundLibrary.userPrefix) { lengths[sound] = d }
        return d
    }

    static func make(edit: EditModel, soundLength: (String) -> Double = { TimelineContent.length(of: $0) }) -> TimelineContent {
        var c = TimelineContent()
        if edit.faces.blurActive, let a = edit.faces.analysis, !a.tracks.isEmpty, !a.times.isEmpty {
            c.rows = packRows(FacesReid.peopleOf(a.tracks).map { p in
                p.tracks.map { t -> (TimelineClip, Int, Int) in
                    let n = a.times.count
                    let first = a.times[min(max(0, t.first), n - 1)]
                    // The bar ends where the track's last frame ends: at the next frame's time.
                    let end = t.last + 1 < n ? a.times[max(0, t.last + 1)] : a.times[n - 1] + 1 / max(1, a.fps)
                    return (TimelineClip(id: String(t.id), start: first, end: end, label: "#\(BlurNumber.of(t.id))",
                                         off: t.off, manual: t.manual), t.first, t.last)
                }
            })
        }
        if let s = edit.subs {
            c.cues = s.cues.map { q in
                TimelineClip(id: String(q.id), start: q.start, end: q.end, label: q.text, speaker: q.speaker ?? 0)
            }
            for k in s.bleeped where k >= 0 && k < s.words.count {
                let sp = Subs.bleepSpan(s.words[k])
                c.bleeps.append(TimeSpan(start: sp.start, end: max(sp.end, sp.start + 0.05)))
            }
        }
        c.sounds = edit.soundValue.sfx.map { x in
            TimelineClip(id: String(x.id), start: x.at, end: x.at + max(0.25, soundLength(x.sound)), label: x.sound, gain: x.gain)
        }
        c.cuts = edit.cutRanges
        return c
    }

    /// Greedy packing of the people (each a list of blurs with their first and last frame) into rows (Android `packRows`).
    static func packRows(_ people: [[(TimelineClip, Int, Int)]]) -> [[TimelineClip]] {
        var rows: [[TimelineClip]] = []
        // The last frame of a shared row; a person's own row is never joined.
        var ends: [Int] = []
        for p in people where !p.isEmpty {
            if p.count > 1 {
                rows.append(p.map { $0.0 })
                ends.append(Int.max)
                continue
            }
            let (clip, first, last) = p[0]
            if let r = ends.firstIndex(where: { $0 < first - 2 }) {
                rows[r].append(clip)
                ends[r] = last
            } else {
                rows.append([clip])
                ends.append(last)
            }
        }
        return rows
    }
}

/// One square of the filmstrip: where it is and which thumbnail it shows.
struct TimelineTile: Equatable {
    var x: CGFloat
    var index: Int
}

enum TimelineMath {
    /// The most thumbnails kept (small squares: a few MB).
    static let maxThumbs = 240

    /// A thumbnail every half second, wider apart on a long video so that there are at most `maxThumbs`.
    static func thumbPlan(duration: Double) -> (step: Double, count: Int) {
        let step = max(0.5, duration / Double(maxThumbs - 1))
        let count = max(1, min(maxThumbs, Int((max(0, duration) / step).rounded(.up)) + 1))
        return (step, count)
    }

    /// A coarse pass first so the whole strip fills quickly, then the rest.
    static func loadOrder(count: Int) -> [Int] {
        return Array(stride(from: 0, to: count, by: 4)) + (0..<count).filter { $0 % 4 != 0 }
    }

    /// The filmstrip's squares in view. `originX` is where source time 0 is; each square shows the source frame at
    /// its middle, so a cut stretch keeps its own frames.
    static func tiles(width: CGFloat, originX: CGFloat, pxPerSec: CGFloat, cell: CGFloat, duration: Double,
                      step: Double, count: Int) -> [TimelineTile] {
        guard cell > 0, pxPerSec > 0, step > 0, count > 0, duration > 0 else { return [] }
        let end = min(width, originX + CGFloat(duration) * pxPerSec)
        var k = max(0, Int((-originX / cell).rounded(.down)))
        var out: [TimelineTile] = []
        while originX + CGFloat(k) * cell < end {
            let left = originX + CGFloat(k) * cell
            let t = min(max(0, Double((left + cell / 2 - originX) / pxPerSec)), duration)
            out.append(TimelineTile(x: left, index: min(count - 1, Int(t / step))))
            k += 1
        }
        return out
    }

    /// The ruler's step: at least 64 points between two labels.
    static func rulerStep(pxPerSec: CGFloat) -> Double {
        return [0.5, 1, 2, 5, 10, 30, 60].first { CGFloat($0) * pxPerSec >= 64 } ?? 120
    }

    /// "0:12", or "0:12.5" between whole seconds.
    static func rulerLabel(_ sec: Double) -> String {
        let whole = Int(sec.rounded(.down))
        let half = sec - Double(whole) > 0.01
        return String(format: half ? "%d:%02d.5" : "%d:%02d", whole / 60, whole % 60)
    }

    /// The output time to show for source time `t`: a cut moment shows the seam (the next kept frame).
    static func keptOutput(_ map: TimeMap, source t: Double) -> Double {
        if let out = map.outputTime(forSource: t) { return out }
        var before = 0.0
        for r in map.kept {
            if r.start > t { return before }
            before += r.length
        }
        return before
    }
}

/// The phone's tool sheet snaps (docs/parity.md, the editor sheet): peek (the handle row and the groups only), half and full.
enum EditorSheetSnap { case peek, half, full }

/// The sheet's sizes (A/ui/EditorSheet.kt `SheetSpec`, `sheetLayout`). `height` is the whole editor's (the top bar
/// too), `extra` what the status line, the alert strip, the selected piece's bar and the gaps take.
struct EditorSheetSpec {
    static let handleRow: CGFloat = 44
    static let groupsRow: CGFloat = 60
    static let peek: CGFloat = 104          // handle row + groups row
    static let top: CGFloat = 56
    static let transport: CGFloat = 48
    static let margin: CGFloat = 6
    static let gap: CGFloat = 6
    /// Under this height there is no half snap.
    static let shortH: CGFloat = 600

    let height: CGFloat
    let extra: CGFloat
    /// The full timeline's height for what it holds.
    let tlFull: CGFloat

    /// The video's minimum: max(140, 0.2 H).
    var videoMin: CGFloat { return max(140, 0.2 * height) }
    var fixed: CGFloat { return EditorSheetSpec.top + EditorSheetSpec.transport + extra }
    /// The video's minimum as laid out: the groups row and the alerts come before it.
    var stageMin: CGFloat { return min(videoMin, max(0, height - fixed - EditorSheetSpec.peek)) }
    private var room: CGFloat { return max(0, height - fixed - stageMin) }
    private var wantFull: CGFloat { return room - TimelineLanes.mini - EditorSheetSpec.margin }

    var full: CGFloat {
        return wantFull >= EditorSheetSpec.peek ? wantFull.rounded() : min(EditorSheetSpec.peek, room)
    }
    /// The mini timeline gives way last.
    var miniHeight: CGFloat {
        if wantFull >= EditorSheetSpec.peek { return TimelineLanes.mini }
        return max(0, min(TimelineLanes.mini, room - full - EditorSheetSpec.margin))
    }
    var peekHeight: CGFloat { return min(EditorSheetSpec.peek, full) }
    /// clamp(0.42 H, 260, 380), capped so the video keeps its minimum with the compact timeline; nil where there is none.
    var half: CGFloat? {
        if height < EditorSheetSpec.shortH { return nil }
        let h = min(min(380, max(260, 0.42 * height)), room - TimelineLanes.compact).rounded()
        return (h > peekHeight + 24 && h < full - 24) ? h : nil
    }
    var hasHalf: Bool { return half != nil }

    var snaps: [EditorSheetSnap] { return hasHalf ? [.peek, .half, .full] : [.peek, .full] }

    func points(_ s: EditorSheetSnap) -> CGFloat {
        switch s {
        case .peek: return peekHeight
        case .half: return half ?? full
        case .full: return full
        }
    }

    /// The snap whose height is nearest to `h`.
    func nearest(to h: CGFloat) -> EditorSheetSnap {
        return snaps.min { abs(points($0) - h) < abs(points($1) - h) } ?? .peek
    }

    func timelineHeight(_ d: TimelineDensity) -> CGFloat {
        switch d {
        case .full: return tlFull
        case .compact: return TimelineLanes.compact
        case .mini: return miniHeight
        }
    }

    /// Peek the full timeline, half the compact one, full the mini one; with the video left under its minimum the
    /// timeline gives way to the next one down.
    func density(sheetHeight: CGFloat, snap: EditorSheetSnap) -> TimelineDensity {
        let order: [TimelineDensity]
        switch snap {
        case .peek: order = [.full, .compact, .mini]
        case .half: order = [.compact, .mini]
        case .full: order = [.mini]
        }
        return order.first { height - fixed - sheetHeight - timelineHeight($0) >= stageMin } ?? .mini
    }

    /// The density and the timeline's height for a sheet of `sheetHeight` (between two snaps the height glides).
    func timeline(sheetHeight h: CGFloat) -> (density: TimelineDensity, height: CGFloat) {
        let list = snaps
        let near = nearest(to: h)
        let d = density(sheetHeight: points(near), snap: near)
        for i in 1..<list.count {
            let lo = points(list[i - 1]), hi = points(list[i])
            if h <= hi || i == list.count - 1 {
                let a = timelineHeight(density(sheetHeight: lo, snap: list[i - 1]))
                let b = timelineHeight(density(sheetHeight: hi, snap: list[i]))
                let f = hi - lo < 0.001 ? 1 : min(1, max(0, (h - lo) / (hi - lo)))
                return (d, a + (b - a) * f)
            }
        }
        return (d, timelineHeight(d))
    }
}
