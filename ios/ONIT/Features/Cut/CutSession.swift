// The Cut panel's live state: a cut started by hand and the silence search. One for the app (one editor is open at a time);
// it forgets everything when another project opens.
import Foundation
import SwiftUI

final class CutSession: ObservableObject {
    static let shared = CutSession()

    /// A cut begun at the playhead and not ended yet (SOURCE seconds).
    @Published var cutStart: Double?
    @Published private(set) var busy = false
    /// The shortest pause to cut, seconds.
    @Published var pause = 0.8

    private var project: UUID?
    private var cancelFlag: SteadyCancel?

    func attach(_ model: EditorModel) {
        if project != model.projectID {
            cancelFlag?.cancel()
            project = model.projectID
            cutStart = nil
            busy = false
        }
    }

    /// The cut begun in project `id` and not ended yet (the timeline shades from it to the playhead).
    func pendingStart(for id: UUID) -> Double? {
        return project == id ? cutStart : nil
    }

    // MARK: Manual

    func startCut(_ model: EditorModel) {
        attach(model)
        model.player.pause()
        cutStart = model.sourceTime
    }

    func endCut(_ model: EditorModel) {
        guard let start = cutStart else { return }
        let now = model.sourceTime
        let a = min(start, now), b = max(start, now)
        cutStart = nil
        if b - a < 0.04 { return }
        apply(model, TimeSpan(start: a, end: b))
    }

    /// Cuts [span) as one undo step; the whole video can't be cut.
    func apply(_ model: EditorModel, _ span: TimeSpan) {
        var probe = model.edit
        let fps: Double? = model.fps
        let duration = model.sourceDuration
        if !CutOps.add(&probe, span, fps: fps, duration: duration) {
            model.notice = L.s("אי אפשר לחתוך את כל הסרטון")
            return
        }
        model.mutate(L.s("חיתוך")) { e in
            _ = CutOps.add(&e, span, fps: fps, duration: duration)
        }
    }

    // MARK: Automatic

    func cutFillers(_ model: EditorModel) {
        let spans = CutSilence.fillerSpans(FeatureBridge.spokenWords(model.edit))
        let fps: Double? = model.fps
        let duration = model.sourceDuration
        var probe = model.edit
        let added = CutOps.addMany(&probe, spans, fps: fps, duration: duration)
        if added == 0 {
            model.notice = L.s("לא נמצאו מילות מילוי בכתוביות")
            return
        }
        model.mutate(L.s("חיתוך")) { e in
            _ = CutOps.addMany(&e, spans, fps: fps, duration: duration)
        }
        model.notice = L.s("נחתכו %d מילות מילוי", added)
    }

    func cutSilences(_ model: EditorModel) {
        attach(model)
        if busy { return }
        busy = true
        let flag = SteadyCancel()
        cancelFlag = flag
        let words = FeatureBridge.spokenWords(model.edit).map { CutSilence.wordSpan($0) }
        let minPause = pause
        let url = model.videoURL
        let pid = model.projectID
        let tasks = model.tasks
        let id = "cut-silences-\(pid.uuidString)"
        tasks.set(ActiveTask(id: id, projectID: pid, kind: .sound, title: L.s("מעבד את הקול…"), progress: 0, cancel: { flag.cancel() }))
        Task.detached(priority: .userInitiated) { [weak self, weak model] in
            var spans: [TimeSpan] = []
            var failure: CutSilenceError?
            do {
                let db = try CutAudioLevel.envelope(url: url, progress: { f in
                    DispatchQueue.main.async { tasks.update(id, progress: f) }
                }, isCancelled: { flag.cancelled })
                spans = CutSilence.find(db: db, minPause: minPause, words: words)
            } catch let e as CutSilenceError {
                failure = e
            } catch {
                failure = .failed("\(error)")
            }
            await MainActor.run {
                tasks.remove(id)
                guard let self = self else { return }
                self.busy = false
                guard let model = model, self.project == pid else { return }
                if let f = failure {
                    if case .cancelled = f { return }
                    model.notice = L.s("אין סאונד בסרטון")
                    return
                }
                self.applySilences(spans, model)
            }
        }
    }

    private func applySilences(_ spans: [TimeSpan], _ model: EditorModel) {
        let fps: Double? = model.fps
        let duration = model.sourceDuration
        var probe = model.edit
        let before = CutRanges.total(probe.cutRanges)
        let added = CutOps.addMany(&probe, spans, fps: fps, duration: duration)
        if added == 0 {
            model.notice = L.s("לא נמצאו שתיקות ארוכות")
            return
        }
        let saved = String(format: "%.1f", CutRanges.total(probe.cutRanges) - before)
        model.mutate(L.s("חיתוך")) { e in
            _ = CutOps.addMany(&e, spans, fps: fps, duration: duration)
        }
        model.notice = L.s("נחתכו %d שתיקות · %@ שנ׳", added, saved)
    }
}
