// The editor's shared state: ONE object every panel, lane and overlay receives.
//
//  - `edit`: the project's whole EditModel. Change it ONLY through `mutate` (one undo step) or the gesture trio
//    `beginGesture` / `mutateLive` / `endGesture` (one undo step for a drag). Every change reaches the render
//    chain (RenderState), the player, the project file (saved about half a second later) and the views.
//  - the player (OUTPUT time), the time map, the current frame, the selection, the open group and tab.
//  - the background tasks (TaskCenter) and the faces session (detection, face thumbnails, add mode).
import SwiftUI
import AVFoundation
import UIKit
import Combine

/// What is selected on the stage or the timeline: the lane that owns it and its id (a face's track id).
struct EditorSelection: Equatable {
    var lane: String
    var id: String
}

final class EditorModel: ObservableObject {
    let projectID: UUID
    let videoURL: URL
    let asset: AVURLAsset
    /// The source video's length, seconds (the file's, or the analysis' if longer).
    let sourceDuration: Double
    /// The source's upright size in pixels.
    let uprightSize: CGSize
    let tasks: TaskCenter
    let player: PlayerController
    let renderState: RenderState
    let faces: FacesSession
    let sound: SoundSession

    @Published private(set) var edit: EditModel
    @Published private(set) var timeMap: TimeMap
    @Published var group: EditorGroup = .faces
    @Published private(set) var tabs: [EditorGroup: EditorTab] = [:]
    @Published var selection: EditorSelection?
    /// Counts `open`: the editor brings the panel into view (an iPad's closed side panel, a folded sheet).
    @Published private(set) var panelRequest = 0
    /// The editor's "blur view": false shows the blur, true shows outlines over the unblurred picture.
    @Published var showOutlines = false {
        didSet {
            renderState.set(outlinesOnly: showOutlines)
            player.refreshFrame()
        }
    }
    /// The full-screen preview is open (FullPreview.swift): it shows what is exported, never the outlines view.
    @Published var fullPreview = false {
        didSet { if fullPreview { showOutlines = false } }
    }
    /// A short message under the video (why something was not possible).
    @Published var notice: String?
    /// What a detection that ran again brought, with Undo while nothing else is edited after it (`step`).
    @Published var undoNotice: EditorUndoNotice?
    @Published private(set) var undoCount = 0
    @Published private(set) var redoCount = 0
    /// The video's frame rate when the analysis does not know the frames.
    @Published private(set) var fps: Double = 30

    private struct Step {
        var label: String
        var edit: EditModel
    }

    private var undoStack: [Step] = []
    private var redoStack: [Step] = []
    private var gestureStart: Step?
    private var audioPlan: AudioPlan
    /// The key of the processed sound the player's media was built from (nil: the media has none, e.g. it is still being made).
    /// The sound session reloads the media whenever the ready file's key differs from it.
    private(set) var soundKeyInMedia: String?
    /// The size of the picture the player's media was built for (Picture: the frame format changes it, which needs new media).
    private var mediaSize: CGSize = .zero
    private weak var store: ProjectStore?
    private var bag = Set<AnyCancellable>()
    private(set) var projectName: String
    /// Told the look when the editor is left (the app remembers it for the next project).
    var onLookChosen: ((Look) -> Void)?

