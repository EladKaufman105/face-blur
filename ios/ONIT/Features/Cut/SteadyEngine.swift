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

    @Published private(set) var phase: Phase = .idle
    @Published private(set) var progress: Double = 0
    /// Bumped whenever a result appears, so views that show it redraw.
    @Published private(set) var revision = 0

    private var projectID: UUID?
    private var motion: SteadyMotion?
    private var results: [Int: SteadyResult] = [:]
    private var cancelFlag: SteadyCancel?
    private var generation = 0

    static let cacheName = "steady-motion.json"

    // MARK: Asking

    /// The result for a level, if it is there.
    func result(level: Int) -> SteadyResult? { results[level] }

    /// Asks for the work the edit needs, from anywhere (a view body, a hook): done a moment later on the main thread.
    func request(_ model: EditorModel) {
        DispatchQueue.main.async { [weak self, weak model] in
            guard let self = self, let model = model else { return }
            self.ensure(model)
        }
    }

    /// Makes sure the edit's strength has its path: loads the cache, computes the path, or starts the measuring.
    func ensure(_ model: EditorModel) {
        attach(model)
        let level = model.edit.steadyLevel
        if level <= 0 || results[level] != nil { return }
        if let m = motion {
            compute(level: level, from: m, model: model)
            return
        }
        if phase == .idle { startMeasuring(model) }
    }

    /// After a failure: try the measuring again.
    func retry(_ model: EditorModel) {
        if phase == .failed { phase = .idle }
        ensure(model)
    }

    /// Stops the measuring (the panel turns the stabilizer off).
    func cancel(_ model: EditorModel) {
        cancelFlag?.cancel()
        cancelFlag = nil
        generation += 1
        model.tasks.remove(taskID(model.projectID))
        if phase == .measuring { phase = .idle }
    }

    // MARK: Project

    private func taskID(_ id: UUID) -> String { "steady-\(id.uuidString)" }

    private func attach(_ model: EditorModel) {
        if projectID == model.projectID { return }
        if let old = projectID, phase == .measuring {
            // Another project opened: the old measuring is dropped.
            cancelFlag?.cancel()
            model.tasks.remove(taskID(old))
        }
        generation += 1
        projectID = model.projectID
        results = [:]
        motion = nil
        phase = .idle
        progress = 0
        SteadyStore.shared.reset(times: [])
        if let m = SteadyEngine.loadCache(videoURL: model.videoURL) {
            motion = m
            SteadyStore.shared.reset(times: m.times)
        }
    }

    // MARK: Computing

    private func compute(level: Int, from m: SteadyMotion, model: EditorModel) {
        let r: SteadyResult
        if let p = SteadyMath.steady(motion: m.motion, cuts: m.cuts, aspect: m.aspect, fps: m.fps, level: level) {
            r = .path(p)
        } else {
            r = .nothing
        }
        results[level] = r
        SteadyStore.shared.set(level: level, r)
        revision += 1
        // The picture on screen is drawn again with the new path, and the alerts and blockers are asked again.
        model.player.refreshFrame()
        model.objectWillChange.send()
    }

    // MARK: Measuring

    private func startMeasuring(_ model: EditorModel) {
        let flag = SteadyCancel()
        cancelFlag = flag
        generation += 1
        let myGeneration = generation
        phase = .measuring
        progress = 0
        let url = model.videoURL
        let pid = model.projectID
        let tasks = model.tasks
        let id = taskID(pid)
        tasks.set(ActiveTask(id: id, projectID: pid, kind: .cut, title: L.s("מודד את תנועת המצלמה…"), progress: 0,
                             cancel: { [weak self, weak model] in
                                 guard let self = self, let model = model else { return }
                                 self.cancel(model)
                                 // Without the measure there is nothing to steady: back to off, as the web does.
                                 if self.motion == nil && model.edit.steadyLevel > 0 {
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
                        self?.progress = f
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
                tasks.remove(id)
                guard let self = self, self.generation == myGeneration, self.projectID == pid else { return }
                self.cancelFlag = nil
                if let m = result {
                    self.motion = m
                    SteadyStore.shared.reset(times: m.times)
                    self.results = [:]
                    self.phase = .idle
                    if let model = model { self.ensure(model) }
                    self.revision += 1
                } else {
                    self.phase = failure ? .failed : .idle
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
