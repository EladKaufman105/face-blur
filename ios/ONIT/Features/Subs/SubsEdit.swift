// The edit model's slot for subtitles (create, text, style): the recognized words, the subtitles that hold them, the
// bleeped words and the look. Ported from web/src/lib/subtitles.ts (Word, Cue) and web/src/lib/substyle.ts (SubStyle).
//
// Every property has a default and is read with decodeIfPresent, so a project written by an older or newer version
// still loads (an old project has no `subs` key at all: EditModel keeps it nil).
import Foundation

/// A recognized word, in SOURCE seconds (web `Word`, Android `TimedWord`).
struct SubsWord: Codable, Equatable {
    var text: String
    var start: Double
    var end: Double
    /// What the recognizer gave when start/end were mended (see `Subs.repairWordTimes`).
    var rs: Double?
    var re: Double?
    /// The time a collapsed word gets from the word after it alone (no backward share): a bleep covers it too.
    var fs: Double?
    var fe: Double?
    /// The stretch of the word's sound from token-level DTW times (already checked against the recognizer's own
    /// times, `SubsDtw.checked`), seconds. When present a bleep covers this and not the times above (Android's
    /// `dtwStartMs` / `dtwEndMs`). nil: the model gave none.
    var ds: Double?
    var de: Double?

    init(text: String, start: Double, end: Double) {
        self.text = text
        self.start = start
        self.end = end
    }
}

/// One subtitle (web `Cue`). `wi` are the indices of the words it holds in `SubsEdit.words`.
struct SubsCue: Codable, Equatable, Identifiable {
    var id: Int
    var start: Double
    var end: Double
    var text: String
    /// Its translation, if it has one (made by the translator from `trm`, or typed by hand; "" waits to be typed).
    var tr: String?
    var speaker: Int?
    /// nil: a subtitle with no words of its own (made by hand or imported).
    var wi: [Int]?
    /// The text the translation was made from (the masked text as the video showed it).
    var trm: String?

    init(id: Int, start: Double, end: Double, text: String, wi: [Int]? = nil) {
        self.id = id
        self.start = start
        self.end = end
        self.text = text
        self.wi = wi
    }

    var words: [Int] { wi ?? [] }
}

enum SubsShow: String, Codable {
    case src, tr, both
}

/// How burned-in subtitles look (web `SubStyle`).
struct SubsStyle: Codable, Equatable {
    var font = "heebo"
    /// An imported font's file name (SubsFontStore), used instead of `font` while the file is there.
    var customFont: String?
    var size = 1.0
    var color = "#ffffff"
    var accent = "#ffe135"
    var outline = 0.16
    var outlineColor = "#000000"
    var shadow = true
    var glow = false
    var box = false
    /// #rrggbb or #rrggbbaa
    var boxColor = "#000000b8"
    var effect = "none"
    /// The text's vertical centre: 0 the top of the frame, 1 the bottom.
    var position = 0.86
    /// A variable font's weight (0: its default).
    var weight = 0
    var round: Int?
    /// Bleeped words shown as **** in the subtitles too (false: as they are said).
    var maskBleeped = true
    var show = SubsShow.src
    /// Text colours of speakers 2, 3, ... (#rrggbb); speaker 1 has `color`. nil: the standard ones (SubsSpeakColor.palette).
    var speakerColors: [String]?

    init() {}

    enum CodingKeys: String, CodingKey {
        case font, customFont, size, color, accent, outline, outlineColor, shadow, glow, box, boxColor, effect, position, weight, round, maskBleeped, show, speakerColors
    }

