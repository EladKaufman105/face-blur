import SwiftUI
import UIKit

/// The system share sheet.
struct ShareSheet: UIViewControllerRepresentable {
    let items: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

/// Export: the choices, then the progress, then "your video is ready". The export is refused while any feature has a
/// blocker (face blur turned on and not finished: its faces would show), and says why, with the fix.
struct ExportSheet: View {
    @ObservedObject var model: EditorModel
    @EnvironmentObject private var settings: AppSettings
    @EnvironmentObject private var store: ProjectStore
    @StateObject private var exporter = ExportModel()
    @Environment(\.dismiss) private var dismiss

    @State private var prefs = ExportPrefs()
    @State private var loadedPrefs = false
    @State private var confirmNoBlur = false
    @State private var showShare = false
    /// What was exported, for the done screen (the edit may have changed since).
    @State private var done: ExportPlan?
    /// Save only the sound (an .m4a; the web's MP3): Features/Sound/SoundOnlyExport.swift.
    @State private var soundOnly = false
    /// "Home" on the done screen (nil: not offered).
    var onHome: (() -> Void)?
    /// When the running export began, for the time line.
    @State private var startedAt = Date()
    @State private var savingTemplate = false
    /// The footer's and the sheet's heights: a footer too tall to pin scrolls with the options (Android).
    @State private var footerHeight: CGFloat = 0
    @State private var sheetHeight: CGFloat = 0

    var body: some View {
        content
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("export-sheet")
    }

    private var idle: Bool {
        switch exporter.phase {
        case .idle, .cancelled: return true
        default: return false
        }
    }

    @ViewBuilder
    private var content: some View {
        VStack(spacing: 0) {
            if exporter.phase == .done {
                backRow
            } else {
                HStack {
                    Text(L.s("הגדרות ייצוא"))
                        .font(.allo(20, .semibold, relativeTo: .title3))
                        .accessibilityAddTraits(.isHeader)
                    Spacer()
                    OnitCloseButton(label: settings.t(.close)) { dismiss() }
                        .disabled(exporter.isBusy)
                        .opacity(exporter.isBusy ? 0.3 : 1)
                }
                .padding(.horizontal, 20)
                .padding(.top, 18)
                .padding(.bottom, 8)
            }

            GeometryReader { geo in
                let scrollsAll = sheetHeight > 0 && footerHeight > sheetHeight * 0.6
                VStack(spacing: 0) {
                    ScrollView {
                        VStack(alignment: .leading, spacing: 0) {
                            VStack(alignment: .leading, spacing: 18) {
                                switch exporter.phase {
                                case .idle, .cancelled:
                                    options
                                case .exporting:
                                    exportingView
                                case .saving:
                                    savingView
                                case .done:
                                    doneView
                                case .failed(let message):
                                    failedView(message)
                                }
                            }
                            .padding(20)
                            if idle && scrollsAll {
                                Divider()
                                footer
                            }
                        }
                    }
                    // The footer is never inside the scroll (unless it is too tall), so a warning can't be scrolled away.
                    if idle && !scrollsAll {
                        Divider()
                        footer
                    }
                }
                .onAppear { sheetHeight = geo.size.height }
                .onChange(of: geo.size.height) { h in sheetHeight = h }
            }
        }
        .onPreferenceChange(ExportFooterHeight.self) { footerHeight = $0 }
        .foregroundColor(Pal.text)
        .background(Pal.bg.ignoresSafeArea())
        .presentationDetents([.large])
        .presentationCornerRadius(20)
        .interactiveDismissDisabled(exporter.isBusy)
        .onAppear {
            if !loadedPrefs {
                loadedPrefs = true
                if let p = store.project(model.projectID) { prefs = p.export }
            }
        }
        .onChange(of: prefs) { value in
            store.update(model.projectID, bumpModified: false) { $0.export = value }
        }
        .onDisappear {
            exporter.removeOutput()
        }
        .onitDialog(settings.t(.exportWithoutBlurTitle), isPresented: $confirmNoBlur,
                    message: L.s("אין טשטוש פעיל: הפנים בסרטון לא יטושטשו."),
                    buttons: [OnitDialogButton(title: settings.t(.cancel), role: .cancel),
                              OnitDialogButton(title: settings.t(.exportAction)) { begin() }])
        .sheet(isPresented: $showShare) {
            if let url = exporter.outputURL {
                ShareSheet(items: [url])
            }
        }
        .sheet(isPresented: $savingTemplate) {
            SaveTemplateView(model: model)
                .environmentObject(store)
                .environment(\.layoutDirection, settings.layoutDirection)
        }
    }

