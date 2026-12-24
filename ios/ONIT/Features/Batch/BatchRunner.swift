// The batch belongs to the APP, not to the batch screen: this object runs it (one at a time), shows it in the status
// strip (TaskCenter), keeps running when the person leaves the batch screen while the app is in front, and saves its
// record after every change.
//
// The background: on iOS 26 the system may let the work go on (App/BackgroundWork.swift), and then the batch goes on.
// Otherwise (iOS 17-25, or the system did not grant it or stopped it) iOS suspends the app a moment after it leaves the
// front, and nothing here can run then. So when the app leaves the front the step that runs is stopped, the video being made is marked "interrupted" (nothing of it was
// exported) and the batch pauses; on return it goes on and the interrupted video starts again from its start. If the
// system ended the app, the record on disk shows the batch as interrupted and the person can go on from the Projects folder.
import Foundation
import Combine
import UIKit

enum BatchScreen: Identifiable, Equatable {
    case setup
    case queue(UUID)

    var id: String {
        switch self {
        case .setup: return "setup"
        case .queue(let u): return "queue-" + u.uuidString
        }
    }
}

@MainActor
final class BatchRunner: ObservableObject {
    static let shared = BatchRunner()

    /// The batch that runs (or is paused / just finished and not yet closed).
    @Published private(set) var engine: BatchEngine?
    /// Every batch on disk, newest first (the Projects folders).
    @Published private(set) var records: [BatchRecord] = []
    /// The batch screen that is open (the home screen presents it).
    @Published var screen: BatchScreen?

    private weak var store: ProjectStore?
    private weak var tasks: TaskCenter?
    private var bag = Set<AnyCancellable>()
    private var notes: [NSObjectProtocol] = []
    private var job: Task<Void, Never>?
    private var made: (ProjectStore, TaskCenter)?
    /// Builds the worker (tests give a fake one).
    var makeWorker: (BatchRecord, TemplateSettings) -> BatchWorker? = { _, _ in nil }
    /// Where the learned speeds are kept (tests give nil).
    var speedStore: UserDefaults? = .standard
    /// (tests say it themselves)
    var isAppActive: @MainActor () -> Bool = { UIApplication.shared.applicationState == .active }

    private static let taskID = "batch"

    init() {
        let nc = NotificationCenter.default
        notes.append(nc.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { [weak self] _ in
            Task { @MainActor in
                if !BackgroundWork.isHeld { self?.engine?.pause() }
            }
        })
        notes.append(nc.addObserver(forName: BackgroundWork.stopped, object: nil, queue: .main) { [weak self] _ in
            Task { @MainActor in
                if AppFront.shared.inBackground { self?.engine?.pause() }
            }
        })
        notes.append(nc.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { [weak self] _ in
            Task { @MainActor in self?.resumeIfPaused() }
        })
    }

    /// The app gives its store and status strip once.
    func attach(store: ProjectStore, tasks: TaskCenter) {
        guard self.store == nil else { return }
        self.store = store
        self.tasks = tasks
        makeWorker = { [weak store, weak tasks] rec, settings in
            guard let s = store, let t = tasks else { return nil }
            return BatchProjectWorker(store: s, tasks: t, settings: settings, folder: rec.folder)
        }
        reloadRecords()
    }

    func reloadRecords() {
        var list = BatchFiles.loadAll()
        // A record that was running when the app ended: its busy video is "interrupted" (nothing exported).
        let runningID = engine?.record.id
        for i in list.indices where list[i].id != runningID && list[i].hasUnfinished {
            for k in list[i].items.indices where list[i].items[k].status.isBusy { list[i].items[k].status = .interrupted }
        }
        list.sort { $0.at > $1.at }
        records = list
    }

    // MARK: State

    /// A batch is running (or paused, waiting for the app to come back): no second one starts and the entry is hidden.
    var isBusy: Bool {
        guard let e = engine else { return false }
        // (idle: made and about to run: already a batch, a second one is refused)
        return e.state != .done
    }

    var activeID: UUID? { return isBusy ? engine?.record.id : nil }

    /// The batch with this folder id is running now: its folder and projects cannot be renamed, deleted or opened.
    func isLocked(batch id: UUID) -> Bool { return activeID == id }

    func isLocked(project: Project) -> Bool {
        guard let b = project.batch else { return false }
        return isLocked(batch: b.id)
    }

    /// The record to show: the live one while it runs, else the saved one.
    func record(_ id: UUID) -> BatchRecord? {
        if let e = engine, e.record.id == id { return e.record }
        return records.first { $0.id == id }
    }

