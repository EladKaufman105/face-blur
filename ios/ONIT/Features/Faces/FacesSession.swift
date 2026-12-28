// The Faces feature's live state: the detection run (in the BACKGROUND, the editor stays usable), the face
// thumbnails, and "add a blur by hand" mode. Owned by EditorModel (`model.faces`).
//
// Privacy rules kept here:
//  - Turning blur on marks the project pending (`FacesEdit.faceBlurPending`: blur on, no analysis) and saves it
//    BEFORE the run starts. Whatever ends the run early (a failure, Cancel, leaving the editor, the app killed)
//    leaves the mark; only a finished analysis, or the user's explicit "No face blur", removes it. The export is
//    blocked while it is there (FacesFeature.exportBlockers).
//  - A finished analysis is never overwritten by a stale run: a result is adopted only into an edit that still
//    wants blur and has no analysis, and only from the run that is still current.
//  - A first search's faces are taken in BEFORE they are compared into people (blurred meanwhile, as the web draws
//    them); the people come after as labels only, and the export waits until the run ends.
//  - The detection is cancelled when the editor is left; a following goes on (`editorClosed`).
import SwiftUI
import AVFoundation
import UIKit

enum FacesIssue: Equatable {
    case cannotOpen
    case modelMissing
    case selfieMissing
    case readFailed
    case other(String)
}

/// How the last detection run that reached its end finished (a template judges it): the choice it ran with, and whether it
/// brought a result. A cancelled or replaced run leaves none.
struct FacesRunOutcome: Equatable {
    var choice: FacesDetectChoice
    var ok: Bool
}

/// The grouping's run as the session calls it (`FacesReidRunner.group`; a test puts its own).
typealias FacesGrouper = (_ url: URL, _ tracks: [Track], _ plan: [ReidPick], _ times: [Double], _ width: Int, _ height: Int,
                          _ progress: @escaping (Double) -> Void, _ isStopped: @escaping () -> Bool) async -> [[Int]]?

final class FacesSession: ObservableObject {
    @Published private(set) var isRunning = false
    /// 0...1 over the whole detection.
    @Published private(set) var progress: Double = 0
    /// How the running detection is doing (the statistics panel), and since when.
    @Published private(set) var stats: FacesStats?
    private(set) var detectStarted: Date?
    private var statsHistory = FacesStatsHistory()
    @Published private(set) var issue: FacesIssue?
    /// A first search brought its faces and no frame with them was composed yet: the preview keeps its "not blurred
    /// yet" label (FacesPreviewNotice), as the web keeps it until such a frame is drawn.
    @Published private(set) var awaitingBlurredFrame = false
    /// "Add blur" is on: the next tap on the video puts a blur there.
    @Published var addMode = false
    @Published private(set) var chipImages: [Int: UIImage] = [:]
    /// "Run detection again": the sheet is open, and the choice that waits for the question "add or replace the blurs?".
    @Published var rerunSheet = false
    @Published var rerunAsk: FacesDetectChoice?
    /// A hand-placed blur is being followed (the blur's id and 0...1).
    @Published private(set) var followingID: Int?
    @Published private(set) var followProgress: Double = 0
    var isFollowing: Bool { followingID != nil }
    /// The choice of the run that is going now (nil when none).
    var runningChoice: FacesDetectChoice? { isRunning ? runChoice : nil }
    private(set) var lastOutcome: FacesRunOutcome?

    /// A stale "face detection failed" is dropped (a template whose detection is not needed again).
    func clearIssue() { issue = nil }
    /// The last step of a running search, comparing the faces to find which are one person: 0...1 (nil: not in it).
    @Published private(set) var comparing: Double?
    /// Grouping asked for by hand (a search that left blurs without a person): 0...1 (nil: not going).
    @Published private(set) var grouping: Double?
    var isGrouping: Bool { grouping != nil }
    /// Ends only the comparing step of the running search.
    private var skipFlag: CancelFlag?
    private var groupFlag = CancelFlag()
    private var groupRun = 0
    /// What a run works with (a test puts fakes here).
    var analyzers = AnalyzerProvider.shared
    var grouper: FacesGrouper = { url, tracks, plan, times, width, height, progress, isStopped in
        await FacesReidRunner.group(url: url, tracks: tracks, plan: plan, times: times, width: width, height: height,
                                    progress: progress, isStopped: isStopped)
    }
    var budgetSeconds = ReidConst.budgetSeconds
    /// "Remember my choice" for "add or replace" (a test puts its own store).
    var remembered = FacesRemembered()
    /// A first search's faces that are in the edit and being compared, as they were sent (nil: none).
    private var comparedBlurs: [Track]?
    /// The wait for a blurred frame that is current.
    private var labelRun = 0
    /// The wait (`labelRun`) the preview was already redrawn for: once a wait, not again on every re-check.
    private var labelRedrawn = -1
    /// Sessions of closed editors whose following still runs, by project. Main thread only.
    private static var leftFollowing: [UUID: FacesSession] = [:]
    /// The closed editor, kept alive until its following ends.
    private var keptModel: EditorModel?

