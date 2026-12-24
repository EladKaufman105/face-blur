// Apple's on-device Translation framework behind `SubsTranslating`. Apple hands a `TranslationSession` only to a view's
// `.translationTask`, so a request goes to `SubsTranslateCoordinator`, and an invisible `SubsTranslateHost` view (kept at
// the app's root and on the batch screens, never only in the Subtitles panel) runs it in the session it is given.
// Everything that names the framework is guarded by `#if canImport(Translation)` and `#available(iOS 18.0, *)`; below iOS 18
// (deployment target 17.0) the feature says that translation needs iOS 18.
import Foundation
import SwiftUI
#if canImport(Translation)
import Translation
#endif

/// One request waiting for the host view, answered exactly once.
final class SubsTranslateTicket {
    let id = UUID()
    let texts: [String]
    let from: String
    let to: String
    let progress: (SubsTranslateStage, Double) -> Void
    private let lock = NSLock()
    private var continuation: CheckedContinuation<[String], Error>?
    private var done = false

    init(texts: [String], from: String, to: String, progress: @escaping (SubsTranslateStage, Double) -> Void) {
        self.texts = texts
        self.from = from
        self.to = to
        self.progress = progress
    }

    func attach(_ c: CheckedContinuation<[String], Error>) {
        lock.lock()
        continuation = c
        lock.unlock()
    }

    var isFinished: Bool {
        lock.lock()
        defer { lock.unlock() }
        return done
    }

    /// Answers the waiting call (only the first answer counts).
    func finish(_ result: Result<[String], Error>) {
        lock.lock()
        let c = continuation
        continuation = nil
        done = true
        lock.unlock()
        c?.resume(with: result)
    }
}

#if canImport(Translation)

@available(iOS 18.0, *)
enum SubsAppleAvailability {
    static func status(from: String, to: String) async -> SubsPairStatus {
        let s = await LanguageAvailability().status(from: Locale.Language(identifier: from), to: Locale.Language(identifier: to))
        switch s {
        case .installed: return .installed
        case .supported: return .supported
        case .unsupported: return .unsupported
        @unknown default: return .unsupported
        }
    }
}

@available(iOS 18.0, *)
enum SubsAppleRun {
    /// Texts per call: progress moves between calls.
    private static let batch = 16

    /// nil: the run was cancelled by SwiftUI (the view went away, or the request is run again): the coordinator, which
    /// caused it, decides what happens to the request.
    static func run(_ t: SubsTranslateTicket, in session: TranslationSession) async -> Result<[String], Error>? {
        do {
            // Downloads the language packs when they are not on the device (the system asks first).
            t.progress(.download, 0)
            try Task.checkCancellation()
            try await session.prepareTranslation()
            t.progress(.download, 1)
            var out = [String](repeating: "", count: t.texts.count)
            var at = 0
            while at < t.texts.count {
                if Task.isCancelled { throw CancellationError() }
                let end = min(t.texts.count, at + batch)
                let requests = (at..<end).map { TranslationSession.Request(sourceText: t.texts[$0], clientIdentifier: String($0)) }
                let responses = try await session.translations(from: requests)
                for r in responses {
                    if let id = r.clientIdentifier, let k = Int(id), k >= 0, k < out.count { out[k] = r.targetText }
                }
                at = end
                t.progress(.translate, Double(at) / Double(max(1, t.texts.count)))
            }
            return .success(out)
        } catch {
            if Task.isCancelled { return nil }
            return .failure(SubsTranslateError.failed(error.localizedDescription))
        }
    }
}

/// The invisible view that owns a `.translationTask`. The coordinator picks which host runs: the one that appeared last.
@available(iOS 18.0, *)
struct SubsTranslateHost: View {
    @ObservedObject var coordinator: SubsTranslateCoordinator
    @State private var host = UUID()
    @State private var armed: SubsTranslateQueue.Key?
    @State private var configuration: TranslationSession.Configuration?

    var body: some View {
        Color.clear
            .frame(width: 1, height: 1)
            .translationTask(configuration) { session in
                guard let key = armed, let ticket = await coordinator.take(host: host, key: key) else { return }
                guard let result = await SubsAppleRun.run(ticket, in: session) else {
                    await coordinator.requeue(key)
                    return
                }
                await coordinator.complete(key, result)
            }
            .onChange(of: coordinator.queue.trigger(for: host)) { _, key in
                guard let key = key, let r = coordinator.ticket(key.ticket) else { return }
                armed = key
                let source = Locale.Language(identifier: r.from)
                let target = Locale.Language(identifier: r.to)
                if var c = configuration, c.source == source, c.target == target {
                    c.invalidate()
                    configuration = c
                } else {
                    configuration = TranslationSession.Configuration(source: source, target: target)
                }
            }
            .onAppear { coordinator.hostAppeared(host) }
            .onDisappear { coordinator.hostGone(host) }
            .accessibilityHidden(true)
    }
}

#endif

/// The host when this iOS has the framework, nothing else.
struct SubsTranslateHostSlot: View {
    var body: some View {
        #if canImport(Translation)
        if #available(iOS 18.0, *) {
            SubsTranslateHost(coordinator: SubsTranslateCoordinator.shared)
        } else {
            EmptyView()
        }
        #else
        EmptyView()
        #endif
    }
}
