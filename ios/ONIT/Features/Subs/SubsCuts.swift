// What the cuts take out of the subtitles: web/src/lib/cutmap.ts (CutMap) and subtitles.ts (dropCutWords, cutTokens,
// goneTokens, cutCues). A word that is cut out of the video must not stay in a subtitle: the burned text loses it.
import Foundation

/// Stretches taken out of the video (seconds), as the web's `CutMap`.
struct SubsCutMap {
    private(set) var a: [Double] = []
    private(set) var b: [Double] = []
    private var before: [Double] = []

    init(_ ranges: [(Double, Double)]) {
        var r: [(Double, Double)] = []
        for x in ranges.filter({ $0.1 > $0.0 }).sorted(by: { $0.0 < $1.0 }) {
            if let last = r.last, x.0 <= last.1 {
                r[r.count - 1].1 = max(last.1, x.1)
            } else {
                r.append(x)
            }
        }
        a = r.map { $0.0 }
        b = r.map { $0.1 }
        var sum = 0.0
        for k in 0..<r.count {
            before.append(sum)
            sum += b[k] - a[k]
        }
    }

    /// The cuts of an edit: the complement of the time map's kept ranges inside [0, horizon].
    init(timeMap: TimeMap, horizon: Double) {
        var cuts: [(Double, Double)] = []
        var at = 0.0
        for r in timeMap.kept.sorted(by: { $0.start < $1.start }) {
            if r.start > at + 1e-6 { cuts.append((at, r.start)) }
            at = max(at, r.end)
        }
        if horizon > at + 1e-6 { cuts.append((at, horizon)) }
        self.init(cuts)
    }

    var empty: Bool { a.isEmpty }

    private func at(_ t: Double) -> Int {
        var lo = 0, hi = a.count - 1, k = -1
        while lo <= hi {
            let m = (lo + hi) >> 1
            if a[m] <= t { k = m; lo = m + 1 } else { hi = m - 1 }
        }
        return k
    }

    func isCut(_ t: Double) -> Bool {
        let k = at(t)
        return k >= 0 && t < b[k]
    }

    func cutEnd(_ t: Double) -> Double {
        let k = at(t)
        return k >= 0 && t < b[k] ? b[k] : -1
    }

    /// The result's time for source time `t`.
    func out(_ t: Double) -> Double {
        let k = at(t)
        if k < 0 { return t }
        if t < b[k] { return a[k] - before[k] }
        return t - before[k] - (b[k] - a[k])
    }

    /// How much of [s, e) is kept.
    func kept(_ s: Double, _ e: Double) -> Double {
        var k = e - s
        var i = max(0, at(s))
        while i < a.count && a[i] < e {
            k -= max(0, min(b[i], e) - max(a[i], s))
            i += 1
        }
        return max(0, k)
    }

    /// Whether most of [s, e) is cut (the app's cutCovers).
    func covers(_ s: Double, _ e: Double) -> Bool {
        e > s && (e - s - kept(s, e)) * 2 >= e - s
    }
}

enum SubsCuts {
    /// Web `cutCues` (without `words`): the lines in the CUT video's time, a line with under 0.05 s kept left out. A line that
    /// starts inside a cut starts where the cut ends. The input must already have its cut words taken out (`dropCutWords`).
    static func cutCues(_ cues: [SubsCue], cuts: SubsCutMap) -> [SubsCue] {
        if cuts.empty { return cues }
        var out: [SubsCue] = []
        let order = cues.enumerated().sorted { x, y in
            x.element.start != y.element.start ? x.element.start < y.element.start : x.offset < y.offset
        }
        for x in order {
            let c = x.element
            let kept = cuts.kept(c.start, c.end)
            if kept < 0.05 { continue }
            let from = cuts.isCut(c.start) ? cuts.cutEnd(c.start) : c.start
            let start = cuts.out(from)
            var o = c
            o.start = start
            o.end = start + kept
            out.append(o)
        }
        return out
    }

    /// `cutCues` over the cut ranges of an edit.
    static func cutCues(_ cues: [SubsCue], cutRanges: [TimeSpan]) -> [SubsCue] {
        cutCues(cues, cuts: SubsCutMap(cutRanges.map { ($0.start, $0.end) }))
    }

    private static func firstStartingAt(_ words: [SubsWord], _ t: Double) -> Int {
        var lo = 0, hi = words.count
        while lo < hi {
            let m = (lo + hi) >> 1
            if words[m].start < t { lo = m + 1 } else { hi = m }
        }
        return lo
    }

    struct Gone {
        var gone: Set<Int> = []
        var goneWi: Set<Int> = []
    }

