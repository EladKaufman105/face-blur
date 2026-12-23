import SwiftUI
import UIKit

/// The measured heights of the rows of the phone's stage, by name.
private struct EditorRowHeightsKey: PreferenceKey {
    static let defaultValue: [String: CGFloat] = [:]
    static func reduce(value: inout [String: CGFloat], nextValue: () -> [String: CGFloat]) {
        value.merge(nextValue()) { a, b in max(a, b) }
    }
}

private extension View {
    func measured(_ name: String) -> some View {
        background(GeometryReader { g in
            Color.clear.preference(key: EditorRowHeightsKey.self, value: [name: g.size.height])
        })
    }
}

/// The editor: a top bar, the video, the status line, the transport, the timeline, the alerts, the selected piece's
/// bar, the open group's panel and the group bar (a phone: one column; an iPad: the groups in a rail, the panel beside
/// the video).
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
    // The phone's tool sheet.
    @State private var snap: EditorSheetSnap
    @State private var lastOpenSnap: EditorSheetSnap = .half
    @State private var dragDelta: CGFloat = 0
    @State private var dragging = false
    @State private var rowHeights: [String: CGFloat] = [:]
    @StateObject private var zoom = TimelineZoom()
    @StateObject private var thumbs = TimelineThumbnails()
    @State private var keyboard = false

    init(project: Project, store: ProjectStore, tasks: TaskCenter, openExport: Bool, close: @escaping () -> Void) {
        self.openExport = openExport
        self.close = close
        _model = StateObject(wrappedValue: EditorModel(project: project, store: store, tasks: tasks))
        var first = EditorSheetSnap.peek
        #if DEBUG
        first = DemoLaunch.sheet
        #endif
        _snap = State(initialValue: first)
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
            ExportSheet(model: model, onHome: { close() })
                .environmentObject(settings)
                .environmentObject(store)
                .environment(\.layoutDirection, settings.layoutDirection)
                .environment(\.locale, settings.language.locale)
                .preferredColorScheme(settings.theme.colorScheme)
                .font(.allo(16))
        }
        .fullScreenCover(isPresented: $model.fullPreview) {
            FullPreview(model: model, player: model.player, faces: model.faces)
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
            thumbs.throttle = thumbThrottle
            thumbs.load(asset: model.asset, duration: model.sourceDuration)
            if openExport && !didAutoOpen {
                didAutoOpen = true
                showExport = true
            }
        }
        .onDisappear {
            TemplateSession.shared.cancel(project: model.projectID)
            SubsTranslateJobs.shared.job(for: model.projectID).interrupt()
            thumbs.cancel()
            model.close()
        }
        .onChange(of: thumbThrottle) { thumbs.throttle = $0 }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in
            keyboard = sizeClass != .regular
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in
            keyboard = false
        }
        .onChange(of: model.group) { _ in
            // A group opened by something other than the group bar (an alert's action, "make subtitles") shows its panel.
            if snap == .peek && sizeClass != .regular { withAnimation(sheetAnimation) { snap = lastOpenSnap } }
        }
        .onChange(of: model.notice) { value in
            guard value != nil else { return }
            DispatchQueue.main.asyncAfter(deadline: .now() + 3) { model.notice = nil }
        }
    }

    // MARK: Layouts

    private var sheetAnimation: Animation { return .spring(response: 0.32, dampingFraction: 0.86) }

    /// The filmstrip stays out of the way: paused under the export sheet, slower beside heavy work.
    private var thumbThrottle: TimelineThumbnails.Throttle {
        if showExport { return .paused }
        let heavy = tasks.tasks(for: model.projectID).contains { $0.kind == .faces || $0.kind == .subtitles || $0.kind == .picture }
        return heavy ? .slow : .normal
    }

    private var hasStatus: Bool { return !tasks.tasks(for: model.projectID).isEmpty }
    private var hasAlerts: Bool { return model.notice != nil || !model.alerts.isEmpty }
    private var hasBar: Bool { return EditorContextBar.subject(edit: model.edit, selection: model.selection) != nil }

    /// The open tool's lane (the compact timeline shows only that one).
    private var openLane: TimelineOpenLane {
        switch model.group {
        case .subs: return .subs
        case .sound: return .sound
        default: return .blur
        }
    }

    private var fullTimelineHeight: CGFloat {
        let c = TimelineContent.make(edit: model.edit)
        return TimelineLanes.fullHeight(subs: !c.cues.isEmpty, sfx: !c.sounds.isEmpty, rows: c.rows.count)
    }

    private func phoneLayout(_ size: CGSize) -> some View {
        let status = hasStatus, alerts = hasAlerts, bar = hasBar
        // The video, the status line, the transport, the timeline, the alerts, the bar and the sheet, and the gaps between.
        let rows = 3 + (status ? 1 : 0) + (keyboard ? 0 : 1) + (alerts ? 1 : 0) + (bar ? 1 : 0)
        var extra = CGFloat(rows - 1) * EditorSheetSpec.gap
        if status { extra += rowHeights["status"] ?? 48 }
        if alerts { extra += rowHeights["alerts"] ?? 0 }
        if bar { extra += rowHeights["bar"] ?? 56 }
        let spec = EditorSheetSpec(height: max(300, size.height), extra: extra, tlFull: fullTimelineHeight)
        let shown: EditorSheetSnap = snap == .half && !spec.hasHalf ? .full : snap
        let base = spec.points(shown)
        let cur = min(spec.full, max(spec.peekHeight, base - dragDelta))
        let open = cur > EditorSheetSpec.peek + 1
        let timeline = spec.timeline(sheetHeight: cur)
        let density: TimelineDensity = keyboard ? .mini : timeline.density
        let videoKeyboard = min(120, max(72, 0.22 * size.height))
        return VStack(spacing: EditorSheetSpec.gap) {
            stageView(minHeight: keyboard ? videoKeyboard : max(0, spec.stageMin - 1), maxHeight: keyboard ? videoKeyboard : nil)
                .padding(.horizontal, 8)
            if status {
                StatusStrip(tasks: tasks, projectID: model.projectID)
                    .padding(.horizontal, 8)
                    .measured("status")
            }
            if !keyboard {
                TransportBar(model: model, player: model.player, zoom: zoom)
                    .padding(.horizontal, 8)
            }
            timelineView(density: density, fitRows: true) { setSnap(spec.hasHalf ? .half : .full) }
                .frame(height: keyboard ? spec.miniHeight : timeline.height, alignment: .top)
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                .padding(.horizontal, 8)
            if alerts {
                alertsView
                    .padding(.horizontal, 8)
                    .measured("alerts")
            }
            if bar {
                EditorContextBar(model: model, faces: model.faces) { if snap == .peek { setSnap(lastOpenSnap) } }
                    .padding(.horizontal, 8)
                    .measured("bar")
            }
            sheet(spec: spec, height: cur, open: open)
        }
        .onPreferenceChange(EditorRowHeightsKey.self) { rowHeights = $0 }
    }

    private func timelineView(density: TimelineDensity, fitRows: Bool, onMiniTap: (() -> Void)?) -> some View {
        TimelineView(model: model, player: model.player, zoom: zoom, thumbs: thumbs, density: density, open: openLane,
                     fitRows: fitRows, onMiniTap: onMiniTap)
    }

    // MARK: The tool sheet

    /// The sheet: a handle row (drag, or tap to fold and unfold), the open group's panel, the groups row at the foot.
    /// With the keyboard up only the panel is left (the web's and Android's keyboard sheet).
    private func sheet(spec: EditorSheetSpec, height: CGFloat, open: Bool) -> some View {
        let g = model.group
        return VStack(spacing: 0) {
            if !keyboard {
                handleRow(spec: spec)
            }
            sheetPanel(group: g)
                .frame(height: keyboard ? nil : max(0, height - EditorSheetSpec.peek))
                .frame(maxHeight: keyboard ? CGFloat.infinity : nil)
                .clipped()
                .opacity(open || keyboard ? 1 : 0)
                .allowsHitTesting(open || keyboard)
                .accessibilityHidden(!(open || keyboard))
            if !keyboard {
                GroupBar(model: model, onTap: { groupTapped($0) })
                    .padding(.horizontal, 4)
                    .frame(height: EditorSheetSpec.groupsRow)
                    .contentShape(Rectangle())
                    .simultaneousGesture(sheetDrag(spec: spec))
            }
        }
        .frame(height: keyboard ? nil : height, alignment: .top)
        .frame(maxHeight: keyboard ? CGFloat.infinity : nil)
        .background(alignment: .bottom) {
            UnevenRoundedRectangle(topLeadingRadius: 20, topTrailingRadius: 20, style: .continuous)
                .fill(Pal.surface)
                .shadow(color: Color.black.opacity(0.18), radius: 8, x: 0, y: -2)
                .ignoresSafeArea(.container, edges: .bottom)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("tool-sheet")
    }

    private func handleRow(spec: EditorSheetSpec) -> some View {
        let g = model.group
        return ZStack {
            Capsule()
                .fill(g.color)
                .frame(width: 36, height: 4)
                .frame(maxWidth: .infinity)
                .frame(height: EditorSheetSpec.handleRow)
                .contentShape(Rectangle())
                .onTapGesture { toggleSheet() }
                .gesture(sheetDrag(spec: spec))
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(g.title)
                .accessibilityAddTraits(.isButton)
                .accessibilityAdjustableAction { direction in
                    switch direction {
                    case .increment: stepSnap(1, spec: spec)
                    case .decrement: stepSnap(-1, spec: spec)
                    @unknown default: break
                    }
                }
                .accessibilityIdentifier("sheet-handle")
            // "Smaller" and "Bigger" at the row's end, as the Android app's.
            HStack(spacing: 0) {
                Spacer()
                sizeButton("chevron.down", L.s("הקטן"), id: "sheet-smaller", enabled: snap != .peek) { stepSnap(-1, spec: spec) }
                sizeButton("chevron.up", L.s("הגדל"), id: "sheet-bigger", enabled: snap != .full) { stepSnap(1, spec: spec) }
            }
            .padding(.trailing, 4)
        }
        .frame(height: EditorSheetSpec.handleRow)
    }

    private func sizeButton(_ symbol: String, _ label: String, id: String, enabled: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: 15, weight: .semibold))
                .foregroundColor(Pal.muted)
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.35)
        .accessibilityLabel(label)
        .accessibilityIdentifier(id)
    }

    private func stepSnap(_ d: Int, spec: EditorSheetSpec) {
        let list = spec.snaps
        let now = list.firstIndex(of: snap) ?? (snap == .half ? list.count - 1 : 0)
        setSnap(list[min(list.count - 1, max(0, now + d))])
    }

    /// Drag from the handle row or the groups row: after 8 pt, with fling projection, snapping on release.
    private func sheetDrag(spec: EditorSheetSpec) -> some Gesture {
        DragGesture(minimumDistance: 8, coordinateSpace: .global)
            .onChanged { v in
                dragging = true
                dragDelta = v.translation.height
            }
            .onEnded { v in
                let start = spec.points(snap)
                // Where it would stop if it went on at the speed it was let go with (180 ms ahead).
                let projected = start - v.translation.height - v.velocity.height * 0.18
                let target = spec.nearest(to: projected)
                dragging = false
                withAnimation(sheetAnimation) {
                    snap = target
                    if target != .peek { lastOpenSnap = target }
                    dragDelta = 0
                }
            }
    }

    private func setSnap(_ s: EditorSheetSnap) {
        withAnimation(sheetAnimation) {
            snap = s
            if s != .peek { lastOpenSnap = s }
        }
    }

    /// The handle's tap: peek <-> the snap kept for the session (half to begin with).
    private func toggleSheet() {
        if snap == .peek {
            setSnap(lastOpenSnap)
        } else {
            setSnap(.peek)
        }
    }

    /// A group tap: at peek it opens its panel at the kept snap; a tap on the open group folds the sheet to peek.
    private func groupTapped(_ g: EditorGroup) {
        if g == model.group && snap != .peek {
            setSnap(.peek)
            return
        }
        model.selection = nil
        model.open(g)
        if snap == .peek { setSnap(lastOpenSnap) }
    }

    /// The panel inside the sheet: the group's tabs and its body, which scrolls.
    private func sheetPanel(group g: EditorGroup) -> some View {
        VStack(spacing: 8) {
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

    private func wideLayout(_ size: CGSize) -> some View {
        HStack(spacing: 0) {
            GroupBar(model: model, vertical: true)
                .frame(width: 84)
                .padding(.vertical, 8)
                .background(Pal.surface)
            VStack(spacing: 10) {
                stage
                StatusStrip(tasks: tasks, projectID: model.projectID)
                TransportBar(model: model, player: model.player, zoom: zoom)
                timelineView(density: .full, fitRows: false, onMiniTap: nil)
                    .frame(height: TimelineLanes.make(density: .full, open: openLane, hasSubs: !(model.edit.subs?.cues.isEmpty ?? true),
                                                      hasSfx: !model.edit.soundValue.sfx.isEmpty, rows: 4, fitRows: false).height)
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                alertsView
                EditorContextBar(model: model, faces: model.faces)
            }
            .padding(16)
            .frame(maxWidth: .infinity)
            panel
                .frame(width: min(400, size.width * 0.38))
                .background(Pal.surface.opacity(0.5))
        }
    }

    private var stage: some View { return stageView(minHeight: 120, maxHeight: nil) }

    /// The video, taking what the rest leaves (`maxHeight` nil), but never less than `minHeight`.
    private func stageView(minHeight: CGFloat, maxHeight: CGFloat?) -> some View {
        VideoStage(model: model, player: model.player)
            .frame(minHeight: minHeight, maxHeight: maxHeight ?? .infinity)
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
            .accessibilityIdentifier("video-stage")
    }

    private var alertsView: some View {
        VStack(spacing: 6) {
            noticeView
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
            OnitMenu { pick in
                OnitMenuItem(title: L.s("טשטוש"), symbol: "eye.slash", on: !model.showOutlines) { pick { model.showOutlines = false } }
                OnitMenuItem(title: L.s("קווי מתאר"), symbol: "eye", on: model.showOutlines) { pick { model.showOutlines = true } }
                OnitMenuItem(title: L.s("מסך מלא"), symbol: "arrow.up.left.and.arrow.down.right") { pick { model.fullPreview = true } }
                    .accessibilityIdentifier("editor-full")
                OnitMenuItem(title: L.s("תבנית"), symbol: "wand.and.stars") {
                    pick {
                        model.player.pause()
                        showTemplates = true
                    }
                }
                .accessibilityIdentifier("editor-template")
                PictureSafeZoneMenuItems(model: model, pick: pick)   // Picture: the safe-zone guides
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
