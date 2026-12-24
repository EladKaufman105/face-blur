// Folders in Projects: the projects of a batch are shown together, in one folder (additive over ProjectStore).
import Foundation

extension ProjectStore {
    /// The projects of their own (not a batch's result): the home screen's list.
    var standalone: [Project] { return projects.filter { $0.batch == nil } }

    func projects(inBatch id: UUID) -> [Project] { return projects.filter { $0.batch?.id == id } }

    /// Renames the folder: every project of the batch carries its name. Refused while the batch runs.
    @MainActor func renameBatch(_ id: UUID, to name: String) {
        let n = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !n.isEmpty, !BatchRunner.shared.isLocked(batch: id) else { return }
        for p in projects(inBatch: id) {
            update(p.id, bumpModified: false) { $0.batch?.name = n }
        }
        BatchRunner.shared.renameRecord(id, to: n)
    }

    /// Deletes the folder: its projects and the batch's record. Refused while the batch runs.
    @MainActor func deleteBatch(_ id: UUID) {
        guard !BatchRunner.shared.isLocked(batch: id) else { return }
        for p in projects(inBatch: id) { delete(p.id) }
        BatchRunner.shared.removeRecord(id)
    }
}