    /// The tokens of the cue (indices) cut out of the video, and which of its words went with them; nil when no cut
    /// touches the subtitle (neither its time nor the span of any of its words).
    static func cutTokens(_ c: SubsCue, toks: [String], words: [SubsWord], cuts: SubsCutMap) -> Gone? {
        if cuts.empty { return nil }
        var lo = c.start, hi = c.end
        for k in c.words where k >= 0 && k < words.count {
            let (a, b) = Subs.wordSpan(words[k])
            lo = min(lo, a)
            hi = max(hi, b)
        }
        if cuts.kept(lo, hi) >= hi - lo { return nil }
        return goneTokens(c, toks: toks, words: words, cuts: cuts)
    }

    private static func goneTokens(_ c: SubsCue, toks: [String], words: [SubsWord], cuts: SubsCutMap) -> Gone {
        var gone = Gone()
        let wi = c.words.filter { $0 >= 0 && $0 < words.count }
        let own = !wi.isEmpty
        // A cleared subtitle holds no word: its cut words just leave its list.
        if toks.isEmpty {
            for k in wi {
                let (a, b) = Subs.wordSpan(words[k])
                if cuts.covers(a, b) { gone.goneWi.insert(k) }
            }
            return gone
        }
        var of = wi
        if !own {
            of = []
            var k = firstStartingAt(words, c.start - 30)
            while k < words.count && Subs.wordSpan(words[k]).0 < c.end {
                let (ra, rb) = Subs.wordSpan(words[k])
                let mid = (ra + rb) / 2
                if mid >= c.start && mid < c.end && !Subs.isNoise(words[k].text) { of.append(k) }
                k += 1
            }
        }
        if !of.isEmpty {
            let al = SubsAlign.alignCue(.current, tokens: toks, of: of, words: words, loose: own)
            // An imported subtitle whose text shares no word (or prefix form of one) with those said may be in another language: kept.
            if !own && !al.exact && !al.tok.contains(where: { $0 >= 0 && !al.weak.contains($0) }) { return gone }
            for (q, k) in of.enumerated() {
                let (a, b) = Subs.wordSpan(words[k])
                if !cuts.covers(a, b) { continue }
                let p = al.word[q] >= 0 ? al.word[q] : (al.near[q] ?? -1)
                if p >= 0 { gone.gone.insert(p) }
                if own { gone.goneWi.insert(k) }
            }
            return gone
        }
        let total = toks.reduce(0) { $0 + $1.utf16.count + 1 }
        var at = c.start
        for (i, w) in toks.enumerated() {
            let len = (Double(w.utf16.count + 1) / Double(total)) * (c.end - c.start)
            if len > 0 && cuts.kept(at, at + len) < len * 0.1 { gone.gone.insert(i) }
            at += len
        }
        return gone
    }

    /// The cues (raw: the spoken text and its words, not what shows) with the words cut out of the video taken out; a
    /// subtitle with no word left goes. `textOf`: the text to keep the tokens of (default: the cue's own), when it has
    /// the same tokens as the raw text, one for one: the masked text, which is cut here and never masked again.
    static func dropCutWords(_ cues: [SubsCue], cuts: SubsCutMap, words: [SubsWord] = [], textOf: ((SubsCue) -> String)? = nil) -> [SubsCue] {
        func asText(_ c: SubsCue, _ text: String) -> SubsCue {
            if text == c.text { return c }
            var o = c
            o.text = text
            o.trm = c.tr != nil ? (c.trm ?? c.text) : c.trm
            return o
        }
        if cuts.empty { return textOf != nil ? cues.map { asText($0, textOf!($0)) } : cues }
        var out: [SubsCue] = []
        for c in cues {
            let full = textOf?(c) ?? c.text
            let toks = SubsAlign.tokensOf(c.text)
            guard let r = cutTokens(c, toks: toks.map { $0.t }, words: words, cuts: cuts) else { out.append(asText(c, full)); continue }
            let wi: [Int]? = c.wi == nil ? nil : c.words.filter { !r.goneWi.contains($0) }
            if r.gone.isEmpty {
                var o = asText(c, full)
                o.wi = r.goneWi.isEmpty ? c.wi : wi
                out.append(o)
                continue
            }
            let shown = SubsAlign.tokensOf(full)
            let keep = (0..<toks.count).filter { !r.gone.contains($0) }
            if keep.isEmpty { continue }
            let base = shown.count == toks.count ? full : c.text
            let bt = shown.count == toks.count ? shown : toks
            var text = ""
            for (j, i) in keep.enumerated() {
                if j > 0 {
                    let from = i > 0 ? bt[i - 1].i + bt[i - 1].t.utf16.count : 0
                    text += SubsAlign.slice(base, from, bt[i].i)
                }
                text += bt[i].t
            }
            var o = c
            o.text = text
            o.tr = nil
            o.trm = nil
            o.wi = wi
            out.append(o)
        }
        return out
    }
}
