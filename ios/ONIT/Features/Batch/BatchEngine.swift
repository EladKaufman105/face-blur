// The batch's state machine: the videos one after the other, each one processed and then (only if every protective step
// finished) exported. The work itself is behind `BatchWorker`, so the rules are testable with fake jobs.
//
// PRIVACY, fail closed: a video is exported only when the worker says all protective steps are in its edit AND no failure
// was reported AND the run was not stopped. Everything else is "failed" / "needs review" and no file is made.
import Foundation
import Combine

struct BatchProcessResult {
    var failures: [String] = []
    var notes: [String] = []
    var faceCheck = false
    var noFaces = false
    var cancelled = false
    /// A step that does not protect did not run to its end (the video could be saved without it).
    var stepFailed = false
    /// The worker checked the edit itself (BatchGate): every protective step is in it.
    var mayExport = false
}

enum BatchExportResult: Equatable {
    case saved
    case failed(String)
    case cancelled
}

@MainActor
protocol BatchWorker: AnyObject {
    /// Imports (or finds) the project, applies the template and waits for every step.
    func process(_ item: BatchItem, projectReady: @escaping (UUID) -> Void, progress: @escaping (String, Double) -> Void) async -> BatchProcessResult
    /// The single-project export (ExportPlan / ExportModel) to Photos. Only called after a clean `process`.
    func export(_ item: BatchItem, progress: @escaping (Double) -> Void) async -> BatchExportResult
    /// Stops the step that runs now.
    func cancelCurrent()
    /// The item is done with: release what was held for it.
    func release(_ item: BatchItem)
}

@MainActor
final class BatchEngine: ObservableObject {
    enum State: Equatable {
        case idle
        case running
        /// The app left the foreground (iOS suspends it): the video being made starts again from the start on return.
        case paused
        case done
    }

    @Published private(set) var record: BatchRecord
    @Published private(set) var state: State = .idle
    /// 0...1 of the video being made (its step's own progress).
    @Published private(set) var stepProgress: Double = 0
    let settings: TemplateSettings
    private let worker: BatchWorker
    private let persist: (BatchRecord) -> Void

    private enum Stop { case none, pause, cancelAll, skip }
    private var stop = Stop.none
    private var current: UUID?
    private var looping = false
    private let app: AppFront
    /// Taken when the video being made started.
    private var mark: AppFront.Mark

    init(record: BatchRecord, settings: TemplateSettings, worker: BatchWorker, app: AppFront = .shared,
         persist: @escaping (BatchRecord) -> Void) {
        self.app = app
        mark = app.mark()
        self.record = record
        self.settings = settings
        self.worker = worker
        self.persist = persist
    }

    var isRunning: Bool { return state == .running }

    private func index(_ id: UUID) -> Int? { return record.items.firstIndex { $0.id == id } }

    private func change(_ id: UUID, save: Bool = true, _ f: (inout BatchItem) -> Void) {
        guard let i = index(id) else { return }
        var r = record
        f(&r.items[i])
        record = r
        if save { persist(r) }
    }

    // MARK: Controls

    /// Starts (or goes on): interrupted videos start again from the start, waiting ones in order.
    func run() async {
        guard !looping else { return }
        looping = true
        defer { looping = false }
        stop = .none
        state = .running
        for i in record.items.indices where record.items[i].status == .interrupted {
            record.items[i].status = .waiting
        }
        persist(record)
        while let next = record.items.first(where: { $0.status == .waiting }) {
            if stop == .cancelAll { break }
            if stop == .pause { break }
            await handle(next.id)
            if stop == .pause { break }
        }
        if stop == .cancelAll {
            var r = record
            for i in r.items.indices where !r.items[i].status.isFinished {
                r.items[i].status = .skipped
                r.items[i].phase = nil
            }
            r.cancelled = true
            r.finished = true
            record = r
            state = .done
            persist(r)
            return
        }
        if stop == .pause {
            state = .paused
            persist(record)
            return
        }
        var r = record
        r.finished = !r.hasUnfinished
        record = r
        state = .done
        persist(r)
    }

    /// The app left the foreground: stop the step, nothing is exported, the video is marked interrupted.
    func pause() {
        guard state == .running else { return }
        switch stop {
        case .cancelAll:
            // The batch is ending: a pause would bring it back on return.
            return
        case .skip:
            // The video being skipped stays skipped: marked now, then the rest pauses.
            if let id = current { change(id) { $0.status = .skipped; $0.phase = nil } }
        case .none, .pause:
            break
        }
        stop = .pause
        worker.cancelCurrent()
    }

