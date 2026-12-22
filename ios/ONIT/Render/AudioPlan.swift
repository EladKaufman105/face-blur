// The audio chain: what happens to the sound between the source file and the output (the preview and the export).
//
// `AudioPlan.make(edit:timeMap:)` reads `edit.sound` (cleanup, voice change, sound effects) and the bleeps Subtitles
// provides (FeatureBridge.bleepSpans / bleepTone) and says what is on. When anything is on, the processed sound is
// rendered OFFLINE (Features/Sound/SoundRender.swift) to a WAV file in SOURCE time, with the source's own length, and
// `prepare(source:)` returns a composition whose only audio track is that file (plus the source's picture). The cuts'
// TimeMap is applied after that, unchanged, and the preview and the export play the very same file.
//
// PRIVACY: voice change and bleeps hide who is speaking or what is said. When one of them is on
// (`replacesOriginal`), the original audio must NEVER reach the output: `prepare` returns an asset whose only audio is
// the processed one, or the picture with NO sound while the file is being made, or THROWS (the file failed). The
// export fails closed on that error (no file is written), and the preview shows the notice instead of playing the
// original. Nothing here falls back to the original audio when the processed audio could not be made.
import AVFoundation

enum AudioPlanError: Error {
    /// The audio that replaces the original could not be produced.
    case processedAudioUnavailable
}

struct AudioPlan: Equatable {
    /// A feature replaces the original audio (voice change, bleeps): see the privacy note above.
    var replacesOriginal = false
    /// What the chain makes; nil: nothing is on and the original sound goes through untouched.
    var job: SoundJob?

    static func make(edit: EditModel, timeMap: TimeMap) -> AudioPlan {
        let s = edit.soundValue
        let spans = FeatureBridge.bleepSpans(edit).filter { $0.start.isFinite && $0.end.isFinite && $0.end >= $0.start }
        let job = SoundJob(voice: s.voice, cleanup: SoundCleanupSettings(denoise: s.denoise, enhance: s.enhance, loud: s.loud),
                           bleeps: spans, tone: spans.isEmpty ? true : FeatureBridge.bleepTone(edit),
                           sfx: s.sfx.sorted { $0.at < $1.at })
        if job.isEmpty { return AudioPlan() }
        return AudioPlan(replacesOriginal: job.replacesOriginal, job: job)
    }

    var isIdentity: Bool { job == nil }

    struct Prepared {
        var asset: AVAsset
        var mix: AVAudioMix?
    }

    /// `forExport`: an export never gets the silent fallback or the unprocessed sound: unless the processed file is ready it
    /// THROWS (the file may have vanished after the blockers passed). The preview keeps the fallbacks.
    func prepare(source: AVAsset, forExport: Bool = false) throws -> Prepared {
        guard let job = job else { return Prepared(asset: source, mix: nil) }
        guard let url = (source as? AVURLAsset)?.url else {
            // Only a file can be processed.
            if replacesOriginal || forExport { throw AudioPlanError.processedAudioUnavailable }
            return Prepared(asset: source, mix: nil)
        }
        let key = SoundCache.key(job, sourceURL: url)
        if let file = SoundCache.readyFile(key) {
            return Prepared(asset: try SoundComposition.make(source: source, audioFile: file), mix: nil)
        }
        // Not made yet: make sure it is being made.
        SoundRenderer.shared.begin(job: job, sourceURL: url)
        if let file = SoundCache.readyFile(key) {
            // It was finished in the meantime.
            return Prepared(asset: try SoundComposition.make(source: source, audioFile: file), mix: nil)
        }
        if forExport { throw AudioPlanError.processedAudioUnavailable }
        if replacesOriginal {
            guard let state = SoundRenderer.shared.state(key) else {
                // Neither made nor being made (it just ended): the file may have appeared at this very moment.
                if let file = SoundCache.readyFile(key) {
                    return Prepared(asset: try SoundComposition.make(source: source, audioFile: file), mix: nil)
                }
                // Really not there: fail closed.
                throw AudioPlanError.processedAudioUnavailable
            }
            switch state {
            case .failed:
                if let file = SoundCache.readyFile(key) {
                    return Prepared(asset: try SoundComposition.make(source: source, audioFile: file), mix: nil)
                }
                throw AudioPlanError.processedAudioUnavailable
            case .busy, .cancelled:
                // The picture without any sound until the processed one is there (never the original voice).
                return Prepared(asset: AudioPlan.silentFallback(source: source), mix: nil)
            }
        }
        // Cleanup and effects only: the sound as it is until the processed one is ready (the editor reloads then; the
        // export refuses to start before that, see SoundFeature's blockers).
        return Prepared(asset: source, mix: nil)
    }
}
