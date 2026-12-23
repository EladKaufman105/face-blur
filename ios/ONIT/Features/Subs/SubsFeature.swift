// Subtitles' hooks into the editor: the bridges other features read (bleeps, spoken words), the privacy blocker and
// alert (a bleeped word that may show in a subtitle), and the timeline lane (the lines, their edges, the bleep marks).
import Foundation

/// The closures of `FeatureBridge` that Subtitles owns. Installed once, the first time any subtitle data exists in the
/// app (a project that has subtitles is decoded, a subtitle edit is made, or `Features.all` is built): the audio chain
/// asks `bleepSpans` before anything of Subtitles has run, so the install must not wait for the panel.
enum SubsBridge {
    private static let once: Bool = {
        FeatureBridge.bleepSpans = { edit in
            guard let s = edit.subs else { return [] }
            return Subs.paddedBleepSpans(s)
        }
        FeatureBridge.bleepTone = { edit in edit.subs?.bleepTone ?? true }
        FeatureBridge.spokenWords = { edit in
            guard let s = edit.subs else { return [] }
            return s.words.map { w in
                let (a, b) = Subs.wordSpan(w)
                return SpokenWord(text: w.text, start: a, end: b)
            }
        }
        return true
    }()

    static func install() { _ = once }
}

struct SubsFeature: FeatureHooks {
    init() { SubsBridge.install() }

    /// A line whose text may still show a bleeped word: the export waits (hard, stricter than the web's confirm box).
    private static func warned(_ edit: EditModel) -> [SubsCue] {
        guard let s = edit.subs, s.style.maskBleeped, !s.bleeped.isEmpty else { return [] }
        let d = SubsDerived.of(s, cutRanges: edit.cutRanges)
        return SubsOps.sorted(s).filter { d.warned.contains($0.id) }
    }

    private static func message(_ n: Int) -> String {
        n == 1
            ? L.s("בכתובית אחת מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותה: תקן את הטקסט, או צפצף את המילה שוב.")
            : L.s("ב-%d כתוביות מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותן: תקן את הטקסט, או צפצף את המילה שוב.", n)
    }

    private static func goToLine(_ cue: SubsCue) -> AlertAction {
        AlertAction(id: "subs-goto", title: L.s("עבור לכתובית")) { model in
            let session = SubsSessions.shared.session(for: model.projectID)
            session.touch(model)
            model.open(.subs)
            model.setTab(.list, for: .subs)
            session.openCueID = cue.id
            model.seek(source: cue.start + 0.01)
        }
    }

    func exportBlockers(_ edit: EditModel) -> [EditorAlert] {
        let list = SubsFeature.warned(edit)
        guard let first = list.first else { return [] }
        return [EditorAlert(id: "subs-mask-warn", severity: .blocking, message: SubsFeature.message(list.count),
                            actions: [SubsFeature.goToLine(first)])]
    }

    func alerts(model: EditorModel) -> [EditorAlert] {
        SubsSessions.shared.session(for: model.projectID).touch(model)
        return exportBlockers(model.edit)
    }

    func lanes(model: EditorModel) -> [TimelineLane] {
        guard let s = model.edit.subs, !s.cues.isEmpty || !s.bleeped.isEmpty else { return [] }
        let sel: Int? = model.selection?.lane == SubsLane.laneID ? Int(model.selection?.id ?? "") : nil
        return [SubsLane(edit: s, selectedID: sel, session: SubsSessions.shared.session(for: model.projectID))]
    }
}

/// Row 0: one bar per line. Row 1 (only with bleeps): one mark per bleeped word.
struct SubsLane: TimelineLane {
    static let laneID = "subs"
    let edit: SubsEdit
    let selectedID: Int?
    let session: SubsSession

    var id: String { SubsLane.laneID }
    var group: EditorGroup { .subs }
    var rows: Int { edit.bleeped.isEmpty ? 1 : 2 }
    var supportsDrag: Bool { true }

    func items() -> [LaneItem] {
        var out: [LaneItem] = edit.cues.map { c in
            LaneItem(id: String(c.id), row: 0, start: c.start, end: c.end, style: .normal, selected: c.id == selectedID)
        }
        for k in edit.bleeped where k >= 0 && k < edit.words.count {
            let sp = Subs.bleepSpan(edit.words[k])
            out.append(LaneItem(id: "b\(k)", row: 1, start: sp.start, end: max(sp.end, sp.start + 0.05), style: .dashed, selected: false))
        }
        return out
    }

    func tap(item: LaneItem?, time: Double, model: EditorModel) {
        guard let item = item else { return }
        session.touch(model)
        if item.id.hasPrefix("b") {
            model.player.pause()
            model.seek(source: item.start)
            return
        }
        guard let id = Int(item.id), let c = edit.cues.first(where: { $0.id == id }) else { return }
        model.selection = EditorSelection(lane: SubsLane.laneID, id: item.id)
        // The list shows this line when it is open; the bar under the timeline opens it.
        session.openCueID = id
        model.player.pause()
        if model.sourceTime < c.start || model.sourceTime >= c.end { model.seek(source: c.start + 0.01) }
    }

    func drag(item: LaneItem, edge: LaneDragEdge, time: Double, phase: LaneDragPhase, model: EditorModel) {
        guard let id = Int(item.id), edge != .move else { return }
        session.dragEdge(model, cue: id, start: edge == .start, to: time, phase: phase)
    }
}
