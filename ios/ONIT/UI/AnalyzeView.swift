import SwiftUI
import UIKit

/// Creates the analyzer once, the first time it is needed (loading the models takes a moment).
final class AnalyzerProvider {
    static let shared = AnalyzerProvider()
    private let lock = NSLock()
    private var instance: FaceAnalyzing?

    func analyzer() async throws -> FaceAnalyzing {
        lock.lock()
        let existing = instance
        lock.unlock()
        if let existing = existing { return existing }
        let made: FaceAnalyzing = try await Task.detached(priority: .userInitiated) { () -> FaceAnalyzing in
            let a = try Analyzer()
            return a
        }.value
        lock.lock()
        instance = made
        lock.unlock()
        return made
    }
}

/// A flag the analysis polls from its own thread.
final class CancelFlag {
    private let lock = NSLock()
    private var flag = false
    var isSet: Bool {
        lock.lock()
        defer { lock.unlock() }
        return flag
    }
    func set(_ v: Bool) {
        lock.lock()
        flag = v
        lock.unlock()
    }
}

enum AnalyzeIssue: Equatable {
    case cannotOpen
    case modelMissing
    case readFailed
    case noFrames
    case other(String)
}

final class AnalyzeModel: ObservableObject {
    @Published var stage: AnalyzeProgress.Stage = .preparing
    @Published var fraction: Double = 0
    @Published var faces: Int = 0
    @Published var issue: AnalyzeIssue?
    @Published var running = false

    private let cancelFlag = CancelFlag()

    func cancel() {
        cancelFlag.set(true)
    }

    private func apply(_ p: AnalyzeProgress) {
        stage = p.stage
        fraction = max(fraction, min(1, max(0, p.fraction)))
        faces = max(faces, p.facesSoFar)
    }

    /// Runs the analysis; returns nil when it failed (see `issue`) or was cancelled.
    @MainActor
    func run(url: URL) async -> Analysis? {
        guard !running else { return nil }
        running = true
        issue = nil
        stage = .preparing
        fraction = 0
        faces = 0
        cancelFlag.set(false)
        UIApplication.shared.isIdleTimerDisabled = true
        defer {
            UIApplication.shared.isIdleTimerDisabled = false
            running = false
        }
        do {
            let analyzer = try await AnalyzerProvider.shared.analyzer()
            let flag = cancelFlag
            // The flag is also set when the surrounding task is cancelled (the screen went away).
            let result = try await withTaskCancellationHandler {
                try await analyzer.analyze(url: url, progress: { [weak self] p in
                    DispatchQueue.main.async { self?.apply(p) }
                }, isCancelled: { flag.isSet })
            } onCancel: {
                flag.set(true)
            }
            if flag.isSet { return nil }
            if result.times.isEmpty || result.width <= 0 || result.height <= 0 {
                issue = .noFrames
                return nil
            }
            return result
        } catch let e as AnalyzeError {
            switch e {
            case .cancelled: break
            case .noVideoTrack: issue = .cannotOpen
            case .modelMissing: issue = .modelMissing
            case .readFailed: issue = .readFailed
            }
            return nil
        } catch {
            issue = .other(error.localizedDescription)
            return nil
        }
    }
}

/// Finding the faces: runs once per project, then the editor opens.
struct AnalyzeView: View {
    let project: Project
    let close: () -> Void

    @EnvironmentObject private var settings: AppSettings
    @EnvironmentObject private var store: ProjectStore
    @StateObject private var model = AnalyzeModel()
    @State private var attempt = 0

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Button {
                    model.cancel()
                    close()
                } label: {
                    Image(systemName: "chevron.backward")
                        .font(.system(size: 18, weight: .semibold))
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel(settings.t(.back))
                Spacer()
            }
            .padding(.horizontal, 8)

