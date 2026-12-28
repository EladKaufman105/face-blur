// Faces' hooks into the editor: its alerts, its export blocker and its timeline lane.
import Foundation

struct FacesCaveat: Identifiable, Equatable {
    var id: String
    var text: String
}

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

    /// The words of the detection notices: the fast and selfie caveats (web DetectionNotice `words`), in the export sheet and
    /// the done screen. The alert strip says each in one short line (`alerts`).
    static func fastText() -> String {
        L.s("זיהוי מהיר מפספס פחות פנים מבעבר, אבל עלול לטשטש גם כמה דברים שאינם פנים. בקהל כדאי לבדוק את התוצאה בעורך לפני ששומרים או משתפים.")
    }

    static func selfieText() -> String {
        L.s("מצב סלפי מהיר מאוד, אבל מיועד לאדם אחד קרוב למצלמה. פנים קטנות או רחוקות ברקע עלולות לא להיטשטש. צפו בתוצאה לפני שמשתפים.")
    }

    /// What this detection may have missed, as lines (the export sheet's footer, and the alert strip's in short). Empty when
    /// blur is off or the run was a normal one with every face on.
    static func caveats(_ f: FacesEdit) -> [FacesCaveat] {
        guard f.blurActive, let a = f.analysis else { return [] }
        var out: [FacesCaveat] = []
        if a.ranFast { out.append(FacesCaveat(id: "faces-fast", text: fastText())) }
        if a.ranSelfie { out.append(FacesCaveat(id: "faces-selfie", text: selfieText())) }
        let (blurred, people) = blurredPeople(a.tracks)
        if blurred > 0 && blurred < people {
            out.append(FacesCaveat(id: "faces-partial", text: L.s("לבדיקה: %d מתוך %d פנים מטושטשות", blurred, people)))
        }
        return out
    }

    /// The people whose every stretch is blurred, and all the people (Android `peopleBlurred` / `people`).
    static func blurredPeople(_ tracks: [Track]) -> (blurred: Int, people: Int) {
        let list = FacesReid.peopleOf(tracks)
        return (list.filter { p in p.tracks.allSatisfy { !$0.off } }.count, list.count)
    }

    private static func check() -> AlertAction {
        AlertAction(id: "faces-check", title: L.s("בדוק")) { model in
            model.open(.faces)
        }
    }

    /// Blur was turned on and the faces are not found: the faces are NOT blurred, so nothing is exported.
    func exportBlockers(_ edit: EditModel) -> [EditorAlert] {
        if edit.faces.faceBlurPending {
            return [EditorAlert(id: "faces-pending", severity: .blocking,
                                message: L.s("הזיהוי לא הסתיים: הפנים לא מטושטשות"),
                                actions: [FacesFeature.findAgain(), FacesFeature.noFaceBlur()])]
        }
        return FacesFeature.shortBlurAlerts(edit.faces)
    }

    /// A hand-placed blur that is still one frame long (its following did not finish or did not land, or a split or trim
    /// left that much): the face may show in other frames, so nothing is exported until it is followed, made longer or
    /// deleted. One alert for the first such blur. `following`: a follow (or a search) is going, so a follow cannot start.
    static func shortBlurAlerts(_ f: FacesEdit, following: Bool = false) -> [EditorAlert] {
        guard let id = FacesShortBlur.ids(f).first else { return [] }
        let follow = AlertAction(id: "faces-short-follow", title: L.s("עקוב")) { model in
            model.open(.faces)
            guard let t = model.tracks.first(where: { $0.id == id }) else { return }
            model.selectTrack(id)
            model.player.pause()
            if !model.faces.follow(trackID: id, direction: 0, frame: t.first) {
                model.notice = L.s("לא הצלחתי לעקוב מכאן. אפשר להזיז את הטשטוש ולקבוע התחלה וסוף ידנית.")
            }
        }
        let delete = AlertAction(id: "faces-short-delete", title: L.s("מחק")) { model in
            model.open(.faces)
            model.selectTrack(id)
            model.deleteSelectedTrack()
        }
        // No way past the block from here but following the face or deleting the blur: a one-frame blur leaves the face
        // open in every other frame. (Extending it by hand, "End here" in the panel, is the person's own choice there.)
        var actions = following ? [] : [follow]
        actions.append(delete)
        return [EditorAlert(id: "faces-short", severity: .blocking,
                            message: L.s("טשטוש ידני נמצא בפריים אחד בלבד, אז הפנים לא מטושטשות בשאר הסרטון."), actions: actions)]
    }

    /// Work running for THIS project that changes the blurs: a re-run is looking for more faces, a hand-placed blur is
    /// still being followed (it is one frame long until then: the face would show in every other frame), a template is
    /// being applied. The export waits for each (as the web's Export button does).
    func exportBlockers(_ edit: EditModel, projectID: UUID?) -> [EditorAlert] {
        var out: [EditorAlert] = []
        let busy = ProjectBusy.reasons(projectID)
        if busy.contains(.rerun) || busy.contains(.follow) || busy.contains(.template) {
            let id = busy.contains(.follow) ? "faces-following" : (busy.contains(.template) ? "faces-template" : "faces-rerunning")
            out.append(EditorAlert(id: id, severity: .blocking, message: L.s("הייצוא יתאפשר בסיום"), actions: []))
        }
        // While the blur is being followed the "following" line says so; the one-frame alert would only repeat it.
        let rest = exportBlockers(edit).filter { !(busy.contains(.follow) && $0.id == "faces-short") }
        return out + rest
    }

    func alerts(model: EditorModel) -> [EditorAlert] {
        var out = blurAlerts(model: model)
        out += FacesFeature.reminders(model.edit.faces)
        return out
    }

    /// The reminders of the alert strip: after a fast or selfie detection one short line, closed with its X and kept closed
    /// until a new detection (the export sheet still says it); and a face left unblurred, with the way to it.
    static func reminders(_ f: FacesEdit) -> [EditorAlert] {
        var out: [EditorAlert] = []
        for c in caveats(f) {
            if c.id == "faces-partial" {
                out.append(EditorAlert(id: c.id, severity: .notice, message: c.text, actions: [check()]))
                continue
            }
            if f.notices.lighterNoteClosed { continue }
            let line = c.id == "faces-fast" ? L.s("זיהוי מהיר: בקהל כדאי לבדוק") : L.s("סלפי: פנים רחוקות עלולות לא להיטשטש")
            out.append(EditorAlert(id: c.id, severity: .notice, message: line,
                                   close: AlertAction(id: "faces-note-close", title: L.s("סגור")) { model in
                                       model.faces.closeLighterNote()
                                   }))
        }
        return out
    }

    private func blurAlerts(model: EditorModel) -> [EditorAlert] {
        let f = model.edit.faces
        if !f.faceBlurPending && !f.tracks.isEmpty {
            let short = FacesFeature.shortBlurAlerts(f, following: model.faces.isFollowing || model.faces.isRunning)
            // Not while that blur is being followed: the status strip says so, and it is long again when that ends.
            if let id = FacesShortBlur.ids(f).first, !short.isEmpty, !model.faces.isFollowingTrack(id) { return short }
        }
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
                                    actions: FacesFeature.noFacesActions(f))]
            }
            return [EditorAlert(id: "faces-noblur", severity: .blocking,
                                message: L.s("אין טשטוש פעיל: הפנים בסרטון לא יטושטשו."),
                                actions: [AlertAction(id: "faces-all-on", title: L.s("הפעל הכל")) { model in
                                    model.setAllOff(false)
                                }])]
        }
        return []
    }

    /// "Mark by hand" and, unless it ran already, "Try extended detection".
    private static func noFacesActions(_ f: FacesEdit) -> [AlertAction] {
        var list = [AlertAction(id: "faces-add", title: L.s("סמן טשטוש ידנית")) { model in
            model.open(.faces)
            model.faces.addMode = true
        }]
        if f.analysis?.detectMode != .extended {
            list.append(AlertAction(id: "faces-extended", title: L.s("נסה עם זיהוי מורחב")) { model in
                model.open(.faces)
                let sens = model.edit.faces.analysis?.sensitivityPercent ?? 0
                model.faces.rerun(choice: FacesDetectChoice(mode: .extended, sensitivity: sens), mode: .add)
            })
        }
        return list
    }

    func lanes(model: EditorModel) -> [TimelineLane] {
        guard let a = model.edit.faces.analysis, model.edit.faces.blurActive, !a.tracks.isEmpty else { return [] }
        return [FacesLane(analysis: a, selectedID: model.selectedTrackID)]
    }
}

