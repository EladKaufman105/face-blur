// The subtitle text fields' drafts. A field writes what was typed when it is left; an action that changes the line
// (split, merge, a new edge, undo) writes it first, and a line changed from outside starts the draft over, so an old
// draft is never written over a newer line.
import Foundation

/// What a field holds, and the stored text it started from.
struct CueDraft: Equatable {
    var text: String
    private(set) var base: String

    init(_ stored: String) {
        text = stored
        base = stored
    }

    /// The stored text changed from outside: the draft starts over from it.
    mutating func follow(_ stored: String) {
        if stored == base { return }
        text = stored
        base = stored
    }

    /// What to write now; nil when the person changed nothing, or the line changed under the draft.
    mutating func take(stored: String) -> String? {
        if stored != base {
            follow(stored)
            return nil
        }
        if text == base { return nil }
        base = text
        return text
    }
}

/// The fields on screen, so that an action outside them can have their text written before it runs.
final class PendingTextEdits {
    static let shared = PendingTextEdits()
    private var commits: [UUID: () -> Void] = [:]

    func register(_ id: UUID, _ commit: @escaping () -> Void) { commits[id] = commit }
    func remove(_ id: UUID) { commits[id] = nil }
    func flush() {
        for commit in Array(commits.values) { commit() }
    }
}
