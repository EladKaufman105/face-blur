// The "check these faces" notice (Android edit/EditorController.kt `holeFrames`, `nextHole`, `closeCheck`, `closeOk`): where a
// face may have gone unblurred, what was gone to or closed, and the status line's thrown-away "protected". What was closed is
// `edit.faces.notices`: saved with the project, never an undo step, taken back by a new detection.
import Foundation

/// The notices that were closed. Written into every undo and redo step alike (`EditorModel.mutateEverywhere`), so undo never
/// changes them.
struct FacesNotices: Codable, Equatable {
    /// The "go over the faces" line of a lighter detection was closed.
    var checkDone = false
    /// The "protected" line was thrown away. It changes no state: only that one line is not shown.
    var okDone = false
    /// The suspected holes gone to, or closed: groups of their keys (`Holes.stillThere`).
    var seenHoles: [[Int]] = []
    /// The fast or selfie detection's own alert was closed (the export sheet still says it).
    var lighterNoteClosed = false

    init() {}

    enum CodingKeys: String, CodingKey {
        case checkDone, okDone, seenHoles, lighterNoteClosed
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        checkDone = try c.decodeIfPresent(Bool.self, forKey: .checkDone) ?? false
        okDone = try c.decodeIfPresent(Bool.self, forKey: .okDone) ?? false
        seenHoles = try c.decodeIfPresent([[Int]].self, forKey: .seenHoles) ?? []
        lighterNoteClosed = try c.decodeIfPresent(Bool.self, forKey: .lighterNoteClosed) ?? false
    }
}

enum FacesHoles {
    /// The suspected holes of the blurs that are on. Only hard cuts end a shot (a project made before `softCuts` was kept
    /// treats every cut as hard).
    static func of(_ a: Analysis, padding: Float) -> [Hole] {
        guard a.width > 0, a.height > 0 else { return [] }
        let soft = Set(a.softCuts ?? [])
        return Holes.find(a.tracks.filter { !$0.off }, cuts: a.cuts.filter { !soft.contains($0) }, fps: a.fps,
                          aspect: Double(a.height) / Double(a.width), padding: padding)
    }

    /// What is still to be said: the places not gone to, and every hole key in them (a notice about other places is another
    /// notice).
    static func open(_ holes: [Hole], seen: [[Int]], fps: Double) -> (places: [HolePlace], keys: [Int]) {
        let kept = Holes.stillThere(seen, holes)
        let known = Set(kept.flatMap { $0 })
        return (Holes.unseen(holes, seen: kept, fps: fps), holes.map { $0.key }.filter { !known.contains($0) })
    }

    /// The notice's close button. `shown`: the hole keys the notice on screen was about (empty: the lighter detection's
    /// line). A place that came since was never said, and stays open.
    static func closing(_ notices: FacesNotices, holes: [Hole], shown: [Int], fps: Double) -> FacesNotices {
        var n = notices
        if shown.isEmpty {
            n.checkDone = true
            return n
        }
        let unsaid = Set(open(holes, seen: notices.seenHoles, fps: fps).keys).subtracting(shown)
        n.seenHoles = holes.map { $0.key }.filter { !unsaid.contains($0) }.map { [$0] }
        return n
    }
}

/// The holes of the blurs as they were last worked out.
struct FacesHoleCache {
    var tracks: [Track]
    var cuts: [Int]
    var soft: [Int]?
    var padding: Float
    var holes: [Hole]
}

extension FacesSession {
    /// The suspected holes of the edit as it is now (worked out once per change of the blurs).
    func holes() -> [Hole] {
        guard let model = editor, let a = model.edit.faces.analysis else { return [] }
        let padding = model.edit.faces.look.padding
        if let c = holeCache, c.padding == padding, c.cuts == a.cuts, c.soft == a.softCuts, c.tracks == a.tracks { return c.holes }
        let found = FacesHoles.of(a, padding: padding)
        holeCache = FacesHoleCache(tracks: a.tracks, cuts: a.cuts, soft: a.softCuts, padding: padding, holes: found)
        return found
    }

    /// The places the status line still has to say, and their hole keys.
    func openHoles() -> (places: [HolePlace], keys: [Int]) {
        guard let model = editor, let a = model.edit.faces.analysis else { return ([], []) }
        return FacesHoles.open(holes(), seen: model.edit.faces.notices.seenHoles, fps: a.fps)
    }

    /// The notice's "check": to the next suspected hole not seen yet; after the last one the notice is done.
    func nextHole() {
        guard let model = editor, let to = Holes.nextPlace(openHoles().places, after: holeLast) else { return }
        model.player.pause()
        model.seek(frame: to.frame)
        holeLast = to.frame
        let seen = Holes.stillThere(model.edit.faces.notices.seenHoles, holes()) + [to.keys]
        setNotices { $0.seenHoles = seen }
    }

    /// The notice's close button (`FacesHoles.closing`).
    func closeCheck(shown: [Int]) {
        guard let model = editor, let a = model.edit.faces.analysis else { return }
        let next = FacesHoles.closing(model.edit.faces.notices, holes: holes(), shown: shown, fps: a.fps)
        setNotices { $0 = next }
    }

    /// The "protected" line was swiped away or closed: nothing but that line is hidden by it.
    func closeOk() {
        setNotices { $0.okDone = true }
    }

    /// The fast or selfie alert's X.
    func closeLighterNote() {
        setNotices { $0.lighterNoteClosed = true }
    }

    /// A hole that is gone is forgotten, with those gone to together with it. (Not in the middle of a drag.)
    func forgetGoneHoles() {
        guard let model = editor, !model.inGesture, model.edit.faces.analysis != nil else { return }
        let seen = model.edit.faces.notices.seenHoles
        if seen.isEmpty { return }
        let kept = Holes.stillThere(seen, holes())
        if kept.count != seen.count { setNotices { $0.seenHoles = kept } }
    }

    private func setNotices(_ change: @escaping (inout FacesNotices) -> Void) {
        editor?.mutateEverywhere { change(&$0.faces.notices) }
    }
}
