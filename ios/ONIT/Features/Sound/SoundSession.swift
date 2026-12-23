// The Sound group's live state: the processed sound's status (making it, ready, failed), its task in the status
// strip, the sound-effects library's state and the actions of the panel and the lane. Owned by the EditorModel
// (`model.sound`); it keeps the player's media in step with the processed file.
import SwiftUI
import Combine

extension SoundEdit {
    mutating func updateClip(_ id: Int, _ change: (inout SoundSfxClip) -> Void) {
        guard let i = sfx.firstIndex(where: { $0.id == id }) else { return }
        change(&sfx[i])
        sfx.sort { $0.at < $1.at }
    }
}

final class SoundSession: ObservableObject {
    enum Status: Equatable {
        /// Nothing is on: the original sound goes through.
        case idle
        /// The processed file is there and playing.
        case ready
        case processing(Double)
        case failed
        /// Neither made nor being made (cancelled).
        case notMade
    }

    @Published private(set) var status: Status = .idle
    /// The gain "Loudness for social media" applied (dB), once measured.
    @Published private(set) var loudGainDb: Double?
    /// The sound-effects library's open group: an index into `SoundLibrary.groups`, or `groups.count` for "Mine".
    @Published var category = 0
    @Published private(set) var mine: [String] = []
    @Published private(set) var importing = false
    @Published var importNote: String?

    /// The plan hides the original voice or words (not published: it changes with the status).
    private(set) var replacing = false

    /// Where a dragged effect was grabbed, relative to its start (source seconds).
    var dragOffset = 0.0

    static let laneID = "sound"

    private weak var model: EditorModel?
    private var bag = Set<AnyCancellable>()
    private var lastPlan: AudioPlan?
    private var currentKey: String?
    /// The key whose file the player has loaded.
    private var loadedKey: String?
    private var taskID = "sound-render"

    // MARK: lifetime

    func attach(_ m: EditorModel) {
        model = m
        taskID = "sound-render-\(m.projectID.uuidString)"
        SoundCache.activeSource = m.videoURL
        mine = SoundLibrary.userSounds()
        NotificationCenter.default.publisher(for: SoundRenderer.changed)
            .receive(on: DispatchQueue.main)
            .sink { [weak self] _ in self?.evaluate(fromRender: true) }
            .store(in: &bag)
        // The views that read this state (the alert strip) observe the editor model.
        objectWillChange
            .sink { [weak m] _ in m?.objectWillChange.send() }
            .store(in: &bag)
        evaluate(fromRender: false)
        // The editor's first media may have fallen back to the plain source when the audio plan could not be made:
        // for a plan that hides the voice, build it again here (the processed sound, no sound meanwhile, or a notice).
        if lastPlan?.replacesOriginal == true { m.reloadMedia() }
    }

    /// Called by the EditorModel before it reloads the media for a new plan: a failure remembered for the plan's sound must
    /// not stick (undo / redo back to a render that failed), so the stale notice does not come back with the reload.
    func prepareForEdit() {
        guard let m = model else { return }
        let plan = AudioPlan.make(edit: m.edit, timeMap: m.timeMap)
        guard let job = plan.job else { return }
        SoundRenderer.shared.clearFailed(SoundCache.key(job, sourceURL: m.videoURL))
    }

    /// The edit changed (called by the EditorModel after every change).
    func editChanged() {
        evaluate(fromRender: false)
    }

    /// The editor is left: nothing keeps rendering for it.
    func shutdown() {
        SoundRenderer.shared.stopAll()
        SoundRenderer.shared.forgetMemory()
        SoundLibrary.stopPreview()
        model?.tasks.remove(taskID)
        if SoundCache.activeSource == model?.videoURL { SoundCache.activeSource = nil }
    }

    // MARK: the processed sound

