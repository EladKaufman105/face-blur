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
                        doneView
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
            Text(settings.t(.noBlurWarning))
        }
        .sheet(isPresented: $showShare) {
            if let url = exporter.outputURL {
                ShareSheet(items: [url])
            }
        }
    }

    // MARK: Idle

    private var originalLabel: String {
        let w = Int(model.size.width.rounded()), h = Int(model.size.height.rounded())
        return settings.t(.originalSize, "\(w)×\(h)")
    }

    private var options: some View {
        VStack(alignment: .leading, spacing: 18) {
            if model.enabledCount == 0 {
                HStack(alignment: .top, spacing: 10) {
                    Image(systemName: "exclamationmark.triangle.fill").foregroundColor(Pal.danger)
                    Text(settings.t(.noBlurWarning))
                        .font(.allo(14, .medium))
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(12)
                .background(Pal.primarySoft, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            }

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

            Text(settings.t(.exportSoundKept))
                .font(.allo(13))
                .foregroundColor(Pal.muted)

            Button(settings.t(.exportAction)) {
                if model.enabledCount == 0 { confirmNoBlur = true } else { begin() }
            }
            .buttonStyle(PrimaryButtonStyle())
        }
    }

    private func begin() {
        let tracks = model.tracks
        let look = model.look
        let times = model.times
        let url = model.videoURL
        let size = model.size
        let chosen = prefs
        Task {
            await exporter.start(videoURL: url, tracks: tracks, look: look, times: times, upright: size, prefs: chosen)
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

    private var doneView: some View {
        VStack(spacing: 14) {
            Image(systemName: "checkmark.circle.fill")
                .font(.system(size: 52))
                .foregroundColor(Pal.primary)
            Text(settings.t(.videoReady))
                .font(.allo(20, .semibold, relativeTo: .title3))
            Text(exporter.savedToPhotos ? settings.t(.savedToPhotos) : settings.t(.photosDenied))
                .font(.allo(14))
                .foregroundColor(Pal.muted)
                .multilineTextAlignment(.center)
            Button {
                showShare = true
            } label: {
                Label(settings.t(.share), systemImage: "square.and.arrow.up")
            }
            .buttonStyle(PrimaryButtonStyle())
            Button(settings.t(.done)) {
                dismiss()
            }
            .buttonStyle(SoftButtonStyle())
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 16)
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
