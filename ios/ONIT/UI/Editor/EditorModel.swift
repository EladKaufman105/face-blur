import SwiftUI
import AVFoundation
import UIKit

/// Everything the editor changes: the tracks (with undo and redo), the look, the selection and the player.
final class EditorModel: ObservableObject {
    let projectID: UUID
    let videoURL: URL
    let asset: AVURLAsset
    let times: [Double]
    let fps: Double
    /// Upright size in pixels.
    let size: CGSize
    let player: PlayerController
    let renderState: RenderState

    @Published private(set) var tracks: [Track]
    @Published var look: Look
    @Published var selectedID: Int?
    @Published var showOutlines = false {
        didSet { renderState.set(blurEnabled: !showOutlines); player.refreshFrame() }
    }
    @Published var addMode = false
    @Published private(set) var undoCount = 0
    @Published private(set) var redoCount = 0
    @Published private(set) var chipImages: [Int: UIImage] = [:]
    /// A short message under the player (e.g. why a split was not possible).
    @Published var notice: String?

    private var undoStack: [[Track]] = []
    private var redoStack: [[Track]] = []
    private weak var store: ProjectStore?
    private var moveBase: Track?
    private var thumbTask: Task<Void, Never>?

    init(project: Project, store: ProjectStore) {
        let analysis = project.analysis ?? Analysis(times: [0], width: max(1, project.width), height: max(1, project.height), fps: 30, tracks: [])
        projectID = project.id
        self.store = store
        videoURL = store.videoURL(project)
        asset = AVURLAsset(url: store.videoURL(project))
        times = analysis.times
        fps = analysis.fps > 0 ? analysis.fps : 30
        size = CGSize(width: max(1, analysis.width), height: max(1, analysis.height))
        tracks = analysis.tracks
        look = project.look
        renderState = RenderState(tracks: analysis.tracks, look: project.look, times: analysis.times, blurEnabled: true)
        let composition = VideoCompositionFactory.make(asset: asset, state: renderState)
        let fileDuration = project.duration
        let lastTime = analysis.times.last ?? 0
        let duration = max(fileDuration, lastTime + 1 / max(1, analysis.fps))
        player = PlayerController(asset: asset, composition: composition, duration: duration)
        loadMissingChips()
    }

    deinit {
        thumbTask?.cancel()
    }

    // MARK: Frames

    var lastFrame: Int { max(0, times.count - 1) }

    var currentFrame: Int {
        Analysis.frameAt(times, player.time)
    }

    func seek(toFrame f: Int) {
        let i = min(max(0, f), lastFrame)
        player.seek(times.isEmpty ? 0 : times[i])
    }

    func step(_ delta: Int) {
        player.pause()
        seek(toFrame: currentFrame + delta)
    }

    // MARK: Tracks

    var selected: Track? {
        guard let id = selectedID else { return nil }
        return tracks.first(where: { $0.id == id })
    }

    var enabledCount: Int { tracks.filter { !$0.off }.count }

    var canUndo: Bool { undoCount > 0 }
    var canRedo: Bool { redoCount > 0 }

    private func index(of id: Int) -> Int? {
        tracks.firstIndex(where: { $0.id == id })
    }

    private func pushUndo() {
        undoStack.append(tracks)
        if undoStack.count > 100 { undoStack.removeFirst() }
        redoStack.removeAll()
        undoCount = undoStack.count
        redoCount = 0
    }

    /// Makes the tracks the render handler, the project file and the paused frame see.
    private func tracksChanged() {
        renderState.set(tracks: tracks)
        let snapshot = tracks
        store?.update(projectID) { $0.analysis?.tracks = snapshot }
        player.refreshFrame()
        loadMissingChips()
    }

    /// One undoable change.
    private func edit(_ change: (inout [Track]) -> Void) {
        pushUndo()
        var copy = tracks
        change(&copy)
        tracks = copy
        tracksChanged()
    }

    func undo() {
        guard let prev = undoStack.popLast() else { return }
        redoStack.append(tracks)
        tracks = prev
        undoCount = undoStack.count
        redoCount = redoStack.count
        if let id = selectedID, index(of: id) == nil { selectedID = nil }
        tracksChanged()
    }

    func redo() {
        guard let next = redoStack.popLast() else { return }
        undoStack.append(tracks)
        tracks = next
        undoCount = undoStack.count
        redoCount = redoStack.count
        if let id = selectedID, index(of: id) == nil { selectedID = nil }
        tracksChanged()
    }

    func select(_ id: Int?) {
        selectedID = id
        if id != nil { addMode = false }
    }

    func toggleOff(_ id: Int) {
        guard let i = index(of: id) else { return }
        edit { list in
            list[i].off.toggle()
            list[i].edited = true
        }
    }

    func startHere() {
        guard let id = selectedID, let i = index(of: id) else { return }
        let f = currentFrame
        edit { list in
            var t = TrackEdits.setStart(list[i], f)
            t.edited = true
            list[i] = t
        }
    }

    func endHere() {
        guard let id = selectedID, let i = index(of: id) else { return }
        let f = currentFrame
        edit { list in
            var t = TrackEdits.setEnd(list[i], f)
            t.edited = true
            list[i] = t
        }
    }