    private weak var model: EditorModel?
    /// The editor the session belongs to (FacesNotice.swift).
    var editor: EditorModel? { model }
    /// The suspected hole gone to last, and the holes as last worked out.
    var holeLast = -1
    var holeCache: FacesHoleCache?
    private var tasks: TaskCenter?
    private var taskID = "faces"
    private var followTaskID = "faces-follow"
    private var groupTaskID = "faces-group"
    private var cancelFlag = CancelFlag()
    private var runID = 0
    /// nil: the first search (its faces are adopted into a project that has none); else a re-run and how it merges.
    private var runMerge: FacesRerunMode?
    private var runChoice = FacesDetectChoice()
    private var followRun = 0
    /// This session's own entries in `ProjectBusy` (a re-run, a follow): only it adds and removes them.
    private var rerunToken: UUID?
    private var followToken: UUID?
    private var followFlag = CancelFlag()
    private var thumbTask: Task<Void, Never>?
    /// The track being dragged on the stage, as it was when the drag began.
    var moveBase: Track?

    func attach(_ m: EditorModel) {
        // The project is opened again: a following left by its closed editor ends (two editors never write one project).
        // The hand blur is then still one frame long, which blocks the export until it is followed again.
        FacesSession.leftFollowing[m.projectID]?.cancelFollow()
        model = m
        tasks = m.tasks
        taskID = "faces-\(m.projectID.uuidString)"
        followTaskID = "faces-follow-\(m.projectID.uuidString)"
        groupTaskID = "faces-group-\(m.projectID.uuidString)"
        loadMissingChips()
    }

    /// The editor is left while a blur is followed: the following goes on and its result is saved.
    func editorClosed() {
        guard isFollowing, let model = model else { return }
        keptModel = model
        FacesSession.leftFollowing[model.projectID] = self
    }

    private func releaseClosedEditor() {
        guard let kept = keptModel else { return }
        if FacesSession.leftFollowing[kept.projectID] === self { FacesSession.leftFollowing[kept.projectID] = nil }
        keptModel = nil
    }

    /// The editor is gone. Its work is on the main thread's state: called from elsewhere, it hops there.
    func shutdown() {
        guard Thread.isMainThread else {
            DispatchQueue.main.async { self.shutdown() }
            return
        }
        cancelFlag.set(true)
        followFlag.set(true)
        cancelGrouping()
        thumbTask?.cancel()
        endRerunBlock()
        endFollowBlock()
        if isRunning {
            UIApplication.shared.isIdleTimerDisabled = false
            tasks?.remove(taskID)
        }
        if followingID != nil {
            UIApplication.shared.isIdleTimerDisabled = false
            tasks?.remove(followTaskID)
        }
    }

    private func endRerunBlock() {
        ProjectBusy.end(rerunToken)
        rerunToken = nil
    }

    private func endFollowBlock() {
        ProjectBusy.end(followToken)
        followToken = nil
    }

    // MARK: Detection

    /// "Find faces": blur is wanted, the pending mark is saved, then the detection runs in the background.
    /// `choice`: the mode and sensitivity of this first search (nil: what the project has, the normal detection by default).
    func startDetection(choice: FacesDetectChoice? = nil) {
        guard let model = model, !isRunning else { return }
        issue = nil
        let c = choice ?? model.edit.faces.detect
        if !model.edit.faces.blurOn || model.edit.faces.detect != c {
            model.mutate(L.s("זהה פנים")) { $0.faces.blurOn = true; $0.faces.detect = c }
        }
        // The faces are known already (blur was turned back on): nothing to look for.
        guard model.edit.faces.analysis == nil else { return }
        model.saveNow()
        run(choice: c, merge: nil)
    }

