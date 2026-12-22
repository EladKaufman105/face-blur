// The voice model on Core ML: SpeakerEmbed.mlpackage (WeSpeaker ResNet34-LM, CC-BY-4.0), made at BUILD time by
// ios/scripts/convert_models.py from the `speaker-model` data branch (pinned by commit and sha256 in model-registry.json, pack
// "speakers"). It is an optional resource: when the build could not make it, `isAvailable` is false and the feature says so.
// Input `feats` 1 x 300 x 80 (float32), output `embs` 1 x 256, float32 throughout (the web's and Android's numbers).
import Foundation
import CoreML

final class SubsSpeakCoreML: SubsSpeakerEmbedding {
    private let model: MLModel
    private let input: MLMultiArray

    /// Whether this build has the model.
    static var isAvailable: Bool { Bundle.main.url(forResource: "SpeakerEmbed", withExtension: "mlmodelc") != nil }

    init() throws {
        guard let url = Bundle.main.url(forResource: "SpeakerEmbed", withExtension: "mlmodelc") else { throw SubsSpeakError.modelMissing }
        do {
            let config = MLModelConfiguration()
            // float32 model: the CPU and the GPU keep float32 (the Neural Engine would run it in float16 and move the embeddings).
            config.computeUnits = .cpuAndGPU
            model = try MLModel(contentsOf: url, configuration: config)
            input = try MLMultiArray(shape: [1, NSNumber(value: SubsSpeak.frames), NSNumber(value: SubsSpeak.bins)], dataType: .float32)
        } catch {
            throw SubsSpeakError.failed("\(error)")
        }
    }

    func embed(window: [Float]) throws -> [Float] {
        guard window.count == SubsSpeak.frames * SubsSpeak.bins else { throw SubsSpeakError.failed("window size") }
        let p = input.dataPointer.bindMemory(to: Float.self, capacity: window.count)
        for i in 0..<window.count { p[i] = window[i] }
        do {
            let provider = try MLDictionaryFeatureProvider(dictionary: ["feats": MLFeatureValue(multiArray: input)])
            let out = try model.prediction(from: provider)
            guard let e = out.featureValue(for: "embs")?.multiArrayValue else { throw SubsSpeakError.failed("no output") }
            var v = [Float](repeating: 0, count: e.count)
            for i in 0..<e.count { v[i] = e[i].floatValue }
            return v
        } catch let e as SubsSpeakError {
            throw e
        } catch {
            throw SubsSpeakError.failed("\(error)")
        }
    }
}
