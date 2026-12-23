// The home screen, "thumb" layout (docs/parity.md "Home layout"): one header row (logo, ONIT, settings); the
// projects scroll above a dock at the bottom with the one primary action, "Choose a video"; the newest project
// leads as "Continue where you left off", the rest are a grid; the empty state is one title and the privacy line.
// On an iPad the same parts are a start column beside the projects. A picked video opens straight in the editor.
import SwiftUI
import PhotosUI
import UniformTypeIdentifiers
import AVFoundation

/// A picked video, copied to a temp file the app owns.
struct PickedMovie: Transferable {
    let url: URL

    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(contentType: .movie) { movie in
            SentTransferredFile(movie.url)
        } importing: { received in
            let ext = received.file.pathExtension.isEmpty ? "mov" : received.file.pathExtension
            let dest = FileManager.default.temporaryDirectory
                .appendingPathComponent("import-\(UUID().uuidString).\(ext)")
            try FileManager.default.copyItem(at: received.file, to: dest)
            return PickedMovie(url: dest)
        }
    }
}

struct HomeView: View {
    let open: (ProjectRoute) -> Void

    @EnvironmentObject private var settings: AppSettings
    @EnvironmentObject private var store: ProjectStore
    @Environment(\.horizontalSizeClass) private var sizeClass

    @State private var pickerItem: PhotosPickerItem?
    @State private var showFiles = false
    @State private var showSettings = false
    @State private var importing = false
    @State private var importError = false
    @State private var renaming: Project?
    @State private var renameText = ""
    @State private var deleting: Project?
    /// The project just deleted, while it can still be brought back.
    @State private var undoable: Project?

    private let columns = [GridItem(.adaptive(minimum: 150), spacing: 14)]

    var body: some View {
        ZStack {
            GeometryReader { geo in
                VStack(spacing: 0) {
                    header
                    BatchBanner()
                    if sizeClass == .regular && geo.size.width > 700 {
                        HStack(alignment: .top, spacing: 24) {
                            startColumn
                                .frame(width: 320)
                                .padding(.leading, 18)
                            VStack(spacing: 0) {
                                projectsArea
                                if let p = undoable { deletedBar(p) }
                            }
                        }
                    } else {
                        projectsArea
                        if let p = undoable { deletedBar(p) }
                        dock
                    }
                }
                .frame(width: geo.size.width, height: geo.size.height)
            }
            if importing {
                Color.black.opacity(0.45).ignoresSafeArea()
                VStack(spacing: 12) {
                    OnitSpinner()
                    Text(settings.t(.checkingVideo))
                        .font(.allo(15, .medium))
                }
                .padding(24)
                .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            }
        }
        .foregroundColor(Pal.text)
        .background(Pal.bg.ignoresSafeArea())
        .batchHost(open: open)
        .onChange(of: pickerItem) { item in
            guard let item = item else { return }
            Task { await importFromPhotos(item) }
        }
        .fileImporter(isPresented: $showFiles, allowedContentTypes: [.movie, .video, .mpeg4Movie, .quickTimeMovie]) { result in
            if case .success(let url) = result {
                Task { await importFromFiles(url) }
            }
        }
        .sheet(isPresented: $showSettings) {
            SettingsView()
                .environmentObject(settings)
                .environment(\.layoutDirection, settings.layoutDirection)
                .environment(\.locale, settings.language.locale)
                .preferredColorScheme(settings.theme.colorScheme)
                .font(.allo(16))
                .presentationCornerRadius(20)
        }
        .onitDialog(settings.t(.cannotOpenVideo), isPresented: $importError,
                    buttons: [OnitDialogButton(title: settings.t(.close), role: .cancel)])
        .onitDialog(settings.t(.rename), isPresented: Binding<Bool>(
            get: { renaming != nil },
            set: { if !$0 { renaming = nil } }
        ), field: OnitDialogField(placeholder: settings.t(.projectName), text: $renameText), buttons: [
            OnitDialogButton(title: settings.t(.cancel), role: .cancel) { renaming = nil },
            OnitDialogButton(title: settings.t(.rename)) {
                if let p = renaming { store.rename(p.id, to: renameText) }
                renaming = nil
            },
        ])
        .onitDialog(settings.t(.deleteProjectTitle), isPresented: Binding<Bool>(
            get: { deleting != nil },
            set: { if !$0 { deleting = nil } }
        ), message: deleteMessage, buttons: [
            OnitDialogButton(title: settings.t(.cancel), role: .cancel) { deleting = nil },
            OnitDialogButton(title: settings.t(.delete), role: .destructive) {
                if let p = deleting { deleteWithUndo(p) }
                deleting = nil
            },
        ])
    }

