// Words, times and subtitles made from them: web/src/lib/subtitles.ts (isNoise, wordsToCues, holdEnd, repairWordTimes,
// bleepSpan, bleepRanges, withCovered, dtwSpanMs, wordSpan) and the shared constants of shared/audio/bleep.json.
//
// PRIVACY: a bleep is made from the words' own times (never from a cue's start or end), mended when the recognizer gave
// a word no length, and always covers the recognizer's own time too ("when in doubt the beep covers more").
import Foundation

/// The constants of shared/audio/bleep.json (SubsWordsTests checks them against the file).
enum SubsBleepConst {
    static let padS = 0.04
    static let wordShortFloorMs = 60
    static let wordShortMsPerLetter = 30
    static let wordNeedMsPerLetter = 40
    static let wordLongMsPerLetter = 250
    static let wordJoinGapMs = 300
    static let dtwLeadMs = 250
    static let dtwTailMs = 110
    static let dtwNextGapMs = 100
    static let dtwMinOverlapPercent = 30
    static let dtwMinTailMs = 30
    static let minLevel = 0.02
    static let maxLevel = 0.32
    static let fallbackLevel = 0.16
}

struct SubsSpan: Equatable {
    var start: Double
    var end: Double
}

enum Subs {
    // MARK: noise

    static func isNoise(_ t: String) -> Bool {
        let s = SubsM.jsTrim(t)
        if s.isEmpty { return true }
        if s.hasPrefix("[") && s.hasSuffix("]") { return true }
        if s.hasPrefix("(") && s.hasSuffix(")") { return true }
        return !s.unicodeScalars.contains { $0.subsIsLetter || $0.subsIsNumber }
    }

    // MARK: spans

    /// A spoken word's stretch as the recognizer gave it, for cutting (a word without a length gets 80 ms).
    static func wordSpan(_ w: SubsWord) -> (Double, Double) {
        let a = w.rs ?? w.start
        return (a, max(w.re ?? w.end, a + 0.08))
    }

    /// A spoken word's mended stretch (what the subtitles show and the masking goes by).
    static func mendedSpan(_ w: SubsWord) -> (Double, Double) {
        (w.start, max(w.end, w.start + 0.08))
    }

    // MARK: hold

    static let holdJoinGap = 1.0
    static let holdTail = 0.5
    static let holdMinShow = 0.8

    /// When a cue that starts at `start` and whose last word ends at `lastEnd` leaves the screen; `nextStart`: when the next cue starts.
    static func holdEnd(start: Double, lastEnd: Double, nextStart: Double?) -> Double {
        let held: Double
        if let n = nextStart, n - lastEnd < holdJoinGap { held = n } else { held = lastEnd + holdTail }
        let e = max(held, start + holdMinShow)
        guard let n = nextStart else { return max(e, start + 0.2) }
        return max(min(e, n), start)
    }

    // MARK: words -> cues

    private static let pause = 0.7
    private static let maxChars = 64
    private static let sentenceEnds: Set<Unicode.Scalar> = Set(".?!…؟۔".unicodeScalars)

