// The translation run of one project (a TaskCenter task): what it translates into, whether this device can, the progress, and
// the result applied as ONE undo step. One job per project, kept by `SubsTranslateJobs`; like the speech run it holds the editor
// it was started from until it ends, and applies the answer to the latest editor it was shown.
//
// Privacy: the texts handed to the translator come from `SubsTranslate.inputs` (masked, warned lines left out); a cancelled or
// failed run changes nothing.
import SwiftUI

final class SubsTranslateJobs {
    static let shared = SubsTranslateJobs()
    private var map: [UUID: SubsTranslateJob] = [:]
    private let lock = NSLock()

    func job(for project: UUID) -> SubsTranslateJob {
        lock.lock()
        defer { lock.unlock() }
        if let j = map[project] { return j }
        let j = SubsTranslateJob(projectID: project)
        map[project] = j
        return j
    }
}

final class SubsTranslateJob: ObservableObject {
    let projectID: UUID
    /// The translator the app uses: Apple's, through the coordinator's host views.
    private let translator: SubsTranslating = SubsTranslateCoordinator.shared
    /// What the subtitles are translated into: nil automatic (English; English speech to Hebrew), else a code. Kept per project.
    @Published var pick: String? {
        didSet { UserDefaults.standard.set(pick, forKey: "subs.translateTo.\(projectID.uuidString)") }
    }
    @Published private(set) var running = false
    @Published private(set) var stage = SubsTranslateStage.translate
    @Published private(set) var progress: Double = 0
    @Published var error: String?
    @Published var note: String?
    /// What this device says about each pair ("he>en"), after `refreshAvailability`.
    @Published private(set) var statuses: [String: SubsPairStatus] = [:]

    private weak var model: EditorModel?
    private var retained: EditorModel?
    private var task: Task<Void, Never>?
    private var flag: SubsActiveFlag?
    private var taskID: String { "subs-translate-\(projectID.uuidString)" }

    init(projectID: UUID) {
        self.projectID = projectID
        let saved = UserDefaults.standard.string(forKey: "subs.translateTo.\(projectID.uuidString)")
        pick = saved.flatMap { SubsTranslate.codes.contains($0) ? $0 : nil }
    }

    func touch(_ m: EditorModel) {
        if model !== m { model = m }
        if retained != nil && retained !== m { retained = m }
    }

    // MARK: this device

    /// This iOS has on-device translation (the framework is there from iOS 18).
    static var platformSupported: Bool {
        #if canImport(Translation)
        if #available(iOS 18.0, *) { return true }
        #endif
        return false
    }

    func status(_ from: String, _ to: String) -> SubsPairStatus { statuses["\(from)>\(to)"] ?? .unknown }

    /// The steps for a pair on this device, nil when it cannot translate it.
    func route(from: String, to: String) -> [(String, String)]? {
        SubsTranslate.route(from: from, to: to) { [self] a, b in status(a, b) }
    }

