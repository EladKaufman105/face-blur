import SwiftUI

/// The editor: a top bar, the video, the transport, the timeline, the strips, the open group's panel and the
/// group bar (a phone: one column; an iPad: the groups in a rail, the panel beside the video).
struct EditorView: View {
    let openExport: Bool
    let close: () -> Void

    @EnvironmentObject private var settings: AppSettings
    @EnvironmentObject private var store: ProjectStore
    @EnvironmentObject private var tasks: TaskCenter
    @StateObject private var model: EditorModel
    @Environment(\.horizontalSizeClass) private var sizeClass
    @State private var showExport = false
    @State private var showTemplates = false
    @State private var didAutoOpen = false

    init(project: Project, store: ProjectStore, tasks: TaskCenter, openExport: Bool, close: @escaping () -> Void) {
        self.openExport = openExport
        self.close = close
        _model = StateObject(wrappedValue: EditorModel(project: project, store: store, tasks: tasks))
    }

    var body: some View {
        GeometryReader { geo in
            VStack(spacing: 0) {
                topBar
                if sizeClass == .regular && geo.size.width > 700 {
                    wideLayout(geo.size)
                } else {
                    phoneLayout(geo.size)
                }
            }
            .frame(width: geo.size.width, height: geo.size.height)
        }
        .foregroundColor(Pal.text)
        .background(Pal.bg.ignoresSafeArea())
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("editor-root")
        .toolbar(.hidden, for: .navigationBar)
        .sheet(isPresented: $showExport) {
            ExportSheet(model: model)
                .environmentObject(settings)
                .environmentObject(store)
                .environment(\.layoutDirection, settings.layoutDirection)
                .environment(\.locale, settings.language.locale)
                .preferredColorScheme(settings.theme.colorScheme)
                .font(.allo(16))
        }
        .sheet(isPresented: $showTemplates) {
            TemplateSheetView(model: model)
                .environmentObject(settings)
                .environmentObject(store)
                .environment(\.layoutDirection, settings.layoutDirection)
                .environment(\.locale, settings.language.locale)
                .preferredColorScheme(settings.theme.colorScheme)
                .font(.allo(16))
        }
        .onAppear {
            let app = settings
            model.onLookChosen = { look in app.look = look }
            model.faces.resumeIfPending()
            if openExport && !didAutoOpen {
                didAutoOpen = true
                showExport = true
            }
        }
        .onDisappear {
            TemplateSession.shared.cancel(project: model.projectID)
            model.close()
        }
        .onChange(of: model.notice) { value in
            guard value != nil else { return }
            DispatchQueue.main.asyncAfter(deadline: .now() + 3) { model.notice = nil }
        }
    }

    // MARK: Layouts

    private func phoneLayout(_ size: CGSize) -> some View {
        let panelH = min(max(190, size.height * 0.34), 330)
        return VStack(spacing: 8) {
            stage
                .padding(.horizontal, 16)
            TransportBar(model: model, player: model.player)
                .padding(.horizontal, 16)
            TimelineView(model: model, player: model.player)
                .padding(.horizontal, 16)
            strips
                .padding(.horizontal, 16)
            panel
                .frame(height: panelH)
            GroupBar(model: model)
                .padding(.horizontal, 4)
                .background(Pal.surface)
        }
    }

    private func wideLayout(_ size: CGSize) -> some View {
        HStack(spacing: 0) {
            GroupBar(model: model, vertical: true)
                .frame(width: 84)
                .padding(.vertical, 8)
                .background(Pal.surface)
            VStack(spacing: 10) {
                stage
                TransportBar(model: model, player: model.player)
                TimelineView(model: model, player: model.player)
                strips
            }
            .padding(16)
            .frame(maxWidth: .infinity)
            panel
                .frame(width: min(400, size.width * 0.38))
                .background(Pal.surface.opacity(0.5))
        }
    }

    private var stage: some View {
        VideoStage(model: model, player: model.player)
            .frame(minHeight: 120, maxHeight: .infinity)
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
            .accessibilityIdentifier("video-stage")
    }

    private var strips: some View {
        VStack(spacing: 6) {
            noticeView
            StatusStrip(tasks: tasks, projectID: model.projectID)
            AlertStrip(alerts: model.alerts, model: model)
        }
    }

    /// The open group's panel: its tabs (when it has any) and its body.
    private var panel: some View {
        let g = model.group
        return VStack(spacing: 8) {
            Capsule()
                .fill(g.color)
                .frame(width: 36, height: 4)
                .padding(.top, 6)
            if !g.tabs.isEmpty {
                TabsRow(group: g, model: model)
                    .padding(.horizontal, 16)
            }
            ScrollView {
                EditorPanels.view(for: g, tab: model.tab(for: g), model: model)
                    .padding(.horizontal, 16)
                    .padding(.bottom, 16)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("panel")
    }

    @ViewBuilder
    private var noticeView: some View {
        if let n = model.notice {
            Text(n)
                .font(.allo(13))
                .foregroundColor(Pal.onPrimarySoft)
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Pal.primarySoft, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
    }

    // MARK: Top bar

    private var topBar: some View {
        HStack(spacing: 2) {
            Button {
                close()
            } label: {
                Image(systemName: "chevron.backward")
                    .font(.system(size: 18, weight: .semibold))
                    .frame(width: 44, height: 44)
            }
            .accessibilityLabel(L.s("חזרה"))
            .accessibilityIdentifier("editor-back")
            Text(model.projectName)
                .font(.allo(16, .semibold, relativeTo: .headline))
                .lineLimit(1)
            Spacer(minLength: 4)
            Button { model.undo() } label: {
                Image(systemName: "arrow.uturn.backward")
                    .frame(width: 38, height: 44)
            }
            .disabled(!model.canUndo)
            .accessibilityLabel(L.s("בטל"))
            .accessibilityIdentifier("editor-undo")
            Button { model.redo() } label: {
                Image(systemName: "arrow.uturn.forward")
                    .frame(width: 38, height: 44)
            }
            .disabled(!model.canRedo)
            .accessibilityLabel(L.s("בצע שוב"))
            .accessibilityIdentifier("editor-redo")
            Menu {
                Picker(L.s("תצוגה: טשטוש או קווי מתאר"), selection: $model.showOutlines) {
                    Text(L.s("טשטוש")).tag(false)
                    Text(L.s("קווי מתאר")).tag(true)
                }
                Button {
                    model.player.pause()
                    showTemplates = true
                } label: {
                    Label(L.s("תבנית"), systemImage: "wand.and.stars")
                }
                .accessibilityIdentifier("editor-template")
                PictureSafeZoneMenuItems(model: model)   // Picture: the safe-zone guides
            } label: {
                Image(systemName: "ellipsis")
                    .font(.system(size: 18, weight: .semibold))
                    .frame(width: 38, height: 44)
            }
            .accessibilityLabel(L.s("עוד"))
            .accessibilityIdentifier("editor-more")
            Button {
                model.player.pause()
                showExport = true
            } label: {
                Text(L.s("ייצוא"))
                    .font(.allo(15, .semibold))
                    .foregroundColor(Pal.onPrimary)
                    .padding(.horizontal, 16)
                    .frame(minHeight: 36)
                    .background(Pal.primary, in: Capsule())
            }
            .padding(.leading, 4)
            .accessibilityIdentifier("editor-export")
        }
        .padding(.horizontal, 8)
        .frame(height: 52)
    }
}
