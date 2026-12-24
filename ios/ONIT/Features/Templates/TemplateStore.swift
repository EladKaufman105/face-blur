// The templates, kept as files in Application Support/Templates (as the Android app keeps them in templates/<id>.json):
// `user/<id>.json` for the user's own and `builtin/<id>.json` for the user's changes to a built-in look ("restore the
// original" deletes the file). Each file is the shared template JSON (TemplateCodec), so it can be copied between
// platforms. Reading is forgiving: a file that is not a template is skipped, and the built-ins always work.
import Foundation
import Combine

final class TemplateStore: ObservableObject {
    static let shared = TemplateStore()

    /// The user's own templates, newest first.
    @Published private(set) var user: [Template] = []
    /// The built-in looks as the user changed them (by id).
    @Published private(set) var edits: [String: Template] = [:]
    /// A write failed (no room?): the change lasts until the app closes.
    @Published private(set) var saveFailed = false

    private let root: URL

    init(root: URL? = nil) {
        if let r = root {
            self.root = r
        } else {
            let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            self.root = base.appendingPathComponent("Templates", isDirectory: true)
        }
        reload()
    }

    private func dir(_ name: String) -> URL {
        let d = root.appendingPathComponent(name, isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }

    private static func fileName(_ id: String) -> String {
        let safe = String(id.unicodeScalars.map { u -> Character in
            let ok = (u.value >= 48 && u.value <= 57) || (u.value >= 65 && u.value <= 90) || (u.value >= 97 && u.value <= 122) || u == "." || u == "-" || u == "_"
            return ok ? Character(u) : "_"
        })
        return safe + ".json"
    }

    // MARK: Reading

    func reload() {
        var users: [(Template, Date)] = []
        let ud = dir("user")
        for f in (try? FileManager.default.contentsOfDirectory(at: ud, includingPropertiesForKeys: [.contentModificationDateKey])) ?? [] {
            guard f.pathExtension == "json", let data = try? Data(contentsOf: f), var t = TemplateCodec.decode(data) else { continue }
            t.group = .user
            t.builtIn = false
            let at = (try? f.resourceValues(forKeys: [.contentModificationDateKey]))?.contentModificationDate ?? Date.distantPast
            users.append((t, at))
        }
        users.sort { $0.1 > $1.1 }
        user = users.map { $0.0 }
        var e: [String: Template] = [:]
        let bd = dir("builtin")
        for f in (try? FileManager.default.contentsOfDirectory(at: bd, includingPropertiesForKeys: nil)) ?? [] {
            guard f.pathExtension == "json", let data = try? Data(contentsOf: f), var t = TemplateCodec.decode(data),
                  let base = TemplateBuiltIn.byID(t.id) else { continue }
            t.name = base.name
            t.group = .look
            t.builtIn = true
            e[t.id] = t
        }
        edits = e
    }

    /// The built-in looks, with the user's changes.
    var looks: [Template] { return TemplateBuiltIn.all.map { edits[$0.id] ?? $0 } }

    /// The user's templates, then the built-in looks.
    var all: [Template] { return user + looks }

    func find(_ id: String?) -> Template? {
        guard let id = id else { return nil }
        return all.first { $0.id == id }
    }

    func isEdited(_ id: String) -> Bool { return edits[id] != nil }

    static func newID() -> String { return "u" + String(UUID().uuidString.prefix(8)).lowercased() }

    // MARK: Writing

    private func write(_ t: Template, _ folder: String) {
        let url = dir(folder).appendingPathComponent(TemplateStore.fileName(t.id))
        do {
            try TemplateCodec.encode(t).write(to: url, atomically: true, encoding: .utf8)
            saveFailed = false
        } catch {
            saveFailed = true
        }
    }

    private func remove(_ id: String, _ folder: String) {
        try? FileManager.default.removeItem(at: dir(folder).appendingPathComponent(TemplateStore.fileName(id)))
    }

    /// Saves `t`: a user's template as it is; a built-in look as the user's change of it.
    func save(_ t: Template) {
        if t.builtIn || TemplateBuiltIn.byID(t.id) != nil {
            guard let base = TemplateBuiltIn.byID(t.id) else { return }
            var e = t
            // A built-in keeps its Hebrew name (shown translated) unless the person typed another (Android).
            if e.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { e.name = base.name }
            e.group = .look
            e.builtIn = true
            edits[e.id] = e
            write(e, "builtin")
            return
        }
        var own = t
        own.group = .user
        own.builtIn = false
        let trimmed = String(own.name.trimmingCharacters(in: .whitespacesAndNewlines).prefix(60))
        if !trimmed.isEmpty { own.name = trimmed }
        user = [own] + user.filter { $0.id != own.id }
        write(own, "user")
    }

    func delete(_ id: String) {
        if TemplateBuiltIn.byID(id) != nil { return }
        user.removeAll { $0.id == id }
        remove(id, "user")
    }

    func restore(_ id: String) {
        edits[id] = nil
        remove(id, "builtin")
    }

    func rename(_ id: String, to name: String) {
        let n = String(name.trimmingCharacters(in: .whitespacesAndNewlines).prefix(60))
        guard !n.isEmpty, var t = user.first(where: { $0.id == id }), t.name != n else { return }
        t.name = n
        // The list keeps its order (a rename is not a new template).
        user = user.map { $0.id == id ? t : $0 }
        write(t, "user")
    }

    @discardableResult
    func duplicate(_ id: String, name: String) -> Template? {
        guard let src = find(id) else { return nil }
        let c = src.copy(id: TemplateStore.newID(), name: name)
        save(c)
        return c
    }

    // MARK: Files to share

    /// A template file to share (the same JSON the other platforms read), in the temp folder.
    func exportFile(_ t: Template) -> URL? {
        var base = t.name.isEmpty ? "template" : t.name
        base = base.replacingOccurrences(of: "/", with: "-")
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(base + ".onit-template.json")
        do {
            try TemplateCodec.encode(t).write(to: url, atomically: true, encoding: .utf8)
            return url
        } catch {
            return nil
        }
    }

    /// A template file from another place (or platform), kept as the user's own under a new id (never over another one).
    @discardableResult
    func importFile(_ data: Data) -> Template? {
        guard var t = TemplateCodec.decode(data) else { return nil }
        t.id = TemplateStore.newID()
        t.group = .user
        t.builtIn = false
        if t.name.isEmpty { t.name = L.s("תבנית חדשה") }
        save(t)
        return t
    }
}
