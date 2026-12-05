import SwiftUI

private func clockString(_ t: Double) -> String {
    let total = max(0, t)
    let m = Int(total) / 60
    let s = total - Double(m * 60)
    return String(format: "%d:%04.1f", m, s)
}

struct EditorView: View {
    let openExport: Bool
    let close: () -> Void

    @EnvironmentObject private var settings: AppSettings
    @EnvironmentObject private var store: ProjectStore
    @StateObject private var model: EditorModel
    @Environment(\.horizontalSizeClass) private var sizeClass
    @State private var showExport = false
    @State private var didAutoOpen = false

    private let projectID: UUID

    init(project: Project, store: ProjectStore, openExport: Bool, close: @escaping () -> Void) {
        self.openExport = openExport
        self.close = close
        self.projectID = project.id
        _model = StateObject(wrappedValue: EditorModel(project: project, store: store))
    }

    private var project: Project? { store.project(projectID) }

    var body: some View {
        VStack(spacing: 0) {
            topBar
            GeometryReader { geo in
                if sizeClass == .regular && geo.size.width > 700 {
                    HStack(alignment: .top, spacing: 16) {
                        VStack(spacing: 12) {
                            stage(maxHeight: geo.size.height * 0.62, width: geo.size.width * 0.6)
                            transport
                            TimelineStrip(model: model, player: model.player)
                            noticeView
                        }
                        .frame(maxWidth: .infinity)
                        ScrollView {
                            panels
                        }
                        .frame(width: min(400, geo.size.width * 0.38))
                    }
                    .padding(16)
                } else {
                    VStack(spacing: 10) {
                        stage(maxHeight: geo.size.height * 0.40, width: geo.size.width)
                        transport
                            .padding(.horizontal, 16)
                        TimelineStrip(model: model, player: model.player)
                            .padding(.horizontal, 16)
                        ScrollView {
                            VStack(spacing: 12) {
                                noticeView
                                panels
                            }
                            .padding(.horizontal, 16)
                            .padding(.bottom, 24)
                        }
                    }
                }
            }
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
        .onAppear {
            if openExport && !didAutoOpen {
                didAutoOpen = true
                showExport = true
            }
        }
        .onDisappear {
            model.player.pause()
            store.flushPendingSaves()
        }
        .onChange(of: model.notice) { value in
            guard value != nil else { return }
            DispatchQueue.main.asyncAfter(deadline: .now() + 3) { model.notice = nil }
        }
    }

    // MARK: Pieces

    private var topBar: some View {
        HStack(spacing: 4) {
            Button(action: close) {
                Image(systemName: "chevron.backward")
                    .font(.system(size: 18, weight: .semibold))
                    .frame(width: 44, height: 44)
            }
            .accessibilityLabel(settings.t(.back))
            .accessibilityIdentifier("editor-back")
            Text(project?.name ?? "")
                .font(.allo(16, .semibold, relativeTo: .headline))
                .lineLimit(1)
            Spacer(minLength: 4)
            Button { model.undo() } label: {
                Image(systemName: "arrow.uturn.backward")
                    .frame(width: 40, height: 44)
            }
            .disabled(!model.canUndo)
            .accessibilityLabel(settings.t(.undo))
            Button { model.redo() } label: {
                Image(systemName: "arrow.uturn.forward")
                    .frame(width: 40, height: 44)
            }
            .disabled(!model.canRedo)
            .accessibilityLabel(settings.t(.redo))
            Button {
                model.player.pause()
                showExport = true
            } label: {
                Text(settings.t(.exportTitle))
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

    private func stage(maxHeight: CGFloat, width: CGFloat) -> some View {
        let aspect = model.size.width / max(1, model.size.height)
        let h = min(max(160, maxHeight), max(160, (width - 32) / max(0.2, aspect)))
        return VideoStage(model: model, player: model.player)
            .frame(height: h)
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
            .padding(.horizontal, 16)
    }

    private var transport: some View {
        VStack(spacing: 8) {
            Picker(settings.t(.showMode), selection: Binding<Bool>(
                get: { model.showOutlines },
                set: { model.showOutlines = $0 }
            )) {
                Text(settings.t(.modeBlur)).tag(false)
                Text(settings.t(.outlines)).tag(true)
            }
            .pickerStyle(.segmented)
            .padding(.bottom, 2)

            TransportBar(model: model, player: model.player)
        }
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

    private var panels: some View {
        VStack(spacing: 12) {
            if model.enabledCount == 0 {
                HStack(alignment: .top, spacing: 10) {
                    Image(systemName: "exclamationmark.triangle.fill")
                        .foregroundColor(Pal.danger)
                    Text(settings.t(.noBlurWarning))
                        .font(.allo(14, .medium))
                        .foregroundColor(Pal.text)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(12)
                .background(Pal.primarySoft, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            }
            FaceChipsRow(model: model)
            SelectedTrackPanel(model: model)
            LookPanel(model: model)
        }
    }
}

/// Play, frame steps, the scrubber and the time.
struct TransportBar: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var player: PlayerController

    var body: some View {
        VStack(spacing: 4) {
            HStack(spacing: 28) {
                Button { model.step(-1) } label: {
                    Image(systemName: "backward.frame.fill").font(.system(size: 20))
                        .frame(width: 44, height: 40)
                }
                Button { player.toggle() } label: {
                    Image(systemName: player.isPlaying ? "pause.fill" : "play.fill")
                        .font(.system(size: 26))
                        .frame(width: 56, height: 44)
                }
                Button { model.step(1) } label: {
                    Image(systemName: "forward.frame.fill").font(.system(size: 20))
                        .frame(width: 44, height: 40)
                }
            }
            .foregroundColor(Pal.text)
            HStack(spacing: 8) {
                Text(clockString(player.time))
                    .font(.allo(12))
                    .monospacedDigit()
                    .foregroundColor(Pal.muted)
                    .frame(width: 52, alignment: .leading)
                Slider(value: Binding<Double>(
                    get: { min(player.time, max(0.01, player.duration)) },
                    set: { player.seek($0) }
                ), in: 0...max(0.01, player.duration))
                Text(clockString(player.duration))
                    .font(.allo(12))
                    .monospacedDigit()
                    .foregroundColor(Pal.muted)
                    .frame(width: 52, alignment: .trailing)
            }
        }
        .environment(\.layoutDirection, .leftToRight)
    }
}