    init(from decoder: Decoder) throws {
        SubsBridge.install()
        let c = try decoder.container(keyedBy: CodingKeys.self)
        font = try c.decodeIfPresent(String.self, forKey: .font) ?? font
        customFont = try c.decodeIfPresent(String.self, forKey: .customFont)
        size = try c.decodeIfPresent(Double.self, forKey: .size) ?? size
        color = try c.decodeIfPresent(String.self, forKey: .color) ?? color
        accent = try c.decodeIfPresent(String.self, forKey: .accent) ?? accent
        outline = try c.decodeIfPresent(Double.self, forKey: .outline) ?? outline
        outlineColor = try c.decodeIfPresent(String.self, forKey: .outlineColor) ?? outlineColor
        shadow = try c.decodeIfPresent(Bool.self, forKey: .shadow) ?? shadow
        glow = try c.decodeIfPresent(Bool.self, forKey: .glow) ?? glow
        box = try c.decodeIfPresent(Bool.self, forKey: .box) ?? box
        boxColor = try c.decodeIfPresent(String.self, forKey: .boxColor) ?? boxColor
        effect = try c.decodeIfPresent(String.self, forKey: .effect) ?? effect
        position = min(0.95, max(0.05, try c.decodeIfPresent(Double.self, forKey: .position) ?? position))
        weight = try c.decodeIfPresent(Int.self, forKey: .weight) ?? weight
        round = try c.decodeIfPresent(Int.self, forKey: .round)
        maskBleeped = try c.decodeIfPresent(Bool.self, forKey: .maskBleeped) ?? maskBleeped
        show = try c.decodeIfPresent(SubsShow.self, forKey: .show) ?? show
        speakerColors = try c.decodeIfPresent([String].self, forKey: .speakerColors)
    }
}

struct SubsEdit: Codable, Equatable {
    /// The recording's words, in time order (web `words`).
    var words: [SubsWord] = []
    var cues: [SubsCue] = []
    /// Indices into `words` of the bleeped words. Which words are bleeped, and so masked in the text, goes by these.
    var bleeped: [Int] = []
    var style = SubsStyle()
    /// true: a tone in place of a bleeped word; false: silence ("sound in place of the word").
    var bleepTone = true
    /// The language the speech was recognized in ("he", "ar", "en", "fa"), "" when unknown.
    var language = ""
    /// The next subtitle id.
    var nextCueID = 1
    /// How the lines were cut (Android `SplitRule`): by words, by characters, or (0, 0) whole sentences.
    var splitWords = 0
    var splitChars = 0
    /// Changes with every edit made by `Subs` (so a cache can tell two edits apart without comparing every word).
    /// Not a version number: it is random, so an undo step and a later edit can never share one.
    var stamp: UInt64 = UInt64.random(in: 1...UInt64.max)

    init() { SubsBridge.install() }

    /// Whether the subtitles hold anything: words, subtitles or bleeps.
    var isEmpty: Bool { words.isEmpty && cues.isEmpty && bleeped.isEmpty }
    var bleepedSet: Set<Int> { Set(bleeped) }

    mutating func touch() {
        stamp = UInt64.random(in: 1...UInt64.max)
    }

    mutating func newCueID() -> Int {
        let id = nextCueID
        nextCueID += 1
        return id
    }

    /// New subtitles get ids after the existing ones (a project opened again).
    mutating func reserveIDs() {
        for c in cues { nextCueID = max(nextCueID, c.id + 1) }
    }

    enum CodingKeys: String, CodingKey {
        case words, cues, bleeped, style, bleepTone, language, nextCueID, splitWords, splitChars, stamp
    }

    init(from decoder: Decoder) throws {
        SubsBridge.install()
        let c = try decoder.container(keyedBy: CodingKeys.self)
        words = try c.decodeIfPresent([SubsWord].self, forKey: .words) ?? []
        cues = try c.decodeIfPresent([SubsCue].self, forKey: .cues) ?? []
        bleeped = try c.decodeIfPresent([Int].self, forKey: .bleeped) ?? []
        style = try c.decodeIfPresent(SubsStyle.self, forKey: .style) ?? SubsStyle()
        bleepTone = try c.decodeIfPresent(Bool.self, forKey: .bleepTone) ?? true
        language = try c.decodeIfPresent(String.self, forKey: .language) ?? ""
        nextCueID = try c.decodeIfPresent(Int.self, forKey: .nextCueID) ?? 1
        splitWords = try c.decodeIfPresent(Int.self, forKey: .splitWords) ?? 0
        splitChars = try c.decodeIfPresent(Int.self, forKey: .splitChars) ?? 0
        stamp = try c.decodeIfPresent(UInt64.self, forKey: .stamp) ?? UInt64.random(in: 1...UInt64.max)
        // A bleep that points at no word (a damaged file) is dropped; a subtitle's word list never points past the words.
        bleeped = bleeped.filter { $0 >= 0 && $0 < words.count }
        for i in cues.indices {
            if let wi = cues[i].wi { cues[i].wi = wi.filter { $0 >= 0 && $0 < words.count } }
        }
        reserveIDs()
    }
}