    init(project: Project, store: ProjectStore, tasks: TaskCenter) {
        projectID = project.id
        self.store = store
        self.tasks = tasks
        projectName = project.name
        let url = store.videoURL(project)
        let source = AVURLAsset(url: url)
        videoURL = url
        asset = source
        let e = project.edit
        edit = e
        var duration = max(0.04, project.duration)
        if let a = e.faces.analysis, let last = a.times.last, a.fps > 0 {
            duration = max(duration, last + 1 / a.fps)
        }
        sourceDuration = duration
        let analysisSize = e.faces.analysis.map { CGSize(width: $0.width, height: $0.height) }
        let projectSize = CGSize(width: max(1, project.width), height: max(1, project.height))
        let upright: CGSize
        if let s = analysisSize, s.width > 0, s.height > 0 { upright = s } else { upright = projectSize }
        uprightSize = upright
        let map = TimeMap.make(edit: e, sourceDuration: duration)
        timeMap = map
        audioPlan = AudioPlan.make(edit: e, timeMap: map)
        // The processed sound that is ready BEFORE the first media is built (a file that appears meanwhile is not in it).
        var initialSoundKey: String?
        if let j = AudioPlan.make(edit: e, timeMap: map).job {
            let k = SoundCache.key(j, sourceURL: url)
            if SoundCache.readyFile(k) != nil { initialSoundKey = k }
        }
        // The preview reads the stabilizer of THIS project (the key SteadyEngine writes under); the faces' overlay maps
        // through the same resources, so a hand-placed blur lands on the face the picture shows.
        let state = RenderState(edit: e, resources: RenderResources.preview(project: project.id))
        renderState = state
        faces = FacesSession()
        sound = SoundSession()
        // The first media is built here, synchronously, so the very first frame already goes through the chain.
        // A plan that cannot be honoured (see AudioPlan) falls back to the plain source for DISPLAY only; the
        // export builds its own and fails closed.
        let media: PreparedMedia
        if let m = try? RenderPipeline.prepare(source: source, edit: e, sourceDuration: duration, state: state, upright: upright) {
            media = m
            // Only media that was built holds the file: a fallback below does not, and is built again.
            soundKeyInMedia = initialSoundKey
        } else if AudioPlan.make(edit: e, timeMap: map).replacesOriginal {
            // PRIVACY: the voice change / bleeps hide the original sound: never the source's own audio, even for display.
            media = RenderPipeline.prepareSilentOrEmpty(source: source, edit: e, sourceDuration: duration, state: state, upright: upright)
        } else {
            let plain = TimeMap.identity(sourceDuration: duration)
            media = PreparedMedia(asset: source,
                                  videoComposition: VideoCompositionFactory.make(asset: source, state: state, timeMap: plain),
                                  audioMix: nil, timeMap: plain)
        }
        player = PlayerController(media: media)
        faces.attach(self)
        sound.attach(self)
        applyMuteGuard()
        // The views that read the faces session's state (the alert strip) observe the editor model.
        faces.objectWillChange
            .sink { [weak self] _ in self?.objectWillChange.send() }
            .store(in: &bag)
        mediaSize = RenderPipeline.outputSize(edit: e, upright: upright)
        loadFrameRate()
    }

    deinit {
        faces.shutdown()
    }

    // MARK: Editing

    /// One undoable change: `label` names the step (the undo button's accessibility text).
    func mutate(_ label: String, _ change: (inout EditModel) -> Void) {
        pushUndo(Step(label: label, edit: edit))
        var copy = edit
        change(&copy)
        edit = copy
        editChanged(save: true)
    }

    /// A change that is saved but is no undo step and keeps the redo steps (labels nothing shows as a change).
    func mutateQuiet(_ change: (inout EditModel) -> Void) {
        var copy = edit
        change(&copy)
        edit = copy
        editChanged(save: true)
    }

    /// Starts a drag-like edit (a slider, moving a blur): the step is recorded once, here. Follow with
    /// `mutateLive` calls and `endGesture`.
    func beginGesture(_ label: String) {
        gestureStart = Step(label: label, edit: edit)
    }

    /// A change inside a gesture: not a step of its own, not saved until `endGesture`.
    func mutateLive(_ change: (inout EditModel) -> Void) {
        var copy = edit
        change(&copy)
        edit = copy
        editChanged(save: false)
    }

    /// Ends the gesture: it becomes ONE undo step if anything changed, and the project is saved.
    func endGesture() {
        guard let start = gestureStart else { return }
        gestureStart = nil
        if start.edit != edit { pushUndo(start) }
        editChanged(save: true)
    }