    private var deleteMessage: String {
        guard let p = deleting else { return "" }
        let bytes = folderSize(store.folder(p.id))
        let text = ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file)
        return L.s("יפונו %@. הסרטון המקורי לא יימחק.", text) + "\n" + L.s("אפשר לבטל כמה שניות אחרי המחיקה.")
    }

    private func deleteWithUndo(_ p: Project) {
        store.commitDeletes()
        store.hide(p.id)
        undoable = p
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: 6_000_000_000)
            guard undoable?.id == p.id else { return }
            undoable = nil
            store.commitDeletes()
        }
    }

    private func deletedBar(_ p: Project) -> some View {
        HStack {
            Text(L.s("הפרויקט נמחק")).font(.allo(14))
            Spacer()
            Button(L.s("בטל")) {
                store.restore(p.id)
                undoable = nil
            }
            .font(.allo(15, .semibold))
            .accessibilityIdentifier("home-undo-delete")
        }
        .padding(.horizontal, 16)
        .frame(minHeight: 48)
        .background(Pal.surface3, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .padding(.horizontal, 16)
        .padding(.vertical, 6)
    }

    private func folderSize(_ url: URL) -> Int64 {
        var total: Int64 = 0
        let files = (try? FileManager.default.contentsOfDirectory(at: url, includingPropertiesForKeys: [.fileSizeKey])) ?? []
        for f in files {
            let v = try? f.resourceValues(forKeys: [.fileSizeKey])
            total += Int64(v?.fileSize ?? 0)
        }
        return total
    }

    // MARK: Parts

    private var header: some View {
        HStack(spacing: 10) {
            OnitLogo(size: 34)
            Text(settings.t(.appName))
                .font(.allo(24, .bold, relativeTo: .title))
            Spacer()
            Button {
                showSettings = true
            } label: {
                Image(systemName: "gearshape.fill")
                    .font(.system(size: 19))
                    .foregroundColor(Pal.text)
                    .frame(width: 44, height: 44)
                    .background(Pal.surface2, in: Circle())
            }
            .accessibilityLabel(L.s("הגדרות"))
            .accessibilityIdentifier("home-settings")
        }
        .padding(.horizontal, 18)
        .padding(.top, 8)
        .padding(.bottom, 6)
    }

    /// The one primary action, as a picker of Photos videos.
    private var chooseButton: some View {
        PhotosPicker(selection: $pickerItem, matching: .videos, photoLibrary: .shared()) {
            Label(L.s("בחר סרטון"), systemImage: "plus")
                .font(.allo(16, .semibold))
                .foregroundColor(Pal.onPrimary)
                .frame(maxWidth: .infinity, minHeight: 50)
                .background(Pal.primary, in: Capsule())
        }
        .accessibilityIdentifier("home-new-video")
    }

    private var filesButton: some View {
        Button {
            showFiles = true
        } label: {
            Label(settings.t(.fromFiles), systemImage: "folder")
                .font(.allo(14, .medium))
                .foregroundColor(Pal.muted)
                .frame(maxWidth: .infinity, minHeight: 36)
        }
        .accessibilityIdentifier("home-from-files")
    }

    /// A phone: the dock at the bottom. Room for "Several videos" under the button, later.
    private var dock: some View {
        VStack(spacing: 4) {
            chooseButton
            filesButton
            BatchEntryButton()
        }
        .padding(.horizontal, 16)
        .padding(.top, 12)
        .padding(.bottom, 6)
        .background(Pal.surface.ignoresSafeArea(edges: .bottom))
        .overlay(alignment: .top) {
            Rectangle().fill(Pal.outlineSoft).frame(height: 1)
        }
    }

    /// An iPad: the start column beside the projects.
    private var startColumn: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(L.s("עורך וידאו פרטי"))
                .font(.allo(24, .bold, relativeTo: .title2))
            Label(L.s("הכל מעובד על המכשיר. שום דבר לא עולה לרשת."), systemImage: "lock.fill")
                .font(.allo(13))
                .foregroundColor(Pal.muted)
            chooseButton
            filesButton
            BatchEntryButton()
            Spacer(minLength: 0)
        }
        .padding(.top, 12)
    }

    @ViewBuilder
    private var projectsArea: some View {
        if store.projects.isEmpty {
            if store.loaded && !(sizeClass == .regular) {
                VStack(spacing: 10) {
                    Spacer()
                    Text(L.s("עורך וידאו פרטי"))
                        .font(.allo(24, .bold, relativeTo: .title2))
                    Text(L.s("הכל מעובד על המכשיר. שום דבר לא עולה לרשת."))
                        .font(.allo(15))
                        .foregroundColor(Pal.muted)
                        .multilineTextAlignment(.center)
                    Spacer()
                }
                .padding(.horizontal, 24)
                .frame(maxWidth: .infinity)
                .accessibilityIdentifier("home-empty")
            } else {
                Spacer()
            }
        } else {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    if let lead = store.standalone.first {
                        VStack(alignment: .leading, spacing: 8) {
                            Text(L.s("המשך מאיפה שעצרת"))
                                .font(.allo(13, .medium))
                                .foregroundColor(Pal.muted)
                            card(lead, large: true)
                                .accessibilityIdentifier("home-project-lead")
                        }
                    }
                    if store.standalone.count > 1 {
                        Text(L.s("הפרויקטים שלי"))
                            .font(.allo(16, .semibold, relativeTo: .headline))
                        LazyVGrid(columns: columns, spacing: 14) {
                            ForEach(store.standalone.dropFirst()) { p in
                                card(p, large: false)
                            }
                        }
                    }
                    BatchFoldersSection(columns: columns)
                    Label(L.s("הכל מעובד על המכשיר. שום דבר לא עולה לרשת."), systemImage: "lock.fill")
                        .font(.allo(12))
                        .foregroundColor(Pal.muted)
                }
                .padding(.horizontal, 18)
                .padding(.vertical, 8)
            }
        }
    }

    private func card(_ p: Project, large: Bool) -> some View {
        ProjectCard(project: p, large: large)
            .onTapGesture { open(ProjectRoute(id: p.id)) }
            .contextMenu {
                Button {
                    renameText = p.name
                    renaming = p
                } label: {
                    Label(settings.t(.rename), systemImage: "pencil")
                }
                Button {
                    open(ProjectRoute(id: p.id, openExport: true))
                } label: {
                    Label(settings.t(.exportTitle), systemImage: "square.and.arrow.up")
                }
                Button(role: .destructive) {
                    deleting = p
                } label: {
                    Label(settings.t(.delete), systemImage: "trash")
                }
            }
    }

    // MARK: Import

    private func importFromPhotos(_ item: PhotosPickerItem) async {
        importing = true
        defer {
            importing = false
            pickerItem = nil
        }
        do {
            guard let movie = try await item.loadTransferable(type: PickedMovie.self) else {
                importError = true
                return
            }
            // A failed import puts the file back: the picker's temp copy must not stay behind.
            defer { try? FileManager.default.removeItem(at: movie.url) }
            let project = try await store.importVideo(from: movie.url, name: defaultName(), look: settings.look)
            open(ProjectRoute(id: project.id))
        } catch {
            importError = true
        }
    }

    private func importFromFiles(_ url: URL) async {
        importing = true
        defer { importing = false }
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        do {
            let ext = url.pathExtension.isEmpty ? "mov" : url.pathExtension
            let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("import-\(UUID().uuidString).\(ext)")
            defer { try? FileManager.default.removeItem(at: tmp) }
            // A big video takes a while to copy: not on the main thread.
            try await Task.detached(priority: .userInitiated) {
                try FileManager.default.copyItem(at: url, to: tmp)
            }.value
            let name = url.deletingPathExtension().lastPathComponent
            let project = try await store.importVideo(from: tmp, name: name.isEmpty ? defaultName() : name, look: settings.look)
            open(ProjectRoute(id: project.id))
        } catch {
            importError = true
        }
    }

    private func defaultName() -> String {
        let f = DateFormatter()
        f.locale = settings.language.locale
        f.dateStyle = .medium
        f.timeStyle = .short
        return settings.t(.newVideo) + " " + f.string(from: Date())
    }
}