    /// "Run detection again" on a video whose faces are known: `mode` says what happens to the blurs that are there.
    func rerun(choice: FacesDetectChoice, mode: FacesRerunMode) {
        guard let model = model, !isRunning, !isFollowing, model.edit.faces.analysis != nil else { return }
        issue = nil
        model.selection = nil
        addMode = false
        if model.edit.faces.detect != choice {
            model.mutateEverywhere { $0.faces.detect = choice }
        }
        run(choice: choice, merge: mode)
    }

    /// "Run" in the sheet: ask what to do with the blurs that are there, unless there are none.
    func chosen(_ choice: FacesDetectChoice) {
        rerunSheet = false
        guard let model = model else { return }
        if model.edit.faces.analysis == nil { startDetection(choice: choice); return }
        if model.tracks.isEmpty {
            rerun(choice: choice, mode: .add)
        } else if let known = remembered.rerun {
            rerun(choice: choice, mode: known)
        } else {
            rerunAsk = choice
        }
    }

    /// An editor that opens on a project whose blur is pending goes on with it (as the app does).
    func resumeIfPending() {
        guard let model = model, model.edit.faces.faceBlurPending, !isRunning, issue == nil else { return }
        run(choice: model.edit.faces.detect, merge: nil)
    }

    private func run(choice: FacesDetectChoice, merge: FacesRerunMode?) {
        guard let model = model else { return }
        cancelGrouping()
        comparing = nil
        skipFlag = nil
        runMerge = merge
        runChoice = choice
        lastOutcome = nil
        endRerunBlock()
        comparedBlurs = nil
        // (A first search shows its own label; a re-run keeps a wait for a blurred frame that is still going.)
        if merge == nil {
            awaitingBlurredFrame = false
            labelRun += 1
        }
        if merge != nil { rerunToken = ProjectBusy.begin(model.projectID, .rerun) }
        runID += 1
        let myRun = runID
        isRunning = true
        progress = 0
        stats = nil
        statsHistory = FacesStatsHistory()
        detectStarted = Date()
        let flag = CancelFlag()
        cancelFlag = flag
        let url = model.videoURL
        tasks?.set(ActiveTask(id: taskID, projectID: model.projectID, kind: .faces,
                                  title: L.s("טוען את מנוע הזיהוי…"), progress: nil,
                                  cancel: { [weak self] in self?.userCancel() }, long: true))
        UIApplication.shared.isIdleTimerDisabled = true
        let analyzers = self.analyzers
        let grouper = self.grouper
        let budgetSeconds = self.budgetSeconds
        Task { [weak self] in
            var result: Analysis?
            var groups: [[Int]]?
            var failure: FacesIssue?
            do {
                let analyzer = try await analyzers.analyzer()
                let a = try await withTaskCancellationHandler {
                    try await FacesSession.analyze(analyzer, url: url, options: choice.options, progress: { p in
                        DispatchQueue.main.async { self?.apply(p, run: myRun) }
                    }, isCancelled: { flag.isSet })
                } onCancel: {
                    flag.set(true)
                }
                if a.times.isEmpty || a.width <= 0 || a.height <= 0 {
                    failure = .cannotOpen
                } else {
                    result = a
                }
                // Grouping is the last, optional step of the search. It only adds labels; a failure, no model, too long
                // or "Cancel" leave the faces found, each its own blur.
                if let found = result, !flag.isSet, FacesIdentity.wanted, found.tracks.count > 1, let plan = found.reidPlan, !plan.isEmpty {
                    let skip = CancelFlag()
                    await MainActor.run {
                        if merge == nil { self?.takeFound(found, run: myRun) }
                        self?.beginComparing(run: myRun, skip: skip)
                    }
                    let budget = ActiveTimeBudget(seconds: budgetSeconds)
                    groups = await grouper(url, found.tracks, plan, found.times, found.width, found.height,
                                           { p in DispatchQueue.main.async { self?.compared(p, run: myRun) } },
                                           { flag.isSet || skip.isSet || budget.isSpent() })
                    if merge != nil, let g = groups { result?.tracks = FacesReid.assignPeople(found.tracks, g) }
                }
            } catch let e as AnalyzeError {
                switch e {
                case .cancelled: break
                case .noVideoTrack: failure = .cannotOpen
                case .modelMissing(let what): failure = what == "selfie" ? .selfieMissing : .modelMissing
                case .readFailed: failure = .readFailed
                }
            } catch {
                failure = .other(error.localizedDescription)
            }
            let analysis = result
            let people = groups
            let problem = failure
            await MainActor.run { self?.finish(run: myRun, result: analysis, groups: people, issue: problem, cancelled: flag.isSet) }
        }
    }

