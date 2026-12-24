// The home screen (A/ui/HomeScreen.kt, ProjectsSection.kt): the header (logo, ONIT, settings); the projects scroll above a
// dock with the one main action, "Choose a video", and "Several videos" under it. The newest project leads as the large
// "Continue where you left off" card, the rest are a grid or rows (the toggle), a batch's projects are one folder, "Show
// more" brings ten more entries. A detection that never finished is said at the top. On an iPad the two ways to start are a
// column beside the projects. A picked video opens straight in the editor.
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

/// How many entries show at first (one more when the newest project leads), and how many more "Show more" brings.
private let homeFolded = 4
private let homeMore = 10
/// How long a delete can be undone (A/project/DeleteUndo.kt).
private let homeUndoSeconds: Double = 6

/// The list rows' date (A `ProjectsSection` `stack`): where one date is wider than the room beside the picture and the two
/// actions in the narrowest row (a folder's), every row puts its date under the name and the actions, across.
enum HomeRows {
    /// The list's width less the folder's and the row's padding, the picture, the gap after it and the two actions.
    static func dateRoom(_ width: CGFloat) -> CGFloat { width - 4 * 2 - 8 * 2 - 64 - 12 - 44 * 2 }

    static func stacks(dateWidths: [CGFloat], listWidth: CGFloat) -> Bool {
        listWidth > 0 && dateWidths.contains { $0 > dateRoom(listWidth) }
    }

    /// Square cards per row (A: width / 200, two to five).
    static func columns(_ width: CGFloat) -> Int { min(5, max(2, Int(width / 200))) }
}

private struct HomeStackDatesKey: EnvironmentKey {
    static let defaultValue = false
}

private extension EnvironmentValues {
    var homeStackDates: Bool {
        get { self[HomeStackDatesKey.self] }
        set { self[HomeStackDatesKey.self] = newValue }
    }
}

/// What the person opened in the list, kept while the editor is open.
final class HomeListState: ObservableObject {
    static let shared = HomeListState()
    @Published var extra = 0
    @Published var openFolders: Set<UUID> = []
}

private enum HomeQuestion: Identifiable {
    case rename(Project)
    case delete(Project)
    case renameFolder(UUID, String)
    case deleteFolder(UUID, String, [Project])

    var id: String {
        switch self {
        case .rename(let p): return "r" + p.id.uuidString
        case .delete(let p): return "d" + p.id.uuidString
        case .renameFolder(let id, _): return "rf" + id.uuidString
        case .deleteFolder(let id, _, _): return "df" + id.uuidString
        }
    }
}

struct HomeView: View {
    let open: (ProjectRoute) -> Void

    @EnvironmentObject private var settings: AppSettings
    @EnvironmentObject private var store: ProjectStore
    @Environment(\.horizontalSizeClass) private var sizeClass
    @ObservedObject private var runner = BatchRunner.shared
    @ObservedObject private var list = HomeListState.shared

    @AppStorage("onit.homeList") private var asList = false
    @State private var pickerItem: PhotosPickerItem?
    /// The projects list's width, for the grid's columns, the large card's height and the rows' dates.
    @State private var listWidth: CGFloat = 0
    @State private var showFiles = false
    /// "New video" from the done screen: the picker opens here.
    @State private var pickNew = false
    @State private var showSettings = false
    @State private var showIntro = false
    @State private var importing = false
    @State private var importError = false
    @State private var question: HomeQuestion?
    /// The project just deleted, while it can still be brought back.
    @State private var undoable: Project?

    var body: some View {
        ZStack {
            GeometryReader { geo in
                if sizeClass == .regular && geo.size.width > 700 {
                    wide
                } else {
                    phone(height: geo.size.height)
                }
            }
            if importing {
                Color.black.opacity(0.45).ignoresSafeArea()
                VStack(spacing: 12) {
                    OnitLogo(size: 64)
                    OnitSpinner()
                    Text(settings.t(.checkingVideo))
                        .font(.allo(14, .medium))
                }
                .padding(24)
                .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            }
        }
        .foregroundColor(Pal.text)
        .background(Pal.bg.ignoresSafeArea())
        .batchHost(open: open)
        .photosPicker(isPresented: $pickNew, selection: $pickerItem, matching: .videos, photoLibrary: .shared())
        .onChange(of: pickerItem) { item in
            guard let item = item else { return }
            Task { await importFromPhotos(item) }
        }
        .fileImporter(isPresented: $showFiles, allowedContentTypes: [.movie, .video, .mpeg4Movie, .quickTimeMovie]) { result in
            if case .success(let url) = result {
                Task { await importFromFiles(url) }
            }
        }
        .fullScreenCover(isPresented: $showSettings) {
            SettingsView()
                .environmentObject(settings)
                .environment(\.layoutDirection, settings.layoutDirection)
                .environment(\.locale, settings.language.locale)
                .preferredColorScheme(settings.theme.colorScheme)
                .font(.allo(16))
        }
        .sheet(isPresented: $showIntro, onDismiss: { ModelsIntro.markSeen() }) {
            OnitBottomSheet(settings: settings) { ModelsIntroContent(close: { showIntro = false }) }
        }
        .sheet(item: $question) { q in
            OnitBottomSheet(settings: settings) { sheetBody(q) }
        }
        .onAppear {
            SubsModelStore.shared.refresh()
            // "ONIT's models", once, on the home screen; not when every model is on the phone.
            if ModelsIntro.shouldShow() { showIntro = true }
            if HomeRequests.shared.newVideo {
                HomeRequests.shared.newVideo = false
                // Once the editor and its sheet are gone.
                Task { @MainActor in
                    try? await Task.sleep(nanoseconds: 600_000_000)
                    pickNew = true
                }
            }
        }
        .onitDialog(settings.t(.cannotOpenVideo), isPresented: $importError,
                    buttons: [OnitDialogButton(title: settings.t(.close), role: .cancel)])
    }

