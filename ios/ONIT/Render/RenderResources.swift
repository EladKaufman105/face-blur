// What one render (a player item's preview, or one export) reads that other work can change meanwhile:
//  - the people masks of a background (files that a new "find people" run replaces),
//  - the stabilizer's path (measured per project),
// plus the failures a stage reports (a background that could not be applied: an export then fails closed).
//
// An EXPORT's resources are pinned when the pipeline is prepared (`pin`): the masks and the path are read once and kept in
// memory, and the stages never read the disk or the shared stores again, so a re-run, another project's measuring or a
// deleted file cannot change what the export draws halfway. The PREVIEW's resources read the live stores (keyed by project).
import Foundation

enum RenderFailure: String {
    /// A people background is on and a frame had no usable matte.
    case background
}

final class RenderResources {
    /// The project (its id string) whose stores the stages read. "" when the render belongs to no project.
    let projectKey: String
    let isExport: Bool
    /// Every frame is drawn without the GPU (an export made in the background, or made again). Set before the render starts.
    var softwareOnly = false
    /// An export without the subtitles drawn in (ExportPrefs.burnSubs). The preview always draws them. Set before the render starts.
    var burnSubs = true

    private let lock = NSLock()
    private var masks: [String: PictureMasks] = [:]
    private var steadyPinned: [Int: (times: [Double], result: SteadyResult)] = [:]
    private var failures: Set<RenderFailure> = []
    private var pinnedKeys: Set<String> = []

    /// Used where no project is known (tests, a plain render).
    static let detached = RenderResources(projectKey: "", isExport: false)

    /// The editor's preview of project `project`: reads the live stores under the key the stabilizer's engine writes them with.
    /// The editor's stage AND the faces overlay's mapping both read the stabilizer from this one object.
    static func preview(project: UUID) -> RenderResources {
        RenderResources(projectKey: SteadyEngine.storeKey(project), isExport: false)
    }

    init(projectKey: String, isExport: Bool) {
        self.projectKey = projectKey
        self.isExport = isExport
    }

    /// An export: reads the masks and the stabilizer's path the edit needs, once, and keeps them.
    func pin(edit: EditModel) {
        guard isExport else { return }
        lock.lock()
        defer { lock.unlock() }
        if let key = edit.picture?.maskKey, edit.picture?.background.active == true, let m = PictureMaskStore.load(key) {
            masks[key] = m
            pinnedKeys.insert(key)
        }
        let level = edit.steadyLevel
        if level > 0, let r = SteadyStore.shared.result(key: projectKey, level: level) {
            steadyPinned[level] = r
        }
    }

    /// The masks of `key`: the pinned ones in an export (never the disk), the stores' in the preview.
    func masks(forKey key: String) -> PictureMasks? {
        lock.lock()
        if let m = masks[key] { lock.unlock(); return m }
        let pinned = isExport
        lock.unlock()
        if pinned { return nil }
        return PictureMaskStore.load(key)
    }

    /// The stabilizer's result for a level: pinned in an export, this project's live one in the preview.
    func steady(level: Int) -> (times: [Double], result: SteadyResult)? {
        lock.lock()
        if let r = steadyPinned[level] { lock.unlock(); return r }
        let pinned = isExport
        lock.unlock()
        if pinned { return nil }
        return SteadyStore.shared.result(key: projectKey, level: level)
    }

    func fail(_ f: RenderFailure) {
        lock.lock()
        failures.insert(f)
        lock.unlock()
    }

    func hasFailed(_ f: RenderFailure) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return failures.contains(f)
    }

    var failed: Bool {
        lock.lock()
        defer { lock.unlock() }
        return !failures.isEmpty
    }
}
