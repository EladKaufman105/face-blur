// What the user can do to the blurs, as EditorModel operations. Each is ONE undo step through `mutate` (a drag or a
// slider: the begin/live/end trio). The data is `edit.faces.analysis.tracks`.
import Foundation
import CoreGraphics

extension EditorModel {
    static let facesLane = "faces"

    var tracks: [Track] { edit.faces.tracks }

    var selectedTrackID: Int? {
        guard let s = selection, s.lane == EditorModel.facesLane else { return nil }
        return Int(s.id)
    }

    var selectedTrack: Track? {
        guard let id = selectedTrackID else { return nil }
        return tracks.first(where: { $0.id == id })
    }

    func selectTrack(_ id: Int?) {
        if let id = id {
            selection = EditorSelection(lane: EditorModel.facesLane, id: String(id))
            faces.addMode = false
        } else if selectedTrackID != nil {
            selection = nil
        }
    }

    private func trackIndex(_ id: Int) -> Int? {
        tracks.firstIndex(where: { $0.id == id })
    }

    /// One undoable change of the list of tracks.
    private func editTracks(_ label: String, _ change: @escaping (inout [Track]) -> Void) {
        mutate(label) { e in
            var list = e.faces.tracks
            change(&list)
            e.faces.setTracks(list)
        }
    }

    func toggleOff(_ id: Int) {
        guard let i = trackIndex(id) else { return }
        editTracks(L.s("מטושטש")) { list in
            list[i].off.toggle()
            list[i].edited = true
        }
    }

    /// Every blur on, or every blur off.
    func setAllOff(_ off: Bool) {
        editTracks(off ? L.s("אף אחד") : L.s("הכל")) { list in
            for i in list.indices where list[i].off != off {
                list[i].off = off
                list[i].edited = true
            }
        }
    }

    func startHere() {
        guard let id = selectedTrackID, let i = trackIndex(id), !faces.isFollowingTrack(id) else { return }
        let f = currentFrame
        editTracks(L.s("התחלה כאן")) { list in
            var t = TrackEdits.setStart(list[i], f)
            t.edited = true
            list[i] = t
        }
    }

    func endHere() {
        guard let id = selectedTrackID, let i = trackIndex(id), !faces.isFollowingTrack(id) else { return }
        let f = currentFrame
        editTracks(L.s("סוף כאן")) { list in
            var t = TrackEdits.setEnd(list[i], f)
            t.edited = true
            list[i] = t
        }
    }

    /// Returns false when the playhead is not inside the blur.
    @discardableResult
    func splitHere() -> Bool {
        guard let id = selectedTrackID, let i = trackIndex(id), !faces.isFollowingTrack(id) else { return false }
        let f = currentFrame
        let t = tracks[i]
        let newId = TrackEdits.nextId(tracks)
        guard let parts = TrackEdits.split(t, at: f, newId: newId) else { return false }
        editTracks(L.s("פצל כאן")) { list in
            var a = parts.0
            var b = parts.1
            a.edited = true
            b.edited = true
            list[i] = a
            list.insert(b, at: i + 1)
        }
        return true
    }

    func deleteSelectedTrack() {
        guard let id = selectedTrackID, let i = trackIndex(id) else { return }
        // Deleting the blur that is being followed ends that follow (its result would have nothing to land on).
        if faces.isFollowingTrack(id) { faces.cancelFollow() }
        editTracks(L.s("מחק")) { list in list.remove(at: i) }
        selection = nil
    }

    /// The blur's size relative to the face, inside a slider gesture.
    func setScaleLive(_ id: Int, _ v: Float) {
        guard !faces.isFollowingTrack(id) else { return }
        mutateLive { e in
            var list = e.faces.tracks
            guard let i = list.firstIndex(where: { $0.id == id }) else { return }
            list[i].scale = min(TrackEdits.maxScale, max(TrackEdits.minScale, v))
            list[i].edited = true
            e.faces.setTracks(list)
        }
    }