    // MARK: Layouts

    private func phone(height: CGFloat) -> some View {
        VStack(spacing: 0) {
            ScrollViewReader { scroll in
                ScrollView {
                    VStack(spacing: 16) {
                        header
                        batchBanner
                        if store.projects.isEmpty {
                            // One title and one line, in the middle of what's left.
                            if store.loaded {
                                emptyTitle.frame(maxWidth: .infinity, minHeight: max(0, height - 290))
                            }
                        } else {
                            projectsSection(scroll: scroll)
                            privacyNote
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.bottom, 4)
                }
            }
            if let p = undoable, store.canRestore(p.id) { undoToast(p) }
            dock
        }
    }

    private var wide: some View {
        VStack(spacing: 0) {
            header.padding(.horizontal, 24)
            if store.projects.isEmpty && !(runner.engine != nil) {
                ScrollView {
                    startColumn.frame(maxWidth: 440).padding(24).frame(maxWidth: .infinity)
                }
                if let p = undoable, store.canRestore(p.id) { undoToast(p) }
            } else {
                HStack(alignment: .top, spacing: 32) {
                    ScrollView { startColumn.padding(.vertical, 16) }
                        .frame(width: 360)
                    VStack(spacing: 0) {
                        ScrollViewReader { scroll in
                            ScrollView {
                                VStack(spacing: 16) {
                                    batchBanner
                                    if !store.projects.isEmpty {
                                        projectsSection(scroll: scroll)
                                        privacyNote
                                    }
                                }
                                .padding(.vertical, 16)
                            }
                        }
                        if let p = undoable, store.canRestore(p.id) { undoToast(p) }
                    }
                }
                .padding(.horizontal, 24)
            }
        }
    }

    // MARK: Parts

    private var header: some View {
        HStack(spacing: 12) {
            OnitLogo(size: 44)
            Text(settings.t(.appName))
                .font(.allo(28, .heavy, relativeTo: .title))
                .lineLimit(1)
                .accessibilityAddTraits(.isHeader)
            Spacer()
            Button {
                showSettings = true
            } label: {
                OnitIcon(.settings, size: 24)
                    .foregroundColor(Pal.text)
                    .frame(width: 48, height: 48)
                    .overlay(Circle().strokeBorder(Pal.outline, lineWidth: 1))
                    .contentShape(Circle())
            }
            .accessibilityLabel(L.s("הגדרות"))
            .accessibilityIdentifier("home-settings")
        }
        .padding(.top, 12)
        .padding(.bottom, 4)
    }

    private var emptyTitle: some View {
        VStack(spacing: 8) {
            Text(L.s("עורך וידאו פרטי"))
                .font(.allo(20, .semibold, relativeTo: .title3))
                .accessibilityAddTraits(.isHeader)
            Text(L.s("הכל מעובד על המכשיר. שום דבר לא עולה לרשת."))
                .font(.allo(14))
                .foregroundColor(Pal.muted)
        }
        .multilineTextAlignment(.center)
        .padding(.horizontal, 16)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("home-empty")
    }

    private var privacyNote: some View {
        HStack(spacing: 4) {
            OnitIcon(.lock, size: 14)
            Text(L.s("הכל מעובד על המכשיר. שום דבר לא עולה לרשת.")).font(.allo(14)).multilineTextAlignment(.center)
        }
        .foregroundColor(Pal.muted)
        .padding(.vertical, 8)
    }

    /// The one primary action, as a picker of Photos videos.
    private var chooseButton: some View {
        PhotosPicker(selection: $pickerItem, matching: .videos, photoLibrary: .shared()) {
            HStack(spacing: 8) {
                OnitIcon(.add, size: 22)
                Text(L.s("בחר סרטון")).font(.allo(16, .bold))
            }
            .foregroundColor(Pal.onPrimary)
            .frame(maxWidth: .infinity, minHeight: 56)
            .background(Pal.primary, in: Capsule())
        }
        .accessibilityIdentifier("home-new-video")
    }

    /// iOS only: the Photos picker has no files, so a video from Files is picked here.
    private var filesButton: some View {
        Button {
            showFiles = true
        } label: {
            Label(settings.t(.fromFiles), onit: .folder, size: 18)
                .font(.allo(14, .semibold))
                .foregroundColor(Pal.muted)
                .frame(minHeight: 44)
                .padding(.horizontal, 12)
        }
        .accessibilityIdentifier("home-from-files")
    }

    private var dock: some View {
        VStack(spacing: 4) {
            chooseButton.frame(maxWidth: 480)
            HStack(spacing: 12) {
                BatchEntryButton(title: L.s("כמה סרטונים"))
                filesButton
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 12)
        .padding(.bottom, 8)
        .frame(maxWidth: .infinity)
        .background(Pal.surface.ignoresSafeArea(edges: .bottom))
        .overlay(alignment: .top) {
            Rectangle().fill(Pal.outlineSoft).frame(height: 1)
        }
    }

    /// An iPad: the name of the thing, the promise and the ways to start.
    private var startColumn: some View {
        VStack(spacing: 12) {
            Text(L.s("עורך וידאו פרטי")).font(.allo(20, .semibold, relativeTo: .title3))
            Text(L.s("הכל מעובד על המכשיר. שום דבר לא עולה לרשת."))
                .font(.allo(14))
                .foregroundColor(Pal.muted)
                .multilineTextAlignment(.center)
            chooseButton
            BatchEntryButton(title: L.s("בחירת סרטונים ותבנית"))
            filesButton
        }
        .padding(24)
        .frame(maxWidth: .infinity)
        .background(Pal.surface, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).strokeBorder(Pal.outlineSoft, lineWidth: 1))
    }

    /// The batch of this run, to go back to its queue or its results.
    @ViewBuilder
    private var batchBanner: some View {
        if let e = runner.engine {
            let r = e.record
            let finished = !runner.isBusy
            let title = finished ? L.s("תוצאות העיבוד האחרון")
                : L.s("מעבד סרטונים · %d מתוך %d", min(r.items.count, r.doneCount + 1), r.items.count)
            let note = finished
                ? L.s("%d נשמרו", r.savedCount) + (r.checkCount > 0 ? " · " + L.s("%d לבדיקה", r.checkCount) : "")
                : L.s("הקש לראות את התור")
            Button {
                runner.screen = .queue(r.id)
            } label: {
                HStack(spacing: 12) {
                    OnitIcon(.videos, size: 24)
                        .foregroundColor(EditorGroup.faces.color)
                        .frame(width: 48, height: 48)
                        .background(EditorGroup.faces.color.opacity(0.14), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    VStack(alignment: .leading, spacing: 2) {
                        Text(title).font(.allo(14, .semibold))
                        Text(note).font(.allo(12)).foregroundColor(Pal.muted)
                    }
                    Spacer(minLength: 8)
                    if finished {
                        OnitIcon(.keyboardArrowRight).foregroundColor(Pal.muted)
                    } else {
                        OnitProgressBar(value: e.overallProgress).frame(width: 56)
                    }
                }
                .padding(16)
                .background(Pal.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(Pal.outlineSoft, lineWidth: 1))
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("batch-banner")
        }
    }

    // MARK: The projects

    private func projectsSection(scroll: ScrollViewProxy) -> some View {
        let entries = ProjectGroups.group(store.projects)
        var lead: Project?
        if case .single(let p)? = entries.first { lead = p }
        let limit = lead != nil ? homeFolded + 1 : homeFolded
        let shown = Array(entries.prefix(limit + list.extra))
        let hidden = entries.count - shown.count
        let rows = shown.enumerated().flatMap { (i, e) -> [Project] in
            switch e {
            case .single(let p): return i == 0 && lead != nil ? [] : [p]
            case .folder(let id, let items): return list.openFolders.contains(id) ? items : []
            }
        }
        let font = UIFont.allo(13)
        let stack = asList && HomeRows.stacks(dateWidths: rows.map {
            (ProjectPills.when($0.modified, language: settings.language, time: false) as NSString).size(withAttributes: [.font: font]).width
        }, listWidth: listWidth)
        return VStack(spacing: 12) {
            // Not a video of the batch that runs now: its search is going on, and its project can't be opened.
            if let p = store.projects.first(where: { $0.edit.faces.faceBlurPending && !runner.isLocked(project: $0) }) {
                unfinishedAlert(p)
            }
            projectsHeading.id("home-projects-heading")
            VStack(spacing: asList ? 8 : 16) {
                ForEach(blocks(shown, lead: lead)) { block in
                    switch block.kind {
                    case .lead(let p):
                        card(p, .lead, inFolder: false).accessibilityIdentifier("home-project-lead")
                    case .items(let items):
                        projectGrid(items, inFolder: false)
                    case .folder(let id, let items):
                        folderCard(id, items)
                    }
                }
            }
            if entries.count > limit {
                Button {
                    if hidden > 0 {
                        list.extra += homeMore
                    } else {
                        list.extra = 0
                        withAnimation { scroll.scrollTo("home-projects-heading", anchor: .top) }
                    }
                    UIAccessibility.post(notification: .announcement,
                                         argument: L.s("מוצגים %d מתוך %d", min(entries.count, limit + list.extra), entries.count))
                } label: {
                    Text(hidden > 0 ? L.s("הצג עוד (%d)", hidden) : L.s("הצג פחות"))
                        .font(.allo(14, .semibold))
                        .frame(maxWidth: .infinity, minHeight: 48)
                        .overlay(Capsule().strokeBorder(Pal.outline, lineWidth: 1))
                        .contentShape(Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("home-more")
            }
        }
        .environment(\.homeStackDates, stack)
        .background(GeometryReader { g in
            Color.clear
                .onAppear { listWidth = g.size.width }
                .onChange(of: g.size.width) { _, w in listWidth = w }
        })
    }

    private struct Block: Identifiable {
        enum Kind {
            case lead(Project)
            case items([Project])
            case folder(UUID, [Project])
        }
        var id: String
        var kind: Kind
    }

    /// Projects between two folders (or the lead) are laid out together.
    private func blocks(_ shown: [ProjectEntry], lead: Project?) -> [Block] {
        var out: [Block] = []
        var together: [Project] = []
        func flush() {
            if let first = together.first { out.append(Block(id: "g" + first.id.uuidString, kind: .items(together))) }
            together = []
        }
        for (i, e) in shown.enumerated() {
            switch e {
            case .single(let p):
                if i == 0 && lead != nil {
                    out.append(Block(id: e.id, kind: .lead(p)))
                } else {
                    together.append(p)
                }
            case .folder(let id, let items):
                flush()
                out.append(Block(id: e.id, kind: .folder(id, items)))
            }
        }
        flush()
        return out
    }

    @ViewBuilder
    private func projectGrid(_ items: [Project], inFolder: Bool) -> some View {
        if asList {
            VStack(spacing: inFolder ? 0 : 8) {
                ForEach(items) { p in
                    // In a folder's card the rows have no card of their own: a thin line parts them.
                    if inFolder && p.id != items.first?.id {
                        Rectangle().fill(Pal.outlineSoft).frame(height: 1).padding(.horizontal, 8)
                    }
                    card(p, .row, inFolder: inFolder)
                }
            }
        } else {
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 12, alignment: .top),
                                     count: HomeRows.columns(listWidth)), spacing: 16) {
                ForEach(items) { p in card(p, .square, inFolder: inFolder) }
            }
        }
    }

    private var projectsHeading: some View {
        HStack {
            Text(L.s("הפרויקטים שלי"))
                .font(.allo(16, .bold, relativeTo: .headline))
                .accessibilityAddTraits(.isHeader)
            Spacer()
            HStack(spacing: 0) {
                viewButton(.gridView, L.s("תצוגת רשת"), on: !asList, id: "home-grid") { asList = false }
                viewButton(.listView, L.s("תצוגת רשימה"), on: asList, id: "home-list") { asList = true }
            }
            .padding(2)
            .background(Pal.surface2, in: Capsule())
            .accessibilityElement(children: .contain)
            .accessibilityLabel(L.s("תצוגת הפרויקטים"))
        }
    }

    private func viewButton(_ glyph: OnitGlyph, _ label: String, on: Bool, id: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            OnitIcon(glyph, size: 20)
                .foregroundColor(on ? Pal.text : Pal.muted)
                .frame(width: 48, height: 40)
                .background(on ? Pal.surface3 : Color.clear, in: Capsule())
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
        .accessibilityAddTraits(on ? .isSelected : [])
        .accessibilityIdentifier(id)
    }

    /// "Face detection didn't finish": at the top, in the warning colour, with the way back in (the editor goes on with it).
    private func unfinishedAlert(_ p: Project) -> some View {
        VStack(spacing: 12) {
            HStack(alignment: .top, spacing: 12) {
                OnitIcon(.shieldAlert, size: 24).foregroundColor(Pal.amber)
                VStack(alignment: .leading, spacing: 2) {
                    Text(L.s("זיהוי הפנים לא הסתיים")).font(.allo(16, .bold, relativeTo: .headline))
                    Text(p.name + " · " + L.s("הפנים עוד לא טושטשו")).font(.allo(14)).foregroundColor(Pal.muted)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            Button {
                open(ProjectRoute(id: p.id))
            } label: {
                Text(L.s("פתח והמשך"))
                    .font(.allo(14, .semibold))
                    .frame(maxWidth: .infinity, minHeight: 48)
                    .overlay(Capsule().strokeBorder(Pal.outline, lineWidth: 1))
                    .contentShape(Capsule())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("home-continue")
        }
        .padding(16)
        .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(Pal.amber, lineWidth: 1))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("home-alert")
    }

    private func card(_ p: Project, _ shape: ProjectCardShape, inFolder: Bool) -> some View {
        // A project of the batch being processed can't be renamed, deleted or opened yet: a tap shows the queue.
        ProjectCard(project: p, shape: shape, locked: runner.isLocked(project: p), inFolder: inFolder,
                    leadHeight: listWidth >= 600 ? 200 : 140,
                    onOpen: {
                        if let b = p.batch, runner.isLocked(project: p) { runner.screen = .queue(b.id) } else { open(ProjectRoute(id: p.id)) }
                    },
                    onRename: { question = .rename(p) },
                    onDelete: { question = .delete(p) })
    }

    private func folderCard(_ id: UUID, _ items: [Project]) -> some View {
        let isOpen = list.openFolders.contains(id)
        let name = ProjectGroups.folderName(items)
        let locked = runner.isLocked(batch: id)
        let last = items.map { $0.modified }.max() ?? Date()
        let thisYear = Calendar.current.component(.year, from: last) == Calendar.current.component(.year, from: Date())
        let day = thisYear ? ProjectPills.when(last, language: settings.language, time: false) : ProjectGroups.numericDay(last)
        let count = items.count == 1 ? L.s("סרטון אחד") : L.s("%d סרטונים", items.count)
        let unfinished = !locked && (runner.record(id).map { $0.hasUnfinished && !$0.cancelled } ?? false)
        return VStack(spacing: 0) {
            VStack(spacing: 8) {
                HStack(spacing: 12) {
                    VStack(spacing: 2) {
                        ForEach(0..<2, id: \.self) { row in
                            HStack(spacing: 2) {
                                ForEach(0..<2, id: \.self) { col in
                                    let i = row * 2 + col
                                    Rectangle()
                                        .fill(Pal.bg)
                                        .frame(width: 23, height: 23)
                                        .overlay {
                                            if i < items.count {
                                                ProjectThumb(url: store.thumbURL(items[i].id), faces: items[i].edit.faces)
                                            }
                                        }
                                        .clipShape(RoundedRectangle(cornerRadius: 4, style: .continuous))
                                }
                            }
                        }
                    }
                    VStack(alignment: .leading, spacing: 0) {
                        // A given name is one line; the date and time are never cut (they tell two batches apart).
                        Text(name).font(.allo(16, .bold, relativeTo: .headline))
                            .lineLimit(items.contains(where: { !($0.batch?.name ?? "").isEmpty }) ? 1 : nil)
                        HStack(spacing: 0) {
                            Text(count + " · " + day)
                                .font(.allo(13))
                                .monospacedDigit()
                                .foregroundColor(Pal.muted)
                                .frame(maxWidth: .infinity, alignment: .leading)
                            if !locked {
                                CardActions(name: name, onRename: { question = .renameFolder(id, name) },
                                            onDelete: { question = .deleteFolder(id, name, items) })
                            }
                        }
                        .frame(minHeight: 48)
                    }
                    OnitIcon(.keyboardArrowDown)
                        .foregroundColor(Pal.muted)
                        .rotationEffect(.degrees(isOpen ? 180 : 0))
                }
                if locked, let e = runner.engine {
                    OnitProgressBar(value: e.overallProgress)
                    Text(L.s("אי אפשר לשנות שם או למחוק בזמן שהעיבוד רץ"))
                        .font(.allo(14))
                        .foregroundColor(Pal.muted)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
            .padding(.init(top: 12, leading: 12, bottom: 12, trailing: 8))
            .contentShape(Rectangle())
            .onTapGesture {
                withAnimation(.easeOut(duration: 0.25)) {
                    if isOpen { list.openFolders.remove(id) } else { list.openFolders.insert(id) }
                }
            }
            .accessibilityElement(children: .contain)
            .accessibilityValue(isOpen ? L.s("התיקייה פתוחה") : L.s("התיקייה סגורה"))
            .accessibilityIdentifier("home-batch-folder")
            if isOpen {
                Rectangle().fill(Pal.outlineSoft).frame(height: 1)
                VStack(spacing: 8) {
                    projectGrid(items, inFolder: true)
                    // iOS stops a batch when the app is ended: the way to go on with it (BatchQueueView).
                    if unfinished {
                        Button(L.s("המשך עיבוד")) { runner.screen = .queue(id) }
                            .buttonStyle(SoftButtonStyle())
                            .accessibilityIdentifier("home-batch-resume")
                    }
                }
                .padding(asList ? 4 : 12)
            }
        }
        .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(Pal.outlineSoft, lineWidth: 1))
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
    }

    // MARK: Questions

    @ViewBuilder
    private func sheetBody(_ q: HomeQuestion) -> some View {
        switch q {
        case .rename(let p):
            RenameSheetBody(title: L.s("שם הפרויקט"), initial: p.name,
                            onSave: { store.rename(p.id, to: $0); question = nil }, onCancel: { question = nil })
        case .renameFolder(let id, let name):
            RenameSheetBody(title: L.s("שם התיקייה"), initial: name,
                            onSave: { store.renameBatch(id, to: $0); question = nil }, onCancel: { question = nil })
        case .delete(let p):
            DeleteSheetBody(title: L.s("למחוק את הפרויקט?"), name: p.name,
                            message: L.s("יפונו %@. הסרטון המקורי לא יימחק.", ProjectGroups.projectSize(folderSize(store.folder(p.id)))),
                            hint: L.s("אפשר לבטל כמה שניות אחרי המחיקה."),
                            onConfirm: { question = nil; deleteWithUndo(p) }, onCancel: { question = nil })
        case .deleteFolder(let id, let name, let items):
            let size = ProjectGroups.projectSize(items.reduce(Int64(0)) { $0 + folderSize(store.folder($1.id)) })
            DeleteSheetBody(title: L.s("למחוק את התיקייה?"), name: name,
                            message: items.count == 1
                                ? L.s("פרויקט אחד יימחק (יפונו %@). הסרטונים ששמורים בגלריה, והסרטונים המקוריים, לא יימחקו.", size)
                                : L.s("%d פרויקטים יימחקו (יפונו %@). הסרטונים ששמורים בגלריה, והסרטונים המקוריים, לא יימחקו.", items.count, size),
                            hint: nil,
                            onConfirm: { question = nil; store.deleteBatch(id) }, onCancel: { question = nil })
        }
    }

    private func deleteWithUndo(_ p: Project) {
        store.commitDeletes()
        withAnimation(.easeOut(duration: 0.25)) {
            store.hide(p.id)
            undoable = p
        }
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: UInt64(homeUndoSeconds * 1_000_000_000))
            guard undoable?.id == p.id else { return }
            undoable = nil
            store.commitDeletes()
        }
    }

    private func undoToast(_ p: Project) -> some View {
        HomeUndoToast {
            store.restore(p.id)
            undoable = nil
        }
        .id(p.id)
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

/// "Project deleted" with Undo, above the dock, with the time left as a bar.
private struct HomeUndoToast: View {
    let undo: () -> Void
    @State private var left: CGFloat = 1

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Text(L.s("הפרויקט נמחק")).font(.allo(14))
                Spacer()
                Button(L.s("בטל"), action: undo)
                    .buttonStyle(OnitTextButtonStyle())
                    .accessibilityIdentifier("home-undo-delete")
            }
            .padding(.leading, 16)
            .padding(.trailing, 8)
            .frame(minHeight: 48)
            GeometryReader { g in
                Rectangle().fill(Pal.outline).frame(width: g.size.width * left)
            }
            .frame(height: 3)
        }
        .background(Pal.surface3)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .padding(8)
        .onAppear { withAnimation(.linear(duration: homeUndoSeconds)) { left = 0 } }
    }
}

struct RenameSheetBody: View {
    let title: String
    let initial: String
    let onSave: (String) -> Void
    let onCancel: () -> Void
    @State private var name = ""
    @FocusState private var typing: Bool

    private var blank: Bool { name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(title).font(.allo(20, .semibold, relativeTo: .title3)).accessibilityAddTraits(.isHeader)
            TextField(title, text: $name)
                .focused($typing)
                .onitField(focused: typing)
                .accessibilityIdentifier("rename-field")
            Button { onSave(name) } label: { Text(L.s("שמור")) }
                .buttonStyle(PrimaryButtonStyle())
                .disabled(blank)
                .opacity(blank ? 0.4 : 1)
            Button { onCancel() } label: { Text(L.s("ביטול")).frame(maxWidth: .infinity) }
                .buttonStyle(OnitTextButtonStyle(color: Pal.text))
        }
        .onAppear { name = initial }
    }
}

struct DeleteSheetBody: View {
    let title: String
    let name: String
    let message: String
    let hint: String?
    let onConfirm: () -> Void
    let onCancel: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(.allo(20, .semibold, relativeTo: .title3)).accessibilityAddTraits(.isHeader)
            Text(name).font(.allo(16, .bold, relativeTo: .headline)).lineLimit(2)
            Text(message).font(.allo(14))
            if let h = hint { Text(h).font(.allo(14)).foregroundColor(Pal.muted) }
            Button { onConfirm() } label: { Text(L.s("מחק")) }
                .buttonStyle(PrimaryButtonStyle(tint: Pal.danger, fg: Pal.bg))
                .padding(.top, 8)
                .accessibilityIdentifier("delete-confirm")
            Button { onCancel() } label: { Text(L.s("ביטול")).frame(maxWidth: .infinity) }
                .buttonStyle(OnitTextButtonStyle(color: Pal.text))
        }
    }
}

