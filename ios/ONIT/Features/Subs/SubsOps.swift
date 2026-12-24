// The edits of the subtitles as pure functions on a SubsEdit (the session wraps each in ONE undo step). They keep the
// words' owners (`wi`) and never turn a bleep off by themselves. Ported from web/src/ui/EditorTabs.tsx (the list's
// actions) and subtitles.ts.
import Foundation

enum SubsOps {
    /// The word is bleeped, or only covered by a neighbour's bleep.
    enum BleepState { case off, on, covered }

    static func state(_ s: SubsEdit, _ k: Int) -> BleepState {
        if s.bleepedSet.contains(k) { return .on }
        if Subs.withCovered(s.words, s.bleepedSet).contains(k) { return .covered }
        return .off
    }

    /// Turns the bleep of word `k` on or off. A word that is bleeped only because a neighbour's bleep covers it is not
    /// added (its own bleep would change nothing). Returns whether anything changed.
    @discardableResult
    static func toggleBleep(_ s: inout SubsEdit, _ k: Int) -> Bool {
        guard k >= 0 && k < s.words.count else { return false }
        switch state(s, k) {
        case .on: s.bleeped.removeAll { $0 == k }
        case .covered: return false
        case .off: s.bleeped.append(k); s.bleeped.sort()
        }
        s.touch()
        return true
    }

    static func setText(_ s: inout SubsEdit, cue id: Int, text: String) {
        guard let i = s.cues.firstIndex(where: { $0.id == id }), s.cues[i].text != text else { return }
        s.cues[i].text = text
        s.touch()
    }

    static func deleteCue(_ s: inout SubsEdit, cue id: Int) {
        s.cues.removeAll { $0.id == id }
        s.touch()
    }

    static func sorted(_ s: SubsEdit) -> [SubsCue] { s.cues.sorted { $0.start < $1.start } }

    /// Splits at character `at` of the text. False when it cannot be split (too short, one word, or a bleeped word
    /// would stop being hidden).
    @discardableResult
    static func split(_ s: inout SubsEdit, cue id: Int, at: Int, cutRanges: [TimeSpan]) -> Bool {
        guard let i = s.cues.firstIndex(where: { $0.id == id }) else { return false }
        let orph = SubsAlign.orphansOf(s.cues, s.bleepedSet)
        let nid = s.nextCueID
        guard let (a, b) = SubsAlign.splitCue(s.cues[i], at: at, words: s.words, bleeped: s.bleepedSet, orphans: orph, newID: nid,
                                                cutCovers: SubsCutMap.coversFunction(cutRanges)) else { return false }
        _ = s.newCueID()
        s.cues.replaceSubrange(i...i, with: [a, b])
        s.touch()
        return true
    }

    /// Splits at the playhead `time` (before the first word that starts after it); a playhead outside the line splits it in the middle.
    @discardableResult
    static func splitAtTime(_ s: inout SubsEdit, cue id: Int, time: Double, cutRanges: [TimeSpan]) -> Bool {
        guard let i = s.cues.firstIndex(where: { $0.id == id }) else { return false }
        let c = s.cues[i]
        let t = (time > c.start && time < c.end) ? time : (c.start + c.end) / 2
        let orph = SubsAlign.orphansOf(s.cues, s.bleepedSet)
        guard let (a, b) = SubsAlign.splitCueAtTime(c, time: t, words: s.words, bleeped: s.bleepedSet, orphans: orph, newID: s.nextCueID,
                                                       cutCovers: SubsCutMap.coversFunction(cutRanges)) else { return false }
        _ = s.newCueID()
        s.cues.replaceSubrange(i...i, with: [a, b])
        s.touch()
        return true
    }

    @discardableResult
    static func mergeNext(_ s: inout SubsEdit, cue id: Int) -> Bool {
        let list = sorted(s)
        guard let k = list.firstIndex(where: { $0.id == id }), k + 1 < list.count else { return false }
        let a = list[k], b = list[k + 1]
        let merged = SubsAlign.mergeCues(a, b)
        s.cues = s.cues.filter { $0.id != b.id }.map { $0.id == a.id ? merged : $0 }
        s.touch()
        return true
    }