    /// A first search's faces, taken in before they are compared: blurred and saved from here on. The export still
    /// waits for the run to end.
    private func takeFound(_ a: Analysis, run: Int) {
        guard run == runID, isRunning, let model = model else { return }
        comparedBlurs = a.tracks
        rerunToken = ProjectBusy.begin(model.projectID, .rerun)
        holdNoticeUntilBlurred()
        adopt(a)
        model.saveNow()
        // What the player already holds was made without the faces.
        model.player.redraw()
    }

    /// The people of the faces already taken in: labels only, in every snapshot, no undo step. A blur edited meanwhile
    /// is not labelled from crops of what it was.
    private func addPeople(_ groups: [[Int]]?, sent: [Track]) {
        guard let model = model, let found = groups else { return }
        model.mutateEverywhere { e in
            guard e.faces.analysis != nil else { return }
            e.faces.setTracks(FacesReid.labelled(e.faces.tracks, groups: found, sent: sent))
        }
    }

    private func beginComparing(run: Int, skip: CancelFlag) {
        guard run == runID, isRunning else { return }
        skipFlag = skip
        comparing = 0
        tasks?.update(taskID, title: L.s("משווה פנים…"), progress: 0)
    }

    private func compared(_ p: Double, run: Int) {
        guard run == runID, isRunning, comparing != nil else { return }
        let value = min(0.99, max(0, p))
        comparing = value
        tasks?.update(taskID, progress: value)
    }

    /// The person's "Cancel" (web `stopRerun`): while the faces are compared it ends only that step, and the faces found
    /// stay; before that it stops the search.
    func userCancel() {
        if isRunning, comparing != nil, let skip = skipFlag {
            skip.set(true)
            return
        }
        cancelDetection()
    }

    private func apply(_ p: AnalyzeProgress, run: Int) {
        guard run == runID, isRunning, comparing == nil else { return }
        progress = max(progress, min(1, max(0, p.fraction)))
        if let s = p.stats { stats = statsHistory.add(s) }
        if p.stage == .preparing {
            tasks?.update(taskID, title: L.s("טוען את מנוע הזיהוי…"), progress: nil)
        } else {
            tasks?.update(taskID, title: L.s("מזהה פנים…"), progress: progress)
        }
    }

    private func finish(run: Int, result: Analysis?, groups: [[Int]]?, issue problem: FacesIssue?, cancelled: Bool) {
        guard run == runID, isRunning else { return }
        isRunning = false
        comparing = nil
        skipFlag = nil
        endRerunBlock()
        UIApplication.shared.isIdleTimerDisabled = false
        tasks?.remove(taskID)
        lastOutcome = cancelled ? nil : FacesRunOutcome(choice: runChoice, ok: result != nil)
        if cancelled { return }
        if let a = result {
            if let m = runMerge {
                applyRerun(a, mode: m)
            } else if let sent = comparedBlurs {
                addPeople(groups, sent: sent)
            } else {
                holdNoticeUntilBlurred()
                adopt(a)
                // What the player already holds was made without the faces.
                model?.player.redraw()
            }
        } else {
            issue = problem ?? .other("")
            if runMerge != nil, let model = model {
                // A re-run that failed changes nothing: the blurs stay as they were.
                model.notice = L.s("זיהוי הפנים נכשל")
            }
        }
    }

    /// Runs the engine with the mode and sensitivity (the engine's `ModeAnalyzing`; the plain protocol runs the default).
    private static func analyze(_ analyzer: FaceAnalyzing, url: URL, options: DetectOptions,
                                progress: @escaping (AnalyzeProgress) -> Void, isCancelled: @escaping () -> Bool) async throws -> Analysis {
        if let m = analyzer as? ModeAnalyzing {
            return try await m.analyze(url: url, options: options, progress: progress, isCancelled: isCancelled)
        }
        // Fail closed: a mode other than the default is never run as the default by mistake.
        if options.mode != .normal || options.quantized > 0 { throw AnalyzeError.modelMissing("mode") }
        return try await analyzer.analyze(url: url, progress: progress, isCancelled: isCancelled)
    }