    /// Returns false when the playhead is not inside the blur.
    @discardableResult
    func splitHere() -> Bool {
        guard let id = selectedID, let i = index(of: id) else { return false }
        let f = currentFrame
        let t = tracks[i]
        let newId = TrackEdits.nextId(tracks)
        guard let parts = TrackEdits.split(t, at: f, newId: newId) else { return false }
        edit { list in
            var a = parts.0
            var b = parts.1
            a.edited = true
            b.edited = true
            list[i] = a
            list.insert(b, at: i + 1)
        }
        return true
    }

    func deleteSelected() {
        guard let id = selectedID, let i = index(of: id) else { return }
        edit { list in list.remove(at: i) }
        selectedID = nil
    }

    // Scale slider: one undo step per drag.
    private var scaleBase: [Track]?

    func scaleEditing(_ editing: Bool) {
        if editing {
            scaleBase = tracks
        } else {
            if let base = scaleBase, base != tracks {
                undoStack.append(base)
                if undoStack.count > 100 { undoStack.removeFirst() }
                redoStack.removeAll()
                undoCount = undoStack.count
                redoCount = 0
            }
            scaleBase = nil
        }
    }

    func setScale(_ v: Float) {
        guard let id = selectedID, let i = index(of: id) else { return }
        var copy = tracks
        copy[i].scale = min(TrackEdits.maxScale, max(TrackEdits.minScale, v))
        copy[i].edited = true
        tracks = copy
        tracksChanged()
    }

    // MARK: Manual blurs

    /// Puts a blur by hand at `point` (fractions of the frame) on the current frame, for two seconds.
    func addManual(atFractionX x: CGFloat, y: CGFloat) {
        let f = currentFrame
        let w: Float = 0.12
        let h = w * Float(size.width / size.height)
        let cx = min(max(Float(x), w / 2), 1 - w / 2)
        let cy = min(max(Float(y), h / 2), 1 - h / 2)
        let id = TrackEdits.nextId(tracks)
        var t = TrackEdits.newTrack(id: id, frame: f, box: (cx: cx, cy: cy, w: w, h: h))
        let endTime = (times.isEmpty ? 0 : times[min(f, lastFrame)]) + 2
        let endFrame = min(lastFrame, Analysis.frameAt(times, endTime))
        if endFrame > f { t = TrackEdits.setEnd(t, endFrame) }
        edit { list in list.append(t) }
        selectedID = id
        addMode = false
    }

    func beginMove(_ id: Int) {
        guard let i = index(of: id) else { return }
        moveBase = tracks[i]
        pushUndo()
    }

    /// Moves the track being dragged by (dx, dy) fractions of the frame since the drag began.
    func move(_ id: Int, dx: Float, dy: Float) {
        guard let base = moveBase, base.id == id, let i = index(of: id) else { return }
        var copy = tracks
        var t = TrackEdits.shift(base, dx: dx, dy: dy)
        t.edited = true
        copy[i] = t
        tracks = copy
        renderState.set(tracks: copy)
        player.refreshFrame()
    }

    func endMove() {
        moveBase = nil
        tracksChanged()
    }

    // MARK: Look

    func setLook(_ l: Look) {
        look = l
        renderState.set(look: l)
        store?.update(projectID) { $0.look = l }
        player.refreshFrame()
    }

    // MARK: Face thumbnails

    func loadMissingChips() {
        let missing = tracks.filter { chipImages[$0.id] == nil }
        if missing.isEmpty { return }
        let asset = self.asset
        let times = self.times
        thumbTask?.cancel()
        thumbTask = Task { [weak self] in
            for t in missing {
                if Task.isCancelled { return }
                let img = await EditorModel.faceThumb(asset: asset, times: times, track: t)
                if let img = img {
                    await MainActor.run {
                        self?.chipImages[t.id] = img
                    }
                }
            }
        }
    }

    private static func faceThumb(asset: AVURLAsset, times: [Double], track: Track) async -> UIImage? {
        guard !times.isEmpty, track.count > 0 else { return nil }
        let frame = min(max(track.best, track.first), track.last)
        let at = times[min(max(0, frame), times.count - 1)]
        let gen = AVAssetImageGenerator(asset: asset)
        gen.appliesPreferredTrackTransform = true
        gen.requestedTimeToleranceBefore = CMTime(seconds: 0.05, preferredTimescale: 600)
        gen.requestedTimeToleranceAfter = CMTime(seconds: 0.05, preferredTimescale: 600)
        gen.maximumSize = CGSize(width: 1280, height: 1280)
        do {
            let result = try await gen.image(at: CMTime(seconds: at, preferredTimescale: 600))
            let cg = result.image
            let W = CGFloat(cg.width), H = CGFloat(cg.height)
            let b = track.boxNear(frame)
            let side = max(CGFloat(b.w) * W, CGFloat(b.h) * H) * 1.5
            let s = min(max(8, side), min(W, H))
            var x = CGFloat(b.cx) * W - s / 2
            var y = CGFloat(b.cy) * H - s / 2
            x = min(max(0, x), W - s)
            y = min(max(0, y), H - s)
            guard let cropped = cg.cropping(to: CGRect(x: x, y: y, width: s, height: s)) else { return nil }
            return UIImage(cgImage: cropped)
        } catch {
            return nil
        }
    }
}