    /// The line joined to the one before it (Android `mergeWithPrevious`: the previous one merged with its next).
    @discardableResult
    static func mergePrevious(_ s: inout SubsEdit, cue id: Int) -> Bool {
        let list = sorted(s)
        guard let k = list.firstIndex(where: { $0.id == id }), k > 0 else { return false }
        return mergeNext(&s, cue: list[k - 1].id)
    }

    /// The dialog's "Save": the text and the translation as one change. A translation that was not touched is left as it
    /// is, with what it was made from (else a translation hidden over a bleeped word would count as typed by hand).
    /// nil: the field was not touched in the dialog, and what the line has now stays.
    static func setTexts(_ s: inout SubsEdit, cue id: Int, text: String?, translation: String?) -> Bool {
        guard let c = s.cues.first(where: { $0.id == id }) else { return false }
        var changed = false
        if let text = text, c.text != text {
            setText(&s, cue: id, text: text)
            changed = true
        }
        if let translation = translation, translation != (c.tr ?? "").trimmingCharacters(in: .whitespacesAndNewlines) {
            setTranslation(&s, cue: id, text: translation)
            changed = true
        }
        return changed
    }

    /// A new, empty line at `time` taking the free words there. Nil when there is no room (as the web's).
    @discardableResult
    static func add(_ s: inout SubsEdit, at time: Double) -> Int? {
        if s.cues.contains(where: { time >= $0.start && time < $0.end }) { return nil }
        let next = sorted(s).first { $0.start > time }
        let end = min(time + 2, next?.start ?? (time + 2))
        if end - time < 0.3 { return nil }
        let wi = SubsAlign.unownedIn(s.cues, s.words, start: time, end: end)
        let text = wi.map { s.words[$0].text }.joined(separator: " ")
        let id = s.newCueID()
        s.cues.append(SubsCue(id: id, start: time, end: end, text: text, wi: wi))
        s.cues.sort { $0.start < $1.start }
        s.touch()
        return id
    }

    /// The edge of a line moved to `t` (clamped by the neighbours and the video).
    static func retime(_ s: inout SubsEdit, cue id: Int, start: Bool, to t: Double, duration: Double) {
        guard let i = s.cues.firstIndex(where: { $0.id == id }) else { return }
        let (lo, hi) = SubsAlign.cueRoom(s.cues, s.cues[i], duration: duration)
        s.cues[i] = SubsAlign.retimeCue(s.cues[i], start: start, at: t, lo: lo, hi: hi)
        s.touch()
    }

    /// Find and replace (plain text, every match). Returns how many were replaced.
    static func replaceAll(_ s: inout SubsEdit, find: String, with repl: String) -> Int {
        guard !find.isEmpty else { return 0 }
        var n = 0
        for i in s.cues.indices {
            let t = s.cues[i].text
            let c = t.components(separatedBy: find).count - 1
            if c > 0 {
                n += c
                s.cues[i].text = t.replacingOccurrences(of: find, with: repl)
            }
        }
        if n > 0 { s.touch() }
        return n
    }

    /// The SRT replaces the subtitles, their words and the bleeps (the words belong to the old subtitles).
    static func replace(_ s: inout SubsEdit, with cues: [SubsCue]) {
        s.words = []
        s.bleeped = []
        s.cues = cues
        s.reserveIDs()
        s.touch()
    }

    /// The same words, cut into lines by a new rule (words 0 = no limit; chars 0 = no limit); bleeps stay.
    static func regroup(_ s: inout SubsEdit, maxWords: Int, maxChars: Int, duration: Double) {
        s.cues = Subs.wordsToCues(s.words, maxWords: maxWords, maxChars: maxChars, duration: duration, firstID: s.nextCueID)
        s.reserveIDs()
        s.splitWords = maxWords
        s.splitChars = maxChars
        s.touch()
    }

    static func clearBleeps(_ s: inout SubsEdit) {
        s.bleeped = []
        s.touch()
    }

