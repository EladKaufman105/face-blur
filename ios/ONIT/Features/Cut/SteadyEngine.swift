// The stabilizer's background work and its per-project cache. One shared engine (the editor shows one project at a time):
//  - the motion of the video is measured once, in a background task shown in the status strip, and cached in the project's
//    folder (`steady-motion.json`, keyed by the video file), so reopening the project costs nothing;
//  - the path for the chosen strength is computed from it in a moment (SteadyMath) and handed to SteadyStore, which the
//    render stage reads.
// While the motion is not ready the preview shows the unsteadied picture and the export is blocked (CutFeature).
import Foundation
import SwiftUI

final class SteadyCancel {
    private let lock = NSLock()
    private var flag = false
    var cancelled: Bool {
        lock.lock()
        defer { lock.unlock() }
        return flag
    }
    func cancel() {
        lock.lock()
        flag = true
        lock.unlock()
    }
}

final class SteadyEngine: ObservableObject {
    static let shared = SteadyEngine()

    enum Phase: Equatable {
        case idle
        case measuring
        case failed
    }

    /// One project's measuring state. Every project has its own: opening, measuring or exporting one never resets or
    /// cancels another's.
    private final class State {
        var motion: SteadyMotion?
        var results: [Int: SteadyResult] = [:]
        var cancelFlag: SteadyCancel?
        var generation = 0
        var phase: Phase = .idle
        var progress: Double = 0
    }

    /// Bumped whenever something changes, so views that show it redraw.
    @Published private(set) var revision = 0

    private var states: [UUID: State] = [:]

    static let cacheName = "steady-motion.json"

    /// The key of a project's entries in `SteadyStore` (and `RenderResources.projectKey`).
    static func storeKey(_ project: UUID) -> String { project.uuidString }

    // MARK: Asking

    func phase(for project: UUID) -> Phase { states[project]?.phase ?? .idle }

    func progress(for project: UUID) -> Double { states[project]?.progress ?? 0 }

    /// The result for a level of this project, if it is there.
    func result(level: Int, for project: UUID) -> SteadyResult? { states[project]?.results[level] }

    /// Asks for the work the edit needs, from anywhere (a view body, a hook): done a moment later on the main thread.
    func request(_ model: EditorModel) {
        DispatchQueue.main.async { [weak self, weak model] in
            guard let self = self, let model = model else { return }
            self.ensure(model)
        }
    }

    /// Makes sure the edit's strength has its path: loads the cache, computes the path, or starts the measuring.
    func ensure(_ model: EditorModel) {
        let st = state(for: model)
        let level = model.edit.steadyLevel
        if level <= 0 || st.results[level] != nil { return }
        if let m = st.motion {
            compute(level: level, from: m, model: model, st: st)
            return
        }
        if st.phase == .idle { startMeasuring(model, st) }
    }

    /// After a failure: try the measuring again.
    func retry(_ model: EditorModel) {
        let st = state(for: model)
        if st.phase == .failed { st.phase = .idle }
        ensure(model)
    }

    /// Stops this project's measuring (the panel turns the stabilizer off).
    func cancel(_ model: EditorModel) {
        guard let st = states[model.projectID] else { return }
        st.cancelFlag?.cancel()
        st.cancelFlag = nil
        st.generation += 1
        model.tasks.remove(taskID(model.projectID))
        if st.phase == .measuring { st.phase = .idle }
        revision += 1
    }

    // MARK: Project

    private func taskID(_ id: UUID) -> String { "steady-\(id.uuidString)" }

    private func state(for model: EditorModel) -> State {
        if let st = states[model.projectID] { return st }
        let st = State()
        states[model.projectID] = st
        let key = SteadyEngine.storeKey(model.projectID)
        SteadyStore.shared.reset(key: key, times: [])
        if let m = SteadyEngine.loadCache(videoURL: model.videoURL) {
            st.motion = m
            SteadyStore.shared.reset(key: key, times: m.times)
        }
        return st
    }

