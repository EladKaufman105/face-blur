// Faces' hooks into the editor: its alerts, its export blocker and its timeline lane.
import Foundation

struct FacesFeature: FeatureHooks {
    private static func findAgain() -> AlertAction {
        AlertAction(id: "faces-find", title: L.s("זהה פנים מחדש")) { model in
            model.open(.faces)
            model.faces.startDetection()
        }
    }

    private static func noFaceBlur() -> AlertAction {
        AlertAction(id: "faces-none", title: L.s("בלי טשטוש פנים")) { model in
            model.faces.dropFaceBlur()
        }
    }

    /// Blur was turned on and the faces are not found: the faces are NOT blurred, so nothing is exported.
    func exportBlockers(_ edit: EditModel) -> [EditorAlert] {
        guard edit.faces.faceBlurPending else { return [] }
        return [EditorAlert(id: "faces-pending", severity: .blocking,
                            message: L.s("הזיהוי לא הסתיים: הפנים לא מטושטשות"),
                            actions: [FacesFeature.findAgain(), FacesFeature.noFaceBlur()])]
    }

    func alerts(model: EditorModel) -> [EditorAlert] {
        let f = model.edit.faces
        if f.faceBlurPending {
            // While the detection runs the status strip says so; the alert is for a stopped or failed one.
            if model.faces.isRunning { return [] }
            let text = model.faces.issue != nil
                ? L.s("הפנים לא מטושטשות: זיהוי הפנים נכשל")
                : L.s("הזיהוי לא הסתיים: הפנים לא מטושטשות")
            return [EditorAlert(id: "faces-pending", severity: .blocking, message: text,
                                actions: [FacesFeature.findAgain(), FacesFeature.noFaceBlur()])]
        }
        if f.blurActive && f.enabledCount == 0 {
            if f.tracks.isEmpty {
                return [EditorAlert(id: "faces-noblur", severity: .blocking,
                                    message: L.s("לא נמצאו פנים. אם יש פנים בסרטון, הוסף טשטוש ידנית."),
                                    actions: [AlertAction(id: "faces-add", title: L.s("הוסף טשטוש")) { model in
                                        model.open(.faces)
                                        model.faces.addMode = true
                                    }])]
            }
            return [EditorAlert(id: "faces-noblur", severity: .blocking,
                                message: L.s("אין טשטוש פעיל: הפנים בסרטון לא יטושטשו."),
                                actions: [AlertAction(id: "faces-all-on", title: L.s("הפעל הכל")) { model in
                                    model.setAllOff(false)
                                }])]
        }
        return []
    }

    func lanes(model: EditorModel) -> [TimelineLane] {
        guard let a = model.edit.faces.analysis, model.edit.faces.blurActive, !a.tracks.isEmpty else { return [] }
        return [FacesLane(analysis: a, selectedID: model.selectedTrackID)]
    }
}

/// One row per blur, a bar over its frames.
struct FacesLane: TimelineLane {
    let analysis: Analysis
    let selectedID: Int?

    var id: String { EditorModel.facesLane }
    var group: EditorGroup { .faces }
    var rows: Int { max(1, analysis.tracks.count) }

    private func time(ofFrame i: Int) -> Double {
        let times = analysis.times
        guard !times.isEmpty else { return 0 }
        return times[min(max(0, i), times.count - 1)]
    }

    func items() -> [LaneItem] {
        var list: [LaneItem] = []
        for (row, t) in analysis.tracks.enumerated() {
            // The bar ends where the track's last frame ends: at the next frame's time.
            let end = t.last + 1 < analysis.times.count ? time(ofFrame: t.last + 1) : time(ofFrame: t.last)
            let style: LaneItem.Style = t.off ? .dimmed : (t.manual ? .dashed : .normal)
            list.append(LaneItem(id: String(t.id), row: row, start: time(ofFrame: t.first), end: end,
                                 style: style, selected: t.id == selectedID))
        }
        return list
    }

    func tap(item: LaneItem?, time: Double, model: EditorModel) {
        guard let item = item, let id = Int(item.id), let t = analysis.tracks.first(where: { $0.id == id }) else { return }
        model.selectTrack(id)
        let f = Analysis.frameAt(analysis.times, time)
        model.player.pause()
        model.seek(frame: min(max(f, t.first), t.last))
    }
}
