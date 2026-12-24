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

    @MainActor
    static func take(_ url: URL, into store: ProjectStore, look: Look, fallbackName: String) async throws -> Project {
        guard url.isFileURL else { throw ProjectStoreError.unreadableVideo }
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