    /// Removes the bleeps no line holds ("remove these bleeps"), or one of them.
    static func dropOrphans(_ s: inout SubsEdit, only k: Int? = nil) {
        let orph = SubsAlign.orphansOf(s.cues, s.bleepedSet)
        let drop = Set(k.map { [$0] } ?? orph)
        s.bleeped.removeAll { drop.contains($0) }
        s.touch()
    }

    /// PRIVACY: an old bleeped span counts as covered only when the union of the new bleeped words' spans, each widened by the
    /// bleep pad the audio applies (`SubsBleepConst.padS`, see `Subs.paddedBleepSpans`), leaves no piece of it longer than
    /// `eps` (a piece that long would be heard). Stricter than the web. Internal for the tests.
    static func coveredByPadded(_ o: SubsSpan, _ newBleeped: [SubsSpan], eps: Double = 0.01) -> Bool {
        let pad = SubsBleepConst.padS
        let iv = newBleeped.map { SubsSpan(start: $0.start - pad, end: $0.end + pad) }.sorted { $0.start < $1.start }
        if o.end - o.start <= 0.001 {
            return iv.contains { $0.start <= o.end && $0.end >= o.start }
        }
        var cursor = o.start
        for x in iv {
            if x.end <= cursor { continue }
            if x.start - cursor > eps { return false }
            cursor = max(cursor, x.end)
            if o.end - cursor <= eps { return true }
        }
        return o.end - cursor <= eps
    }

    // MARK: new words from a run

    /// The bleeps of the old words carried to a new recognition by time (the web's `hits`), STRICTER than the web: an old
    /// bleeped word the new words do not cover is kept as a word of its own (never left unbleeped). Returns the words (in
    /// time order) and the bleeped indices.
    static func carryBleeps(oldWords: [SubsWord], oldBleeped: Set<Int>, newWords: [SubsWord]) -> (words: [SubsWord], bleeped: [Int]) {
        let mended = Subs.repairWordTimes(oldWords)
        var old: [SubsSpan] = []
        var oldWord: [SubsWord] = []
        for k in oldBleeped.sorted() where k < oldWords.count && k < mended.count {
            old.append(Subs.bleepSpan(mended[k]))
            oldWord.append(oldWords[k])
        }
        let eps = 0.05
        func shared(_ a: SubsSpan, _ b: SubsSpan) -> Double { max(0, min(a.end, b.end) - max(a.start, b.start)) }
        func hits(_ o: SubsSpan, _ w: SubsSpan) -> Bool {
            let lo = min(o.end - o.start, w.end - w.start)
            if lo <= 0.001 { return w.start <= o.end + eps && w.end >= o.start - eps }
            return shared(o, w) >= lo / 2
        }
        var kept: [Int] = []
        let spans = newWords.map { Subs.bleepSpan($0) }
        for (i, w) in newWords.enumerated() where !Subs.isNoise(w.text) {
            if old.contains(where: { hits($0, spans[i]) }) { kept.append(i) }
        }
        var extra: [SubsWord] = []
        let keptSpans = kept.map { spans[$0] }
        for (n, o) in old.enumerated() {
            if !coveredByPadded(o, keptSpans) { extra.append(oldWord[n]) }
        }
        if extra.isEmpty { return (newWords, kept) }
        // Merge by time; the bleeped set is rebuilt over the merged indices.
        var all: [(w: SubsWord, bleeped: Bool)] = []
        let keptSet = Set(kept)
        for (i, w) in newWords.enumerated() { all.append((w, keptSet.contains(i))) }
        for w in extra { all.append((w, true)) }
        let order = all.enumerated().sorted { a, b in
            a.element.w.start != b.element.w.start ? a.element.w.start < b.element.w.start : a.offset < b.offset
        }
        var words: [SubsWord] = []
        var bleeped: [Int] = []
        for (j, x) in order.enumerated() {
            words.append(x.element.w)
            if x.element.bleeped { bleeped.append(j) }
        }
        return (words, bleeped)
    }
}