    func refreshAvailability() {
        #if canImport(Translation)
        if #available(iOS 18.0, *) {
            Task { @MainActor [weak self] in
                var out: [String: SubsPairStatus] = [:]
                for a in SubsTranslate.codes {
                    for b in SubsTranslate.codes where a != b {
                        out["\(a)>\(b)"] = await SubsAppleAvailability.status(from: a, to: b)
                    }
                }
                self?.statuses = out
            }
        }
        #endif
    }

    // MARK: the run

    func start(_ m: EditorModel) {
        touch(m)
        guard !running else { return }
        error = nil
        note = nil
        let s = m.edit.subsValue
        guard !s.cues.isEmpty else { return }
        guard SubsTranslateJob.platformSupported else { error = L.s("תרגום זמין מ-iOS 18"); return }
        let from = SubsTranslate.sourceLanguage(s)
        let to = SubsTranslate.target(from: from, pick: pick)
        guard let steps = route(from: from, to: to) else {
            error = L.s("אין תרגום בין השפות האלה באייפון.")
            return
        }
        let want = SubsTranslate.todo(s, cutRanges: m.edit.cutRanges)
        let wanted = want.missing.union(want.again)
        if wanted.isEmpty { return }
        let all = SubsTranslate.inputs(s, cutRanges: m.edit.cutRanges)
        let items = all.items.filter { wanted.contains($0.id) }
        let skipped = all.skipped.filter { wanted.contains($0) }
        if items.isEmpty {
            error = L.s("אין כתוביות שאפשר לתרגם: בכל אחת מהן עלולה להופיע מילה מצופצפת.")
            return
        }
        let flag = SubsActiveFlag()
        self.flag = flag
        retained = m
        running = true
        stage = .translate
        progress = 0
        let tasks = m.tasks
        let id = taskID
        tasks.set(ActiveTask(id: id, projectID: projectID, kind: .subtitles, title: L.s("מתרגם…"), progress: nil,
                             cancel: { [weak self] in self?.cancel() }))
        let translator = self.translator
        task = Task { [weak self] in
            do {
                let out = try await SubsTranslate.translate(items, steps: steps, translator: translator) { st, p in
                    DispatchQueue.main.async { self?.report(st, p, flag: flag) }
                }
                var by: [Int: SubsTranslation] = [:]
                for (k, it) in items.enumerated() { by[it.id] = out[k] }
                let result = by
                await MainActor.run { self?.finish(result, skipped: skipped, flag: flag) }
            } catch {
                await MainActor.run { self?.fail(error, flag: flag) }
            }
        }
    }

    private func report(_ st: SubsTranslateStage, _ p: Double, flag: SubsActiveFlag) {
        guard flag.isOn, flag === self.flag else { return }
        stage = st
        progress = min(1, max(0, p))
        retained?.tasks.update(taskID, title: st == .download ? L.s("מוריד את חבילת השפה…") : L.s("מתרגם…"), progress: progress)
    }

    private func end(_ flag: SubsActiveFlag) {
        retained?.tasks.remove(taskID)
        retained = nil
        task = nil
        self.flag = nil
        flag.off()
        running = false
    }

    private func finish(_ by: [Int: SubsTranslation], skipped: [Int], flag: SubsActiveFlag) {
        guard flag === self.flag, flag.isOn else { end(flag); return }
        let target = model ?? retained
        defer { end(flag) }
        guard let m = target else { return }
        SubsSessions.shared.session(for: projectID).apply(m, L.s("תרגם")) { SubsTranslate.apply(by, to: &$0) }
        if !skipped.isEmpty {
            note = skipped.count == 1
                ? L.s("כתובית אחת לא תורגמה: עלולה להופיע בה מילה מצופצפת. תקן אותה ותרגם שוב.")
                : L.s("%d כתוביות לא תורגמו: בכל אחת מהן עלולה להופיע מילה מצופצפת. תקן אותן ותרגם שוב.", skipped.count)
        }
    }

    private func fail(_ e: Error, flag: SubsActiveFlag) {
        let mine = flag === self.flag
        let cancelled = !flag.isOn || e is CancellationError
        end(flag)
        guard mine, !cancelled else { return }
        error = SubsTranslateJob.message(e)
    }

    static func message(_ e: Error) -> String {
        if let t = e as? SubsTranslateError {
            switch t {
            case .needsNewerOS: return L.s("תרגום זמין מ-iOS 18")
            case .unavailable: return L.s("אין תרגום בין השפות האלה באייפון.")
            // (no host took the request in time)
            case .interrupted: return L.s("התרגום לא הצליח, והכתוביות נשארו בשפת הדיבור.")
            case .failed(let why): return L.s("התרגום נכשל: %@", why)
            }
        }
        return L.s("התרגום נכשל: %@", e.localizedDescription)
    }

    /// The editor is left while it runs: stopped, and said when the project is opened again.
    func interrupt() {
        guard running else { return }
        cancel()
        error = L.s("התרגום נעצר כי העורך נסגר.")
    }

    func cancel() {
        guard let flag = flag else { return }
        flag.off()
        task?.cancel()
        end(flag)
    }
}