    /// Puts a blur by hand at `x`, `y` (fractions of the frame) on the current frame, sized from a face found there if any,
    /// then follows it both ways in the background (web `addAt`; the add and the following are one undo step).
    func addManual(atFractionX x: CGFloat, y: CGFloat) {
        guard let analysis = edit.faces.analysis, !analysis.times.isEmpty, !faces.isFollowing else { return }
        // A detection is going: following could not start, and the blur would stay one frame long. Nothing is added.
        if faces.isRunning {
            notice = L.s("מחכה לסיום זיהוי הפנים…")
            faces.addMode = false
            return
        }
        let last = analysis.times.count - 1
        let f = min(currentFrame, last)
        var box: TrackEdits.Box?
        for t in analysis.tracks where !t.manual {
            for b in t.blurBoxes(at: f) where abs(Float(x) - b.cx) < b.w / 2 && abs(Float(y) - b.cy) < b.h / 2 { box = b }
        }
        if box == nil {
            let w: Float = 0.12
            let h = min(0.6, w * 1.25 * Float(uprightSize.width / uprightSize.height))
            box = (cx: Float(x), cy: Float(y) + 0.06 * h, w: w, h: h)
        }
        let id = TrackEdits.nextId(tracks)
        let made = TrackEdits.newTrack(id: id, frame: f, box: box!)
        editTracks(L.s("הוסף טשטוש")) { list in list.append(made) }
        selectTrack(id)
        faces.addMode = false
        player.pause()
        if !faces.follow(trackID: id, direction: 0, frame: f, isNew: true) {
            // Following did not start (whatever the reason): the blur stays, one frame long, which the export refuses
            // (FacesShortBlur) until it is followed or deleted; the notice says so.
            notice = L.s("לא הצלחתי לעקוב מכאן. אפשר להזיז את הטשטוש ולקבוע התחלה וסוף ידנית.")
        }
    }

    /// The selected blur followed from the playhead, back or ahead (one undo step).
    func followSelected(direction: Int) {
        guard let id = selectedTrackID else { return }
        player.pause()
        faces.follow(trackID: id, direction: direction)
    }

    // MARK: People (the same face in several blurs)

    /// The people, in order of their first frame.
    var people: [FacesPerson] { FacesReid.peopleOf(tracks) }

    /// A tap on a person: every stretch off if all are on, else every stretch on. One undo step.
    func togglePerson(_ key: Int) {
        guard let p = people.first(where: { $0.key == key }) else { return }
        let makeOff = FacesReid.allOn(p)
        let ids = Set(p.tracks.map { $0.id })
        editTracks(L.s("מטושטש")) { list in
            for i in list.indices where ids.contains(list[i].id) && list[i].off != makeOff {
                list[i].off = makeOff
                list[i].edited = true
            }
        }
    }

    /// Two people joined by hand. False when they are on screen together (two people). One undo step.
    @discardableResult
    func mergePeople(_ a: Int, _ b: Int) -> Bool {
        guard let r = FacesReid.mergePeople(tracks, a, b) else { return false }
        editTracks(L.s("מוזגו לאדם אחד. אפשר לבטל.")) { list in list = r }
        return true
    }

    /// The selected stretch taken out of its person (a wrong merge). False when it has no company.
    @discardableResult
    func separateSelected() -> Bool {
        guard let id = selectedTrackID, let r = FacesReid.splitOut(tracks, [id]) else { return false }
        editTracks(L.s("הקטע הופרד. אפשר לבטל.")) { list in list = r }
        return true
    }

    /// Every stretch of a person on its own.
    func separateAll(_ key: Int) {
        let r = FacesReid.unmerge(tracks, key)
        editTracks(L.s("הקטעים הופרדו. אפשר לבטל.")) { list in list = r }
    }

    func beginMove(_ id: Int) {
        guard let i = trackIndex(id), !faces.isFollowingTrack(id) else { return }
        faces.moveBase = tracks[i]
        beginGesture(L.s("טשטוש ידני"))
    }

    /// Moves the track being dragged by (dx, dy) fractions of the frame since the drag began.
    func move(_ id: Int, dx: Float, dy: Float) {
        guard let base = faces.moveBase, base.id == id else { return }
        mutateLive { e in
            var list = e.faces.tracks
            guard let i = list.firstIndex(where: { $0.id == id }) else { return }
            var t = TrackEdits.shift(base, dx: dx, dy: dy)
            t.edited = true
            list[i] = t
            e.faces.setTracks(list)
        }
    }

    func endMove() {
        faces.moveBase = nil
        endGesture()
    }

    /// The look's mode in one step (the sliders use GestureSlider).
    func setLook(_ l: Look) {
        mutate(L.s("מראה")) { $0.faces.look = l }
    }
}