/// What a project has (Projects/ProjectPills.swift), with its icon and color.
struct ProjectPill {
    var text: String
    var symbol: String
    var color: Color
}

func projectPills(_ p: Project) -> [ProjectPill] {
    ProjectPills.of(p.edit).map { spec in
        switch spec.kind {
        case .unfinished: return ProjectPill(text: spec.text, symbol: "exclamationmark.shield.fill", color: Pal.amber)
        case .blurs: return ProjectPill(text: spec.text, symbol: EditorGroup.faces.symbol, color: EditorGroup.faces.color)
        case .subs, .bleeped: return ProjectPill(text: spec.text, symbol: EditorGroup.subs.symbol, color: EditorGroup.subs.color)
        case .voice, .sounds: return ProjectPill(text: spec.text, symbol: EditorGroup.sound.symbol, color: EditorGroup.sound.color)
        case .background: return ProjectPill(text: spec.text, symbol: EditorGroup.picture.symbol, color: EditorGroup.picture.color)
        case .cuts: return ProjectPill(text: spec.text, symbol: EditorGroup.edit.symbol, color: EditorGroup.edit.color)
        case .none: return ProjectPill(text: spec.text, symbol: "", color: Pal.muted)
        }
    }
}

struct ProjectCard: View {
    let project: Project
    var large = false
    @EnvironmentObject private var settings: AppSettings
    @EnvironmentObject private var store: ProjectStore

