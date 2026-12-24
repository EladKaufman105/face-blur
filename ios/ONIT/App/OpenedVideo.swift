// A video another app handed over (Info.plist CFBundleDocumentTypes): copied into a new project.
import Foundation

enum OpenedVideo {
    /// iOS puts its copy of a shared file in Documents/Inbox (or the temp folder): that copy is the app's to delete,
    /// and it must go, as it is the video with every face in it in a folder the Files app shows.
    static func isOwnCopy(_ url: URL, documents: URL, temporary: URL) -> Bool {
        let path = url.resolvingSymlinksInPath().standardizedFileURL.path
        let inbox = documents.appendingPathComponent("Inbox").resolvingSymlinksInPath().standardizedFileURL.path
        let tmp = temporary.resolvingSymlinksInPath().standardizedFileURL.path
        return path.hasPrefix(inbox + "/") || path.hasPrefix(tmp + "/")
    }

    /// The files being imported now: a sweep leaves them.
    @MainActor private static var taking: Set<String> = []

    /// Inbox files younger than this may be on their way to `take`.
    static let inboxGrace: TimeInterval = 60

    private static func key(_ url: URL) -> String { url.resolvingSymlinksInPath().standardizedFileURL.path }

    /// Deletes what was left in Documents/Inbox (the app was killed while importing): an unblurred original in a folder
    /// the Files app shows. A file that came in just now, one being imported, or one whose age can't be read stays.
    static func sweep(inbox: URL, keeping: Set<String>, now: Date = Date()) {
        let fm = FileManager.default
        let dates: [URLResourceKey] = [.addedToDirectoryDateKey, .creationDateKey]
        for file in (try? fm.contentsOfDirectory(at: inbox, includingPropertiesForKeys: dates)) ?? [] {
            let v = try? file.resourceValues(forKeys: Set(dates))
            guard let came = v?.addedToDirectoryDate ?? v?.creationDate, now.timeIntervalSince(came) > inboxGrace,
                  !keeping.contains(key(file)) else { continue }
            try? fm.removeItem(at: file)
        }
    }

    /// At launch: what is old goes at once; once more after the grace time, for what was left just before this launch.
    @MainActor static func sweepInbox() async {
        let inbox = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("Inbox")
        sweep(inbox: inbox, keeping: taking)
        try? await Task.sleep(nanoseconds: UInt64((inboxGrace + 30) * 1_000_000_000))
        if !Task.isCancelled { sweep(inbox: inbox, keeping: taking) }
    }

    @MainActor
    static func take(_ url: URL, into store: ProjectStore, look: Look, fallbackName: String) async throws -> Project {
        guard url.isFileURL else { throw ProjectStoreError.unreadableVideo }
        let path = key(url)
        taking.insert(path)
        defer { taking.remove(path) }
        let documents = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let own = isOwnCopy(url, documents: documents, temporary: FileManager.default.temporaryDirectory)
        let scoped = url.startAccessingSecurityScopedResource()
        defer {
            if scoped { url.stopAccessingSecurityScopedResource() }
            if own { try? FileManager.default.removeItem(at: url) }
        }
        let ext = url.pathExtension.isEmpty ? "mov" : url.pathExtension
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("import-\(UUID().uuidString).\(ext)")
        defer { try? FileManager.default.removeItem(at: tmp) }
        // (Always a copy: the import moves its file, and the one handed over may be someone's original.)
        try await Task.detached(priority: .userInitiated) {
            try FileManager.default.copyItem(at: url, to: tmp)
        }.value
        let name = url.deletingPathExtension().lastPathComponent
        return try await store.importVideo(from: tmp, name: name.isEmpty ? fallbackName : name, look: look)
    }
}
