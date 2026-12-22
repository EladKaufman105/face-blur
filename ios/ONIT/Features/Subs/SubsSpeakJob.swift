// The "find speakers" run of one project (a TaskCenter task): decode the video's ORIGINAL sound to a temporary 16 kHz file (it is
// only listened to, never written to the export), a voice embedding of each subtitle's stretch, then the grouping; the speakers
// are written to the subtitles as ONE undo step. Like the speech run it holds the editor it was started from until it ends.
// Web/src/ui/Speakers.tsx is the reference for the card; web/src/workers/speakers.worker.ts for the run.
import SwiftUI
import AVFoundation

final class SubsSpeakJobs {
    static let shared = SubsSpeakJobs()
    private var map: [UUID: SubsSpeakJob] = [:]
    private let lock = NSLock()

    func job(for project: UUID) -> SubsSpeakJob {
        lock.lock()
        defer { lock.unlock() }
        if let j = map[project] { return j }
        let j = SubsSpeakJob(projectID: project)
        map[project] = j
        return j
    }
}

final class SubsSpeakJob: ObservableObject {
    let projectID: UUID
    /// How many people speak, if the user knows (nil: found by the grouping).
    @Published var count: Int?
    @Published private(set) var running = false
    @Published private(set) var progress: Double = 0
    @Published var error: String?

    private weak var model: EditorModel?
    private var retained: EditorModel?
    private var task: Task<Void, Never>?
    private var flag: SubsActiveFlag?
    private var taskID: String { "subs-speakers-\(projectID.uuidString)" }

    init(projectID: UUID) { self.projectID = projectID }

    func touch(_ m: EditorModel) {
        if model !== m { model = m }
        if retained != nil && retained !== m { retained = m }
    }

    /// The model this build holds; false: it could not be made when the app was built.
    static var modelAvailable: Bool { SubsSpeakCoreML.isAvailable }

    func start(_ m: EditorModel) {
        touch(m)
        guard !running else { return }
        error = nil
        let s = m.edit.subsValue
        guard !s.cues.isEmpty else { return }
        guard SubsSpeakJob.modelAvailable else { error = L.s("מודל זיהוי הדוברים חסר בגרסה הזו של האפליקציה."); return }
        let ordered = SubsSpeak.order(s.cues)
        let spans = ordered.map { (start: $0.start, end: $0.end) }
        let flag = SubsActiveFlag()
        self.flag = flag
        retained = m
        running = true
        progress = 0
        let tasks = m.tasks
        let id = taskID
        tasks.set(ActiveTask(id: id, projectID: projectID, kind: .subtitles, title: L.s("מזהה דוברים…"), progress: nil,
                             cancel: { [weak self] in self?.cancel() }))
        let asset = m.asset
        let chosen = count
        let key = id
        task = Task.detached(priority: .userInitiated) { [weak self] in
            let file = FileManager.default.temporaryDirectory.appendingPathComponent("subs-speakers-\(UUID().uuidString).pcm")
            defer { try? FileManager.default.removeItem(at: file) }
            do {
                // The first quarter of the progress is the decoding (as the web).
                let pcm = try await SubsPcm.decode(asset: asset, to: file, isActive: { flag.isOn }, progress: { p in
                    DispatchQueue.main.async { self?.report(p * 0.25, flag: flag, key: key) }
                })
                let net = try SubsSpeakCoreML()
                let speakers = try SubsSpeak.detect(
                    spans: spans, total: pcm.samples, read: { a, n in try pcm.read(start: a, count: n) }, count: chosen, model: net,
                    isActive: { flag.isOn },
                    progress: { p in DispatchQueue.main.async { self?.report(0.25 + 0.75 * p, flag: flag, key: key) } })
                await MainActor.run { self?.finish(speakers, ordered: ordered, flag: flag) }
            } catch {
                await MainActor.run { self?.fail(error, flag: flag) }
            }
        }
    }

    private func report(_ p: Double, flag: SubsActiveFlag, key: String) {
        guard flag.isOn, flag === self.flag else { return }
        progress = min(1, max(0, p))
        retained?.tasks.update(key, title: L.s("מזהה דוברים…"), progress: progress)
    }

    private func end(_ flag: SubsActiveFlag) {
        retained?.tasks.remove(taskID)
        retained = nil
        task = nil
        self.flag = nil
        flag.off()
        running = false
    }

    private func finish(_ speakers: [Int], ordered: [SubsCue], flag: SubsActiveFlag) {
        guard flag === self.flag, flag.isOn else { end(flag); return }
        let target = model ?? retained
        defer { end(flag) }
        guard let m = target else { return }
        SubsSessions.shared.session(for: projectID).apply(m, L.s("זהה דוברים")) { s in
            SubsSpeak.apply(speakers, toCuesOrderedBy: ordered, in: &s.cues)
            s.touch()
        }
    }

    private func fail(_ e: Error, flag: SubsActiveFlag) {
        let mine = flag === self.flag
        let cancelled = !flag.isOn || e is CancellationError
        end(flag)
        guard mine, !cancelled else { return }
        if let p = e as? SubsPcmError, p == .noAudio { error = L.s("לסרטון אין פס קול."); return }
        if let sp = e as? SubsSpeakError, sp == .modelMissing { error = L.s("מודל זיהוי הדוברים חסר בגרסה הזו של האפליקציה."); return }
        error = L.s("משהו השתבש") + ": " + String(describing: e)
    }

    func cancel() {
        guard let flag = flag else { return }
        flag.off()
        task?.cancel()
        end(flag)
    }
}
