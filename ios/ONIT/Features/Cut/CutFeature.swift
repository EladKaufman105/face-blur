// Cut's hooks into the editor: the stabilizer's alerts and export blocker, and the cuts lane on the timeline.
// Installs the bridge the Subtitles feature calls (cut / bring back a word or a line).
//
// The cuts lane: the timeline shows OUTPUT time (what is left), so a cut has no stretch of its own; it is drawn as a mark at
// the seam where it was taken out (the lane's items are source stretches, and the timeline maps a fully cut one to the seam).
// A tap on a mark selects the cut and opens its bar (Edit > Cut: "Bring back", one undo step, and "Done"); passing over a seam
// while playing or scrubbing shows nothing.
import Foundation

struct CutFeature: FeatureHooks {
    static let laneID = "cuts"

    init() {
        CutOps.installBridge()
    }

    /// The id a cut has as a lane item and a selection.
    static func itemID(_ r: TimeSpan) -> String { String(Int((r.start * 1000).rounded())) }

    /// The selected cut (its bar is open), if it still exists.
    static func selectedCut(_ model: EditorModel) -> TimeSpan? {
        guard let s = model.selection, s.lane == laneID else { return nil }
        return model.edit.cutRanges.first { itemID($0) == s.id }
    }

    private static func steadyOff() -> AlertAction {
        AlertAction(id: "steady-off", title: L.s("בלי ייצוב")) { model in
            SteadyEngine.shared.cancel(model)
            model.mutate(L.s("ייצוב")) { e in
                var c = e.cut ?? CutEdit()
                c.steady = 0
                e.cut = c
            }
        }
    }

    /// "Everything is cut": nothing to export (the plan never falls back to the whole video).
    static func allCutAlert() -> EditorAlert {
        EditorAlert(id: "cut-all", severity: .blocking, message: L.s("אי אפשר לחתוך את כל הסרטון"),
                    actions: [AlertAction(id: "cut-restore-all", title: L.s("החזר הכל")) { model in
                        model.mutate(L.s("החזר הכל")) { CutOps.restoreAll(&$0) }
                    }])
    }

    func alerts(model: EditorModel) -> [EditorAlert] {
        if TimeMap.cutsEverything(edit: model.edit, sourceDuration: model.sourceDuration) { return [CutFeature.allCutAlert()] }
        guard model.edit.steadyLevel > 0 else { return [] }
        SteadyEngine.shared.request(model)
        if SteadyEngine.shared.phase(for: model.projectID) == .failed {
            return [EditorAlert(id: "steady-failed", severity: .notice,
                                message: L.s("מדידת תנועת המצלמה נכשלה, אז הייצוב לא פועל"),
                                actions: [AlertAction(id: "steady-retry", title: L.s("נסה שוב")) { m in SteadyEngine.shared.retry(m) },
                                          CutFeature.steadyOff()])]
        }
        return []
    }

    /// Stabilize on and not ready: the export would be a half-applied state (not a privacy matter, but never silent).
    func exportBlockers(_ edit: EditModel) -> [EditorAlert] {
        return steadyBlockers(edit, key: "")
    }

    /// The stabilizer's readiness of THIS project (never another's).
    func exportBlockers(_ edit: EditModel, projectID: UUID?) -> [EditorAlert] {
        guard let p = projectID else { return steadyBlockers(edit, key: "") }
        return steadyBlockers(edit, key: SteadyEngine.storeKey(p))
    }

    private func steadyBlockers(_ edit: EditModel, key: String) -> [EditorAlert] {
        let level = edit.steadyLevel
        if level <= 0 || SteadyStore.shared.isReady(key: key, level: level) { return [] }
        return [EditorAlert(id: "steady-pending", severity: .notice,
                            message: L.s("הייצוב עדיין לא מוכן. אפשר לייצא כשהמדידה תסתיים, או בלי ייצוב."),
                            actions: [CutFeature.steadyOff()])]
    }

    func lanes(model: EditorModel) -> [TimelineLane] {
        let ranges = model.edit.cutRanges
        if ranges.isEmpty { return [] }
        return [CutsLane(ranges: ranges, selectedID: CutFeature.selectedCut(model).map { CutFeature.itemID($0) })]
    }
}

/// One row; a mark at the seam of each cut.
struct CutsLane: TimelineLane {
    let ranges: [TimeSpan]
    let selectedID: String?

    var id: String { CutFeature.laneID }
    var group: EditorGroup { .edit }
    var rows: Int { 1 }

    func items() -> [LaneItem] {
        ranges.map { r in
            let id = CutFeature.itemID(r)
            return LaneItem(id: id, row: 0, start: r.start, end: r.end, style: .normal, selected: id == selectedID)
        }
    }

    func tap(item: LaneItem?, time: Double, model: EditorModel) {
        guard let item = item, let r = ranges.first(where: { CutFeature.itemID($0) == item.id }) else {
            if model.selection?.lane == CutFeature.laneID { model.selection = nil }
            return
        }
        model.player.pause()
        model.selection = EditorSelection(lane: CutFeature.laneID, id: item.id)
        // The seam: where the cut was taken out.
        if let span = model.timeMap.outputSpan(forSourceStart: r.start, end: r.end) {
            model.seek(output: span.start)
        }
        model.open(.edit)
        model.setTab(.cut, for: .edit)
    }
}