/// What a project has (Projects/ProjectPills.swift), with its icon and color.
struct ProjectPill {
    var text: String
    var glyph: OnitGlyph?
    var color: Color
    var warning = false
}

func projectPills(_ p: Project) -> [ProjectPill] {
    ProjectPills.of(p.edit).map { spec in
        switch spec.kind {
        case .unfinished: return ProjectPill(text: spec.text, glyph: .shieldAlert, color: Pal.amber, warning: true)
        case .blurs: return ProjectPill(text: spec.text, glyph: .face, color: EditorGroup.faces.color)
        case .subs: return ProjectPill(text: spec.text, glyph: .subtitles, color: EditorGroup.subs.color)
        case .bleeped: return ProjectPill(text: spec.text, glyph: .waveform, color: EditorGroup.subs.color)
        case .voice: return ProjectPill(text: spec.text, glyph: .mic, color: EditorGroup.sound.color)
        case .sounds: return ProjectPill(text: spec.text, glyph: .music, color: EditorGroup.sound.color)
        case .background: return ProjectPill(text: spec.text, glyph: .background, color: EditorGroup.picture.color)
        case .cuts: return ProjectPill(text: spec.text, glyph: .cut, color: EditorGroup.edit.color)
        case .none: return ProjectPill(text: spec.text, glyph: nil, color: Pal.muted)
        }
    }
}