    /// Applies a change to the current edit AND to every undo and redo snapshot, as no step of its own. For the
    /// result of a background job that every snapshot must carry (the detection's analysis), so that undo can never
    /// bring back a state without it.
    func mutateEverywhere(_ change: (inout EditModel) -> Void) {
        var copy = edit
        change(&copy)
        edit = copy
        for i in undoStack.indices { change(&undoStack[i].edit) }
        for i in redoStack.indices { change(&redoStack[i].edit) }
        // A drag in progress will become an undo step: its "before" carries the result too.
        if gestureStart != nil { change(&gestureStart!.edit) }
        editChanged(save: true)
    }

    private func pushUndo(_ step: Step) {
        undoStack.append(step)
        if undoStack.count > 100 { undoStack.removeFirst() }
        redoStack.removeAll()
        undoCount = undoStack.count
        redoCount = 0
    }

    /// A drag-like edit is going on (`beginGesture` ... `endGesture`).
    var inGesture: Bool { gestureStart != nil }

    var canUndo: Bool { undoCount > 0 }
    var canRedo: Bool { redoCount > 0 }
    var undoLabel: String? { undoStack.last?.label }
    var redoLabel: String? { redoStack.last?.label }

    func undo() {
        guard let prev = undoStack.popLast() else { return }
        redoStack.append(Step(label: prev.label, edit: edit))
        edit = prev.edit
        undoCount = undoStack.count
        redoCount = redoStack.count
        settle()
    }

    func redo() {
        guard let next = redoStack.popLast() else { return }
        undoStack.append(Step(label: next.label, edit: edit))
        edit = next.edit
        undoCount = undoStack.count
        redoCount = redoStack.count
        settle()
    }

    private func settle() {
        faces.editReplaced()
        editChanged(save: true)
    }

    /// Tells the render chain, the player and the project file about a new `edit`.
    private func editChanged(save: Bool) {
        renderState.set(edit: edit)
        let newMap = TimeMap.make(edit: edit, sourceDuration: sourceDuration)
        let newAudio = AudioPlan.make(edit: edit, timeMap: newMap)
        let newSize = RenderPipeline.outputSize(edit: edit, upright: uprightSize)
        if newMap != timeMap || newAudio != audioPlan || newSize != mediaSize {
            timeMap = newMap
            audioPlan = newAudio
            // A failure remembered for this sound must not stay when the edit asks for it again (undo / redo).
            sound.prepareForEdit()
            reloadMedia()
        } else {
            player.refreshFrame()
        }
        if save {
            let snapshot = edit
            store?.update(projectID) { $0.edit = snapshot }
        }
        faces.editChanged()
        sound.editChanged()
    }

    /// New cuts or a new audio plan: the player gets new media (the playhead stays).
    func reloadMedia() {
        // The ready file is read BEFORE the media is built: a file that appears meanwhile is not in it (the sound session
        // then sees a different key and reloads).
        var heldKey: String?
        if let j = audioPlan.job {
            let k = SoundCache.key(j, sourceURL: videoURL)
            if SoundCache.readyFile(k) != nil { heldKey = k }
        }
        do {
            let media = try RenderPipeline.prepare(source: asset, edit: edit, sourceDuration: sourceDuration,
                                                   state: renderState, upright: uprightSize)
            soundKeyInMedia = heldKey
            mediaSize = RenderPipeline.outputSize(edit: edit, upright: uprightSize)
            player.load(media)
            applyMuteGuard()
        } catch {
            // The processed audio could not be made: never play the original instead. A plan that hides the voice gets
            // the picture with NO audio (the old media may still carry the original sound), kept muted.
            player.pause()
            soundKeyInMedia = nil
            if audioPlan.replacesOriginal {
                let silent = RenderPipeline.prepareSilentOrEmpty(source: asset, edit: edit, sourceDuration: sourceDuration,
                                                                 state: renderState, upright: uprightSize)
                mediaSize = RenderPipeline.outputSize(edit: edit, upright: uprightSize)
                player.load(silent)
            }
            applyMuteGuard()
            notice = L.s("משהו השתבש")
        }
    }

    /// Second guard of the audio privacy rule: while the plan hides the original sound and the processed one is not
    /// ready, the player is muted whatever media it holds.
    private func applyMuteGuard() {
        player.player.isMuted = audioPlan.replacesOriginal && !audioPlan.processedReady(sourceURL: videoURL)
    }

