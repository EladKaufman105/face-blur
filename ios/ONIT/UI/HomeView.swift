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

    @State private var pickerItem: PhotosPickerItem?
    @State private var showFiles = false
    @State private var showSettings = false
    @State private var importing = false
    @State private var importError = false
    @State private var renaming: Project?
    @State private var renameText = ""
    @State private var deleting: Project?

    private let columns = [GridItem(.adaptive(minimum: 170), spacing: 14)]

    var body: some View {
        ZStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 22) {
                    header
                    hero
                    projectsSection
                }
                .padding(.horizontal, 18)
                .padding(.bottom, 32)
            }
            if importing {
                Color.black.opacity(0.45).ignoresSafeArea()
                VStack(spacing: 12) {
                    ProgressView().tint(Pal.text)
                    Text(settings.t(.checkingVideo))
                        .font(.allo(15, .medium))
                }
                .padding(24)
                .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
            }
        }
        .foregroundColor(Pal.text)
        .background(Pal.bg.ignoresSafeArea())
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
        }
        .alert(settings.t(.cannotOpenVideo), isPresented: $importError) {
            Button(settings.t(.close), role: .cancel) {}
        }
        .alert(settings.t(.rename), isPresented: Binding<Bool>(
            get: { renaming != nil },
            set: { if !$0 { renaming = nil } }
        )) {
            TextField(settings.t(.projectName), text: $renameText)
            Button(settings.t(.rename)) {
                if let p = renaming { store.rename(p.id, to: renameText) }
                renaming = nil
            }
            Button(settings.t(.cancel), role: .cancel) { renaming = nil }
        }
        .alert(settings.t(.deleteProjectTitle), isPresented: Binding<Bool>(
            get: { deleting != nil },
            set: { if !$0 { deleting = nil } }
        )) {
            Button(settings.t(.delete), role: .destructive) {
                if let p = deleting { store.delete(p.id) }
                deleting = nil
            }
            Button(settings.t(.cancel), role: .cancel) { deleting = nil }
        } message: {
            Text(deleteMessage)
        }
    }

    private var deleteMessage: String {
        guard let p = deleting else { return "" }
        let bytes = folderSize(store.folder(p.id))
        let text = ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file)
        return settings.t(.deleteProjectMessage, text)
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

    // MARK: Sections

    private var header: some View {
        HStack(spacing: 10) {
            OnitLogo(size: 38)
            Text(settings.t(.appName))
                .font(.allo(26, .bold, relativeTo: .title))
            Spacer()
            Button {
                showSettings = true
            } label: {
                Image(systemName: "gearshape.fill")
                    .font(.system(size: 20))
                    .foregroundColor(Pal.text)
                    .frame(width: 44, height: 44)
                    .background(Pal.surface2, in: Circle())
            }
            .accessibilityLabel(settings.t(.settings))
            .accessibilityIdentifier("home-settings")
        }
        .padding(.top, 8)
    }

    private var hero: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(settings.t(.heroTitle))
                .font(.allo(24, .bold, relativeTo: .title2))
                .foregroundColor(.white)
            Text(settings.t(.heroSubtitle))
                .font(.allo(15))
                .foregroundColor(Color.white.opacity(0.85))
            PhotosPicker(selection: $pickerItem, matching: .videos, photoLibrary: .shared()) {
                Label(settings.t(.newVideo), systemImage: "plus")
                    .font(.allo(16, .semibold))
                    .foregroundColor(Pal.onPrimary)
                    .frame(maxWidth: .infinity, minHeight: 50)
                    .background(Pal.primary, in: Capsule())
            }
            .accessibilityIdentifier("home-new-video")
            .padding(.top, 6)
            Button {
                showFiles = true
            } label: {
                Label(settings.t(.fromFiles), systemImage: "folder")
                    .font(.allo(14, .medium))
                    .foregroundColor(.white)
                    .frame(maxWidth: .infinity, minHeight: 40)
            }
            Label(settings.t(.onDeviceOnly), systemImage: "lock.fill")
                .font(.allo(12))
                .foregroundColor(Color.white.opacity(0.75))
        }
        .padding(20)
        .background(
            LinearGradient(colors: [Pal.heroTop, Pal.heroBottom], startPoint: .topLeading, endPoint: .bottomTrailing),
            in: RoundedRectangle(cornerRadius: 24, style: .continuous)
        )
    }

    @ViewBuilder
    private var projectsSection: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(settings.t(.myProjects))
                .font(.allo(18, .semibold, relativeTo: .headline))
            if store.projects.isEmpty {
                if store.loaded {
                    Text(settings.t(.noProjects))
                        .font(.allo(14))
                        .foregroundColor(Pal.muted)
                        .padding(.vertical, 12)
                }
            } else {
                LazyVGrid(columns: columns, spacing: 14) {
                    ForEach(store.projects) { p in
                        ProjectCard(project: p)
                            .onTapGesture { open(ProjectRoute(id: p.id)) }
                            .contextMenu {
                                Button {
                                    renameText = p.name
                                    renaming = p
                                } label: {
                                    Label(settings.t(.rename), systemImage: "pencil")
                                }
                                if p.analysis != nil {
                                    Button {
                                        open(ProjectRoute(id: p.id, openExport: true))
                                    } label: {
                                        Label(settings.t(.exportTitle), systemImage: "square.and.arrow.up")
                                    }
                                }
                                Button(role: .destructive) {
                                    deleting = p
                                } label: {
                                    Label(settings.t(.delete), systemImage: "trash")
                                }
                            }
                    }
                }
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
            let project = try await store.importVideo(from: movie.url, name: defaultName())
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
            try FileManager.default.copyItem(at: url, to: tmp)
            let name = url.deletingPathExtension().lastPathComponent
            let project = try await store.importVideo(from: tmp, name: name.isEmpty ? defaultName() : name)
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

struct ProjectCard: View {
    let project: Project
    @EnvironmentObject private var settings: AppSettings
    @EnvironmentObject private var store: ProjectStore
    @State private var image: UIImage?

    private var durationText: String {
        let s = Int(project.duration.rounded())
        return String(format: "%d:%02d", s / 60, s % 60)
    }

    private var dateText: String {
        let f = DateFormatter()
        f.locale = settings.language.locale
        f.dateStyle = .medium
        f.timeStyle = .none
        return f.string(from: project.modified)
    }

    private var badge: String {
        guard project.analysis != nil else { return settings.t(.findFaces) }
        let n = project.activeTrackCount
        return n == 1 ? settings.t(.oneBlur) : settings.t(.manyBlurs, n)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ZStack(alignment: .bottomLeading) {
                Rectangle()
                    .fill(Pal.surface3)
                    .aspectRatio(4.0 / 3.0, contentMode: .fit)
                    .overlay(
                        Group {
                            if let image = image {
                                Image(uiImage: image)
                                    .resizable()
                                    .scaledToFill()
                            } else {
                                Image(systemName: "film")
                                    .foregroundColor(Pal.muted)
                            }
                        }
                    )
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
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
            VStack(alignment: .leading, spacing: 2) {
                Text(project.name)
                    .font(.allo(14, .semibold))
                    .lineLimit(1)
                Text("\(dateText) · \(badge)")
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
                    .lineLimit(1)
            }
            .padding(.horizontal, 4)
            .padding(.bottom, 4)
        }
        .background(Pal.surface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        .contentShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
        .task(id: project.id) {
            let url = store.thumbURL(project.id)
            let img = await Task.detached(priority: .utility) { () -> UIImage? in
                guard let data = try? Data(contentsOf: url) else { return nil }
                return UIImage(data: data)
            }.value
            image = img
        }
    }
}
