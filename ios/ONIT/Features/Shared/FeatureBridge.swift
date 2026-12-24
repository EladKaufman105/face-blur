// The few places where one feature needs another's data. Each side is a closure with a harmless default, set by
// the feature that owns the data in its FeatureHooks' init (the hooks are made once, in Features.all), so the
// features compile and work without each other.
import Foundation

/// A stretch of SOURCE time, in seconds (half-open: start included, end not).
struct TimeSpan: Codable, Equatable {
    var start: Double
    var end: Double
    var length: Double { max(0, end - start) }
}

/// A word the speech recognizer heard, in SOURCE time.
struct SpokenWord: Equatable {
    var text: String
    var start: Double
    var end: Double
}

enum FeatureBridge {
    // Owned by Subtitles, read by Sound (the audio chain) and the export sheet.
    /// The stretches whose sound must not be heard (bleeped words). PRIVACY: when this is not empty the audio
    /// chain replaces the original sound there (`AudioPlan.replacesOriginal`), or the export fails.
    static var bleepSpans: (EditModel) -> [TimeSpan] = { _ in [] }
    /// true: a tone in place of a bleeped word; false: silence.
    static var bleepTone: (EditModel) -> Bool = { _ in true }

    // Owned by Subtitles, read by Cut (filler words, cut by text).
    /// The recognized words, in order (empty when there are none).
    static var spokenWords: (EditModel) -> [SpokenWord] = { _ in [] }

    // Owned by Cut, called by Subtitles (cutting a word or a line from the list).
    /// Cuts `span` out of the video (merging with the cuts around it). Call inside `EditorModel.mutate`.
    static var addCut: (inout EditModel, TimeSpan) -> Void = { _, _ in }
    /// The same, knowing the video's length and frame rate: the cut is put on frame times and never leaves under a fifth of a
    /// second (a cut that would, is not made). Subtitles calls this one; the default is the plain one.
    static var addCutBounded: (inout EditModel, TimeSpan, Double, Double?) -> Void = { e, span, _, _ in FeatureBridge.addCut(&e, span) }
    /// Brings back every cut that lies inside `span`.
    static var restoreCut: (inout EditModel, TimeSpan) -> Void = { _, _ in }
    /// Whether the source time `t` is cut out.
    static var isCut: (EditModel, Double) -> Bool = { _, _ in false }
}