    /// Words -> cues, as the Android app makes them: a new one after . ? ! or a pause, or when it would grow past 64
    /// characters (`maxWords`: also after that many words, evenly; `maxChars`: cut before the word that would pass it).
    /// At least 0.8 s on screen, no overlaps. `firstID` is the id of the first cue.
    static func wordsToCues(_ words: [SubsWord], maxWords: Int = 0, maxChars splitChars: Int = 0, duration: Double = 0, firstID: Int = 1) -> [SubsCue] {
        typealias Item = (w: SubsWord, i: Int)
        let sorted: [Item] = words.enumerated().map { (w: $0.element, i: $0.offset) }
            .filter { !isNoise($0.w.text) }
            .sorted { $0.w.start != $1.w.start ? $0.w.start < $1.w.start : $0.i < $1.i }
        var groups: [[Item]] = []
        var cur: [Item] = []
        var chars = 0
        for (i, x) in sorted.enumerated() {
            cur.append(x)
            let t = SubsM.jsTrim(x.w.text)
            chars += t.utf16.count + 1
            let next: SubsWord? = i + 1 < sorted.count ? sorted[i + 1].w : nil
            let end = t.unicodeScalars.last.map { sentenceEnds.contains($0) } ?? false
            let pauseHere = next != nil && next!.start - x.w.end > pause
            let full = next != nil && chars + SubsM.jsTrim(next!.text).utf16.count > maxChars
            if next == nil || end || pauseHere || full {
                groups.append(cur)
                cur = []
                chars = 0
            }
        }
        if maxWords > 0 {
            var split: [[Item]] = []
            for g in groups {
                let parts = Int((Double(g.count) / Double(maxWords)).rounded(.up))
                let size = Int((Double(g.count) / Double(parts)).rounded(.up))
                var i = 0
                while i < g.count { split.append(Array(g[i..<min(g.count, i + size)])); i += size }
            }
            groups = split
        } else if splitChars > 0 {
            var split: [[Item]] = []
            for g in groups {
                var part: [Item] = []
                var len = 0
                for x in g {
                    let n = SubsM.jsTrim(x.w.text).utf16.count
                    let add = len == 0 ? n : len + 1 + n
                    if len > 0 && add > splitChars { split.append(part); part = [x]; len = n } else { part.append(x); len = add }
                }
                if !part.isEmpty { split.append(part) }
            }
            groups = split
        }
        var out: [SubsCue] = []
        for (i, g) in groups.enumerated() {
            let a = g[0].w.start
            let nextStart: Double? = i + 1 < groups.count ? groups[i + 1][0].w.start : nil
            let lastEnd = g.map { $0.w.end }.max() ?? a
            let hold = holdEnd(start: a, lastEnd: lastEnd, nextStart: nextStart)
            let end = (nextStart == nil && duration > 0) ? min(hold, max(duration, a + 0.2)) : hold
            let text = g.map { SubsM.jsTrim($0.w.text) }.joined(separator: " ")
            out.append(SubsCue(id: firstID + i, start: a, end: end, text: text, wi: g.map { $0.i }))
        }
        return out
    }

    static func cueAt(_ cues: [SubsCue], _ t: Double) -> SubsCue? {
        cues.first { t >= $0.start && t < $0.end }
    }

    // MARK: mending collapsed word times

    private static func letterCount(_ text: String) -> Int {
        max(1, text.unicodeScalars.filter { $0.subsIsLetter || $0.properties.generalCategory == .decimalNumber }.count)
    }

    private static func repairPass(_ s: inout [Int], _ e: inout [Int], _ l: [Int], back: Bool) -> Bool {
        let n = s.count
        func short(_ i: Int) -> Bool {
            e[i] - s[i] < max(SubsBleepConst.wordShortFloorMs, SubsBleepConst.wordShortMsPerLetter * l[i])
        }
        var changed = false
        var i = 0
        while i < n {
            if !short(i) { i += 1; continue }
            var j = i
            while j + 1 < n && short(j + 1) { j += 1 }
            let p = (back && i > 0 && e[i - 1] - s[i - 1] > SubsBleepConst.wordLongMsPerLetter * l[i - 1]
                     && s[i] - e[i - 1] <= SubsBleepConst.wordJoinGapMs) ? i - 1 : i
            let a = s[p]
            var b = e[i]
            var lt = 0
            for m in p...j { b = max(b, e[m]); lt += l[m] }
            var k = j
            if b - a < SubsBleepConst.wordNeedMsPerLetter * lt && k + 1 < n && s[k + 1] - b <= SubsBleepConst.wordJoinGapMs {
                k += 1
                b = max(b, e[k])
                lt += l[k]
            }
            if b - a < SubsBleepConst.wordNeedMsPerLetter * lt {
                let cap = k + 1 < n ? s[k + 1] : Int.max
                b = max(b, min(a + SubsBleepConst.wordNeedMsPerLetter * lt, cap))
            }
            var c = 0
            var from = a
            for m in p...k {
                c += l[m]
                // JS Math.floor of a non-negative quotient.
                let to = a + ((b - a) * c) / lt
                if s[m] != from || e[m] != to { changed = true }
                s[m] = from
                e[m] = to
                from = to
            }
            i = k + 1
        }
        return changed
    }

