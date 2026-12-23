// Apple's on-device Translation framework behind `SubsTranslating`. Apple hands a `TranslationSession` only to a view's
// `.translationTask`, so the translator is a BRIDGE: `SubsAppleBridge.translate` posts a request and waits; the invisible
// `SubsTranslateHost` view (kept in the Subtitles panel while it is on screen) runs it in the session it is given and answers.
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

    /// Answers the waiting call (only the first answer counts).
    func finish(_ result: Result<[String], Error>) {
        lock.lock()
        let c = continuation
        continuation = nil
        lock.unlock()
        c?.resume(with: result)
    }
}

final class SubsAppleBridge: ObservableObject, SubsTranslating {
    /// The request the host view should run now.
    @Published private(set) var request: SubsTranslateTicket?
    private var taken: SubsTranslateTicket?
    private let lock = NSLock()

    func translate(_ texts: [String], from: String, to: String, progress: @escaping (SubsTranslateStage, Double) -> Void) async throws -> [String] {
        let ticket = SubsTranslateTicket(texts: texts, from: from, to: to, progress: progress)
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { (c: CheckedContinuation<[String], Error>) in
                ticket.attach(c)
                if Task.isCancelled { ticket.finish(.failure(CancellationError())); return }
                DispatchQueue.main.async { [weak self] in
                    guard let self = self else { ticket.finish(.failure(SubsTranslateError.interrupted)); return }
                    self.request = ticket
                }
            }
        } onCancel: { [weak self] in
            ticket.finish(.failure(CancellationError()))
            DispatchQueue.main.async { if self?.request === ticket { self?.request = nil } }
        }
    }

    /// The host takes the request it was woken for (once).
    func takeTicket() -> SubsTranslateTicket? {
        lock.lock()
        defer { lock.unlock() }
        guard let t = request, taken !== t else { return nil }
        taken = t
        return t
    }

    /// The host view went away (another group opened, the editor closed): the waiting request fails, and the job stops cleanly.
    func hostGone() {
        if let t = request {
            t.finish(.failure(SubsTranslateError.interrupted))
            request = nil
        }
    }

    func clear(_ t: SubsTranslateTicket) {
        DispatchQueue.main.async { [weak self] in if self?.request === t { self?.request = nil } }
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

    static func run(_ t: SubsTranslateTicket, in session: TranslationSession) async {
        do {
            // Downloads the language packs when they are not on the device (the system asks first).
            t.progress(.download, 0)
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
            t.finish(.success(out))
        } catch is CancellationError {
            t.finish(.failure(CancellationError()))
        } catch {
            t.finish(.failure(SubsTranslateError.failed(error.localizedDescription)))
        }
    }
}

/// The invisible view that owns the `.translationTask`. It lives in the Subtitles panel.
@available(iOS 18.0, *)
struct SubsTranslateHost: View {
    @ObservedObject var bridge: SubsAppleBridge
    @State private var configuration: TranslationSession.Configuration?

    var body: some View {
        Color.clear
            .frame(width: 1, height: 1)
            .translationTask(configuration) { session in
                guard let ticket = bridge.takeTicket() else { return }
                await SubsAppleRun.run(ticket, in: session)
                bridge.clear(ticket)
            }
            .onChange(of: bridge.request?.id) { _, _ in
                guard let r = bridge.request else { return }
                let source = Locale.Language(identifier: r.from)
                let target = Locale.Language(identifier: r.to)
                if var c = configuration, c.source == source, c.target == target {
                    c.invalidate()
                    configuration = c
                } else {
                    configuration = TranslationSession.Configuration(source: source, target: target)
                }
            }
            .onDisappear { bridge.hostGone() }
            .accessibilityHidden(true)
    }
}

#endif

/// Placed in the Subtitles panel: the host when this iOS has the framework, nothing else.
struct SubsTranslateHostSlot: View {
    @ObservedObject var job: SubsTranslateJob

    var body: some View {
        #if canImport(Translation)
        if #available(iOS 18.0, *) {
            SubsTranslateHost(bridge: job.bridge)
        } else {
            EmptyView()
        }
        #else
        EmptyView()
        #endif
    }
}