    /// Cancels the whole batch: the video being made is not exported, the others are skipped.
    func cancelAll() {
        if state == .running {
            stop = .cancelAll
            worker.cancelCurrent()
        } else if state != .done {
            stop = .cancelAll
            var r = record
            for i in r.items.indices where !r.items[i].status.isFinished { r.items[i].status = .skipped }
            r.cancelled = true
            r.finished = true
            record = r
            state = .done
            persist(r)
        }
    }

    /// Leaves one video out.
    func skip(_ id: UUID) {
        guard let i = index(id) else { return }
        if current == id, record.items[i].status.isBusy {
            stop = .skip
            worker.cancelCurrent()
        } else if !record.items[i].status.isFinished {
            change(id) { $0.status = .skipped; $0.phase = nil }
        }
    }

    // MARK: One video

    private func handle(_ id: UUID) async {
        guard let start = record.items.first(where: { $0.id == id }) else { return }
        current = id
        stepProgress = 0
        mark = app.mark()
        change(id) { $0.status = .importing; $0.phase = nil; $0.failures = []; $0.notes = []; $0.faceCheck = false }
        let result = await worker.process(start, projectReady: { [weak self] pid in
            self?.change(id) { $0.projectID = pid }
        }, progress: { [weak self] phase, p in
            guard let self = self else { return }
            self.stepProgress = p
            if let i = self.index(id), self.record.items[i].status != .skipped, self.record.items[i].status != .working || self.record.items[i].phase != phase {
                self.change(id, save: false) { $0.status = .working; $0.phase = phase }
            }
        })
        let item = record.items.first(where: { $0.id == id }) ?? start
        defer {
            current = nil
            worker.release(item)
        }
        // A stop that came while it ran: nothing is exported.
        switch stop {
        case .pause:
            change(id) { if $0.status != .skipped { $0.status = .interrupted }; $0.phase = nil }
            return
        case .cancelAll:
            change(id) { $0.status = .skipped; $0.phase = nil }
            return
        case .skip:
            stop = .none
            change(id) { $0.status = .skipped; $0.phase = nil }
            return
        case .none:
            break
        }
        let lost = !result.failures.isEmpty || result.cancelled || !result.mayExport
        if (lost || result.stepFailed) && interruptedByBackground(id) { return }
        change(id) { $0.notes = result.notes; $0.faceCheck = result.faceCheck }
        if lost {
            var why = result.failures
            if why.isEmpty { why = [L.s("שלב של התבנית לא הסתיים, ולכן הסרטון לא נשמר.")] }
            change(id) { $0.status = .failed; $0.failures = why; $0.phase = nil }
            return
        }
        if BatchGate.isNoFacesOnly(settings: settings, noFaces: result.noFaces) {
            change(id) { $0.status = .noFaces; $0.phase = nil }
            return
        }
        change(id) { $0.status = .exporting; $0.phase = nil }
        stepProgress = 0
        let out = await worker.export(item, progress: { [weak self] p in self?.stepProgress = p })
        // Already in Photos: it is saved whatever stop came meanwhile (marked interrupted it would be exported again, twice in Photos).
        if case .saved = out {
            change(id) { $0.status = .saved }
            if case .skip = stop { stop = .none }
            return
        }
        switch stop {
        case .pause:
            change(id) { if $0.status != .skipped { $0.status = .interrupted } }
            return
        case .cancelAll:
            change(id) { $0.status = .skipped }
            return
        case .skip:
            stop = .none
            change(id) { $0.status = .skipped }
            return
        case .none:
            break
        }
        if interruptedByBackground(id) { return }
        switch out {
        case .saved:
            change(id) { $0.status = .saved }
        case .failed(let m):
            change(id) { $0.status = .failed; $0.failures = [m.isEmpty ? L.s("הייצוא נכשל") : m] }
        case .cancelled:
            change(id) { $0.status = .failed; $0.failures = [L.s("הייצוא בוטל")] }
        }
    }

    /// The safety net of the background (iOS 26): a step or an export that did not work out while the app was in the
    /// background is an interruption, not a failure. Still in the background: the batch pauses, as `pause()` does.
    /// Already back: the video is made again at once. Never a success: nothing is exported or skipped here.
    private func interruptedByBackground(_ id: UUID) -> Bool {
        guard app.wasInBackground(since: mark) else { return false }
        if app.inBackground {
            stop = .pause
            change(id) { $0.status = .interrupted; $0.phase = nil }
        } else {
            change(id) { $0.status = .waiting; $0.phase = nil }
        }
        return true
    }
}
