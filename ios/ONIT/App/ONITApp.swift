import SwiftUI
import UIKit

@main
struct ONITApp: App {
    @StateObject private var settings = AppSettings()
    @StateObject private var store = ProjectStore()
    @StateObject private var tasks = TaskCenter(changed: BackgroundWork.mirror)
    @Environment(\.scenePhase) private var scenePhase

    init() {
        // Before anything else observes the app: the background flag, and the background task's one registration.
        BackgroundWork.start()
        CrashReports.shared.install()
        // The system navigation bars (the sheets' titles and buttons) in the app's font.
        UINavigationBar.appearance().titleTextAttributes = [.font: UIFont.allo(17, .semibold, relativeTo: .headline)]
        for state in [UIControl.State.normal, .highlighted, .disabled] {
            UIBarButtonItem.appearance().setTitleTextAttributes([.font: UIFont.allo(16, .semibold)], for: state)
        }
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(settings)
                .environmentObject(store)
                .environmentObject(tasks)
                .environment(\.layoutDirection, settings.layoutDirection)
                .environment(\.locale, settings.language.locale)
                .preferredColorScheme(settings.editorOpen ? .dark : settings.theme.colorScheme)
                .font(.allo(16))
                .tint(Pal.primary)
        }
        .onChange(of: scenePhase) { phase in
            if phase != .active {
                // (Text still being typed first, so that it is saved too.)
                PendingTextEdits.shared.flush()
                store.flushPendingSaves()
            }
            // Leaving the app ends the undo of a delete, at once (Android `onStop`): swiping the app away would bring a
            // project that only waits to be erased back. The home screen's "Undo" goes with it (`canRestore`).
            if phase == .background {
                store.commitDeletes()
                // (The files are removed on a queue: time for it to finish.)
                BackgroundGrace.hold(seconds: 4)
            }
        }
    }
}

/// Keeps the app running a little after it is left (no more than the system allows).
@MainActor
enum BackgroundGrace {
    static func hold(seconds: Double) {
        let app = UIApplication.shared
        var id = UIBackgroundTaskIdentifier.invalid
        let end = {
            if id != .invalid { app.endBackgroundTask(id) }
            id = .invalid
        }
        id = app.beginBackgroundTask(withName: "onit.delete") { end() }
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: UInt64(seconds * 1_000_000_000))
            end()
        }
    }
}

/// The navigation root: the home screen, and a project (the editor, straight away) on top of it.
struct RootView: View {
    @EnvironmentObject private var settings: AppSettings
    @EnvironmentObject private var store: ProjectStore
    @EnvironmentObject private var tasks: TaskCenter
    @State private var path: [ProjectRoute] = []
    @State private var openFailed = false

    var body: some View {
        NavigationStack(path: $path) {
            HomeView(open: { route in
                // A video of the batch that runs now is the batch's: a second editor on it would overwrite its work.
                if let p = store.projects.first(where: { $0.id == route.id }), BatchRunner.shared.isLocked(project: p) { return }
                path.append(route)
            })
                .navigationDestination(for: ProjectRoute.self) { route in
                    ProjectScreen(route: route, close: { if !path.isEmpty { path.removeLast() } })
                        // Another project put in its place is a new editor, not the old one kept.
                        .id(route.id)
                }
                .toolbar(.hidden, for: .navigationBar)
        }
        .background(Pal.bg.ignoresSafeArea())
        // A video another app hands over opens in the editor, as one picked here does.
        .onOpenURL { url in
            Task { @MainActor in
                do {
                    let project = try await OpenedVideo.take(url, into: store, look: settings.look,
                                                             fallbackName: settings.t(.newVideo))
                    // Never out from under an export: the new project then waits on the home screen.
                    let busy = path.last.map { route in tasks.tasks(for: route.id).contains { $0.long } } ?? false
                    if !busy { path = [ProjectRoute(id: project.id)] }
                } catch {
                    openFailed = true
                }
            }
        }
        .onitDialog(settings.t(.cannotOpenVideo), isPresented: $openFailed,
                    buttons: [OnitDialogButton(title: settings.t(.close), role: .cancel)])
        // Apple hands out a translation session only to a view: this one is there as long as the app is.
        .background(SubsTranslateHostSlot())
        // "Download on mobile data?", and what went wrong last time.
        .background(ModelQuestionHost())
        .background(CrashDialogHost())
        .task { await OpenedVideo.sweepInbox() }
        .onitDialog(L.s("אין מקום לשמור את הפרויקט. אפשר להמשיך לערוך ולייצא."), isPresented: $store.saveFailed,
                    buttons: [OnitDialogButton(title: settings.t(.close), role: .cancel)])
        #if DEBUG
        .task {
            if let route = await DemoLaunch.importDemo(into: store) { path.append(route) }
        }
        #endif
    }
}

/// What a navigation push carries: the project, and whether the export sheet opens at once.
struct ProjectRoute: Hashable {
    var id: UUID
    var openExport: Bool = false
}

/// Opens a project: straight in the editor. Finding the faces is a tool inside it, not a step before it.
struct ProjectScreen: View {
    let route: ProjectRoute
    let close: () -> Void

    @EnvironmentObject private var store: ProjectStore
    @EnvironmentObject private var tasks: TaskCenter

    var body: some View {
        Group {
            if let p = store.project(route.id) {
                EditorView(project: p, store: store, tasks: tasks, openExport: route.openExport, close: close)
            } else {
                Color.clear.onAppear { close() }
            }
        }
        .toolbar(.hidden, for: .navigationBar)
    }
}