/// One row per person (a person seen in several stretches has one row with a bar for each), a bar over its frames.
struct FacesLane: TimelineLane {
    let analysis: Analysis
    let selectedID: Int?
    private let people: [FacesPerson]

    init(analysis: Analysis, selectedID: Int?) {
        self.analysis = analysis
        self.selectedID = selectedID
        self.people = FacesReid.peopleOf(analysis.tracks)
    }

    var id: String { EditorModel.facesLane }
    var group: EditorGroup { .faces }
    var rows: Int { max(1, people.count) }

    private func time(ofFrame i: Int) -> Double {
        let times = analysis.times
        guard !times.isEmpty else { return 0 }
        return times[min(max(0, i), times.count - 1)]
    }

    func items() -> [LaneItem] {
        var list: [LaneItem] = []
        for (row, p) in people.enumerated() {
            for t in p.tracks {
                // The bar ends where the track's last frame ends: at the next frame's time.
                let end = t.last + 1 < analysis.times.count ? time(ofFrame: t.last + 1) : time(ofFrame: t.last)
                let style: LaneItem.Style = t.off ? .dimmed : (t.manual ? .dashed : .normal)
                list.append(LaneItem(id: String(t.id), row: row, start: time(ofFrame: t.first), end: end,
                                     style: style, selected: t.id == selectedID))
            }
        }
        return list
    }