    /// The found faces of a re-run come in as ONE undo step (web `applyRerun`). The blurs are read as they are now, so what
    /// was edited while it ran stays. The detection's flags (notices, the check) follow the run: the new run's for Replace,
    /// the stricter of the two for Add. Never fewer blurs than the person has, unless Replace takes out untouched automatic ones.
    private func applyRerun(_ fresh: Analysis, mode: FacesRerunMode) {
        guard let model = model, let old = model.edit.faces.analysis else { return }
        let same = FacesRerun.sameFrames(old.times, fresh.times)
        let cur = same ? old.tracks : old.tracks.map { FacesRerun.resample($0, from: old.times, to: fresh.times) }
        let m = FacesRerun.merge(existing: cur, found: fresh.tracks, mode: mode)
        let tracks = FacesReid.separateOff(m.tracks, ids: Set(m.added.map { $0.id }))
        let flags = FacesRerun.mergeFlags(old: old, fresh: fresh, mode: mode)
        var next = same ? old : fresh
        next.tracks = tracks
        // The crops for grouping: the earlier plan's, and the new run's for the blurs it added (under their new ids; an
        // old entry never passes to a new blur that took its id).
        let addedIDs = Set(m.added.map { $0.id })
        var plan = same ? (old.reidPlan ?? []).filter { !addedIDs.contains($0.id) } : []
        for pick in fresh.reidPlan ?? [] {
            for tr in m.added where m.from[tr.id] == pick.id {
                plan.append(ReidPick(id: tr.id, frame: pick.frame, box: pick.box))
            }
        }
        next.reidPlan = plan.isEmpty ? nil : plan
        FacesRerun.apply(flags, to: &next)
        // The soft cuts of the new run (a project made before they were kept has none).
        if same { next.softCuts = fresh.softCuts ?? old.softCuts }
        // A new detection: its notices are said again (in every step, so no undo closes them).
        holeLast = -1
        model.mutateEverywhere { $0.faces.notices = FacesNotices() }
        if same && m.added.isEmpty && m.removed.isEmpty {
            // Nothing new. The flags still follow, so a weaker run never hides a notice; they go into every undo and redo
            // step too, so no undo brings back weaker ones.
            model.mutateEverywhere { e in
                guard var a = e.faces.analysis else { return }
                let f = FacesRerun.mergeFlags(old: a, fresh: fresh, mode: mode == .add ? .add : .replace)
                FacesRerun.apply(f, to: &a)
                if a.cuts == fresh.cuts { a.softCuts = fresh.softCuts ?? a.softCuts }
                e.faces.analysis = a
                e.faces.detect = FacesDetectChoice.of(a)
            }
            model.notice = L.s("לא נמצאו פנים נוספים")
            return
        }
        let n = m.added.count
        let result = next
        model.mutate(L.s("זהה פנים שוב")) { e in
            e.faces.analysis = result
            e.faces.detect = FacesDetectChoice.of(result)
        }
        model.selection = nil
        let said: String
        if mode == .add {
            said = n == 1 ? L.s("נמצאו פנים נוספים: אחד") : L.s("נמצאו %d פנים נוספים", n)
        } else {
            said = n == 0 ? L.s("הוחלף: לא נמצאו פנים") : (n == 1 ? L.s("הוחלף: פנים אחד") : L.s("הוחלף: %d פנים", n))
        }
        model.undoNotice = EditorUndoNotice(text: said, step: model.undoCount)
        loadMissingChips()
    }

    /// Takes the faces in, into every snapshot that wants blur and has no faces yet (so undo never brings the
    /// pending state back). Never over an analysis that is already there.
    private func adopt(_ a: Analysis) {
        guard let model = model else { return }
        holeLast = -1
        model.mutateEverywhere { e in
            // A new detection: its notices are said again.
            e.faces.notices = FacesNotices()
            if e.faces.blurOn && e.faces.analysis == nil {
                e.faces.analysis = a
            }
        }
        loadMissingChips()
    }

    /// Keeps the preview's label until the render chain composed a blurred frame at the playhead or after it. Set up
    /// BEFORE the faces are adopted, so the first such frame is not missed.
    private func holdNoticeUntilBlurred() {
        guard let model = model else { return }
        labelRun += 1
        let mine = labelRun
        awaitingBlurredFrame = true
        model.renderState.whenFacesComposed { [weak self] time in
            DispatchQueue.main.async { self?.composedBlurred(at: time, wait: mine) }
        }
    }

