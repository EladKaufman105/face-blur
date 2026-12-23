// How the batch shows up on the home screen: the entry button (hidden while a batch runs), the banner while it runs, the
// folders of results in Projects, and the screens (setup, queue and review) that open over the home screen.
import SwiftUI

/// "Several videos": in the dock. Hidden while a batch runs (the banner is shown instead): a second batch is refused.
struct BatchEntryButton: View {
    @ObservedObject private var runner = BatchRunner.shared

    var body: some View {
        if !runner.isBusy {
            Button {
                runner.screen = .setup
            } label: {
                Label(L.s("כמה סרטונים"), systemImage: "square.stack")
                    .font(.allo(14, .medium))
                    .foregroundColor(Pal.muted)
                    .frame(maxWidth: .infinity, minHeight: 36)
            }
            .accessibilityIdentifier("home-batch")
        }
    }
}

/// A line under the header while a batch runs; a tap opens it.
struct BatchBanner: View {
    @ObservedObject private var runner = BatchRunner.shared

    var body: some View {
        if runner.isBusy, let e = runner.engine {
            let r = e.record
            Button {
                runner.screen = .queue(r.id)
            } label: {
                HStack(spacing: 10) {
                    OnitSpinner()
                    VStack(alignment: .leading, spacing: 2) {
                        Text(e.state == .paused ? L.s("העיבוד מושהה: חזרו לאפליקציה כדי להמשיך")
                             : L.s("מעבד סרטונים · %d מתוך %d", min(r.items.count, r.doneCount + 1), r.items.count))
                            .font(.allo(14, .semibold))
                        Text(L.s("תבנית") + ": " + r.templateName)
                            .font(.allo(12))
                            .foregroundColor(Pal.muted)
                    }
                    Spacer(minLength: 0)
                    Image(systemName: "chevron.right").font(.system(size: 13)).foregroundColor(Pal.muted)
                        .flipsForRightToLeftLayoutDirection(true)
                }
                .foregroundColor(Pal.text)
                .padding(12)
                .background(Pal.primarySoft, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                .padding(.horizontal, 18)
                .padding(.bottom, 6)
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("batch-banner")
        }
    }
}

/// Attaches the batch's screens to the home screen and gives the runner the app's store and status strip.
struct BatchHost: ViewModifier {
    let open: (ProjectRoute) -> Void
    @EnvironmentObject private var store: ProjectStore
    @EnvironmentObject private var tasks: TaskCenter
    @ObservedObject private var runner = BatchRunner.shared

    func body(content: Content) -> some View {
        content
            .onAppear { runner.attach(store: store, tasks: tasks) }
            .fullScreenCover(item: $runner.screen) { screen in
                Group {
                    switch screen {
                    case .setup:
                        BatchSetupView()
                    case .queue(let id):
                        BatchQueueView(batchID: id, onCheck: { pid in
                            runner.screen = nil
                            open(ProjectRoute(id: pid))
                        })
                    }
                }
                // The batch's screens cover the root's translation host: they have their own.
                .background(SubsTranslateHostSlot())
            }
    }
}

extension View {
    func batchHost(open: @escaping (ProjectRoute) -> Void) -> some View {
        modifier(BatchHost(open: open))
    }
}

/// The folders of batch results in Projects.
struct BatchFoldersSection: View {
    let columns: [GridItem]
    @EnvironmentObject private var store: ProjectStore
    @ObservedObject private var runner = BatchRunner.shared
    @State private var renaming: UUID?
    @State private var renameText = ""
    @State private var deleting: UUID?

    private struct Folder: Identifiable {
        var id: UUID
        var name: String
        var at: Date
        var projects: [Project]
        var record: BatchRecord?
    }

    private var folders: [Folder] {
        var byID: [UUID: Folder] = [:]
        for p in store.projects {
            guard let b = p.batch else { continue }
            var f = byID[b.id] ?? Folder(id: b.id, name: b.name, at: b.at, projects: [], record: runner.record(b.id))
            f.projects.append(p)
            byID[b.id] = f
        }
        return byID.values.sorted { $0.at > $1.at }
    }

    var body: some View {
        let list = folders
        if !list.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                Text(L.s("תיקיות"))
                    .font(.allo(16, .semibold, relativeTo: .headline))
                LazyVGrid(columns: columns, spacing: 14) {
                    ForEach(list) { f in
                        card(f)
                    }
                }
            }
            .accessibilityIdentifier("home-batch-folders")
            .onitDialog(L.s("שינוי שם"), isPresented: Binding<Bool>(get: { renaming != nil }, set: { if !$0 { renaming = nil } }),
                        field: OnitDialogField(placeholder: L.s("שם התיקייה"), text: $renameText), buttons: [
                            OnitDialogButton(title: L.s("ביטול"), role: .cancel) { renaming = nil },
                            OnitDialogButton(title: L.s("שמור")) {
                                if let id = renaming { store.renameBatch(id, to: renameText) }
                                renaming = nil
                            },
                        ])
            .onitDialog(L.s("למחוק את התיקייה?"), isPresented: Binding<Bool>(get: { deleting != nil }, set: { if !$0 { deleting = nil } }),
                        message: L.s("הפרויקטים שבתיקייה יימחקו. סרטונים ששמרתם בגלריה נשארים שם."), buttons: [
                            OnitDialogButton(title: L.s("ביטול"), role: .cancel) { deleting = nil },
                            OnitDialogButton(title: L.s("מחק"), role: .destructive) {
                                if let id = deleting { store.deleteBatch(id) }
                                deleting = nil
                            },
                        ])
        }
    }

