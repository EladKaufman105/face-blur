// The subtitle text fields' drafts. A field writes what was typed when it is left; anything that changes the subtitles
// (`SubsSession.apply` / `tryApply`, undo, redo), saves them (SRT, export) or leaves the editor writes it first, so typed
// text is never dropped; and a line changed from outside starts the draft over, so an old draft is never written over a
// newer line.
import SwiftUI

/// What a field holds, and the stored text it started from.
struct CueDraft: Equatable {
    var text: String
    private(set) var base: String

    init(_ stored: String) {
        text = stored
        base = stored
    }

    /// The stored text is no longer the one the draft started from.
    func stale(_ stored: String) -> Bool { stored != base }

    /// The stored text changed from outside: the draft starts over from it.
    mutating func follow(_ stored: String) {
        if !stale(stored) { return }
        text = stored
        base = stored
    }

    /// What to write now; nil when the person changed nothing, or the line changed under the draft.
    mutating func take(stored: String) -> String? {
        if stale(stored) {
            follow(stored)
            return nil
        }
        if text == base { return nil }
        base = text
        return text
    }
}

extension View {
    /// Keeps a field's draft on the stored text (nil: the line is gone). It watches for the two being apart, not for the
    /// stored text changing: one action can write the draft and undo it, and the stored text then looks unchanged.
    func followsStoredText(_ stored: String?, _ draft: Binding<CueDraft>) -> some View {
        onChange(of: stored.map { draft.wrappedValue.stale($0) } ?? false) { _, apart in
            if apart, let stored { draft.wrappedValue.follow(stored) }
        }
    }
}

/// The fields on screen, so that an action outside them can have their text written before it runs.
final class PendingTextEdits {
    static let shared = PendingTextEdits()
    private var commits: [UUID: () -> Void] = [:]

    func register(_ id: UUID, _ commit: @escaping () -> Void) { commits[id] = commit }
    func remove(_ id: UUID) { commits[id] = nil }

    /// A field is writing: its own change must not write the fields again from inside it.
    private var writing = false

    func flush() {
        if writing { return }
        write { for commit in Array(commits.values) { commit() } }
    }

    /// Runs a field's own write.
    func write(_ body: () -> Void) {
        let was = writing
        writing = true
        defer { writing = was }
        body()
    }
}