    private var backRow: some View {
        HStack {
            Button {
                dismiss()
            } label: {
                Label(L.s("חזרה לעריכה"), systemImage: "arrow.backward")
                    .font(.allo(15, .medium))
                    .frame(minHeight: 44)
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("export-back")
            Spacer()
        }
        .padding(.horizontal, 20)
        .padding(.top, 14)
    }

    // MARK: Idle

    private var plan: ExportPlan {
        let p = model.exportPlan(prefs: prefs)
        return soundOnly ? SoundOnlyPlan.apply(p) : p
    }

    /// The short side of the picture as it is saved at the original resolution.
    private var shortSide: Int {
        let size = RenderPipeline.outputSize(edit: model.edit, upright: model.uprightSize)
        return Int(min(size.width, size.height).rounded())
    }

    private func banner(_ text: String, strong: Bool) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: strong ? "exclamationmark.shield.fill" : "exclamationmark.triangle.fill")
                .foregroundColor(Pal.danger)
            Text(text)
                .font(.allo(14, .medium))
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private func caption(_ text: String) -> some View {
        Text(text).font(.allo(15, .semibold))
    }

    private func hint(_ text: String) -> some View {
        Text(text).font(.allo(13)).foregroundColor(Pal.muted)
    }

    /// Sound only or video, then Android's `ExportOptionsPanel` and `SubtitleExportOptions`, in their order.
    private var options: some View {
        VStack(alignment: .leading, spacing: 18) {
            OnitSegmented(items: [(false, L.s("סרטון")), (true, L.s("סאונד בלבד (M4A)"))], selected: soundOnly,
                          identifier: "export-format") { soundOnly = $0 }
            if soundOnly {
                SoundExportNote()
            } else {
                videoOptions
                if !(model.edit.subs?.cues.isEmpty ?? true) {
                    Divider()
                    subtitleOptions
                }
            }
        }
    }

    private var videoOptions: some View {
        let short = shortSide
        let choices = ExportResolution.choices(short: short)
        let chosen = choices.contains(prefs.resolution) ? prefs.resolution : .original
        return VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 8) {
                caption(L.s("רזולוציה"))
                FlowChips {
                    OnitChip(title: L.s("מקור (%@)", "\(short)p"), on: chosen == .original,
                             identifier: "export-res-original") { prefs.resolution = .original }
                    ForEach(choices) { r in
                        OnitChip(title: "\(r.shortSide)p", on: chosen == r, identifier: "export-res-\(r.shortSide)") {
                            prefs.resolution = r
                        }
                    }
                }
            }

            VStack(alignment: .leading, spacing: 8) {
                let aspect = model.edit.pic.aspect
                caption(L.s("פורמט"))
                OnitSegmented(items: PictureAspect.allCases.map { a in
                    (a, a == .original ? L.s("מקור") : "\u{2066}\(a.rawValue)\u{2069}")
                }, selected: aspect, identifier: "export-aspect") { a in
                    model.mutatePicture(L.s("פורמט")) { $0.aspect = a }
                }
                if aspect != .original {
                    hint(L.s("המסגרת עוקבת אחרי הפנים, כמו צלם. אפשר לראות אותה בעריכה."))
                }
            }

            let rates = ExportPrefs.fpsChoices(source: model.fps)
            VStack(alignment: .leading, spacing: 8) {
                caption(L.s("קצב פריימים"))
                FlowChips {
                    OnitChip(title: L.s("מקור (%@)", "\u{2066}\(Int(model.fps.rounded())) fps\u{2069}"),
                             on: !rates.contains(prefs.fps), identifier: "export-fps-original") { prefs.fps = 0 }
                    ForEach(rates, id: \.self) { r in
                        OnitChip(title: "\u{2066}\(r) fps\u{2069}", on: prefs.fps == r, identifier: "export-fps-\(r)") {
                            prefs.fps = r
                        }
                    }
                }
            }

