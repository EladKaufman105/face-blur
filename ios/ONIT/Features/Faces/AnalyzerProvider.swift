import Foundation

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
