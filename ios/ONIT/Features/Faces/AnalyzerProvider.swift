import Foundation

/// Creates the analyzer once, the first time it is needed (loading the models takes a moment). Callers that arrive
/// while it is being made wait for that one.
final class AnalyzerProvider {
    static let shared = AnalyzerProvider()
    private let lock = NSLock()
    private let make: () throws -> FaceAnalyzing
    private var building: Task<FaceAnalyzing, Error>?

    init(make: @escaping () throws -> FaceAnalyzing = { try Analyzer() }) {
        self.make = make
    }

    func analyzer() async throws -> FaceAnalyzing {
        let task = current()
        do {
            return try await task.value
        } catch {
            forget(task)
            throw error
        }
    }

    private func current() -> Task<FaceAnalyzing, Error> {
        lock.lock()
        defer { lock.unlock() }
        if let t = building { return t }
        let make = self.make
        let t = Task.detached(priority: .userInitiated) { () -> FaceAnalyzing in try make() }
        building = t
        return t
    }

    /// A failed one is made again next time.
    private func forget(_ task: Task<FaceAnalyzing, Error>) {
        lock.lock()
        if building == task { building = nil }
        lock.unlock()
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