enum ProjectCardShape {
    case lead, square, row
}

/// Rename toward the name, delete at the card's outer edge.
struct CardActions: View {
    let name: String
    let onRename: () -> Void
    let onDelete: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            button(.edit, L.s("שנה שם") + ": " + name, "project-rename", onRename)
            button(.delete, L.s("מחק") + ": " + name, "project-delete", onDelete)
        }
    }

    private func button(_ glyph: OnitGlyph, _ label: String, _ id: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            OnitIcon(glyph, size: 20)
                .foregroundColor(Pal.muted)
                .frame(width: 44, height: 48)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
        .accessibilityIdentifier(id)
    }
}

struct ProjectCard: View {
    let project: Project
    let shape: ProjectCardShape
    var locked = false
    var inFolder = false
    var leadHeight: CGFloat = 140
    let onOpen: () -> Void
    let onRename: () -> Void
    let onDelete: () -> Void
    @EnvironmentObject private var settings: AppSettings
    @EnvironmentObject private var store: ProjectStore
    @Environment(\.homeStackDates) private var stackDate

    var body: some View {
        let pills = projectPills(project)
        let main = pills[0]
        let unfinished = project.edit.faces.faceBlurPending
        Group {
            switch shape {
            case .lead:
                VStack(alignment: .leading, spacing: 8) {
                    picture
                        .frame(height: leadHeight)
                        .frame(maxWidth: .infinity)
                        .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                        .overlay(alignment: .bottomLeading) { ProjectPillLabel(pill: main).padding(8) }
                        .onTapGesture(perform: onOpen)
                    VStack(alignment: .leading, spacing: 0) {
                        Text(L.s("המשך מאיפה שעצרת")).font(.allo(14)).foregroundColor(Pal.muted)
                        Text(project.name).font(.allo(22, .semibold, relativeTo: .title2)).lineLimit(2)
                        HStack(spacing: 0) {
                            whenAndLength(time: true).frame(maxWidth: .infinity, alignment: .leading)
                            actions
                        }
                    }
                    // The one card with room for the words and the numbers.
                    if pills.count > 1 { EditsLine(pills: Array(pills.dropFirst()), worded: true) }
                }
                .padding(12)
                .background(Pal.surface2)
                .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(Pal.outlineSoft, lineWidth: 1))
            case .square:
                VStack(alignment: .leading, spacing: 8) {
                    Rectangle()
                        .fill(Pal.bg)
                        .aspectRatio(1, contentMode: .fit)
                        .overlay(picture)
                        .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                        // Only the warning lies on the picture, in words.
                        .overlay(alignment: .bottomLeading) { if unfinished { ProjectPillLabel(pill: main).padding(8) } }
                        .onTapGesture(perform: onOpen)
                    VStack(alignment: .leading, spacing: 0) {
                        Text(project.name).font(.allo(16, .bold, relativeTo: .headline)).lineLimit(1)
                        whenAndLength(time: false)
                    }
                    let rest = unfinished ? Array(pills.dropFirst()) : pills
                    EditsLine(pills: rest)
                    HStack(spacing: 0) {
                        Spacer(minLength: 0)
                        actions
                    }
                }
            case .row:
                HStack(spacing: 12) {
                    picture
                        .frame(width: 64, height: 64)
                        .background(Pal.bg)
                        .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                    VStack(alignment: .leading, spacing: 4) {
                        HStack(spacing: 0) {
                            VStack(alignment: .leading, spacing: 0) {
                                Text(project.name).font(.allo(16, .bold, relativeTo: .headline)).lineLimit(1)
                                if !stackDate { whenAndLength(time: false) }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            actions
                        }
                        if stackDate { whenAndLength(time: false) }
                        EditsLine(pills: pills, row: true)
                    }
                }
                .padding(8)
                .background(inFolder ? Color.clear : Pal.surface2)
            }
        }
        .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .onTapGesture(perform: onOpen)
        .accessibilityElement(children: .contain)
        .accessibilityLabel(([project.name, ProjectPills.when(project.modified, language: settings.language),
                              ProjectGroups.durationText(project.duration)] + pills.map { $0.text }).joined(separator: ", "))
        .accessibilityAddTraits(.isButton)
    }

