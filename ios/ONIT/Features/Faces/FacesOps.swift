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
        guard let id = selectedTrackID, let i = trackIndex(id) else { return }
        let f = currentFrame
        editTracks(L.s("התחלה כאן")) { list in
            var t = TrackEdits.setStart(list[i], f)
            t.edited = true
            list[i] = t
        }
    }

    func endHere() {
        guard let id = selectedTrackID, let i = trackIndex(id) else { return }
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
        guard let id = selectedTrackID, let i = trackIndex(id) else { return false }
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
        editTracks(L.s("מחק")) { list in list.remove(at: i) }
        selection = nil
    }

    /// The blur's size relative to the face, inside a slider gesture.
    func setScaleLive(_ id: Int, _ v: Float) {
        mutateLive { e in
            var list = e.faces.tracks
            guard let i = list.firstIndex(where: { $0.id == id }) else { return }
            list[i].scale = min(TrackEdits.maxScale, max(TrackEdits.minScale, v))
            list[i].edited = true
            e.faces.setTracks(list)
        }
    }

    /// Puts a blur by hand at `x`, `y` (fractions of the frame) on the current frame, for two seconds.
    func addManual(atFractionX x: CGFloat, y: CGFloat) {
        guard let analysis = edit.faces.analysis, !analysis.times.isEmpty else { return }
        let times = analysis.times
        let last = times.count - 1
        let f = min(currentFrame, last)
        let w: Float = 0.12
        let h = w * Float(uprightSize.width / uprightSize.height)
        let cx = min(max(Float(x), w / 2), 1 - w / 2)
        let cy = min(max(Float(y), h / 2), 1 - h / 2)
        let id = TrackEdits.nextId(tracks)
        var t = TrackEdits.newTrack(id: id, frame: f, box: (cx: cx, cy: cy, w: w, h: h))
        let endFrame = min(last, Analysis.frameAt(times, times[f] + 2))
        if endFrame > f { t = TrackEdits.setEnd(t, endFrame) }
        let made = t
        editTracks(L.s("הוסף טשטוש")) { list in list.append(made) }
        selectTrack(id)
        faces.addMode = false
    }

    func beginMove(_ id: Int) {
        guard let i = trackIndex(id) else { return }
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
