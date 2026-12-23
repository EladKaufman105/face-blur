// What is running for a PROJECT that the export must wait for (a re-run of the face detection, a hand-placed blur's
// following, a template being applied, a people pass). Keyed by project, lock protected: a session adds and removes only
// its own tokens, so a batch's headless session (or an old editor's shutdown) can never clear another project's block.
import Foundation

enum ProjectBusyReason: String {
    case rerun, follow, template, people
}

enum ProjectBusy {
    private static let lock = NSLock()
    private static var entries: [UUID: (project: UUID, reason: ProjectBusyReason)] = [:]

    /// Marks `project` busy for `reason`; keep the token and pass it to `end`.
    static func begin(_ project: UUID, _ reason: ProjectBusyReason) -> UUID {
        let token = UUID()
        lock.lock()
        entries[token] = (project, reason)
        lock.unlock()
        return token
    }

    /// Ends one entry (nil or an unknown token: nothing). Never touches another session's entries.
    static func end(_ token: UUID?) {
        guard let token = token else { return }
        lock.lock()
        entries[token] = nil
        lock.unlock()
    }

    static func isBusy(_ project: UUID?, _ reason: ProjectBusyReason) -> Bool {
        guard let project = project else { return false }
        lock.lock()
        defer { lock.unlock() }
        return entries.values.contains { $0.project == project && $0.reason == reason }
    }

    static func reasons(_ project: UUID?) -> Set<ProjectBusyReason> {
        guard let project = project else { return [] }
        lock.lock()
        defer { lock.unlock() }
        return Set(entries.values.filter { $0.project == project }.map { $0.reason })
    }

    /// For tests.
    static func clearAll() {
        lock.lock()
        entries.removeAll()
        lock.unlock()
    }
}