    /// A blurred frame of output time `time` was composed. One that is behind the playhead proves nothing: the label stays.
    private func composedBlurred(at time: Double, wait: Int) {
        guard wait == labelRun, awaitingBlurredFrame, let model = model, let a = model.edit.faces.analysis else { return }
        let now = model.player.player.currentTime().seconds
        let playhead = now.isFinite ? max(now, model.player.time) : model.player.time
        guard let delay = FacesPreviewNotice.labelDelay(composed: time, playhead: playhead, times: a.times,
                                                        timeMap: model.timeMap) else { return }
        model.renderState.stopAwaitingFaces()
        DispatchQueue.main.asyncAfter(deadline: .now() + delay) { [weak self] in
            guard let self = self, wait == self.labelRun, self.awaitingBlurredFrame, let model = self.model else { return }
            // The wait was an estimate of when the playhead gets there. Paused or stalled before the blurred frame, the
            // picture on screen can still be an unblurred one: the label stays, and the next composed frame is judged.
            let at = model.player.player.currentTime().seconds
            let reached = at.isFinite ? max(at, model.player.time) : model.player.time
            if reached + 1e-3 >= time {
                self.awaitingBlurredFrame = false
                return
            }
            model.renderState.whenFacesComposed { [weak self] next in
                DispatchQueue.main.async { self?.composedBlurred(at: next, wait: wait) }
            }
            if self.labelRedrawn != wait {
                self.labelRedrawn = wait
                model.player.redraw()
            }
        }
    }

    /// Stops a running detection. Blur stays pending (the user chose to stop, not to go without blur).
    func cancelDetection() {
        cancelFlag.set(true)
        guard isRunning else { return }
        runID += 1
        // The faces of a first search are in already: it ran to its end, only the comparing is dropped.
        if comparedBlurs != nil { lastOutcome = FacesRunOutcome(choice: runChoice, ok: true) }
        isRunning = false
        comparing = nil
        skipFlag = nil
        endRerunBlock()
        UIApplication.shared.isIdleTimerDisabled = false
        tasks?.remove(taskID)
    }

    /// "No face blur": the user's explicit choice to go on without blur. Ends the pending state.
    func dropFaceBlur() {
        guard let model = model else { return }
        cancelDetection()
        issue = nil
        model.selection = nil
        model.mutate(L.s("בלי טשטוש פנים")) { $0.faces.blurOn = false }
    }

    // MARK: Called by the editor

    /// The edit changed: thumbnails for new faces, and a selection of a face that is gone is dropped.
    func editChanged() {
        loadMissingChips()
        if let model = model, let id = model.selectedTrackID, !model.edit.faces.tracks.contains(where: { $0.id == id }) {
            model.selection = nil
        }
        forgetGoneHoles()
    }

    /// Undo or redo replaced the whole edit.
    func editReplaced() {
        // A detection that is running for a state that no longer wants blur has nothing to bring.
        if let model = model, isRunning, !model.edit.faces.blurOn {
            cancelDetection()
        }
    }

    // MARK: Grouping asked for by hand (web `groupNow`)

    /// Some blur has no person yet and there are crops to compare: the search's comparing did not finish.
    var canGroup: Bool {
        guard let model = model, let a = model.edit.faces.analysis, !(a.reidPlan ?? []).isEmpty else { return false }
        let found = a.tracks.filter { !$0.manual }
        return found.count > 1 && found.contains { $0.person == nil }
    }

    /// Compares the faces from the search's own crops. Only blurs with no person yet are labelled (one undo step).
    func groupNow() {
        guard let model = model, !isRunning, !isGrouping, canGroup,
              let a = model.edit.faces.analysis, let plan = a.reidPlan else { return }
        model.player.pause()
        let sent = a.tracks.filter { !$0.manual }
        groupRun += 1
        let myRun = groupRun
        let flag = CancelFlag()
        groupFlag = flag
        grouping = 0
        tasks?.set(ActiveTask(id: groupTaskID, projectID: model.projectID, kind: .faces,
                              title: L.s("משווה פנים…"), progress: 0,
                              cancel: { [weak self] in self?.cancelGrouping() }))
        let url = model.videoURL
        let times = a.times, width = a.width, height = a.height
        let grouper = self.grouper
        Task { [weak self] in
            let groups = await grouper(url, sent, plan, times, width, height,
                                       { p in DispatchQueue.main.async { self?.grouped(progress: p, run: myRun) } },
                                       { flag.isSet })
            await MainActor.run { self?.finishGrouping(run: myRun, sent: sent, groups: groups) }
        }
    }

