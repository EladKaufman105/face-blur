// A Core ML model that can run without the GPU: iOS gives an app in the background no GPU, so there (and for a
// prediction the move to the background caught half way) a second copy loaded `.cpuOnly` is used. The models are float32
// on both, so the detection logic and its thresholds are untouched.
import Foundation
import CoreML

/// The choice between the front copy and the CPU copy (no Core ML types: unit-tested).
final class DualRunner<M> {
    private let app: AppFront
    private let makeFront: () throws -> M
    private let makeCPU: () throws -> M
    private let lock = NSLock()
    private var front: M?
    private var cpu: M?

    /// Loads the copy the app can use now, so a missing or broken model fails here.
    init(app: AppFront = .shared, front: @escaping () throws -> M, cpu: @escaping () throws -> M) throws {
        self.app = app
        makeFront = front
        makeCPU = cpu
        if app.inBackground {
            _ = try cpuCopy()
        } else {
            _ = try frontCopy()
        }
    }

    private func frontCopy() throws -> M {
        lock.lock()
        defer { lock.unlock() }
        if let m = front { return m }
        let m = try makeFront()
        front = m
        return m
    }

    private func cpuCopy() throws -> M {
        lock.lock()
        defer { lock.unlock() }
        if let m = cpu { return m }
        let m = try makeCPU()
        cpu = m
        return m
    }

    /// Runs `body` on the front copy, or on the CPU copy when the app is in the background. A result (or an error) of a
    /// front run during which the app was in the background is not trusted: it is made again on the CPU.
    func run<T>(_ body: (M) throws -> T) throws -> T {
        if app.inBackground { return try body(cpuCopy()) }
        let mark = app.mark()
        do {
            let out = try body(frontCopy())
            if !app.wasInBackground(since: mark) { return out }
        } catch {
            if !app.wasInBackground(since: mark) { throw error }
        }
        return try body(cpuCopy())
    }
}

final class DualModel {
    private let runner: DualRunner<MLModel>

    init(contentsOf url: URL) throws {
        func load(_ units: MLComputeUnits) throws -> MLModel {
            let config = MLModelConfiguration()
            // Float32 models: the CPU and the GPU keep float32 (the Neural Engine would run them in float16).
            config.computeUnits = units
            return try MLModel(contentsOf: url, configuration: config)
        }
        runner = try DualRunner(front: { try load(.cpuAndGPU) }, cpu: { try load(.cpuOnly) })
    }

    func prediction(from input: MLFeatureProvider) throws -> MLFeatureProvider {
        return try runner.run { try $0.prediction(from: input) }
    }
}
