// Who says each subtitle, on the device: the video's sound at 16 kHz, a voice embedding of each subtitle's stretch (3 s windows of
// log mel filterbank frames, averaged), then alike voices grouped (SubsSpeakCluster). Ported from web/src/workers/speakers.worker.ts
// (`embed`, `run`) and web/src/ui/Speakers.tsx (`start`); Android A/subs/SpeakerDetector.kt is the same procedure.
//
// The model is behind `SubsSpeakerEmbedding`: Core ML in the app (SubsSpeakCoreML, made at build time from the speaker-model data
// branch), a fake in the tests. Nothing here changes the picture or the sound: speakers only colour the burned text.
import Foundation

/// A voice model: 300 frames x 80 bins (3 s of fbank, row by row) in, an embedding out.
protocol SubsSpeakerEmbedding {
    func embed(window: [Float]) throws -> [Float]
}

enum SubsSpeakError: Error, Equatable {
    /// The model is not in this build (ONIT/Models/SpeakerEmbed.mlpackage could not be made when the app was built).
    case modelMissing
    case failed(String)
}

enum SubsSpeak {
    /// Frames per model input (3 s).
    static let frames = 300
    /// Speech shorter than this (0.6 s) can't be told apart.
    static let minFrames = 60
    static let maxWindows = 6
    static var bins: Int { SubsSpeakFbank.bins }

    // MARK: one span

    /// The voice of the stretch whose samples are `samples` (mono, 16 kHz): normalized embeddings of 3 s windows over it, summed.
    /// nil when it is too short to tell.
    static func embed(samples: [Float], model: SubsSpeakerEmbedding) throws -> [Float]? {
        let T = frames, B = bins
        var f = SubsSpeakFbank.compute(samples, from: 0, to: samples.count)
        let n = f.count / B
        if n < minFrames { return nil }
        // Each bin's mean over the span taken out (as the model was trained).
        var mean = [Float](repeating: 0, count: B)
        for t in 0..<n { for k in 0..<B { mean[k] = Float(Double(mean[k]) + Double(f[t * B + k])) } }
        for k in 0..<B { mean[k] = Float(Double(mean[k]) / Double(n)) }
        for t in 0..<n { for k in 0..<B { f[t * B + k] = Float(Double(f[t * B + k]) - Double(mean[k])) } }
        // Short speech repeated to fill a window.
        let all: [Float] = n >= T ? f : (0..<(T * B)).map { f[$0 % (n * B)] }
        let total = max(n, T)
        let windows = min(maxWindows, 1 + (total - T + 149) / 150)
        var acc: [Float]?
        for w in 0..<windows {
            let start = windows == 1 ? 0 : ((total - T) * w) / (windows - 1)
            let raw = try model.embed(window: Array(all[(start * B)..<((start + T) * B)]))
            let v = SubsSpeakCluster.normalize(raw)
            if acc == nil { acc = [Float](repeating: 0, count: v.count) }
            for i in 0..<min(v.count, acc!.count) { acc![i] = Float(Double(acc![i]) + Double(v[i])) }
        }
        return acc
    }

    /// The sample range of a span in seconds, clamped to `count` samples (JavaScript's Math.round: half up).
    static func range(_ span: (start: Double, end: Double), count: Int) -> (Int, Int) {
        func at(_ t: Double) -> Int {
            let v = (t * Double(SubsSpeakFbank.rate) + 0.5).rounded(.down)
            return v.isFinite ? Int(min(Double(count), max(0, v))) : 0
        }
        let a = at(span.start)
        return (a, max(a, at(span.end)))
    }

    /// `embed` of a span of a whole recording held in memory (the tests; the app reads each span from the sound file).
    static func embed(pcm: [Float], span: (start: Double, end: Double), model: SubsSpeakerEmbedding) throws -> [Float]? {
        let (a, b) = range(span, count: pcm.count)
        return try embed(samples: Array(pcm[a..<b]), model: model)
    }

    // MARK: the subtitles