    /// Word times with the collapsed ones mended (see the web's repairWordTimes; vectors: shared/vectors/words/repair.json).
    static func repairWordTimes(_ words: [SubsWord], back: Bool = true) -> [SubsWord] {
        let l = words.map { letterCount($0.text) }
        func run(_ allowBack: Bool) -> (s: [Int], e: [Int]) {
            var s = words.map { Int(($0.start * 1000).rounded()) }
            var e = words.map { Int(($0.end * 1000).rounded()) }
            var pass = 0
            while pass < 32 && repairPass(&s, &e, l, back: allowBack) { pass += 1 }
            return (s, e)
        }
        let m = run(back)
        let f = back ? run(false) : m
        return words.enumerated().map { (i, w) in
            let s0 = Int((w.start * 1000).rounded()), e0 = Int((w.end * 1000).rounded())
            if m.s[i] == s0 && m.e[i] == e0 && f.s[i] == s0 && f.e[i] == e0 { return w }
            var o = w
            o.start = Double(m.s[i]) / 1000
            o.end = Double(m.e[i]) / 1000
            o.rs = w.rs ?? w.start
            o.re = w.re ?? w.end
            o.fs = min(w.fs ?? Double(f.s[i]) / 1000, Double(f.s[i]) / 1000)
            o.fe = max(w.fe ?? Double(f.e[i]) / 1000, Double(f.e[i]) / 1000)
            return o
        }
    }

    // MARK: bleep spans

    /// A word's stretch for a bleep: its (mended) time, the time the recognizer gave it and the time it gets from the word
    /// after it alone, whichever reaches further each way; the DTW stretch when the engine gave one (it already holds the
    /// recognizer's own span when the two disagreed, `SubsDtw.checked`).
    static func bleepSpan(_ w: SubsWord) -> SubsSpan {
        if let a = w.ds, let b = w.de, b > a {
            return SubsSpan(start: min(a, w.start, w.rs ?? w.start), end: max(b, w.end, w.re ?? w.end))
        }
        let start = min(w.start, w.rs ?? w.start, w.fs ?? w.start)
        return SubsSpan(start: start, end: max(w.end, w.re ?? w.end, w.fe ?? w.end, start + 0.08))
    }

    /// The time stretches of the bleeped words (collapsed word times mended first).
    static func bleepRanges(_ words: [SubsWord], _ bleeped: Set<Int>) -> [SubsSpan] {
        if bleeped.isEmpty { return [] }
        let w = repairWordTimes(words)
        return bleeped.sorted().filter { $0 >= 0 && $0 < w.count }.map { bleepSpan(w[$0]) }
    }

    /// The bleeped words and every word whose own (mended) time is mostly under a bleep: a bleep covers a word's
    /// recognized time too, which can reach into the word next to it, and a word that is heard as a beep is masked.
    static func withCovered(_ words: [SubsWord], _ bleeped: Set<Int>) -> Set<Int> {
        if bleeped.isEmpty { return bleeped }
        let w = repairWordTimes(words)
        var rs: [SubsSpan] = []
        for r in bleepRanges(words, bleeped) {
            if var last = rs.last, r.start <= last.end {
                last.end = max(last.end, r.end)
                rs[rs.count - 1] = last
            } else {
                rs.append(r)
            }
        }
        var out = bleeped
        for (k, x) in w.enumerated() {
            if out.contains(k) { continue }
            let (a, b) = mendedSpan(x)
            var c = 0.0
            for r in rs { c += max(0, min(b, r.end) - max(a, r.start)) }
            if c * 2 >= b - a { out.insert(k) }
        }
        return out
    }

