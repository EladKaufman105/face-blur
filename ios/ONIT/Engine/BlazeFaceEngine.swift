// Selfie detection's detector: port of web/src/lib/blazeface-detector.ts. MediaPipe's BlazeFace full range (Apache-2.0), converted to
// Core ML by ios/scripts/convert_models.py (FaceBlaze.mlpackage). The post-processing is Core/BlazeFace.swift.
import Foundation
import CoreML

final class BlazeFaceEngine {
    private let model: MLModel
    private let image = BGRAImage(width: BlazeFace.size, height: BlazeFace.size)
    private let tensor: UnsafeMutablePointer<Float>

    /// Loads `FaceBlaze.mlmodelc` from the app bundle. Throws AnalyzeError.modelMissing("selfie") when it is not there.
    init() throws {
        guard let url = Bundle.main.url(forResource: "FaceBlaze", withExtension: "mlmodelc") else {
            throw AnalyzeError.modelMissing("selfie")
        }
        do {
            let config = MLModelConfiguration()
            config.computeUnits = .cpuAndGPU
            model = try MLModel(contentsOf: url, configuration: config)
        } catch {
            throw AnalyzeError.readFailed("could not load the selfie model: \(error)")
        }
        tensor = UnsafeMutablePointer<Float>.allocate(capacity: 3 * BlazeFace.size * BlazeFace.size)
    }

    deinit { tensor.deallocate() }

    /// The faces in `frame` (any size): fractions of the frame, the score over 0.5 as in MediaPipe. With `withExtras` (a sensitivity above 0) the
    /// faces a lower, fixed threshold also finds come back as `extras`.
    func detect(_ frame: BGRAImage, withExtras: Bool) throws -> (faces: [Det], extras: [Det]) {
        let S = BlazeFace.size
        let w = frame.width, h = frame.height
        // The frame letterboxed into the model's square the way MediaPipe does it (scaled to fit, black bars).
        let lb = BlazeFace.letterbox(w, h)
        image.clear()
        let sd = Double(S)
        let x0 = Int((lb.padX * sd).rounded()), y0 = Int((lb.padY * sd).rounded())
        let x1 = Int(((lb.padX * sd) + Double(w) * lb.scale).rounded()), y1 = Int(((lb.padY * sd) + Double(h) * lb.scale).rounded())
        let dx0 = max(0, min(S - 1, x0)), dy0 = max(0, min(S - 1, y0))
        let dw = max(1, min(S, x1) - dx0), dh = max(1, min(S, y1) - dy0)
        Resample.scale(src: UnsafeMutableRawPointer(frame.data), srcW: w, srcH: h, srcRowBytes: frame.rowBytes,
                       dst: UnsafeMutableRawPointer(image.data + dy0 * image.rowBytes + dx0 * 4), dstW: dw, dstH: dh, dstRowBytes: image.rowBytes)
        // RGB as (v - 127.5) / 127.5, planar.
        let n = S * S
        let p = image.data
        var j = 0
        for i in 0..<n {
            tensor[i] = (Float(p[j + 2]) - 127.5) / 127.5
            tensor[n + i] = (Float(p[j + 1]) - 127.5) / 127.5
            tensor[2 * n + i] = (Float(p[j]) - 127.5) / 127.5
            j += 4
        }
        let regressors: [Float]
        let scores: [Float]
        do {
            let outputs = try FaceEngine.predict(model, tensor, height: S, width: S)
            guard let r = outputs.featureValue(for: "regressors")?.multiArrayValue,
                  let c = outputs.featureValue(for: "scores")?.multiArrayValue else {
                throw AnalyzeError.readFailed("BlazeFace outputs missing")
            }
            regressors = FaceEngine.floats(r)
            scores = FaceEngine.floats(c)
        } catch let e as AnalyzeError {
            throw e
        } catch {
            throw AnalyzeError.readFailed("BlazeFace failed: \(error)")
        }
        return BlazeFace.faces(regressors: regressors, logits: scores, w: w, h: h, withExtras: withExtras)
    }
}