    func tap(item: LaneItem?, time: Double, model: EditorModel) {
        guard let item = item, let id = Int(item.id), let t = analysis.tracks.first(where: { $0.id == id }) else { return }
        model.selectTrack(id)
        model.player.pause()
        // The playhead stays where it is inside the blur; outside it, it goes to the blur's start (Android `focus`).
        let now = model.currentFrame
        if now < t.first || now > t.last { model.seek(frame: t.first) }
    }

    var supportsDrag: Bool { true }

    /// An edge of the selected blur dragged: it starts (or ends) at the finger's frame, one undo step. `analysis` is
    /// the lane's as the drag began, so a piece trimmed and pulled back out keeps its boxes.
    func drag(item: LaneItem, edge: LaneDragEdge, time: Double, phase: LaneDragPhase, model: EditorModel) {
        guard edge != .move, let id = Int(item.id), let original = analysis.tracks.first(where: { $0.id == id }),
              !model.faces.isFollowingTrack(id) else { return }
        switch phase {
        case .began:
            model.beginGesture(edge == .start ? L.s("התחלה כאן") : L.s("סוף כאן"))
        case .changed:
            let f = Analysis.frameAt(analysis.times, time)
            var t = edge == .start ? TrackEdits.setStart(original, f) : TrackEdits.setEnd(original, f)
            // Back where it was: not a change (and no undo step).
            if t.first == original.first && t.count == original.count { t = original } else { t.edited = true }
            let next = t
            model.mutateLive { e in
                var list = e.faces.tracks
                guard let i = list.firstIndex(where: { $0.id == id }), list[i] != next else { return }
                list[i] = next
                e.faces.setTracks(list)
            }
        case .ended:
            model.endGesture()
        }
    }
}
