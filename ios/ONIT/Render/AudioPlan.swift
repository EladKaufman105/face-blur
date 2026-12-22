// The audio chain: what happens to the sound between the source file and the output (the preview and the export).
// Identity today: the original audio, as it is.
//
// Where the Sound feature plugs in (all inside this file, driven by `edit.sound`):
//  - `AudioPlan.make(edit:timeMap:)` reads the edit and fills the plan (what is on, what replaces the original).
//  - `AudioPlan.prepare(source:)` returns the asset to render (the source, or a composition whose audio track is the
//    processed audio: voice change, bleeps, sound effects mixed in, cleanup) and an optional AVAudioMix (gain
//    ramps for ducking, volume). It runs in SOURCE time, before the TimeMap's cuts are applied.
//
// PRIVACY: voice change and bleeps hide who is speaking or what is said. When one of them is on
// (`replacesOriginal`), the original audio must NEVER reach the output: `prepare` must then either return an
// asset whose only audio is the processed one, or THROW. The export fails closed on that error (no file is
// written), and the preview shows the notice instead of playing the original. Never fall back to the original
// audio when the processed audio could not be made.
import AVFoundation

enum AudioPlanError: Error {
    /// The audio that replaces the original could not be produced.
    case processedAudioUnavailable
}

struct AudioPlan: Equatable {
    /// A feature replaces the original audio (voice change, bleeps): see the privacy note above.
    var replacesOriginal = false

    static func make(edit: EditModel, timeMap: TimeMap) -> AudioPlan {
        AudioPlan()
    }

    var isIdentity: Bool { !replacesOriginal }

    struct Prepared {
        var asset: AVAsset
        var mix: AVAudioMix?
    }

    func prepare(source: AVAsset) throws -> Prepared {
        if isIdentity { return Prepared(asset: source, mix: nil) }
        // No feature produces processed audio yet. A plan that needs it cannot be honoured: fail closed.
        throw AudioPlanError.processedAudioUnavailable
    }
}