    /// The subtitles in the order their voices are asked for (by start, equal starts in the list's order) and the speaker for each
    /// of them from `speakers` (the answer, in that order), as `Speakers.tsx start()`: a subtitle the answer does not name (it was
    /// added while the answer was made) keeps the speaker it had.
    static func order(_ cues: [SubsCue]) -> [SubsCue] {
        cues.enumerated().sorted { $0.element.start != $1.element.start ? $0.element.start < $1.element.start : $0.offset < $1.offset }.map { $0.element }
    }

    static func apply(_ speakers: [Int], toCuesOrderedBy ordered: [SubsCue], in cues: inout [SubsCue]) {
        var by: [Int: Int] = [:]
        for (k, c) in ordered.enumerated() where k < speakers.count { by[c.id] = speakers[k] }
        for i in cues.indices {
            if let s = by[cues[i].id] { cues[i].speaker = s }
        }
    }

    /// How many speakers the subtitles hold (the highest number), 0 when none was found.
    static func count(_ cues: [SubsCue]) -> Int { cues.reduce(0) { max($0, $1.speaker ?? 0) } }

    /// The speakers of the subtitles are shown (a dot per line, colours) from two speakers on (web `speakers > 1`).
    static func shows(_ cues: [SubsCue]) -> Bool { count(cues) > 1 }

    /// The speakers a line's dot can go to: up to one more than there are now, never past `maxSpeakers` (web `max`).
    static func dotMax(_ cues: [SubsCue]) -> Int { min(SubsSpeakCluster.maxSpeakers, count(cues) + 1) }

    /// The next speaker when a dot is tapped (web SpeakerDot: after the last, back to 1).
    static func next(_ speaker: Int?, max m: Int) -> Int {
        let s = max(1, speaker ?? 1)
        return s >= m ? 1 : s + 1
    }

    // MARK: the run

    /// The speaker (1..) of each span, in the order of `spans`. `read` gives the samples of a span of a recording of `total` samples
    /// (the app reads them from the sound file). `progress` goes 0...1; `isActive` false stops it (CancellationError).
    static func detect(spans: [(start: Double, end: Double)], total: Int, read: (Int, Int) throws -> [Float], count: Int?,
                       model: SubsSpeakerEmbedding, isActive: () -> Bool, progress: (Double) -> Void) throws -> [Int] {
        var embs: [[Float]?] = []
        for (i, s) in spans.enumerated() {
            if !isActive() || Task.isCancelled { throw CancellationError() }
            let (a, b) = range(s, count: total)
            embs.append(try embed(samples: try read(a, b - a), model: model))
            progress(Double(i + 1) / Double(max(1, spans.count)))
        }
        return SubsSpeakCluster.assign(embs, count: count, max: SubsSpeakCluster.maxSpeakers)
    }
}

// MARK: colours

/// The speakers' text colours (web/src/lib/speakers.ts `speakerColor`, `withSpeakerColor`). Colours are #rrggbb strings.
enum SubsSpeakColor {
    /// Colours of speakers 2, 3, ... (speaker 1 has the subtitles' own colour).
    static let palette = ["#ffd60a", "#3df2ff", "#ff6fb5", "#34e07a", "#ffb020", "#b18cff"]

    /// The text colour of `speaker` (nil, 0 or 1: `base`); never the same as speaker 1's.
    static func color(base: String, speaker: Int?, chosen: [String]?) -> String {
        guard let sp = speaker, sp > 1 else { return base }
        let lowBase = base.lowercased()
        let k = sp - 2
        if let list = chosen, k >= 0, k < list.count, !list[k].isEmpty, list[k].lowercased() != lowBase { return list[k] }
        let others = palette.filter { c in c.lowercased() != lowBase && !(chosen?.contains { $0.lowercased() == c.lowercased() } ?? false) }
        return others.isEmpty ? palette[k % palette.count] : others[k % others.count]
    }

    /// `chosen` with the colour of `speaker` (2...) set to `color` (the ones before it as they are shown now).
    static func with(base: String, chosen: [String]?, speaker: Int, color: String) -> [String] {
        guard speaker >= 2 else { return chosen ?? [] }
        var list = (0..<max(speaker - 1, chosen?.count ?? 0)).map { SubsSpeakColor.color(base: base, speaker: $0 + 2, chosen: chosen) }
        list[speaker - 2] = color
        return list
    }
}
