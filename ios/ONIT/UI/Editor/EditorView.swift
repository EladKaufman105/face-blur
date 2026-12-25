import Combine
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
    // What the faces' session is doing, for the status line (its progress alone does not redraw the editor).
    @State private var facesRunning = false
    @State private var facesFailed = false
    @State private var facesFollowing = false
    /// The safe-zone guides' chooser shows over the video.
    @State private var safeMenu = false
    @State private var showHint = false
    /// The iPad's side panel was closed with its X.
    @State private var panelHidden = false
    /// The phone's sheet shows the selected thing's properties ("Properties" on the context bar).
    @State private var propsOpen = false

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
            Group {
                if isWide(geo.size) {
                    wideLayout(geo.size)
                } else {
                    VStack(spacing: 0) {
                        topBar(geo.size, wide: false)
                        phoneLayout(geo.size)
                    }
                }
            }
            .frame(width: geo.size.width, height: geo.size.height)
        }
        .foregroundColor(Pal.text)
        .background(Pal.bg.ignoresSafeArea())
        .environment(\.colorScheme, .dark)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("editor-root")
        .toolbar(.hidden, for: .navigationBar)
        .sheet(isPresented: $showExport) {
            ExportSheet(model: model, onHome: { close() })
                .environmentObject(settings)
                .environmentObject(store)
                .environment(\.layoutDirection, settings.layoutDirection)
                .environment(\.locale, settings.language.locale)
                .preferredColorScheme(.dark)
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
                .preferredColorScheme(.dark)
                .font(.allo(16))
        }
        // (Read after the change: the publisher tells before it.)
        .onReceive(model.faces.objectWillChange.receive(on: RunLoop.main)) { _ in readFaces() }
        .onAppear {
            let app = settings
            app.editorAppeared()
            readFaces()
            // The hint is for a video nothing was done to yet, until it is dismissed.
            showHint = !UserDefaults.standard.bool(forKey: EditorHint.seenKey) && !model.edit.faces.blurOn && !model.canUndo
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
            settings.editorDisappeared()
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
        .onChange(of: snap) { if $0 == .peek { propsOpen = false } }
        .onChange(of: propsSubject == nil) { if $0 { propsOpen = false } }
        // A tool asked for by name (an alert's action, a status line): its panel, not the properties or a closed one.
        .onChange(of: model.panelRequest) { _ in
            propsOpen = false
            panelHidden = false
            if snap == .peek && sizeClass != .regular { withAnimation(sheetAnimation) { snap = lastOpenSnap } }
        }
        .onChange(of: model.group) { _ in
            propsOpen = false
            // A group opened by something other than the group bar (an alert's action, "make subtitles") shows its panel.
            if snap == .peek && sizeClass != .regular { withAnimation(sheetAnimation) { snap = lastOpenSnap } }
        }
        .onChange(of: model.notice) { value in
            guard let text = value else { return }
            DispatchQueue.main.asyncAfter(deadline: .now() + EditorNoticeCard.seconds(text)) {
                if model.notice == text { model.notice = nil }
            }
        }
        // Another edit (or an undo) ends the toast: its "Undo" would undo something else.
        .onChange(of: model.undoCount) { count in
            if let n = model.undoNotice, n.step != count { model.undoNotice = nil }
        }
        .onChange(of: model.undoNotice) { value in
            guard let toast = value else { return }
            DispatchQueue.main.asyncAfter(deadline: .now() + 6) {
                if model.undoNotice == toast { model.undoNotice = nil }
            }
        }
    }

    private func isWide(_ size: CGSize) -> Bool {
        return sizeClass == .regular && (size.width >= 840 || (size.width >= 600 && size.width > size.height))
    }

    /// The selected thing that has properties (a blur, a subtitle, a sound effect).
    private var propsSubject: EditorContextBar.Subject? {
        let s = EditorContextBar.subject(edit: model.edit, selection: model.selection)
        return EditorPropertiesPanel.has(s) ? s : nil
    }

    private func readFaces() {
        facesRunning = model.faces.isRunning
        facesFailed = model.faces.issue != nil
        facesFollowing = model.faces.isFollowing
    }

    private func dismissHint() {
        if !showHint { return }
        showHint = false
        UserDefaults.standard.set(true, forKey: EditorHint.seenKey)
    }

    private var faceStatus: FaceStatus? {
        let open = model.faces.openHoles()
        let status = FaceStatus.of(model.edit.faces, running: facesRunning, failed: facesFailed, tasks: hasTasks,
                                   holes: open.places.count, places: open.keys)
        // An alert that says the same, with its actions, is enough.
        if let s = status, s.kind == .blocked, model.alerts.contains(where: { $0.message == s.text }) { return nil }
        return status
    }

    private var shownAlerts: [EditorAlert] {
        let check = faceStatus?.kind == .check
        return model.alerts.filter { a in
            // "%d of %d faces blurred" is on the status line, with the same way to it.
            !(check && a.id == "faces-partial" && a.message == faceStatus?.text)
        }
    }

    private func run(_ action: FaceStatus.Action) {
        switch action {
        case .detect:
            model.open(.faces)
            model.faces.startDetection()
        case .enableAll:
            model.setAllOff(false)
        case .addBlur:
            model.player.pause()
            model.faces.addMode = true
        case .openFaces:
            model.open(.faces)
            panelHidden = false
            if snap == .peek && sizeClass != .regular { setSnap(lastOpenSnap) }
        case .nextHole:
            model.faces.nextHole()
        case .closeCheck(let shown):
            model.faces.closeCheck(shown: shown)
        case .closeOk:
            model.faces.closeOk()
        }
    }

    private var statusBlock: some View {
        VStack(spacing: EditorSheetSpec.gap) {
            StatusStrip(tasks: tasks, projectID: model.projectID)
            if let s = faceStatus {
                FaceStatusLine(status: s, run: run)
            }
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

    private var hasTasks: Bool { return !tasks.tasks(for: model.projectID).isEmpty }
    private var hasAlerts: Bool { return model.notice != nil || !shownAlerts.isEmpty }
    private var liveUndo: EditorUndoNotice? {
        guard let n = model.undoNotice, n.step == model.undoCount else { return nil }
        return n
    }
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
        let status = hasTasks || faceStatus != nil, alerts = hasAlerts, bar = hasBar
        let hint = showHint && snap == .peek && !keyboard && size.height >= 640
        // The video, the status line, the transport, the timeline, the alerts, the bar and the sheet, and the gaps between.
        let rows = 3 + (status ? 1 : 0) + (keyboard ? 0 : 1) + (alerts ? 1 : 0) + (bar ? 1 : 0) + (hint ? 1 : 0)
        var extra = CGFloat(rows - 1) * EditorSheetSpec.gap
        if status { extra += rowHeights["status"] ?? 48 }
        if alerts { extra += rowHeights["alerts"] ?? 0 }
        if bar { extra += rowHeights["bar"] ?? 56 }
        if hint { extra += rowHeights["hint"] ?? 56 }
        let spec = EditorSheetSpec(height: max(300, size.height), extra: extra, tlFull: fullTimelineHeight)
        let shown: EditorSheetSnap = snap == .half && !spec.hasHalf ? .full : snap
        let base = spec.points(shown)
        let cur = min(spec.full, max(spec.peekHeight, base - dragDelta))
        let open = cur > EditorSheetSpec.peek + 1
        let timeline = spec.timeline(sheetHeight: cur)
        let density: TimelineDensity = keyboard ? .mini : timeline.density
        let videoKeyboard = min(120, max(72, 0.22 * size.height))
        // What the alerts may take before they scroll: all but the top bar, the rows that stay and the folded sheet (with
        // the keyboard up, all but the video's and the sheet's floor); the video and the timeline give way (Android
        // `SheetSpec.alertMax`).
        let kept: [CGFloat] = [
            EditorSheetSpec.top,
            keyboard ? videoKeyboard + 56 : EditorSheetSpec.transport + EditorSheetSpec.peek,
            status ? rowHeights["status"] ?? 48 : 0,
            bar ? rowHeights["bar"] ?? 56 : 0,
            hint ? rowHeights["hint"] ?? 56 : 0,
            model.notice != nil ? (rowHeights["notice"] ?? 48) + 4 : 0,
            CGFloat(rows - 1) * EditorSheetSpec.gap,
        ]
        let alertCap = AlertStripLogic.cap(height: size.height, kept: kept)
        return VStack(spacing: EditorSheetSpec.gap) {
            stageView(minHeight: keyboard ? videoKeyboard : max(0, spec.stageMin - 1), maxHeight: keyboard ? videoKeyboard : nil)
                .padding(.horizontal, 8)
            if status {
                statusBlock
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
                alertsView(cap: alertCap)
                    .padding(.horizontal, 8)
                    .measured("alerts")
            }
            if hint {
                EditorHint(dismiss: dismissHint)
                    .padding(.horizontal, 8)
                    .measured("hint")
            }
            if bar {
                EditorContextBar(model: model, faces: model.faces, openPanel: { if snap == .peek { setSnap(lastOpenSnap) } },
                                 openProperties: {
                    propsOpen = true
                    if snap == .peek { setSnap(lastOpenSnap) }
                })
                    .padding(.horizontal, 8)
                    .measured("bar")
            }
            sheet(spec: spec, height: cur, open: open)
        }
        .overlay(alignment: .bottom) {
            // Folded, over the timeline, above the warnings and the sheet (which stay in view); open, over the panel.
            undoToast.padding(.bottom, open ? 0 : cur + belowTimeline(alerts: alerts, hint: hint, bar: bar))
        }
        .onPreferenceChange(EditorRowHeightsKey.self) { rowHeights = $0 }
    }

    /// The height of the rows between the timeline and the sheet.
    private func belowTimeline(alerts: Bool, hint: Bool, bar: Bool) -> CGFloat {
        var h: CGFloat = 0
        if alerts { h += (rowHeights["alerts"] ?? 0) + EditorSheetSpec.gap }
        if hint { h += (rowHeights["hint"] ?? 56) + EditorSheetSpec.gap }
        if bar { h += (rowHeights["bar"] ?? 56) + EditorSheetSpec.gap }
        return h
    }

    private func timelineView(density: TimelineDensity, fitRows: Bool, onMiniTap: (() -> Void)?) -> some View {
        TimelineView(model: model, player: model.player, zoom: zoom, thumbs: thumbs, density: density, open: openLane,
                     fitRows: fitRows, onMiniTap: onMiniTap)
    }

    // MARK: The tool sheet

    /// The sheet, as Android's: a handle row (drag, or tap to fold and unfold), the groups row, the open group's
    /// panel. With the keyboard up only the panel is left.
    private func sheet(spec: EditorSheetSpec, height: CGFloat, open: Bool) -> some View {
        return VStack(spacing: 0) {
            if !keyboard {
                handleRow(spec: spec, folded: !open)
                GroupBar(model: model, folded: !open, disabled: facesFollowing, onTap: { groupTapped($0) })
                    .padding(.horizontal, 4)
                    .frame(height: EditorSheetSpec.groupsRow)
                    .contentShape(Rectangle())
                    .simultaneousGesture(sheetDrag(spec: spec))
                Rectangle()
                    .fill(open ? Pal.outlineSoft : Color.clear)
                    .frame(height: 1)
            }
            sheetPanel
                .frame(height: keyboard ? nil : max(0, height - EditorSheetSpec.peek - 1))
                .frame(maxHeight: keyboard ? CGFloat.infinity : nil)
                .clipped()
                .opacity(open || keyboard ? 1 : 0)
                .allowsHitTesting(open || keyboard)
                .accessibilityHidden(!(open || keyboard))
        }
        .frame(height: keyboard ? nil : height, alignment: .top)
        .frame(maxHeight: keyboard ? CGFloat.infinity : nil)
        .background(alignment: .bottom) {
            UnevenRoundedRectangle(topLeadingRadius: 20, topTrailingRadius: 20, style: .continuous)
                .fill(Pal.surface)
                .ignoresSafeArea(.container, edges: .bottom)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("tool-sheet")
    }

    private func handleRow(spec: EditorSheetSpec, folded: Bool) -> some View {
        let g = model.group
        return ZStack {
            Capsule()
                .fill(folded ? Pal.outline : g.color)
                .frame(width: 36, height: 4)
                .frame(maxWidth: .infinity)
                .frame(height: EditorSheetSpec.handleRow)
                .contentShape(Rectangle())
                .onTapGesture { toggleSheet() }
                .gesture(sheetDrag(spec: spec))
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(L.s("גודל לוח הכלים") + ": " + sizeName)
                .accessibilityAddTraits(.isButton)
                .accessibilityAction(named: Text(L.s("הרחב"))) { stepSnap(1, spec: spec) }
                .accessibilityAction(named: Text(L.s("כווץ"))) { stepSnap(-1, spec: spec) }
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
                sizeButton(.keyboardArrowDown, L.s("הקטן"), id: "sheet-smaller", enabled: snap != .peek) { stepSnap(-1, spec: spec) }
                sizeButton(.keyboardArrowUp, L.s("הגדל"), id: "sheet-bigger", enabled: snap != .full) { stepSnap(1, spec: spec) }
            }
            .padding(.trailing, 4)
        }
        .frame(height: EditorSheetSpec.handleRow)
    }

    private var sizeName: String {
        switch snap {
        case .peek: return L.s("מכווץ")
        case .half: return L.s("חצי")
        case .full: return L.s("מלא")
        }
    }

    private func sizeButton(_ glyph: OnitGlyph, _ label: String, id: String, enabled: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            OnitIcon(glyph, size: 24)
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
        dismissHint()
        safeMenu = false
        // Over the properties a group's button shows that group's panel.
        let overProperties = propsOpen && propsSubject != nil
        propsOpen = false
        if g == model.group && snap != .peek && !overProperties {
            setSnap(.peek)
            return
        }
        model.selection = nil
        model.open(g)
        if snap == .peek { setSnap(lastOpenSnap) }
    }

    /// The panel inside the sheet: its header and its body, which scrolls.
    @ViewBuilder private var sheetPanel: some View {
        if propsOpen, let subject = propsSubject {
            EditorPropertiesPanel(model: model, faces: model.faces, subject: subject, close: .done({ setSnap(.peek) }),
                                  header: !keyboard)
                .environment(\.flatPanels, true)
        } else {
            groupPanel
        }
    }

    private var groupPanel: some View {
        VStack(spacing: 4) {
            if !keyboard {
                EditorPanelHeader(group: model.group, model: model, faces: model.faces,
                                  close: .done({ setSnap(.peek) }), onAddBlur: { setSnap(.peek) })
            }
            panelBody
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("panel")
    }

    private var panelBody: some View {
        let g = model.group
        return ScrollViewReader { scroll in
            ScrollView {
                EditorPanels.view(for: g, tab: model.shownTab(for: g), model: model)
                    .environment(\.flatPanels, true)
                    .environment(\.panelScrollTo, { id in withAnimation(.easeOut(duration: 0.2)) { scroll.scrollTo(id, anchor: .top) } })
                    .padding(.horizontal, 16)
                    .padding(.bottom, 12)
            }
        }
    }

    /// The iPad: the groups in a rail at the side, the panel beside the video. A tall video gets a column of its own,
    /// with the panel, the transport and the timeline next to it (Android's tablet layout).
    private func wideLayout(_ size: CGSize) -> some View {
        let rail: CGFloat = 88
        let video = model.uprightSize
        let tall = video.height > 0 && video.width / video.height < 0.9
        let side = min(400, max(320, (size.width - rail) * 0.34))
        let videoColumn = tall ? max(240, min((size.height - 56) * video.width / video.height, (size.width - rail) * 0.5)) : 0
        let status = rowHeights["status"] ?? 48
        // Beside a tall video the column holds the video, the status and the alerts; else the transport, the timeline and
        // the bar too.
        let alertCap = AlertStripLogic.cap(height: size.height, kept: [
            EditorSheetSpec.top, 120, status, model.notice != nil ? 52 : 0, 24,
            tall ? 0 : EditorSheetSpec.transport + TimelineLanes.compact + 56,
        ])
        return HStack(spacing: 0) {
            GroupBar(model: model, vertical: true, folded: panelHidden || propsSubject != nil, disabled: facesFollowing, onTap: { g in
                panelHidden = false
                safeMenu = false
                model.selection = nil
                model.open(g)
            })
            .padding(.horizontal, 4)
            .padding(.vertical, 8)
            .frame(width: rail)
            .frame(maxHeight: .infinity)
            .background(Pal.surface2.ignoresSafeArea())
            VStack(spacing: 0) {
                topBar(size, wide: true)
                if tall {
                    HStack(alignment: .top, spacing: 8) {
                        VStack(spacing: 8) {
                            wideStage
                            statusBlock
                                .measured("status")
                            alertsView(cap: alertCap)
                        }
                        .frame(width: videoColumn)
                        VStack(spacing: 8) {
                            if !panelHidden { sidePanel } else { Spacer(minLength: 0) }
                            TransportBar(model: model, player: model.player, zoom: zoom)
                            wideTimeline
                            wideContextBar
                        }
                        .frame(maxWidth: .infinity)
                    }
                    .padding(8)
                } else {
                    HStack(spacing: 0) {
                        VStack(spacing: 8) {
                            wideStage
                            statusBlock
                                .measured("status")
                            alertsView(cap: alertCap)
                            TransportBar(model: model, player: model.player, zoom: zoom)
                            wideTimeline
                            wideContextBar
                        }
                        .padding(8)
                        .frame(maxWidth: .infinity)
                        if !panelHidden {
                            sidePanel
                                .frame(width: side)
                        }
                    }
                }
            }
        }
        // Beside the rail and a tall video's column (which ends with the warnings), never over them.
        .overlay(alignment: .bottom) {
            undoToast
                .frame(maxWidth: 480)
                .frame(maxWidth: .infinity)
                .padding(.leading, rail + videoColumn)
        }
    }

    private var wideContextBar: some View {
        EditorContextBar(model: model, faces: model.faces, openProperties: { panelHidden = false })
    }

    private var wideStage: some View { return stageView(minHeight: 120, maxHeight: nil) }

    private var wideTimeline: some View {
        timelineView(density: .full, fitRows: false, onMiniTap: nil)
            .frame(height: TimelineLanes.make(density: .full, open: openLane, hasSubs: !(model.edit.subs?.cues.isEmpty ?? true),
                                              hasSfx: !model.edit.soundValue.sfx.isEmpty, rows: 4, fitRows: false).height)
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
    }

    private var sidePanel: some View {
        VStack(spacing: 4) {
            if let subject = propsSubject {
                EditorPropertiesPanel(model: model, faces: model.faces, subject: subject,
                                      close: .hide({ panelHidden = true }))
                    .environment(\.flatPanels, true)
            } else {
                EditorPanelHeader(group: model.group, model: model, faces: model.faces, close: .hide({ panelHidden = true }))
                    .padding(.trailing, 4)
                panelBody
            }
        }
        .background(Pal.surface.ignoresSafeArea(.container, edges: .bottom))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("panel")
    }

    /// The video, taking what the rest leaves (`maxHeight` nil), but never less than `minHeight`.
    private func stageView(minHeight: CGFloat, maxHeight: CGFloat?) -> some View {
        VideoStage(model: model, player: model.player)
            .frame(minHeight: minHeight, maxHeight: maxHeight ?? .infinity)
            .simultaneousGesture(TapGesture().onEnded { safeMenu = false })
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            .accessibilityIdentifier("video-stage")
            .overlay(alignment: .bottomTrailing) {
                Button { model.fullPreview = true } label: {
                    OnitIcon(.fullscreen, size: 22)
                        .foregroundColor(.white)
                        .frame(width: 40, height: 40)
                        .background(Color.black.opacity(0.45), in: Circle())
                        .frame(width: 44, height: 44)
                        .contentShape(Circle())
                }
                .buttonStyle(.plain)
                .padding(2)
                .accessibilityLabel(L.s("מסך מלא"))
                .accessibilityIdentifier("editor-full")
            }
            .overlay(alignment: .top) {
                if safeMenu {
                    PictureSafeZoneChooser(model: model, close: { safeMenu = false })
                        .padding(.top, 4)
                }
            }
    }

    private func alertsView(cap: CGFloat) -> some View {
        VStack(spacing: 4) {
            if let n = model.notice {
                EditorNoticeCard(text: n)
                    .measured("notice")
            }
            AlertStrip(alerts: shownAlerts, model: model, maxHeight: cap)
        }
    }

    /// "N faces found" with Undo, for as long as nothing else is edited. It floats at the bottom edge and moves
    /// nothing (A/ui/NoticeToast.kt).
    @ViewBuilder private var undoToast: some View {
        if let toast = liveUndo, !keyboard {
            EditorUndoToast(text: toast.text, undo: {
                model.undoNotice = nil
                model.undo()
            }, dismiss: { model.undoNotice = nil })
                .id(toast.step)
                .padding(8)
        }
    }

    // MARK: Top bar

    private func barButton(_ glyph: OnitGlyph, _ label: String, id: String, on: Bool = false, enabled: Bool = true,
                           action: @escaping () -> Void) -> some View {
        Button(action: action) {
            OnitIcon(glyph)
                .foregroundColor(on ? Pal.primary : Pal.text)
                .frame(width: 44, height: 44)
                .background(on ? Pal.primary.opacity(0.14) : Color.clear, in: Circle())
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.38)
        .accessibilityLabel(label)
        .accessibilityIdentifier(id)
    }

    private func openTemplates() {
        model.player.pause()
        showTemplates = true
    }

    private func topBar(_ size: CGSize, wide: Bool) -> some View {
        let outlinesDot = model.edit.pic.safe.on && model.safeZoneAvailable
            || (model.showOutlines && !model.tracks.isEmpty)
        return HStack(spacing: 0) {
            // On a wide screen with room the way back says where it goes.
            if wide && size.width - 88 >= 640 {
                Button { close() } label: {
                    HStack(spacing: 4) {
                        OnitIcon(.arrowBack)
                        Text(L.s("לדף הבית")).font(.allo(14, .semibold))
                    }
                    .foregroundColor(Pal.text)
                    .padding(.horizontal, 8)
                    .frame(minHeight: 48)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(L.s("חזרה לדף הבית"))
                .accessibilityIdentifier("editor-back")
            } else {
                barButton(.arrowBack, L.s("חזרה לדף הבית"), id: "editor-back") { close() }
            }
            barButton(.undo, L.s("בטל"), id: "editor-undo", enabled: model.canUndo && !facesFollowing) {
                // (Text being typed is written first, so that it is what is undone.)
                PendingTextEdits.shared.flush()
                model.undo()
            }
            barButton(.redo, L.s("בצע שוב"), id: "editor-redo", enabled: model.canRedo && !facesFollowing) {
                PendingTextEdits.shared.flush()
                model.redo()
            }
            if size.width > 440 {
                Text(model.projectName)
                    .font(.allo(16, .semibold, relativeTo: .headline))
                    .lineLimit(1)
                    .padding(.horizontal, 8)
                    .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                Spacer(minLength: 4)
            }
            if wide {
                if model.safeZoneAvailable {
                    barButton(.safeArea, L.s("אזור בטוח"), id: "editor-safe", on: model.edit.pic.safe.on) {
                        PictureSafeZoneMenuItem.tap(model) { safeMenu = $0 }
                    }
                }
                barButton(model.showOutlines ? .eyeOff : .eye, L.s("תצוגה"), id: "editor-view") {
                    model.showOutlines.toggle()
                }
                barButton(.template, L.s("תבנית"), id: "editor-template") { openTemplates() }
                if panelHidden && model.selection != nil {
                    Button { panelHidden = false } label: {
                        Label(L.s("מאפיינים"), onit: .tune)
                            .font(.allo(14, .semibold))
                            .foregroundColor(Pal.text)
                            .padding(.horizontal, 12)
                            .frame(height: 44)
                            .background(Pal.surface2, in: Capsule())
                    }
                    .buttonStyle(.plain)
                    .padding(.horizontal, 4)
                    .accessibilityIdentifier("editor-properties")
                }
            } else {
                OnitMenu { pick in
                    PictureSafeZoneMenuItem(model: model, pick: pick) { safeMenu = $0 }
                    OnitMenuItem(title: L.s("תצוגה: טשטוש או קווי מתאר"), glyph: model.showOutlines ? .eyeOff : .eye,
                                 on: !model.showOutlines) { pick { model.showOutlines.toggle() } }
                    OnitMenuItem(title: L.s("תבנית"), glyph: .template) { pick { openTemplates() } }
                        .accessibilityIdentifier("editor-template")
                } label: {
                    OnitIcon(.moreVert)
                        .frame(width: 44, height: 44)
                        .overlay(alignment: .topTrailing) {
                            if outlinesDot {
                                Circle().fill(Pal.primary).frame(width: 7, height: 7).offset(x: -8, y: 8)
                            }
                        }
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .foregroundColor(Pal.text)
                .accessibilityLabel(L.s("עוד"))
                .accessibilityIdentifier("editor-more")
            }
            EditorExportButton(faces: model.faces, tasks: tasks, projectID: model.projectID) {
                model.player.pause()
                PendingTextEdits.shared.flush()
                showExport = true
            }
            .padding(.trailing, 4)
        }
        .padding(.horizontal, 4)
        .frame(height: 56)
    }
}