    private func card(_ f: Folder) -> some View {
        let locked = runner.isLocked(batch: f.id)
        let rec = runner.record(f.id) ?? f.record
        return Button {
            runner.screen = .queue(f.id)
        } label: {
            VStack(alignment: .leading, spacing: 8) {
                ZStack(alignment: .topTrailing) {
                    Rectangle()
                        .fill(Pal.surface3)
                        .aspectRatio(4.0 / 3.0, contentMode: .fit)
                        .overlay(
                            BatchThumb(url: f.projects.first.map { store.thumbURL($0.id) })
                        )
                        .clipped()
                    if locked {
                        Image(systemName: "lock.fill")
                            .font(.system(size: 12))
                            .foregroundColor(.white)
                            .padding(7)
                            .background(Color.black.opacity(0.6), in: Circle())
                            .padding(8)
                    }
                }
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                VStack(alignment: .leading, spacing: 3) {
                    Label(f.name, systemImage: "folder.fill")
                        .font(.allo(14, .semibold))
                        .lineLimit(1)
                    if let r = rec {
                        if locked {
                            Text(L.s("מעבד סרטונים · %d מתוך %d", min(r.items.count, r.doneCount + 1), r.items.count))
                                .font(.allo(12, .medium))
                                .foregroundColor(Pal.primary)
                        } else {
                            Text(L.s("נשמרו %d מתוך %d", r.savedCount, r.items.count))
                                .font(.allo(12))
                                .foregroundColor(Pal.muted)
                            if r.hasUnfinished {
                                Text(L.s("העיבוד לא הסתיים"))
                                    .font(.allo(12, .medium))
                                    .foregroundColor(Pal.amber)
                            } else if r.checkCount > 0 {
                                Text(L.s("%d לבדיקה", r.checkCount))
                                    .font(.allo(12, .medium))
                                    .foregroundColor(Pal.amber)
                            }
                        }
                    } else {
                        Text(L.s("%d סרטונים", f.projects.count))
                            .font(.allo(12))
                            .foregroundColor(Pal.muted)
                    }
                }
                .padding(.horizontal, 4)
                .padding(.bottom, 4)
            }
            .background(Pal.surface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("home-batch-folder")
        .contextMenu {
            // A running batch's folder cannot be renamed or deleted.
            if !locked {
                Button {
                    renameText = f.name
                    renaming = f.id
                } label: { Label(L.s("שינוי שם"), systemImage: "pencil") }
                Button(role: .destructive) {
                    deleting = f.id
                } label: { Label(L.s("מחק"), systemImage: "trash") }
            }
        }
    }
}

/// A project's thumbnail, read off the main thread.
struct BatchThumb: View {
    let url: URL?
    @State private var image: UIImage?

    var body: some View {
        Group {
            if let image = image {
                Image(uiImage: image).resizable().scaledToFill()
            } else {
                Image(systemName: "film").foregroundColor(Pal.muted)
            }
        }
        .task(id: url) {
            guard let u = url else { return }
            let img = await Task.detached(priority: .utility) { () -> UIImage? in
                guard let d = try? Data(contentsOf: u) else { return nil }
                return UIImage(data: d)
            }.value
            image = img
        }
    }
}