            VStack(alignment: .leading, spacing: 8) {
                caption(L.s("קידוד"))
                OnitSegmented(items: [(ExportCodec.h264, "H.264"), (ExportCodec.hevc, "HEVC")], selected: prefs.codec,
                              identifier: "export-codec") { prefs.codec = $0 }
                hint(prefs.codec == .h264 ? L.s("נפתח בכל מכשיר ואתר. סרטון HDR יומר לצבעים רגילים.")
                     : L.s("קובץ קטן יותר באותה איכות. נתמך ברוב המכשירים החדשים."))
            }

            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    caption(L.s("סימן מים"))
                    let wm = model.edit.pic.watermark
                    Text(!wm.isOn ? L.s("בלי") : wm.image != nil ? L.s("לוגו") : wm.text)
                        .font(.allo(14))
                        .foregroundColor(Pal.muted)
                        .lineLimit(1)
                }
                Spacer()
                Button(L.s("ערוך")) {
                    dismiss()
                    model.open(.picture)
                    model.setTab(.mark, for: .picture)
                }
                .buttonStyle(OnitTextButtonStyle())
                .accessibilityIdentifier("export-watermark")
            }
        }
    }

    private enum BurnChoice: Hashable { case src, tr, both, none }

    private var burnChoice: BurnChoice {
        if !prefs.burnSubs { return .none }
        switch model.edit.subs?.style.show ?? .src {
        case .src: return .src
        case .tr: return .tr
        case .both: return .both
        }
    }

    private var subtitleOptions: some View {
        let translated = model.edit.subs?.cues.contains { !($0.tr ?? "").isEmpty } ?? false
        return VStack(alignment: .leading, spacing: 6) {
            caption(L.s("כתוביות בסרטון המיוצא"))
            if translated {
                OnitSegmented(items: [(BurnChoice.src, L.s("כמו שנאמר")), (.tr, L.s("תרגום")), (.both, L.s("שתיהן")),
                                      (.none, L.s("בלי"))],
                              selected: burnChoice, identifier: "export-burn") { choose($0) }
            } else {
                OnitSegmented(items: [(true, L.s("לצרוב בסרטון")), (false, L.s("לא לצרוב"))],
                              selected: prefs.burnSubs, identifier: "export-burn") { prefs.burnSubs = $0 }
            }
            hint(prefs.burnSubs ? L.s("הכתוביות ייצרבו בתמונה ויופיעו בכל נגן.") : L.s("הכתוביות לא ייצרבו בסרטון."))
        }
    }

    private func choose(_ c: BurnChoice) {
        prefs.burnSubs = c != .none
        let show: SubsShow
        switch c {
        case .src: show = .src
        case .tr: show = .tr
        case .both: show = .both
        case .none: return
        }
        if model.edit.subs?.style.show != show {
            model.mutate(L.s("כתוביות בסרטון המיוצא")) { $0.subs?.style.show = show }
        }
    }

    /// Pinned under the options: the blockers, the bleeped words, what a detection may have missed, the export button.
    private var footer: some View {
        let current = plan
        return VStack(alignment: .leading, spacing: 10) {
            ForEach(current.blockers) { b in
                VStack(alignment: .leading, spacing: 10) {
                    banner(b.message, strong: true)
                    FlowChips {
                        ForEach(b.actions) { act in
                            Button(act.title) {
                                dismiss()
                                act.run(model)
                            }
                            .buttonStyle(SoftButtonStyle())
                        }
                    }
                }
                .padding(12)
                .background(Pal.primarySoft, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                .accessibilityIdentifier("export-blocked")
            }
            ExportBleepNote(edit: model.edit, burned: !soundOnly && prefs.burnSubs) {
                dismiss()
                model.open(.subs)
                model.setTab(.list, for: .subs)
            }
            if !soundOnly {
                FacesExportCaveat(edit: model.edit)
                if current.blockers.isEmpty && model.edit.faces.blurActive && model.edit.faces.enabledCount == 0 {
                    banner(L.s("אין טשטוש פעיל: הפנים בסרטון לא יטושטשו."), strong: false)
                }
            }
            Button {
                if !soundOnly && model.edit.faces.blurActive && model.edit.faces.enabledCount == 0 { confirmNoBlur = true } else { begin() }
            } label: {
                Label(soundOnly ? L.s("שמור M4A") : settings.t(.exportAction), systemImage: "square.and.arrow.up")
            }
            .buttonStyle(PrimaryButtonStyle())
            .disabled(current.isBlocked)
            .opacity(current.isBlocked ? 0.4 : 1)
            .accessibilityIdentifier("export-go")
            Button(L.s("שמור כתבנית")) { savingTemplate = true }
                .buttonStyle(OnitTextButtonStyle())
                .frame(maxWidth: .infinity)
                .accessibilityIdentifier("export-save-template")
        }
        .padding(.horizontal, 20)
        .padding(.top, 12)
        .padding(.bottom, 8)
        .background(GeometryReader { geo in
            Color.clear.preference(key: ExportFooterHeight.self, value: geo.size.height)
        })
    }

    private func begin() {
        let p = plan
        done = p
        startedAt = Date()
        let tasks = model.tasks
        let pid = model.projectID
        Task { @MainActor in
            await exporter.start(plan: p, showingIn: tasks, project: pid)
        }
    }

    // MARK: Running

    /// Android's work card: the job's tile, its name over the time line, the big percent, a plain bar.
    private var exportingView: some View {
        PanelCard {
            TimelineView(.periodic(from: startedAt, by: 1)) { tick in
                HStack(spacing: 14) {
                    Image(systemName: "arrow.down")
                        .font(.system(size: 20, weight: .semibold))
                        .foregroundColor(Pal.primary)
                        .frame(width: 44, height: 44)
                        .background(Pal.primarySoft, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                        .accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(L.s("מייצא")).font(.allo(15, .semibold))
                        Text(ExportText.time(elapsed: tick.date.timeIntervalSince(startedAt), progress: exporter.progress))
                            .font(.allo(14))
                            .monospacedDigit()
                            .foregroundColor(Pal.muted)
                    }
                    Spacer()
                    Text("\u{2066}\(Int((exporter.progress * 100).rounded()))%\u{2069}")
                        .font(.allo(28, .bold, relativeTo: .title))
                        .monospacedDigit()
                        .foregroundColor(Pal.primary)
                }
            }
            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    Capsule().fill(Pal.primarySoft)
                    Capsule().fill(Pal.text).frame(width: geo.size.width * CGFloat(min(1, max(0.02, exporter.progress))))
                }
            }
            .frame(height: 8)
            .accessibilityElement()
            .accessibilityValue("\(Int((exporter.progress * 100).rounded()))%")
            HStack(spacing: 14) {
                Text(L.s("השאירו את האפליקציה פתוחה"))
                    .font(.allo(13))
                    .foregroundColor(Pal.muted)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Button(settings.t(.cancel)) {
                    exporter.cancel()
                }
                .buttonStyle(SoftButtonStyle())
            }
        }
    }

    private var savingView: some View {
        VStack(spacing: 16) {
            OnitSpinner()
            Text(settings.t(.savingToPhotos))
                .font(.allo(16, .medium))
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 40)
    }

    /// Android's result screen: the video (or nothing for a sound), the title, the file and its facts, the privacy note,
    /// Share as the one big action, the quiet ones under it. 0 faces shows the blur did nothing.
    private var doneView: some View {
        let p = done
        let sound = p?.kind == .soundOnly
        var facts: [String] = []
        if !sound && exporter.savedToPhotos { facts.append(L.s("נשמר בגלריה")) }
        if let size = ExportText.size(exporter.outputBytes) { facts.append(size) }
        var facesText: String?
        if !sound, let p = p, p.blurred {
            facesText = p.faceCount == 1 ? L.s("פנים אחת") : L.s("%d פנים", p.faceCount)
        }
        return VStack(spacing: 14) {
            if !sound, let url = exporter.outputURL {
                ExportResultPlayer(url: url)
            }
            Image(systemName: "checkmark.circle.fill")
                .font(.system(size: 40))
                .foregroundColor(Pal.primary)
            Text(sound ? L.s("קובץ ה-M4A מוכן") : L.s("הסרטון מוכן"))
                .font(.allo(20, .semibold, relativeTo: .title3))
                .accessibilityAddTraits(.isHeader)
            Text(p?.name ?? "")
                .font(.allo(14, .medium))
                .lineLimit(1)
                .truncationMode(.middle)
                .environment(\.layoutDirection, .leftToRight)
            HStack(spacing: 6) {
                Text(facts.joined(separator: " · "))
                if let f = facesText {
                    Text("·")
                    Text(f)
                        .accessibilityIdentifier("export-faces")
                }
            }
            .font(.allo(14))
            .foregroundColor(Pal.muted)
            if !sound && !exporter.savedToPhotos {
                Text(settings.t(.photosDenied))
                    .font(.allo(14))
                    .foregroundColor(Pal.danger)
                    .multilineTextAlignment(.center)
            }
            if !sound {
                ForEach(Array(ExportDoneNotes.of(p?.edit).enumerated()), id: \.offset) { _, note in
                    HStack(alignment: .top, spacing: 10) {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .foregroundColor(Pal.amber)
                            .accessibilityHidden(true)
                        Text(note.text)
                            .font(.allo(13, note.strong ? .bold : .regular))
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .accessibilityIdentifier("export-note")
                    }
                    .padding(12)
                    .background(Pal.primarySoft, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
            }
            Button {
                showShare = true
            } label: {
                Label(settings.t(.share), systemImage: "square.and.arrow.up")
                    .frame(minHeight: 32)
            }
            .buttonStyle(PrimaryButtonStyle())
            .accessibilityIdentifier("export-share")
            if !sound, let p = p {
                ExportDoneSrt(edit: p.edit, projectID: model.projectID, model: model)
            }
            if let home = onHome {
                HStack(spacing: 14) {
                    Button(L.s("סרטון חדש")) {
                        HomeRequests.shared.newVideo = true
                        dismiss()
                        home()
                    }
                    .buttonStyle(OnitTextButtonStyle())
                    .accessibilityIdentifier("export-new")
                    Button(L.s("למסך הבית")) {
                        dismiss()
                        home()
                    }
                    .buttonStyle(OnitTextButtonStyle())
                    .accessibilityIdentifier("export-home")
                }
            }
        }
        .frame(maxWidth: .infinity)
    }

    private func failedView(_ message: String) -> some View {
        VStack(spacing: 14) {
            Image(systemName: "exclamationmark.triangle.fill")
                .font(.system(size: 40))
                .foregroundColor(Pal.danger)
            Text(L.s("משהו השתבש"))
                .font(.allo(18, .semibold, relativeTo: .headline))
            Text(message.isEmpty ? settings.t(.exportFailed) : message)
                .font(.allo(14))
                .foregroundColor(Pal.muted)
                .multilineTextAlignment(.center)
            Button(settings.t(.tryAgain)) {
                exporter.reset()
            }
            .buttonStyle(PrimaryButtonStyle())
            Button(L.s("חזרה לעריכה")) { dismiss() }
                .buttonStyle(OnitTextButtonStyle())
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 16)
    }
}

private struct ExportFooterHeight: PreferenceKey {
    static var defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = max(value, nextValue()) }
}

