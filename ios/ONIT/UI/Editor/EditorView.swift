import SwiftUI
import UIKit

/// The phone's tool sheet snaps (docs/parity.md, the editor sheet): peek (the handle row and the groups only), half and full.
enum EditorSheetSnap { case peek, half, full }

/// The sheet's sizes (docs/parity.md "The numbers"; W/lib/sheet.ts, A/ui/EditorSheet.kt). `height` is the editor's
/// height under the top bar, `strips` what the notice, task and alert strips take.
struct EditorSheetSpec {
    static let handleRow: CGFloat = 44
    static let groupsRow: CGFloat = 60
    static let peek: CGFloat = 104          // handle row + groups row
    static let transport: CGFloat = 46
    static let mini: CGFloat = 48           // the mini timeline
    static let timelineMax: CGFloat = 160   // the full timeline at its tallest
    static let gap: CGFloat = 6

    let height: CGFloat
    let strips: CGFloat

    /// The video's minimum: max(140, 0.2 H).
    var videoMin: CGFloat { return max(140, 0.2 * height) }
    /// At peek the full timeline does not fit beside the video's minimum and the strips: it is the mini one then.
    var tight: Bool {
        return height < videoMin + EditorSheetSpec.transport + EditorSheetSpec.timelineMax + rest
    }
    /// The video's minimum as laid out: on a short screen with tall strips the video gives way, as the groups row and
    /// the alerts rank above it (docs/parity.md "Full"), so the parts never add up to more than the screen.
    var stageMin: CGFloat {
        return min(videoMin, max(0, height - EditorSheetSpec.transport - EditorSheetSpec.mini - rest))
    }
    /// The strips, the sheet at peek and the column's gaps.
    private var rest: CGFloat {
        return strips + EditorSheetSpec.peek + EditorSheetSpec.gap * (strips > 0 ? 4 : 3)
    }
    /// With the keyboard up: clamp(0.22 H, 72, 120).
    var videoMinKeyboard: CGFloat { return min(120, max(72, 0.22 * height)) }
    /// There is no half under H = 600.
    var hasHalf: Bool { return height >= 600 }
    /// What is left under the video's minimum, the transport, the mini timeline and the strips, but never under the peek.
    var full: CGFloat {
        let gaps = EditorSheetSpec.gap * (strips > 0 ? 5 : 4)
        return max(EditorSheetSpec.peek, height - EditorSheetSpec.transport - strips - videoMin - EditorSheetSpec.mini - gaps)
    }
    /// clamp(0.42 H, 260, 380), not more than full.
    var half: CGFloat { return min(full, min(380, max(260, 0.42 * height))) }

    func points(_ s: EditorSheetSnap) -> CGFloat {
        switch s {
        case .peek: return EditorSheetSpec.peek
        case .half: return hasHalf ? half : full
        case .full: return full
        }
    }

    /// The snap whose height is nearest to `h`.
    func nearest(to h: CGFloat) -> EditorSheetSnap {
        var best = EditorSheetSnap.peek
        var bestD = abs(h - points(.peek))
        var list: [EditorSheetSnap] = [.full]
        if hasHalf { list.insert(.half, at: 0) }
        for s in list {
            let d = abs(h - points(s))
            if d < bestD { best = s; bestD = d }
        }
        return best
    }
}

private struct EditorStripsHeightKey: PreferenceKey {
    static let defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) {
        value = max(value, nextValue())
    }
}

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
    // The phone's tool sheet.
    @State private var snap: EditorSheetSnap
    @State private var lastOpenSnap: EditorSheetSnap = .half
    @State private var dragDelta: CGFloat = 0
    @State private var dragging = false
    @State private var stripsH: CGFloat = 0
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
            if openExport && !didAutoOpen {
                didAutoOpen = true
                showExport = true
            }
        }
        .onDisappear {
            TemplateSession.shared.cancel(project: model.projectID)
            SubsTranslateJobs.shared.job(for: model.projectID).interrupt()
            model.close()
        }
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

    private var hasStrips: Bool {
        return model.notice != nil || !tasks.tasks(for: model.projectID).isEmpty || !model.alerts.isEmpty
    }

    private func phoneLayout(_ size: CGSize) -> some View {
        let spec = EditorSheetSpec(height: max(300, size.height - 52), strips: hasStrips ? stripsH : 0)
        let base = spec.points(snap)
        let cur = min(spec.full, max(EditorSheetSpec.peek, base - dragDelta))
        let open = cur > EditorSheetSpec.peek + 1
        let mini = keyboard || snap != .peek || (dragging && dragDelta < -20) || spec.tight
        return VStack(spacing: EditorSheetSpec.gap) {
            stageView(minHeight: keyboard ? spec.videoMinKeyboard : spec.stageMin, maxHeight: keyboard ? spec.videoMinKeyboard : nil)
                .padding(.horizontal, 16)
            if !keyboard {
                TransportBar(model: model, player: model.player)
                    .padding(.horizontal, 16)
            }
            TimelineView(model: model, player: model.player, mini: mini)
                .padding(.horizontal, 16)
            if hasStrips {
                strips
                    .padding(.horizontal, 16)
                    .background(GeometryReader { g in
                        Color.clear.preference(key: EditorStripsHeightKey.self, value: g.size.height)
                    })
            }
            sheet(spec: spec, height: cur, open: open)
        }
        .onPreferenceChange(EditorStripsHeightKey.self) { stripsH = $0 }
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
        }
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
            case .increment: setSnap(snap == .peek ? (spec.hasHalf ? .half : .full) : .full)
            case .decrement: setSnap(snap == .full && spec.hasHalf ? .half : .peek)
            @unknown default: break
            }
        }
        .accessibilityIdentifier("sheet-handle")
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
                let projected = start - v.predictedEndTranslation.height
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

    private var stage: some View { return stageView(minHeight: 120, maxHeight: nil) }

    /// The video, taking what the rest leaves (`maxHeight` nil), but never less than `minHeight`.
    private func stageView(minHeight: CGFloat, maxHeight: CGFloat?) -> some View {
        VideoStage(model: model, player: model.player)
            .frame(minHeight: minHeight, maxHeight: maxHeight ?? .infinity)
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
                    model.fullPreview = true
                } label: {
                    Label(L.s("מסך מלא"), systemImage: "arrow.up.left.and.arrow.down.right")
                }
                .accessibilityIdentifier("editor-full")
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