    private func evaluate(fromRender: Bool) {
        guard let m = model else { return }
        let plan = AudioPlan.make(edit: m.edit, timeMap: m.timeMap)
        if !fromRender && plan == lastPlan { return }
        lastPlan = plan
        replacing = plan.replacesOriginal
        guard let job = plan.job else {
            currentKey = nil
            loadedKey = nil
            SoundRenderer.shared.supersede(except: nil)
            setStatus(.idle)
            if loudGainDb != nil { loudGainDb = nil }
            m.tasks.remove(taskID)
            return
        }
        let key = SoundCache.key(job, sourceURL: m.videoURL)
        if key != currentKey {
            currentKey = key
            SoundRenderer.shared.supersede(except: key)
        }
        // The edit changed (also: undo / redo back to a job that failed before, or the editor opened again): a failure
        // is remembered for the process, but it must not stick, so the job is asked for again.
        if !fromRender { SoundRenderer.shared.clearFailed(key) }
        if SoundCache.readyFile(key) != nil {
            m.tasks.remove(taskID)
            let gain = job.cleanup.loud ? SoundCache.meta(key)?.gainDb : nil
            if loudGainDb != gain { loudGainDb = gain }
            setStatus(.ready)
            loadedKey = key
            // The editor's media must hold THIS file: when it was built while the file was still being made (silent, or
            // the render finished between its prepare and now) the player needs the new media; the mute guard re-runs there.
            if m.soundKeyInMedia != key { m.reloadMedia() }
            return
        }
        loadedKey = nil
        if loudGainDb != nil { loudGainDb = nil }
        var state = SoundRenderer.shared.state(key)
        if state == nil {
            // Neither made nor being made (a job that was stopped for a newer edit, or never started): start it.
            SoundRenderer.shared.begin(job: job, sourceURL: m.videoURL, delay: 0)
            state = SoundRenderer.shared.state(key)
        }
        // The file the player's media was built from is gone (another render removed it): new media without it.
        if m.soundKeyInMedia == key { m.reloadMedia() }
        switch state ?? .cancelled {
        case .busy(let p):
            setStatus(.processing(p))
            m.tasks.set(ActiveTask(id: taskID, projectID: m.projectID, kind: .sound, title: L.s("מעבד את הקול…"),
                                   progress: p, cancel: { [weak self] in self?.cancelRender() }))
        case .failed:
            setStatus(.failed)
            m.tasks.remove(taskID)
        case .cancelled:
            setStatus(.notMade)
            m.tasks.remove(taskID)
        }
    }

    private func setStatus(_ s: Status) {
        if status != s { status = s }
    }

    private func cancelRender() {
        if let k = currentKey { SoundRenderer.shared.cancel(k) }
    }

    /// Makes the processed sound again (after a failure or a cancel).
    func retry() {
        guard let m = model else { return }
        let plan = AudioPlan.make(edit: m.edit, timeMap: m.timeMap)
        guard let job = plan.job else { return }
        SoundRenderer.shared.retry(job: job, sourceURL: m.videoURL)
        evaluate(fromRender: true)
    }

    /// The processed sound is being made (the panel says so).
    var isProcessing: Bool {
        if case .processing = status { return true }
        return false
    }

    // MARK: effects

    func add(_ sound: String) {
        guard let m = model else { return }
        let at = min(max(0, m.sourceTime), max(0, m.sourceDuration))
        var newID = 0
        m.mutate(L.s("אפקטים קוליים")) { e in
            var s = e.soundValue
            newID = s.nextClipID
            s.nextClipID += 1
            s.sfx.append(SoundSfxClip(id: newID, sound: sound, at: at, gain: 1))
            s.sfx.sort { $0.at < $1.at }
            e.soundValue = s
        }
        m.selection = EditorSelection(lane: SoundSession.laneID, id: String(newID))
    }

    func remove(_ id: Int) {
        guard let m = model else { return }
        m.mutate(L.s("מחק")) { e in
            var s = e.soundValue
            s.sfx.removeAll { $0.id == id }
            e.soundValue = s
        }
        if m.selection?.lane == SoundSession.laneID && m.selection?.id == String(id) { m.selection = nil }
    }

    /// Moves an effect to the playhead.
    func moveHere(_ id: Int) {
        guard let m = model else { return }
        let at = min(max(0, m.sourceTime), max(0, m.sourceDuration))
        m.mutate(L.s("העבר לכאן")) { e in
            var s = e.soundValue
            s.updateClip(id) { $0.at = at }
            e.soundValue = s
        }
    }

    func setGain(_ id: Int, _ gain: Double) {
        guard let m = model else { return }
        let g = min(2, max(0, gain))
        m.mutate(L.s("עוצמה")) { e in
            var s = e.soundValue
            s.updateClip(id) { $0.gain = g }
            e.soundValue = s
        }
    }

    func select(_ id: Int) {
        model?.selection = EditorSelection(lane: SoundSession.laneID, id: String(id))
    }

    func isSelected(_ id: Int) -> Bool {
        guard let s = model?.selection else { return false }
        return s.lane == SoundSession.laneID && s.id == String(id)
    }

    // MARK: imported sounds

    func importSound(from url: URL) {
        importing = true
        importNote = nil
        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            var failed = false
            do {
                _ = try SoundLibrary.importSound(from: url)
            } catch {
                failed = true
            }
            DispatchQueue.main.async {
                guard let self = self else { return }
                self.importing = false
                self.mine = SoundLibrary.userSounds()
                if failed {
                    self.importNote = L.s("לא הצלחתי לקרוא את הקובץ")
                } else {
                    self.category = SoundLibrary.groups.count
                }
            }
        }
    }

    func deleteImported(_ id: String) {
        SoundLibrary.deleteUser(id)
        mine = SoundLibrary.userSounds()
        // An effect that used it is skipped by the render; the plan changes with the file, so refresh.
        evaluate(fromRender: true)
    }
}