    private var picture: some View {
        Color.clear
            .overlay(ProjectThumb(url: store.thumbURL(project.id), faces: project.edit.faces))
            .clipped()
            .contentShape(Rectangle())
    }

    /// The actions' place is kept while they're locked, so every card of a shape is as tall as the next.
    @ViewBuilder
    private var actions: some View {
        if locked {
            Color.clear.frame(width: 1, height: 48)
        } else {
            CardActions(name: project.name, onRename: onRename, onDelete: onDelete)
        }
    }

    /// When and how long, on one line: a date too long loses its time of day, then is written as numbers; the length is
    /// left out whole where it doesn't fit beside the date.
    private func whenAndLength(time: Bool) -> some View {
        let length = " · \u{2066}" + ProjectGroups.durationText(project.duration) + "\u{2069}"
        func line(_ text: String) -> some View {
            Text(text).font(.allo(13)).monospacedDigit().foregroundColor(Pal.muted).lineLimit(1)
        }
        let full = ProjectPills.when(project.modified, language: settings.language, time: time)
        let day = ProjectPills.when(project.modified, language: settings.language, time: false)
        let numbers = ProjectGroups.numericDay(project.modified)
        return ViewThatFits(in: .horizontal) {
            line(full + length)
            line(full)
            line(day + length)
            line(day)
            line(numbers + length)
            line(numbers)
        }
    }
}