    private var durationText: String {
        let s = Int(project.duration.rounded())
        return String(format: "%d:%02d", s / 60, s % 60)
    }

    private var dateText: String { ProjectPills.when(project.modified, language: settings.language) }

    var body: some View {
        let pills = projectPills(project)
        VStack(alignment: .leading, spacing: 8) {
            ZStack(alignment: .bottomLeading) {
                Rectangle()
                    .fill(Pal.surface3)
                    .aspectRatio(large ? 16.0 / 9.0 : 4.0 / 3.0, contentMode: .fit)
                    .overlay(ProjectThumb(url: store.thumbURL(project.id), faces: project.edit.faces))
                    .clipped()
                Text(durationText)
                    .font(.allo(11, .medium))
                    .monospacedDigit()
                    .foregroundColor(.white)
                    .padding(.horizontal, 7)
                    .padding(.vertical, 3)
                    .background(Color.black.opacity(0.6), in: Capsule())
                    .padding(8)
                    .environment(\.layoutDirection, .leftToRight)
            }
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            VStack(alignment: .leading, spacing: 3) {
                Text(project.name)
                    .font(.allo(large ? 16 : 14, .semibold))
                    .lineLimit(1)
                Text(dateText)
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
                    .lineLimit(1)
                ForEach(pills.indices, id: \.self) { i in
                    HStack(spacing: 4) {
                        if !pills[i].symbol.isEmpty {
                            Image(systemName: pills[i].symbol)
                                .font(.system(size: 11))
                        }
                        Text(pills[i].text)
                            .lineLimit(1)
                    }
                    .font(.allo(12, .medium))
                    .foregroundColor(pills[i].color)
                }
            }
            .padding(.horizontal, 4)
            .padding(.bottom, 4)
        }
        .background(Pal.surface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))

    }
}
