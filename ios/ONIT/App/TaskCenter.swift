// Background tasks, shown in the editor's ONE status strip (progress, cancel). A task belongs to the app (and,
// when it has one, a project), not to the editor view: leaving the editor does not stop a task by itself. A
// feature decides: face detection cancels when the editor is left (EditorModel.close), a later feature may let its
// task go on and come back to it.
import SwiftUI

enum TaskKind: String {
    case faces, subtitles, sound, picture, cut, download, other

    /// The group whose color the task is drawn in.
    var group: EditorGroup? {
        switch self {
        case .faces: return .faces
        case .subtitles: return .subs
        case .sound: return .sound
        case .picture: return .picture
        case .cut: return .edit
        case .download, .other: return nil
        }
    }
}

struct ActiveTask: Identifiable {
    /// One per running job; starting a task with an id that exists replaces it.
    var id: String
    var projectID: UUID?
    var kind: TaskKind
    /// What it is doing, already in the user's language.
    var title: String
    /// 0...1, or nil when not known (the strip shows a spinner).
    var progress: Double?
    var cancel: (() -> Void)?
    /// Waiting, not working (the paused batch): it does not ask to go on in the background.
    var paused: Bool = false
    /// Expected to take a while: the background task is asked for at once, not only once the work has lasted a moment.
    var long: Bool = false
}

final class TaskCenter: ObservableObject {
    @Published private(set) var tasks: [ActiveTask] = []
    /// Told after every change (the app's one mirrors them into the background task, App/BackgroundWork.swift).
    private let changed: ((TaskCenter) -> Void)?

    init(changed: ((TaskCenter) -> Void)? = nil) {
        self.changed = changed
    }

    /// Adds the task, or replaces the one with the same id. Call on the main thread.
    func set(_ task: ActiveTask) {
        if let i = tasks.firstIndex(where: { $0.id == task.id }) {
            tasks[i] = task
        } else {
            tasks.append(task)
        }
        changed?(self)
    }

    func update(_ id: String, title: String? = nil, progress: Double?) {
        guard let i = tasks.firstIndex(where: { $0.id == id }) else { return }
        if let t = title { tasks[i].title = t }
        tasks[i].progress = progress
        changed?(self)
    }

    func remove(_ id: String) {
        tasks.removeAll { $0.id == id }
        changed?(self)
    }

    /// The tasks of one project, and those that belong to no project, oldest first.
    func tasks(for project: UUID) -> [ActiveTask] {
        tasks.filter { $0.projectID == nil || $0.projectID == project }
    }
}