/// One label: icon and word, on a soft mix of its colour.
struct ProjectPillLabel: View {
    let pill: ProjectPill

    var body: some View {
        HStack(spacing: 4) {
            if let glyph = pill.glyph { OnitIcon(glyph, size: 14) }
            Text(pill.text).font(.allo(13, .semibold))
        }
        .foregroundColor(pill.color)
        .padding(.horizontal, 10)
        .padding(.vertical, 3)
        .background(Pal.surface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(pill.color.opacity(0.14)).allowsHitTesting(false))
    }
}

/// What a project has, on one line: an icon for each edit (`worded`: the words with their numbers). An unfinished face
/// detection is first, in words, and never left out; what doesn't fit beside it is counted in a "+N".
struct EditsLine: View {
    let pills: [ProjectPill]
    var worded = false
    var row = false

    var body: some View {
        ViewThatFits(in: .horizontal) {
            ForEach((0..<max(1, pills.count)).map { pills.count - $0 }, id: \.self) { n in
                HStack(spacing: 4) {
                    ForEach(0..<min(n, pills.count), id: \.self) { i in edit(pills[i]) }
                    if n < pills.count {
                        Text("\u{2066}+\(pills.count - n)\u{2069}")
                            .font(.allo(13))
                            .foregroundColor(Pal.muted)
                            .frame(width: 26, height: 26)
                            .background(Pal.surface3, in: Circle())
                    }
                }
                .fixedSize()
            }
        }
        .frame(maxWidth: .infinity, minHeight: 26, alignment: .leading)
    }

    @ViewBuilder
    private func edit(_ pill: ProjectPill) -> some View {
        if pill.glyph == nil {
            Text(pill.text).font(.allo(13)).foregroundColor(Pal.muted).lineLimit(1)
        } else if pill.warning {
            ProjectPillLabel(pill: row ? ProjectPill(text: L.s("הפנים לא טושטשו"), glyph: pill.glyph, color: pill.color, warning: true) : pill)
        } else if worded {
            ProjectPillLabel(pill: pill)
        } else if let glyph = pill.glyph {
            OnitIcon(glyph, size: 16, label: pill.text)
                .foregroundColor(pill.color)
                .frame(width: 26, height: 26)
                .background(pill.color.opacity(0.14), in: Circle())
        }
    }
}
