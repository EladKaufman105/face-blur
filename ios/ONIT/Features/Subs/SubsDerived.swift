// What is worked out from the subtitles (the masked text of each line, which lines warn, the bleeped words no line
// holds) and what the video and the SRT show of them. ONE function decides each (SubsDerived / SubsExported): the
// editor's list, the burned-in picture, the SRT and the export blockers all read it, so they cannot disagree.
// The cache is keyed by a fingerprint of everything the answer depends on (not by a version that an edit could forget
// to bump): a stale answer would show a bleeped word.
import Foundation

final class SubsDerived {
    /// Bleeped words that no subtitle holds.
    let orphans: [Int]
    /// The text each line shows when bleeped words are hidden (by line id).
    let masked: [Int: String]
    /// The lines in which a bleeped word may still show (the text was edited, the mask cannot tell).
    let warned: Set<Int>
    /// Bleeped words and the words mostly under a bleep.
    let covered: Set<Int>

    init(_ s: SubsEdit) {
        let raw = s.bleepedSet
        let orph = SubsAlign.orphansOf(s.cues, raw)
        let ctx = SubsAlign.context(words: s.words, bleeped: raw, orphans: orph)
        var m: [Int: String] = [:]
        var w = Set<Int>()
        for c in s.cues {
            m[c.id] = raw.isEmpty ? c.text : SubsAlign.maskCue(c, ctx)
            if !raw.isEmpty && SubsAlign.maskWarning(c, words: s.words, bleeped: raw, orphans: orph) { w.insert(c.id) }
        }
        orphans = orph
        masked = m
        warned = w
        covered = ctx.bleeped
    }

    static func fingerprint(_ s: SubsEdit) -> Int {
        var h = Hasher()
        h.combine(s.words.count)
        for w in s.words {
            h.combine(w.text)
            h.combine(w.start)
            h.combine(w.end)
            h.combine(w.ds)
            h.combine(w.de)
        }
        h.combine(s.bleeped)
        for c in s.cues {
            h.combine(c.id)
            h.combine(c.text)
            h.combine(c.wi)
        }
        return h.finalize()
    }

    private static let lock = NSLock()
    private static var cache: [(Int, SubsDerived)] = []

    static func of(_ s: SubsEdit) -> SubsDerived {
        let key = fingerprint(s)
        lock.lock()
        if let hit = cache.first(where: { $0.0 == key }) {
            lock.unlock()
            return hit.1
        }
        lock.unlock()
        let d = SubsDerived(s)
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
        let d = SubsDerived.of(s)
        let cuts = SubsCutMap(cutRanges.map { ($0.start, $0.end) })
        let dropped = SubsCuts.dropCutWords(s.cues, cuts: cuts, words: s.words) { shownText(s, $0, d) }
        let mode = show ?? s.style.show
        return dropped.map { c in
            var o = c
            let tr = SubsTranslate.visibleTranslation(c, maskOn: hides(s))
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

    /// The same, cached by what it depends on (the burn-in asks for it on every frame).
    private static let lock = NSLock()
    private static var memo: (key: Int, cues: [SubsCue])?

    static func cached(_ s: SubsEdit, cutRanges: [TimeSpan]) -> [SubsCue] {
        var h = Hasher()
        h.combine(SubsDerived.fingerprint(s))
        h.combine(s.style.maskBleeped)
        h.combine(s.style.show.rawValue)
        for c in s.cues { h.combine(c.start); h.combine(c.end); h.combine(c.tr); h.combine(c.trm); h.combine(c.speaker) }
        for r in cutRanges { h.combine(r.start); h.combine(r.end) }
        let key = h.finalize()
        lock.lock()
        if let m = memo, m.key == key { lock.unlock(); return m.cues }
        lock.unlock()
        let out = cues(s, cutRanges: cutRanges)
        lock.lock()
        memo = (key, out)
        lock.unlock()
        return out
    }
}