    // MARK: Computing

    private func compute(level: Int, from m: SteadyMotion, model: EditorModel, st: State) {
        let r: SteadyResult
        if let p = SteadyMath.steady(motion: m.motion, cuts: m.cuts, aspect: m.aspect, fps: m.fps, level: level) {
            r = .path(p)
        } else {
            r = .nothing
        }
        st.results[level] = r
        SteadyStore.shared.set(key: SteadyEngine.storeKey(model.projectID), level: level, r)
        revision += 1
        // The picture on screen is drawn again with the new path, and the alerts and blockers are asked again.
        model.player.refreshFrame()
        model.objectWillChange.send()
    }

    // MARK: Measuring

    private func startMeasuring(_ model: EditorModel, _ st: State) {
        let flag = SteadyCancel()
        st.cancelFlag = flag
        st.generation += 1
        let myGeneration = st.generation
        st.phase = .measuring
        st.progress = 0
        revision += 1
        let url = model.videoURL
        let pid = model.projectID
        let tasks = model.tasks
        let id = taskID(pid)
        tasks.set(ActiveTask(id: id, projectID: pid, kind: .cut, title: L.s("מודד את תנועת המצלמה…"), progress: 0,
                             cancel: { [weak self, weak model] in
                                 guard let self = self, let model = model else { return }
                                 self.cancel(model)
                                 // Without the measure there is nothing to steady: back to off, as the web does.
                                 if self.states[pid]?.motion == nil && model.edit.steadyLevel > 0 {
                                     model.mutate(L.s("ייצוב")) { e in
                                         var c = e.cut ?? CutEdit()
                                         c.steady = 0
                                         e.cut = c
                                     }
                                 }
                             }))
        UIApplication.shared.isIdleTimerDisabled = true
        Task.detached(priority: .utility) { [weak self, weak model] in
            var result: SteadyMotion?
            var failure = false
            do {
                result = try SteadyMeasure.run(url: url, progress: { f in
                    DispatchQueue.main.async {
                        tasks.update(id, progress: f)
                        if let st = self?.states[pid], st.generation == myGeneration { st.progress = f }
                        self?.revision += 1
                    }
                }, isCancelled: { flag.cancelled })
            } catch SteadyError.cancelled {
                result = nil
            } catch {
                failure = true
            }
            if let m = result { SteadyEngine.saveCache(m, videoURL: url) }
            await MainActor.run {
                UIApplication.shared.isIdleTimerDisabled = false
                guard let self = self, let st = self.states[pid], st.generation == myGeneration else {
                    tasks.remove(id)
                    return
                }
                tasks.remove(id)
                st.cancelFlag = nil
                if let m = result {
                    st.motion = m
                    SteadyStore.shared.reset(key: SteadyEngine.storeKey(pid), times: m.times)
                    st.results = [:]
                    st.phase = .idle
                    if let model = model { self.ensure(model) }
                    self.revision += 1
                } else {
                    st.phase = failure ? .failed : .idle
                    self.revision += 1
                    model?.objectWillChange.send()
                }
            }
        }
    }

    // MARK: Cache

    private static func cacheURL(_ videoURL: URL) -> URL {
        videoURL.deletingLastPathComponent().appendingPathComponent(cacheName)
    }

    static func loadCache(videoURL: URL) -> SteadyMotion? {
        guard let data = try? Data(contentsOf: cacheURL(videoURL)),
              let m = try? JSONDecoder().decode(SteadyMotion.self, from: data),
              m.key == SteadyMeasure.key(of: videoURL), m.motion.count == 2 * m.times.count else { return nil }
        return m
    }

    static func saveCache(_ m: SteadyMotion, videoURL: URL) {
        guard let data = try? JSONEncoder().encode(m) else { return }
        try? data.write(to: cacheURL(videoURL), options: .atomic)
    }
}
