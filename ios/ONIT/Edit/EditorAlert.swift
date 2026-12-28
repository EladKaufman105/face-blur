import Foundation

/// A button on an alert: what fixes it. `run` is given the editor so it can start a task, open a group or change the edit.
struct AlertAction: Identifiable, Equatable {
    var id: String
    var title: String
    var run: (EditorModel) -> Void

    static func == (a: AlertAction, b: AlertAction) -> Bool {
        a.id == b.id && a.title == b.title
    }
}

/// A line of the editor's alert strip, and (for a blocker) the reason an export cannot run.
/// The text is already in the user's language (build it with `L.s`).
struct EditorAlert: Identifiable, Equatable {
    enum Severity: Equatable {
        /// Something to look at (the export is allowed).
        case notice
        /// A privacy gate or a failure (a stronger color; as an export blocker it stops the export).
        case blocking
    }

    var id: String
    var severity: Severity
    var message: String
    var actions: [AlertAction] = []
    /// The alert can be closed: an X at the end of its headline (only a reminder, never a privacy gate).
    var close: AlertAction? = nil
}