    private func grouped(progress p: Double, run: Int) {
        guard run == groupRun, isGrouping else { return }
        let value = min(0.99, max(0, p))
        grouping = value
        tasks?.update(groupTaskID, progress: value)
    }

    func cancelGrouping() {
        groupFlag.set(true)
        guard isGrouping else { return }
        groupRun += 1
        grouping = nil
        tasks?.remove(groupTaskID)
    }

    private func finishGrouping(run: Int, sent: [Track], groups: [[Int]]?) {
        guard run == groupRun, isGrouping, let model = model else { return }
        grouping = nil
        tasks?.remove(groupTaskID)
        guard let found = groups else {
            // The blurs stay as they were (ungrouped, still blurred).
            model.notice = L.s("איחוד הפנים נכשל. אפשר לנסות שוב.")
            return
        }
        // A blur edited meanwhile (split, trimmed, followed again, deleted) is not labelled from crops of what it was.
        let same = FacesReid.unchangedIds(sent: sent, now: model.tracks)
        let kept = FacesReid.unchangedGroups(found, sent: sent, now: model.tracks)
        if kept.isEmpty {
            // Compared and found alone: a label only, no undo step.
            model.mutateQuiet { e in e.faces.setTracks(FacesReid.settleAlone(e.faces.tracks, same)) }
            model.notice = L.s("לא נמצאו פנים של אותו אדם")
            return
        }
        model.mutate(L.s("אחד פנים של אותו אדם")) { e in
            let off = Set(e.faces.tracks.filter { $0.off }.map { $0.id })
            let labelled = FacesReid.addPeopleTo(e.faces.tracks, kept, locked: off)
            e.faces.setTracks(FacesReid.settleAlone(labelled, same))
        }
        model.notice = L.s("פנים אוחדו לאנשים. אפשר לבטל.")
    }

    // MARK: Following a blur placed by hand

    /// Follows blur `id` from `frame` (nil: the playhead): `direction` 0 both ways (a new blur), 1 forward, -1 back.
    /// A background task (the status strip shows it with Cancel). A new blur's following is part of adding it (one undo step).
    /// Returns whether the following STARTED (false: another follow or a detection is going, or the blur is gone).
    @discardableResult
    func follow(trackID id: Int, direction: Int, frame: Int? = nil, isNew: Bool = false) -> Bool {
        guard let model = model, !isFollowing, !isRunning, let a = model.edit.faces.analysis, !a.times.isEmpty,
              let tr = a.tracks.first(where: { $0.id == id }) else { return false }
        let from = min(max(0, frame ?? model.currentFrame), a.times.count - 1)
        let b = tr.boxNear(from)
        let sc = tr.scale
        let box: [Float] = [b.cx, b.cy, b.w * sc, b.h * sc]
        // The faces found are guides to pull onto (not the blurs placed by hand).
        let guides = a.tracks.filter { !$0.manual && $0.id != id }
        followRun += 1
        let myRun = followRun
        let flag = CancelFlag()
        followFlag = flag
        followingID = id
        followProgress = 0
        endFollowBlock()
        followToken = ProjectBusy.begin(model.projectID, .follow)
        let url = model.videoURL
        let times = a.times, fps = a.fps
        tasks?.set(ActiveTask(id: followTaskID, projectID: model.projectID, kind: .faces,
                              title: L.s("עוקב אחרי הפנים…"), progress: nil,
                              cancel: { [weak self] in self?.cancelFollow() }))
        UIApplication.shared.isIdleTimerDisabled = true
        Task { [weak self] in
            var result: FollowResult?
            do {
                result = try await BlurFollower().follow(url: url, times: times, fps: fps, from: from, box: box,
                                                         direction: FacesFollow.direction(direction), guides: guides,
                                                         progress: { p in DispatchQueue.main.async { self?.followProgressed(p, run: myRun) } },
                                                         isCancelled: { flag.isSet })
            } catch {
                result = nil
            }
            let r = result
            await MainActor.run {
                self?.finishFollow(run: myRun, base: tr, from: from, dir: direction, scale: sc, isNew: isNew, result: r, fps: fps, cancelled: flag.isSet)
            }
        }
        return true
    }