            Spacer()
            content
                .padding(.horizontal, 24)
            Spacer()
        }
        .foregroundColor(Pal.text)
        .background(Pal.bg.ignoresSafeArea())
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("analyze-root")
        .toolbar(.hidden, for: .navigationBar)
        .onDisappear { model.cancel() }
        .task(id: attempt) {
            let url = store.videoURL(project)
            let result = await model.run(url: url)
            // Left the screen meanwhile: never write over a project the user may have moved on with.
            guard !Task.isCancelled else { return }
            if let analysis = result {
                store.update(project.id) { if $0.analysis == nil { $0.analysis = analysis } }
            } else if model.issue == nil {
                // Cancelled.
                close()
            }
        }
    }

    @ViewBuilder
    private var content: some View {
        if let issue = model.issue {
            failureView(issue)
        } else {
            progressView
        }
    }

    private var stageText: String {
        switch model.stage {
        case .preparing: return settings.t(.preparingModel)
        case .detecting, .tracking, .done: return settings.t(.findingFaces)
        }
    }

    private var progressView: some View {
        VStack(spacing: 18) {
            OnitLogo(size: 64)
            Text(stageText)
                .font(.allo(20, .semibold, relativeTo: .title3))
            ProgressView(value: model.fraction)
                .progressViewStyle(.linear)
                .tint(Pal.primary)
                .frame(maxWidth: 360)
            Text(percentText)
                .font(.allo(34, .bold, relativeTo: .largeTitle))
                .monospacedDigit()
            if model.faces > 0 {
                Text(settings.t(.facesCount, model.faces))
                    .font(.allo(15))
                    .foregroundColor(Pal.muted)
            }
            Text(settings.t(.keepScreenOn))
                .font(.allo(13))
                .foregroundColor(Pal.muted)
                .multilineTextAlignment(.center)
            Button(settings.t(.cancel)) {
                model.cancel()
            }
            .buttonStyle(SoftButtonStyle())
            .padding(.top, 6)
        }
        .frame(maxWidth: .infinity)
    }

    private var percentText: String {
        let pct = Int((model.fraction * 100).rounded())
        return "\(pct)%"
    }

    private func failureView(_ issue: AnalyzeIssue) -> some View {
        VStack(spacing: 16) {
            Image(systemName: "exclamationmark.triangle.fill")
                .font(.system(size: 40))
                .foregroundColor(Pal.danger)
            Text(settings.t(.error))
                .font(.allo(20, .semibold, relativeTo: .title3))
            Text(message(for: issue))
                .font(.allo(15))
                .foregroundColor(Pal.muted)
                .multilineTextAlignment(.center)
            Text(settings.t(.noExportWithoutFaces))
                .font(.allo(13))
                .foregroundColor(Pal.muted)
                .multilineTextAlignment(.center)
            Button(settings.t(.tryAgain)) {
                attempt += 1
            }
            .buttonStyle(PrimaryButtonStyle())
            .frame(maxWidth: 320)
            Button(settings.t(.back)) {
                close()
            }
            .buttonStyle(SoftButtonStyle())
        }
        .frame(maxWidth: .infinity)
    }

    private func message(for issue: AnalyzeIssue) -> String {
        switch issue {
        case .cannotOpen, .noFrames: return settings.t(.cannotOpenVideo)
        case .modelMissing: return settings.t(.modelMissing)
        case .readFailed: return settings.t(.readWriteFailed)
        case .other(let s): return s.isEmpty ? settings.t(.error) : s
        }
    }
}

/// Opens a project: finding the faces first when that was not done yet, then the editor.
struct ProjectScreen: View {
    let route: ProjectRoute
    let close: () -> Void

    @EnvironmentObject private var store: ProjectStore

    var body: some View {
        Group {
            if let p = store.project(route.id) {
                if p.analysis == nil {
                    AnalyzeView(project: p, close: close)
                } else {
                    EditorView(project: p, store: store, openExport: route.openExport, close: close)
                }
            } else {
                Color.clear.onAppear { close() }
            }
        }
        .toolbar(.hidden, for: .navigationBar)
    }
}