    // MARK: Time

    /// The source time of the playhead.
    var sourceTime: Double { timeMap.sourceTime(forOutput: player.time) }

    /// The SOURCE frame index at the playhead.
    var currentFrame: Int {
        if let a = edit.faces.analysis { return a.frame(at: sourceTime) }
        return Int((sourceTime * fps).rounded(.down))
    }

    var lastFrame: Int {
        if let a = edit.faces.analysis { return max(0, a.times.count - 1) }
        return max(0, Int((sourceDuration * fps).rounded(.down)) - 1)
    }

    func seek(output t: Double) {
        player.seek(t)
    }

    /// Seeks to a SOURCE time; a cut moment goes to the nearest kept one.
    func seek(source t: Double) {
        if let out = timeMap.outputTime(forSource: t) {
            player.seek(out)
        }
    }

    /// Seeks to a SOURCE frame.
    func seek(frame f: Int) {
        let i = min(max(0, f), lastFrame)
        if let a = edit.faces.analysis, !a.times.isEmpty {
            seek(source: a.times[min(i, a.times.count - 1)])
        } else {
            seek(source: Double(i) / max(1, fps))
        }
    }

    /// One frame back or forward.
    func step(_ delta: Int) {
        player.pause()
        var f = currentFrame + delta
        // Over a cut: the player has no frames there.
        while delta != 0 && f >= 0 && f <= lastFrame && !isKept(frame: f) { f += delta }
        if f >= 0 && f <= lastFrame { seek(frame: f) }
    }

    private func isKept(frame f: Int) -> Bool {
        if timeMap.isIdentity { return true }
        let t: Double
        if let a = edit.faces.analysis, !a.times.isEmpty { t = a.times[min(max(0, f), a.times.count - 1)] }
        else { t = Double(f) / max(1, fps) }
        return timeMap.kept.contains { t >= $0.start - 1e-6 && t < $0.end - 1e-4 }
    }

    private func loadFrameRate() {
        let a = asset
        Task { [weak self] in
            guard let tracks = try? await a.loadTracks(withMediaType: .video), let t = tracks.first,
                  let rate = try? await t.load(.nominalFrameRate), rate > 1 else { return }
            await MainActor.run { self?.fps = Double(rate) }
        }
    }

    // MARK: Groups, tabs

    /// Shows a tool's panel. The selection ends: its properties would be in the panel's place.
    func open(_ g: EditorGroup) {
        selection = nil
        group = g
        panelRequest &+= 1
    }

    func tab(for g: EditorGroup) -> EditorTab {
        tabs[g] ?? g.firstTab
    }

    func setTab(_ t: EditorTab, for g: EditorGroup) {
        tabs[g] = t
    }

    // MARK: Alerts, export

    /// The alert strip's lines: every feature's, privacy first.
    var alerts: [EditorAlert] {
        let list = Features.alerts(model: self)
        return list.filter { $0.severity == .blocking } + list.filter { $0.severity != .blocking }
    }

    var exportBlockers: [EditorAlert] {
        Features.exportBlockers(edit, projectID: projectID)
    }

    func exportPlan(prefs: ExportPrefs) -> ExportPlan {
        ExportPlan.make(sourceURL: videoURL, name: projectName, edit: edit, prefs: prefs,
                        uprightSize: uprightSize, sourceDuration: sourceDuration, projectID: projectID)
    }

    // MARK: Saving, leaving

    /// Writes the project file now.
    func saveNow() {
        store?.saveNow(projectID)
    }

    /// The editor is being left: the player stops, tasks that must not outlive it are cancelled, and everything is saved.
    func close() {
        // Text still being typed is written before the project is saved.
        PendingTextEdits.shared.flush()
        player.pause()
        faces.cancelDetection()
        faces.cancelGrouping()
        faces.editorClosed()
        sound.shutdown()
        onLookChosen?(edit.faces.look)
        store?.flushPendingSaves()
    }
}

struct EditorUndoNotice: Equatable {
    let id = UUID()
    var text: String
    var step: Int
}