    // MARK: Start

    /// Starts a batch. Refused (false) while another one runs.
    @discardableResult
    func start(_ record: BatchRecord) -> Bool {
        guard !isBusy else { return false }
        guard let t = record.template else { return false }
        return begin(record: record, settings: BatchRunner.settings(of: t))
    }

    /// Goes on with a batch that is on disk and not finished (the app was ended, or it was paused).
    @discardableResult
    func resume(_ id: UUID) -> Bool {
        // (a paused batch counts as busy: asked first)
        if let e = engine, e.record.id == id, e.state == .paused {
            resumeIfPaused()
            return true
        }
        guard !isBusy else { return false }
        guard let rec = records.first(where: { $0.id == id }), rec.hasUnfinished, let t = rec.template else { return false }
        return begin(record: rec, settings: BatchRunner.settings(of: t))
    }

    /// The settings a batch runs with: the template over the neutral ones (blur ON unless the template says none).
    nonisolated static func settings(of t: Template) -> TemplateSettings {
        return TemplateSettings.apply(t, to: TemplateSettings.neutral(hebrewUI: L.current == .he))
    }

    /// The gate and the wiring, with a worker given (the tests' entry).
    @discardableResult
    func begin(record: BatchRecord, settings: TemplateSettings, worker: BatchWorker? = nil) -> Bool {
        guard !isBusy else { return false }
        guard let w = worker ?? makeWorker(record, settings) else { return false }
        // A given worker is a test's: nothing is learned from it.
        let e = BatchEngine(record: record, settings: settings, worker: w, speedStore: worker == nil ? speedStore : nil, persist: { [weak self] r in
            BatchFiles.save(r)
            self?.recordChanged(r)
        })
        engine = e
        bag.removeAll()
        e.objectWillChange
            .sink { [weak self] _ in
                Task { @MainActor in self?.refreshTask() }
                self?.objectWillChange.send()
            }
            .store(in: &bag)
        BatchFiles.save(record)
        recordChanged(record)
        refreshTask()
        job = Task { [weak self] in
            await e.run()
            self?.engineStopped()
        }
        return true
    }

    private func recordChanged(_ r: BatchRecord) {
        if let i = records.firstIndex(where: { $0.id == r.id }) { records[i] = r } else { records.insert(r, at: 0) }
    }

    private func engineStopped() {
        refreshTask()
        objectWillChange.send()
        // The app may be back already: it became active before the stop had unwound, so nothing else would go on.
        if let e = engine, BatchRunner.mustResume(state: e.state, appActive: isAppActive()) { resumeIfPaused() }
    }

    /// A batch pauses only for the background: paused with the app active, it goes on.
    nonisolated static func mustResume(state: BatchEngine.State, appActive: Bool) -> Bool {
        return state == .paused && appActive
    }

    private func resumeIfPaused() {
        guard let e = engine, e.state == .paused else { return }
        job = Task { [weak self] in
            await e.run()
            self?.engineStopped()
        }
        refreshTask()
    }

    func renameRecord(_ id: UUID, to name: String) {
        guard var r = records.first(where: { $0.id == id }) else { return }
        r.name = name
        BatchFiles.save(r)
        recordChanged(r)
    }

    func removeRecord(_ id: UUID) {
        BatchFiles.remove(id)
        records.removeAll { $0.id == id }
        // Its results are gone with it: the home screen's banner too.
        if engine?.record.id == id { close() }
    }

    /// Leaves the finished (or cancelled) batch screen: the engine is let go.
    func close() {
        guard !isBusy else { return }
        engine = nil
        bag.removeAll()
        refreshTask()
        objectWillChange.send()
    }

    func cancel() {
        engine?.cancelAll()
    }

    // MARK: Status strip

    private func refreshTask() {
        guard let tasks = tasks else { return }
        guard let e = engine, e.state == .running || e.state == .paused else {
            tasks.remove(BatchRunner.taskID)
            return
        }
        let r = e.record
        let n = r.items.count
        let at = min(n, r.doneCount + 1)
        let frac = e.overallProgress
        let title = e.state == .paused
            ? L.s("העיבוד מושהה") + " · \(at)/\(n)"
            : L.s("מעבד סרטונים · %d מתוך %d", at, n)
        tasks.set(ActiveTask(id: BatchRunner.taskID, projectID: nil, kind: .other, title: title, progress: min(1, frac), cancel: { [weak self] in
            self?.cancel()
        }, paused: e.state == .paused, long: true))
    }
}