/// The export screens' numbers, as Android writes them (`workTimeText`, `resultSizeText`).
enum ExportText {
    static func clock(_ seconds: Double) -> String {
        let s = max(0, Int(seconds.rounded()))
        return s >= 3600 ? String(format: "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
            : String(format: "%d:%02d", s / 60, s % 60)
    }

    /// "1:05 · about 0:40 left" once there is enough to estimate from, else "0:05 so far".
    static func time(elapsed: Double, progress: Double) -> String {
        let past = "\u{2066}\(clock(elapsed))\u{2069}"
        guard progress > 0.05, progress < 1, elapsed > 2 else { return L.s("עברו %@", past) }
        return L.s("%@ · עוד כ-%@", past, "\u{2066}\(clock(elapsed * (1 - progress) / progress))\u{2069}")
    }

    /// nil when the size isn't known (never "0.0 MB").
    static func size(_ bytes: Int64) -> String? {
        if bytes <= 0 { return nil }
        if bytes < 50_000 { return "\u{2066}\(max(1, bytes / 1000)) KB\u{2069}" }
        return "\u{2066}" + String(format: "%.1f MB", Double(bytes) / 1e6) + "\u{2069}"
    }
}

/// What a screen over the home screen asks of it once it is closed.
final class HomeRequests {
    static let shared = HomeRequests()
    /// "New video" on the done screen: home opens the picker.
    var newVideo = false
}
