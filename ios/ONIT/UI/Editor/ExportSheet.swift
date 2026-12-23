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

    var body: some View {
        content
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("export-sheet")
    }

    @ViewBuilder
    private var content: some View {
        VStack(spacing: 0) {
            HStack {
                Text(settings.t(.exportTitle))
                    .font(.allo(20, .semibold, relativeTo: .title3))
                Spacer()
                Button {
                    dismiss()
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.system(size: 26))
                        .foregroundColor(Pal.muted)
                }
                .disabled(exporter.isBusy)
                .opacity(exporter.isBusy ? 0.3 : 1)
                .accessibilityLabel(settings.t(.close))
            }
            .padding(.horizontal, 20)
            .padding(.top, 18)
            .padding(.bottom, 8)

            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    switch exporter.phase {
                    case .idle, .cancelled:
                        options
                    case .exporting:
                        exportingView
                    case .saving:
                        savingView
                    case .done:
                        if done?.kind == .soundOnly {
                            SoundExportDone(name: done?.name ?? "", bytes: exporter.outputBytes,
                                            onShare: { showShare = true }, onDone: { dismiss() })
                        } else {
                            doneView
                        }
                    case .failed(let message):
                        failedView(message)
                    }
                }
                .padding(20)
            }
        }
        .foregroundColor(Pal.text)
        .background(Pal.bg.ignoresSafeArea())
        .presentationDetents([.large])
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
        .alert(settings.t(.exportWithoutBlurTitle), isPresented: $confirmNoBlur) {
            Button(settings.t(.exportAction)) { begin() }
            Button(settings.t(.cancel), role: .cancel) {}
        } message: {
            Text(L.s("אין טשטוש פעיל: הפנים בסרטון לא יטושטשו."))
        }
        .sheet(isPresented: $showShare) {
            if let url = exporter.outputURL {
                ShareSheet(items: [url])
            }
        }
    }

    // MARK: Idle

    private var plan: ExportPlan {
        let p = model.exportPlan(prefs: prefs)
        return soundOnly ? SoundOnlyPlan.apply(p) : p
    }

    private var originalLabel: String {
        let size = RenderPipeline.outputSize(edit: model.edit, upright: model.uprightSize)
        let w = Int(size.width.rounded()), h = Int(size.height.rounded())
        return settings.t(.originalSize, "\(w)×\(h)")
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

    private var options: some View {
        let current = plan
        return VStack(alignment: .leading, spacing: 18) {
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
            if !soundOnly && current.blockers.isEmpty && model.edit.faces.blurActive && model.edit.faces.enabledCount == 0 {
                banner(L.s("אין טשטוש פעיל: הפנים בסרטון לא יטושטשו."), strong: false)
                    .padding(12)
                    .background(Pal.primarySoft, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            }

            ExportBleepNote(edit: model.edit, burned: !soundOnly && prefs.burnSubs) {
                dismiss()
                model.open(.subs)
                model.setTab(.list, for: .subs)
            }

            SoundExportFormatPicker(soundOnly: $soundOnly)

            if soundOnly {
                SoundExportNote()
            } else {
            VStack(alignment: .leading, spacing: 8) {
                Text(settings.t(.resolution)).font(.allo(15, .semibold))
                Picker(settings.t(.resolution), selection: $prefs.resolution) {
                    Text(originalLabel).tag(ExportResolution.original)
                    Text("1080p").tag(ExportResolution.p1080)
                    Text("720p").tag(ExportResolution.p720)
                }
                .pickerStyle(.segmented)
            }

            VStack(alignment: .leading, spacing: 8) {
                Text(settings.t(.codec)).font(.allo(15, .semibold))
                Picker(settings.t(.codec), selection: $prefs.codec) {
                    Text("H.264").tag(ExportCodec.h264)
                    Text("HEVC").tag(ExportCodec.hevc)
                }
                .pickerStyle(.segmented)
                Text(prefs.codec == .h264 ? settings.t(.h264Hint) : settings.t(.hevcHint))
                    .font(.allo(13))
                    .foregroundColor(Pal.muted)
            }

            let rates = ExportPrefs.fpsChoices(source: model.fps)
            if !rates.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    Text(L.s("קצב פריימים")).font(.allo(15, .semibold))
                    Picker(L.s("קצב פריימים"), selection: $prefs.fps) {
                        Text(L.s("מקור (%@)", "\(Int(model.fps.rounded())) fps")).tag(0)
                        ForEach(rates, id: \.self) { f in Text("\(f) fps").tag(f) }
                    }
                    .pickerStyle(.segmented)
                    .accessibilityIdentifier("export-fps")
                }
            }

            if !(model.edit.subs?.cues.isEmpty ?? true) {
                VStack(alignment: .leading, spacing: 8) {
                    Text(L.s("כתוביות בסרטון")).font(.allo(15, .semibold))
                    Picker(L.s("כתוביות בסרטון"), selection: $prefs.burnSubs) {
                        Text(L.s("לצרוב בסרטון")).tag(true)
                        Text(L.s("לא לצרוב")).tag(false)
                    }
                    .pickerStyle(.segmented)
                    .accessibilityIdentifier("export-burn")
                }
            }

            Text(settings.t(.exportSoundKept))
                .font(.allo(13))
                .foregroundColor(Pal.muted)
            FacesExportCaveat(edit: model.edit)
            }

            Button(soundOnly ? L.s("שמור M4A") : settings.t(.exportAction)) {
                if !soundOnly && model.edit.faces.blurActive && model.edit.faces.enabledCount == 0 { confirmNoBlur = true } else { begin() }
            }
            .buttonStyle(PrimaryButtonStyle())
            .disabled(current.isBlocked)
            .opacity(current.isBlocked ? 0.4 : 1)
            .accessibilityIdentifier("export-go")
        }
    }

    private func begin() {
        let p = plan
        done = p
        let tasks = model.tasks
        let pid = model.projectID
        Task { @MainActor in
            await exporter.start(plan: p, showingIn: tasks, project: pid)
        }
    }

    // MARK: Running

    private var exportingView: some View {
        VStack(spacing: 16) {
            Text(settings.t(.exporting))
                .font(.allo(18, .semibold, relativeTo: .headline))
            ProgressView(value: min(1, max(0, exporter.progress)))
                .progressViewStyle(.linear)
                .tint(Pal.primary)
            Text("\(Int((exporter.progress * 100).rounded()))%")
                .font(.allo(32, .bold, relativeTo: .largeTitle))
                .monospacedDigit()
            Text(settings.t(.keepScreenOn))
                .font(.allo(13))
                .foregroundColor(Pal.muted)
                .multilineTextAlignment(.center)
            Button(settings.t(.cancel)) {
                exporter.cancel()
            }
            .buttonStyle(SoftButtonStyle())
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 24)
    }

    private var savingView: some View {
        VStack(spacing: 16) {
            ProgressView()
            Text(settings.t(.savingToPhotos))
                .font(.allo(16, .medium))
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 40)
    }

    /// "Your video is ready": the video, the name, the size and how many faces were blurred (0 shows the blur did nothing).
    private var doneView: some View {
        let p = done
        let size = ByteCountFormatter.string(fromByteCount: exporter.outputBytes, countStyle: .file)
        var facesText: String?
        if let p = p, p.blurred {
            facesText = p.faceCount == 1 ? L.s("פנים אחת") : L.s("%d פנים", p.faceCount)
        }
        return VStack(spacing: 14) {
            if let url = exporter.outputURL {
                ExportResultPlayer(url: url)
            }
            Image(systemName: "checkmark.circle.fill")
                .font(.system(size: 40))
                .foregroundColor(Pal.primary)
            Text(L.s("הסרטון מוכן"))
                .font(.allo(20, .semibold, relativeTo: .title3))
            HStack(spacing: 6) {
                Text(p?.name ?? "")
                    .lineLimit(1)
                Text("·")
                Text(size)
                    .environment(\.layoutDirection, .leftToRight)
                if let f = facesText {
                    Text("·")
                    Text(f)
                        .accessibilityIdentifier("export-faces")
                }
            }
            .font(.allo(14))
            .foregroundColor(Pal.muted)
            Text(exporter.savedToPhotos ? settings.t(.savedToPhotos) : settings.t(.photosDenied))
                .font(.allo(14))
                .foregroundColor(Pal.muted)
                .multilineTextAlignment(.center)
            ForEach(Array(ExportDoneNotes.of(p?.edit).enumerated()), id: \.offset) { _, note in
                Text(note.text)
                    .font(.allo(13, note.strong ? .semibold : .regular))
                    .foregroundColor(note.strong ? Pal.text : Pal.muted)
                    .multilineTextAlignment(.center)
                    .accessibilityIdentifier("export-note")
            }
            Button {
                showShare = true
            } label: {
                Label(settings.t(.share), systemImage: "square.and.arrow.up")
            }
            .buttonStyle(PrimaryButtonStyle())
            if let p = p {
                ExportDoneSrt(edit: p.edit, projectID: model.projectID, model: model)
            }
            Button(L.s("חזרה לעריכה")) {
                dismiss()
            }
            .buttonStyle(SoftButtonStyle())
            if let home = onHome {
                Button(L.s("למסך הבית")) {
                    dismiss()
                    home()
                }
                .buttonStyle(SoftButtonStyle())
                .accessibilityIdentifier("export-home")
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 8)
    }

    private func failedView(_ message: String) -> some View {
        VStack(spacing: 14) {
            Image(systemName: "exclamationmark.triangle.fill")
                .font(.system(size: 40))
                .foregroundColor(Pal.danger)
            Text(settings.t(.error))
                .font(.allo(18, .semibold, relativeTo: .headline))
            Text(message.isEmpty ? settings.t(.exportFailed) : message)
                .font(.allo(14))
                .foregroundColor(Pal.muted)
                .multilineTextAlignment(.center)
            Button(settings.t(.tryAgain)) {
                exporter.reset()
            }
            .buttonStyle(PrimaryButtonStyle())
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 16)
    }
}
