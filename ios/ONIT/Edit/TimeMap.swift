// The map between SOURCE time (the video file's clock) and OUTPUT time (what the viewer sees: the player,
// the timeline, the export). Today it is the identity. The Cut feature replaces `TimeMap.make` so that it
// reads the kept ranges from `edit.cut`; everything else already goes through the map:
//  - the composition builder (CompositionBuilder) assembles the kept ranges into an AVMutableComposition;
//  - the render chain gets the source time and the SOURCE frame index (face blur looks up blurs by source frame);
//  - the timeline draws lanes in output time (lane items are given in source time and mapped here);
//  - the player seeks and reports output time.
import Foundation

struct TimeRange: Equatable {
    var start: Double
    var end: Double
    var length: Double { max(0, end - start) }
}

struct TimeMap: Equatable {
    /// The whole source, seconds.
    let sourceDuration: Double
    /// The parts of the source that are kept, in source seconds: ascending, not overlapping. Output time runs
    /// through them one after the other.
    let kept: [TimeRange]

    init(sourceDuration: Double, kept: [TimeRange]) {
        self.sourceDuration = sourceDuration
        self.kept = kept
    }

    static func identity(sourceDuration: Double) -> TimeMap {
        TimeMap(sourceDuration: sourceDuration, kept: [TimeRange(start: 0, end: max(0, sourceDuration))])
    }

    /// The map from the edit: the source without the cuts (`edit.cut`, Features/Cut). Identity when nothing is cut.
    /// A cut that would leave nothing is ignored FOR DISPLAY (an empty video cannot be played); the export refuses it
    /// (`cutsEverything`, an export blocker and an alert), it never exports the whole video instead.
    static func make(edit: EditModel, sourceDuration: Double) -> TimeMap {
        let cuts = edit.cutRanges
        if cuts.isEmpty { return identity(sourceDuration: sourceDuration) }
        let kept = CutRanges.kept(cuts, duration: sourceDuration)
        if kept.isEmpty { return identity(sourceDuration: sourceDuration) }
        return TimeMap(sourceDuration: sourceDuration, kept: kept)
    }

    /// The cuts leave nothing of the video.
    static func cutsEverything(edit: EditModel, sourceDuration: Double) -> Bool {
        let cuts = edit.cutRanges
        if cuts.isEmpty { return false }
        return CutRanges.kept(cuts, duration: sourceDuration).isEmpty
    }

    var isIdentity: Bool {
        guard kept.count == 1, let r = kept.first else { return false }
        return abs(r.start) < 0.0005 && abs(r.end - sourceDuration) < 0.0005
    }

    var outputDuration: Double {
        kept.reduce(0) { $0 + $1.length }
    }

    /// The source time shown at output time `t` (clamped to the output).
    func sourceTime(forOutput t: Double) -> Double {
        var rest = max(0, t)
        for (i, r) in kept.enumerated() {
            // A hair under the piece's end already belongs to the next piece: the composition's clock and this sum of
            // doubles can differ by rounding, and the first frame after a cut must not be read as the cut frame.
            if rest < r.length - 1e-6 || i == kept.count - 1 {
                return r.start + min(rest, r.length)
            }
            rest -= r.length
        }
        return 0
    }

    /// The output time of source time `t`, or nil when that moment is cut.
    func outputTime(forSource t: Double) -> Double? {
        var before = 0.0
        for r in kept {
            if t >= r.start - 1e-6 && t <= r.end + 1e-6 {
                return before + min(max(t, r.start), r.end) - r.start
            }
            before += r.length
        }
        return nil
    }

    /// The stretch of the output covered by the source span `start...end`: from the first kept moment in it to
    /// the last. nil when all of it is cut.
    func outputSpan(forSourceStart start: Double, end: Double) -> TimeRange? {
        var first: Double?
        var last: Double?
        var before = 0.0
        for r in kept {
            let a = max(start, r.start)
            let b = min(end, r.end)
            if b >= a {
                if first == nil { first = before + a - r.start }
                last = before + b - r.start
            }
            before += r.length
        }
        guard let f = first, let l = last else { return nil }
        return TimeRange(start: f, end: l)
    }
}