    /// The spans a bleep must cover, merged and widened by the bleep's pad (`BLEEP_PAD_S`), for the audio chain:
    /// stricter than the web, which pads in `processVoice`. Never less than the word.
    static func paddedBleepSpans(_ edit: SubsEdit) -> [TimeSpan] {
        let raw = edit.bleepedSet
        if raw.isEmpty { return [] }
        let ranges = bleepRanges(edit.words, raw).sorted { $0.start < $1.start }
        var out: [TimeSpan] = []
        for r in ranges {
            let a = max(0, r.start - SubsBleepConst.padS), b = r.end + SubsBleepConst.padS
            if var last = out.last, a <= last.end {
                last.end = max(last.end, b)
                out[out.count - 1] = last
            } else {
                out.append(TimeSpan(start: a, end: b))
            }
        }
        return out
    }

    // MARK: DTW

    /// The span (ms, before the bleep's pad) a bleep covers over a word, from token-level DTW times.
    static func dtwSpanMs(first: Int, last: Int, comma: Int, nextFirst: Int?) -> (Int, Int) {
        let start = max(0, first - SubsBleepConst.dtwLeadMs)
        var end = max(last + SubsBleepConst.dtwTailMs, comma)
        if let n = nextFirst { end = min(end, max(n - SubsBleepConst.dtwNextGapMs, last + SubsBleepConst.dtwMinTailMs)) }
        return (start, max(end, start + 1))
    }
}

/// One word's DTW times (ms) and the checks of Android's DtwSpan.
enum SubsDtw {
    struct Word {
        var first: Int
        var last: Int
        /// -1: none.
        var comma: Int
    }

    /// (token text, DTW time in ms or -1) of one word's tokens, in order.
    static func word(_ tokens: [(String, Int)]) -> Word? {
        let timed = tokens.filter { $0.1 >= 0 }
        let letters = timed.filter { t in t.0.unicodeScalars.contains { $0.subsIsLetter || $0.subsIsNumber || $0.value == 0xFFFD } }
        guard let f = letters.first, let l = letters.last else { return nil }
        var comma = -1
        if let lastTok = timed.last {
            let t = SubsM.jsTrim(lastTok.0)
            if t == "," || t == "،" { comma = lastTok.1 }
        }
        return Word(first: f.1, last: max(l.1, f.1), comma: comma)
    }

    /// The span of each of `words` (in time order); nil for a word without DTW times.
    static func spans(_ words: [Word?]) -> [(Int, Int)?] {
        words.enumerated().map { (k, w) -> (Int, Int)? in
            guard let w = w else { return nil }
            let next: Int? = k + 1 < words.count ? words[k + 1]?.first : nil
            return Subs.dtwSpanMs(first: w.first, last: w.last, comma: w.comma, nextFirst: next)
        }
    }

    /// A DTW span against the recognizer's own (repaired) word span: when they overlap by less than 30% of the shorter,
    /// DTW failed for this word and the span is the union of the DTW span and `old`.
    static func checked(dtw: (Int, Int), whisper: (Int, Int), old: (Int, Int)) -> (start: Int, end: Int, trusted: Bool) {
        let overlap = max(0, min(dtw.1, whisper.1) - max(dtw.0, whisper.0))
        let shorter = min(dtw.1 - dtw.0, whisper.1 - whisper.0)
        if overlap * 100 >= SubsBleepConst.dtwMinOverlapPercent * shorter { return (dtw.0, dtw.1, true) }
        return (min(dtw.0, old.0), max(dtw.1, old.1), false)
    }
}
