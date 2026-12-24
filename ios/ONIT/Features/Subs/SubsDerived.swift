// What is worked out from the subtitles (the masked text of each line, which lines warn, the bleeped words no line
// holds) and what the video and the SRT show of them. ONE function decides each (SubsDerived / SubsExported): the
// editor's list, the burned-in picture, the SRT and the export blockers all read it, so they cannot disagree.
// The cache is keyed by a fingerprint of everything the answer depends on (not by a version that an edit could forget
// to bump): a stale answer would show a bleeped word.
import Foundation

/// EVERYTHING `SubsDerived` reads: the words, the lines (all of their fields: their times decide which bleeped words a
/// line is judged against), the bleeps and the cuts (a word cut out of the video is not "heard"). It is `Equatable`
/// and compared whole, so the cache can neither collide nor miss a field that is added later.
struct SubsDerivedInputs: Equatable {
    var words: [SubsWord]
    var cues: [SubsCue]
    var bleeped: [Int]
    var cuts: [TimeSpan]

    init(_ s: SubsEdit, cutRanges: [TimeSpan]) {
        words = s.words
        cues = s.cues
        bleeped = s.bleeped
        cuts = cutRanges
    }
}

extension SubsCutMap {
    /// The web's `setWordCuts` rule for the masking (`saidNow` skips the words mostly cut out of the video); nil when
    /// nothing is cut.
    static func coversFunction(_ cutRanges: [TimeSpan]) -> ((Double, Double) -> Bool)? {
        let map = SubsCutMap(cutRanges.map { ($0.start, $0.end) })
        if map.empty { return nil }
        return { map.covers($0, $1) }
    }
}

final class SubsDerived {
    /// Bleeped words that no subtitle holds.
    let orphans: [Int]
    /// The text each line shows when bleeped words are hidden (by line id).
    let masked: [Int: String]
    /// The lines in which a bleeped word may still show (the text was edited, the mask cannot tell).
    let warned: Set<Int>
    /// Bleeped words and the words mostly under a bleep.
    let covered: Set<Int>

    /// `cutRanges`: the cuts of the edit (`edit.cutRanges`). Words mostly cut out of the video are not "heard" (the
    /// web's rule), so a line cannot be vouched for by a word that is not in the video.
    init(_ s: SubsEdit, cutRanges: [TimeSpan]) {
        let raw = s.bleepedSet
        let orph = SubsAlign.orphansOf(s.cues, raw)
        let ctx = SubsAlign.context(words: s.words, bleeped: raw, orphans: orph, cutCovers: SubsCutMap.coversFunction(cutRanges))
        var m: [Int: String] = [:]
        var w = Set<Int>()
        for c in s.cues {
            if raw.isEmpty {
                m[c.id] = c.text
                continue
            }
            // ONE analysis per line gives both the mask and the warning.
            let a = SubsAlign.analyse(c, ctx)
            m[c.id] = a.masked.isEmpty ? c.text : SubsAlign.replaceTokens(c.text, masked: a.masked)
            if a.warn { w.insert(c.id) }
        }
        orphans = orph
        masked = m
        warned = w
        covered = ctx.bleeped
    }

    private static let lock = NSLock()
    private static var cache: [(SubsDerivedInputs, SubsDerived)] = []

    static func of(_ s: SubsEdit, cutRanges: [TimeSpan]) -> SubsDerived {
        let key = SubsDerivedInputs(s, cutRanges: cutRanges)
        lock.lock()
        if let hit = cache.first(where: { $0.0 == key }) {
            lock.unlock()
            return hit.1
        }
        lock.unlock()
        let d = SubsDerived(s, cutRanges: cutRanges)
        lock.lock()
        cache.append((key, d))
        if cache.count > 6 { cache.removeFirst() }
        lock.unlock()
        return d
    }
}

enum SubsExported {
    /// Whether bleeped words are hidden in the subtitles.
    static func hides(_ s: SubsEdit) -> Bool { s.style.maskBleeped }

    /// The text a line shows (masked when the setting is on). The raw text when no word is bleeped.
    static func shownText(_ s: SubsEdit, _ c: SubsCue, _ d: SubsDerived) -> String {
        hides(s) ? (d.masked[c.id] ?? c.text) : c.text
    }

    /// The subtitles as the video and the SRT show them: masked, with the words cut out of the video taken out, the translation
    /// chosen by `show` (default: the style's). A line with nothing left is gone. A translation shows only where it can't give a
    /// masked word away (web `trVisible`: it was made from exactly the text the line shows now); else the line shows its text alone.
    static func cues(_ s: SubsEdit, cutRanges: [TimeSpan], show: SubsShow? = nil) -> [SubsCue] {
        let d = SubsDerived.of(s, cutRanges: cutRanges)
        let cuts = SubsCutMap(cutRanges.map { ($0.start, $0.end) })
        let dropped = SubsCuts.dropCutWords(s.cues, cuts: cuts, words: s.words) { shownText(s, $0, d) }
        let mode = show ?? s.style.show
        return dropped.map { c in
            var o = c
            let tr = SubsTranslate.visibleTranslation(c, maskOn: hides(s), bleeps: !s.bleeped.isEmpty)
            switch mode {
            case .src: o.tr = nil
            case .tr:
                if let t = tr { o.text = t }
                o.tr = nil
            case .both: o.tr = tr
            }
            return o
        }
    }

    /// The same, cached by what it depends on (the burn-in asks for it on every frame). The key is EVERYTHING `cues` reads
    /// (`SubsDerivedInputs`: words, lines with their times, bleeps, cuts; and the two style switches), compared whole.
    private struct Memo {
        var inputs: SubsDerivedInputs
        var maskOn: Bool
        var show: SubsShow
        var cues: [SubsCue]
    }

    private static let lock = NSLock()
    private static var memo: Memo?

    static func cached(_ s: SubsEdit, cutRanges: [TimeSpan]) -> [SubsCue] {
        let inputs = SubsDerivedInputs(s, cutRanges: cutRanges)
        lock.lock()
        if let m = memo, m.inputs == inputs, m.maskOn == s.style.maskBleeped, m.show == s.style.show {
            let hit = m.cues
            lock.unlock()
            return hit
        }
        lock.unlock()
        let out = cues(s, cutRanges: cutRanges)
        lock.lock()
        memo = Memo(inputs: inputs, maskOn: s.style.maskBleeped, show: s.style.show, cues: out)
        lock.unlock()
        return out
    }
}