    /// Whether blur `id` is being followed right now: its boxes are about to be replaced, so the user's edits of it wait
    /// (a drag, a pinch, start/end/split, the size) and the export is blocked.
    func isFollowingTrack(_ id: Int) -> Bool { followingID == id }

    private func followProgressed(_ p: Double, run: Int) {
        guard run == followRun, followingID != nil else { return }
        followProgress = max(followProgress, min(1, max(0, p)))
        tasks?.update(followTaskID, progress: followProgress)
    }

    func cancelFollow() {
        followFlag.set(true)
        guard followingID != nil else { return }
        followRun += 1
        followingID = nil
        endFollowBlock()
        UIApplication.shared.isIdleTimerDisabled = false
        tasks?.remove(followTaskID)
        releaseClosedEditor()
    }

    private func finishFollow(run: Int, base: Track, from: Int, dir: Int, scale sc: Float, isNew: Bool,
                              result: FollowResult?, fps: Double, cancelled: Bool) {
        guard run == followRun, followingID != nil, let model = model else { return }
        followingID = nil
        endFollowBlock()
        UIApplication.shared.isIdleTimerDisabled = false
        tasks?.remove(followTaskID)
        // An editor that was closed meanwhile: the result is written now (nothing will flush it later), then let go.
        defer {
            if keptModel != nil {
                model.saveNow()
                releaseClosedEditor()
            }
        }
        if cancelled { return }
        let failed = L.s("לא הצלחתי לעקוב מכאן. אפשר להזיז את הטשטוש ולקבוע התחלה וסוף ידנית.")
        guard var res = result, res.boxes.count / 4 > 1 else {
            model.notice = failed
            return
        }
        let n = res.boxes.count / 4
        // Followed at the size shown; kept without the person's size.
        if sc != 0 && sc != 1 {
            for k in 0..<n { res.boxes[k * 4 + 2] /= sc; res.boxes[k * 4 + 3] /= sc }
        }
        let followed = res
        let id = base.id
        func patch(_ list: inout [Track], onlyIfHeld: Bool) {
            guard let i = list.firstIndex(where: { $0.id == id }) else { return }
            if onlyIfHeld && (list[i].boxes != base.boxes || list[i].first != base.first) { return }
            list[i] = FacesFollow.apply(list[i], from: from, res: followed, dir: dir)
        }
        if isNew {
            // Part of adding the blur: every snapshot that still has it as it was added (the redo steps, the present) gets the
            // followed boxes; the step before the add has no such blur.
            model.mutateEverywhere { e in
                var list = e.faces.tracks
                patch(&list, onlyIfHeld: true)
                e.faces.setTracks(list)
            }
            // The blur is gone (undone, deleted): nothing to say. It is there but was not patched (it changed meanwhile):
            // NOT reported as followed. It stays a one-frame hand blur, which blocks the export (FacesShortBlur).
            guard let now = model.edit.faces.tracks.first(where: { $0.id == id }) else { return }
            if now.count <= 1 {
                model.notice = failed
                return
            }
        } else {
            guard model.edit.faces.tracks.contains(where: { $0.id == id }) else { return }
            model.mutate(dir == 0 ? L.s("עקוב") : (dir < 0 ? L.s("עקוב אחורה") : L.s("עקוב קדימה"))) { e in
                var list = e.faces.tracks
                patch(&list, onlyIfHeld: false)
                e.faces.setTracks(list)
            }
        }
        let seconds = String(format: "%.1f", Double(n) / max(1, fps))
        model.notice = String(format: L.s("הטשטוש עוקב %@ שניות. בדוק וקצר אם צריך."), seconds)
        loadMissingChips()
    }

    // MARK: Face thumbnails

    func loadMissingChips() {
        guard let model = model, let analysis = model.edit.faces.analysis else { return }
        let missing = analysis.tracks.filter { chipImages[$0.id] == nil }
        if missing.isEmpty { return }
        let asset = model.asset
        let times = analysis.times
        thumbTask?.cancel()
        thumbTask = Task { [weak self] in
            for t in missing {
                if Task.isCancelled { return }
                if let img = await FacesSession.faceThumb(asset: asset, times: times, track: t) {
                    await MainActor.run { self?.chipImages[t.id] = img }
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
