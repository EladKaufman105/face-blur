import SwiftUI

#if DEBUG
/// Debug-only launch switches for the screenshot UI tests (ONITUITests). Not compiled into Release.
///   ONIT_DEMO_VIDEO=<absolute mp4 path>  import it as a new project at launch; it opens straight in the editor
///     (face blur is NOT turned on: the UI test does that, as a user does)
///   ONIT_LANG=he|en, ONIT_THEME=dark|light  force the settings for this run
///   ONIT_RESET=1  start with no projects
///   ONIT_SHEET=full|half  the editor's tool sheet opens at that height (default: peek), so a test needs no drag
enum DemoLaunch {
    private static var env: [String: String] { ProcessInfo.processInfo.environment }

    static var reset: Bool { env["ONIT_RESET"] == "1" }
    static var language: AppLanguage? { env["ONIT_LANG"].flatMap { AppLanguage(rawValue: $0) } }
    static var theme: AppTheme? { env["ONIT_THEME"].flatMap { AppTheme(rawValue: $0) } }
    /// The editor's tool sheet at launch (the phone layout).
    static var sheet: EditorSheetSnap {
        switch env["ONIT_SHEET"] {
        case "full": return .full
        case "half": return .half
        default: return .peek
        }
    }
    static var videoPath: String? {
        guard let p = env["ONIT_DEMO_VIDEO"], !p.isEmpty else { return nil }
        return p
    }

    /// Imports the demo clip exactly as the "from files" import does (a temp copy, then the store's
    /// import) and returns the route to open, or nil.
    @MainActor
    static func importDemo(into store: ProjectStore) async -> ProjectRoute? {
        guard let path = videoPath else { return nil }
        let src = URL(fileURLWithPath: path)
        let ext = src.pathExtension.isEmpty ? "mp4" : src.pathExtension
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("import-\(UUID().uuidString).\(ext)")
        do {
            try FileManager.default.copyItem(at: src, to: tmp)
            let name = src.deletingPathExtension().lastPathComponent
            let project = try await store.importVideo(from: tmp, name: name.isEmpty ? "demo" : name)
            return ProjectRoute(id: project.id)
        } catch {
            print("[ONIT] demo import failed: \(error)")
            return nil
        }
    }
}
#endif
