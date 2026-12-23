// Sound's hooks into the editor: its alerts, its export blockers (PRIVACY: a voice change or a bleep whose processed
// sound is not made yet, or failed, stops the export) and its timeline lane (the sound effects).
import Foundation

struct SoundFeature: FeatureHooks {
    private static func retryAction(_ title: String) -> AlertAction {
        AlertAction(id: "sound-retry", title: title) { model in
            model.sound.retry()
        }
    }

    /// The reasons the AUDIO of an export cannot be made now. Pure in the edit (it reads the render state of the open
    /// editor). Used by the video export (with the other features') and alone by the sound-only export.
    static func audioBlockers(_ edit: EditModel) -> [EditorAlert] {
        let plan = AudioPlan.make(edit: edit, timeMap: TimeMap.identity(sourceDuration: 0))
        guard let job = plan.job else { return [] }
        let notMade = EditorAlert(id: "sound-pending", severity: .blocking,
                                  message: L.s("הקול עוד לא עבר עיבוד, ולכן לא ניתן לייצא."),
                                  actions: [retryAction(L.s("עבד את הקול"))])
        guard let url = SoundCache.activeSource else { return [notMade] }
        let key = SoundCache.key(job, sourceURL: url)
        if SoundCache.readyFile(key) != nil { return [] }
        switch SoundRenderer.shared.state(key) {
        case .some(.busy):
            return [EditorAlert(id: "sound-pending", severity: .blocking, message: L.s("מעבד את הקול…"))]
        case .some(.failed):
            return [EditorAlert(id: "sound-pending", severity: .blocking,
                                message: L.s("עיבוד הקול נכשל, ולכן לא ניתן לייצא."),
                                actions: [retryAction(L.s("נסה שוב"))])]
        default:
            return [notMade]
        }
    }

    func exportBlockers(_ edit: EditModel) -> [EditorAlert] {
        SoundFeature.audioBlockers(edit)
    }

    func alerts(model: EditorModel) -> [EditorAlert] {
        let replacing = model.sound.replacing
        var out: [EditorAlert] = []
        if !SoundLibrary.unavailable(model.edit.soundValue.sfx).isEmpty {
            out.append(EditorAlert(id: "sound-sfx-unavailable", severity: .notice,
                                   message: L.s("יש אפקט קולי שלא זמין בגרסה הזו, ולכן הוא לא יישמע.")))
        }
        switch model.sound.status {
        case .failed:
            out.append(EditorAlert(id: "sound-failed", severity: replacing ? .blocking : .notice,
                                   message: L.s("עיבוד הקול נכשל, ולכן לא ניתן לייצא."),
                                   actions: [SoundFeature.retryAction(L.s("נסה שוב"))]))
        case .notMade:
            out.append(EditorAlert(id: "sound-not-made", severity: replacing ? .blocking : .notice,
                                   message: L.s("הקול עוד לא עבר עיבוד, ולכן לא ניתן לייצא."),
                                   actions: [SoundFeature.retryAction(L.s("עבד את הקול"))]))
        default:
            break
        }
        return out
    }

    func lanes(model: EditorModel) -> [TimelineLane] {
        let clips = model.edit.soundValue.sfx
        if clips.isEmpty { return [] }
        let selected: Int? = {
            guard let s = model.selection, s.lane == SoundSession.laneID else { return nil }
            return Int(s.id)
        }()
        return [SoundLane(clips: clips, selectedID: selected)]
    }
}

/// The sound effects, one bar each (from its start for as long as it plays); bars that overlap go on rows below.
struct SoundLane: TimelineLane {
    let clips: [SoundSfxClip]
    let selectedID: Int?

    var id: String { SoundSession.laneID }
    var group: EditorGroup { .sound }
    var supportsDrag: Bool { true }

    private static let maxRows = 3

    private var placed: [(clip: SoundSfxClip, row: Int, end: Double)] {
        var rowEnds: [Double] = []
        var out: [(clip: SoundSfxClip, row: Int, end: Double)] = []
        for c in clips.sorted(by: { $0.at < $1.at }) {
            let end = c.at + max(0.25, SoundLibrary.duration(c.sound))
            var row = rowEnds.firstIndex(where: { $0 <= c.at }) ?? rowEnds.count
            if row >= SoundLane.maxRows { row = SoundLane.maxRows - 1 }
            if row < rowEnds.count { rowEnds[row] = max(rowEnds[row], end) } else { rowEnds.append(end) }
            out.append((c, row, end))
        }
        return out
    }

    var rows: Int { max(1, (placed.map { $0.row }.max() ?? 0) + 1) }

    func items() -> [LaneItem] {
        placed.map { p in
            LaneItem(id: String(p.clip.id), row: p.row, start: p.clip.at, end: p.end, selected: p.clip.id == selectedID)
        }
    }

    func tap(item: LaneItem?, time: Double, model: EditorModel) {
        guard let item = item, let id = Int(item.id), let clip = clips.first(where: { $0.id == id }) else {
            if model.selection?.lane == SoundSession.laneID { model.selection = nil }
            return
        }
        model.sound.select(id)
        model.player.pause()
        model.seek(source: clip.at)
    }

    func drag(item: LaneItem, edge: LaneDragEdge, time: Double, phase: LaneDragPhase, model: EditorModel) {
        guard let id = Int(item.id) else { return }
        switch phase {
        case .began:
            guard let clip = model.edit.soundValue.sfx.first(where: { $0.id == id }) else { return }
            model.sound.dragOffset = time - clip.at
            model.sound.select(id)
            model.beginGesture(L.s("אפקטים קוליים"))
        case .changed:
            let at = min(max(0, time - model.sound.dragOffset), max(0, model.sourceDuration))
            model.mutateLive { e in
                var s = e.soundValue
                s.updateClip(id) { $0.at = at }
                e.soundValue = s
            }
        case .ended:
            model.endGesture()
        }
    }
}
