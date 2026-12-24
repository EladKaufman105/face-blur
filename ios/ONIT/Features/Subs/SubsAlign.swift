// Which tokens of a subtitle are the bleeped words, and whether one may show: the literal port of web/src/lib/subtitles.ts
// (alignCue, analyse, maskCue, maskWarning, orphansOf, unownedIn, splitWi, splitCue, mergeCues). Checked against the
// shared vectors (shared/vectors/subs/align.json, split.json) that the web and Android run too.
//
// PRIVACY RULES THIS FILE CARRIES (docs/parity.md, the **Privacy** rows):
//  - a subtitle masks the bleeped words it holds (`SubsCue.wi`), by place while its text is as said, else by text;
//  - an edit so that a bleeped word may show (taken out, respelled beyond telling, a count that no longer holds it, a
//    token that looks like it but is not hidden) is a WARNING, which blocks the export (SubsFeature.exportBlockers);
//  - a bleeped word that no subtitle holds (a subtitle was deleted) is an orphan: a subtitle made by hand over it masks
//    it by text, and warns if it is in no token;
//  - which words count as bleeped includes every word whose own time is mostly under a bleep (`withCovered`).
import Foundation

struct SubsToken: Equatable {
    var t: String
    /// UTF-16 offset in the text (as the web's `index`).
    var i: Int
}

struct SubsAlignment {
    /// The tokens are the words one for one and each says its word: the text is as said.
    var exact: Bool
    /// The word (its place in `of`) each token goes with, or -1: a token the user added.
    var tok: [Int]
    /// The token each word goes with, or -1: the user took it out, or respelled it beyond telling.
    var word: [Int]
    /// A word with no token while a token it may have been respelled to is left over: that token.
    var near: [Int: Int]
    /// The words whose token is only a near respelling or a stretch pairing.
    var weak: Set<Int>
    /// The words whose token is a prefix or maqaf form of the word's text, not the text itself.
    var form: Set<Int>
}

struct SubsAnalysis {
    var tokens: [SubsToken]
    var masked: Set<Int>
    var warn: Bool
}

/// What the recording says of the bleeped words, worked out once for all subtitles.
final class SubsSaid {
    let keys: Set<String>
    let norms: [String]
    let heard: Set<String>
    var legacy: SubsSaid?

    init(keys: Set<String>, norms: [String], heard: Set<String>) {
        self.keys = keys
        self.norms = norms
        self.heard = heard
    }
}

/// Everything `analyse` needs about the recording, built once per edit (see `SubsAnalysisCache`).
struct SubsMaskContext {
    var words: [SubsWord]
    /// The bleeped words and every word mostly under a bleep (`Subs.withCovered`).
    var bleeped: Set<Int>
    var orphans: [Int]
    var said: SubsSaid?
}

enum SubsAlign {
    // MARK: tokens

    static func isJSSpace(_ u: UInt16) -> Bool {
        switch u {
        case 0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x20, 0xA0, 0x1680, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000, 0xFEFF: return true
        default: return u >= 0x2000 && u <= 0x200A
        }
    }

    /// The words of a text (runs of non-space), with their UTF-16 offsets (the web's `tokensOf`).
    static func tokensOf(_ text: String) -> [SubsToken] {
        let u = Array(text.utf16)
        var out: [SubsToken] = []
        var i = 0
        while i < u.count {
            if isJSSpace(u[i]) { i += 1; continue }
            let s = i
            while i < u.count && !isJSSpace(u[i]) { i += 1 }
            out.append(SubsToken(t: String(decoding: u[s..<i], as: UTF16.self), i: s))
        }
        return out
    }

    static func slice(_ text: String, _ from: Int, _ to: Int? = nil) -> String {
        let u = Array(text.utf16)
        let a = max(0, min(from, u.count))
        let b = max(a, min(to ?? u.count, u.count))
        return String(decoding: u[a..<b], as: UTF16.self)
    }

    // MARK: alignment

    /// The one alignment of a subtitle's tokens to its words `of` (indices into `words`), for masking and cutting alike.
    static func alignCue(_ m: SubsM, tokens: [String], of: [Int], words: [SubsWord], loose: Bool = true) -> SubsAlignment {
        let n = tokens.count, mm = of.count
        var tok = [Int](repeating: -1, count: n)
        var word = [Int](repeating: -1, count: mm)
        var near: [Int: Int] = [:]
        var weak = Set<Int>(), form = Set<Int>()
        let wi: [(key: String, norm: String)?] = of.map { k in
            k >= 0 && k < words.count ? (m.keyOf(words[k].text), m.normWord(words[k].text)) : nil
        }
        if n == mm {
            var all = true
            for p in 0..<n {
                guard let w = wi[p], w.key == m.keyOf(tokens[p]) else { all = false; break }
            }
            if all {
                for p in 0..<n { tok[p] = p; word[p] = p }
                return SubsAlignment(exact: true, tok: tok, word: word, near: near, weak: weak, form: form)
            }
        }
        let ti = tokens.map { m.tokenInfo($0) }
        var f = [[Int]](repeating: [Int](repeating: 0, count: mm + 1), count: n + 1)
        var sc = [[Int]](repeating: [Int](repeating: 0, count: mm), count: n)
        for i in 0..<n {
            for j in 0..<mm {
                guard let w = wi[j] else { continue }
                let s = SubsM.pairScore(ti[i], w.key, w.norm)
                sc[i][j] = loose ? s : (s >= 2 ? s : 0)
            }
        }
        if n > 0 && mm > 0 {
            for i in stride(from: n - 1, through: 0, by: -1) {
                for j in stride(from: mm - 1, through: 0, by: -1) {
                    f[i][j] = max(f[i + 1][j], f[i][j + 1], sc[i][j] > 0 ? f[i + 1][j + 1] + sc[i][j] : 0)
                }
            }
        }
        var i = 0, j = 0
        while i < n && j < mm {
            if sc[i][j] > 0 && f[i][j] == f[i + 1][j + 1] + sc[i][j] {
                tok[i] = j
                word[j] = i
                if sc[i][j] == 1 { weak.insert(j) }
                if sc[i][j] == 2 { form.insert(j) }
                i += 1
                j += 1
            } else if f[i][j] == f[i + 1][j] {
                i += 1
            } else {
                j += 1
            }
        }
        let mono = (0..<n).filter { tok[$0] >= 0 }
        let monoWord = mono.map { tok[$0] }
        // A word still without a token whose text is in one that no word has (the text was reordered): out of order, the same text first.
        for minScore in [3, 2] {
            for q in 0..<mm {
                if word[q] >= 0 { continue }
                guard let w = wi[q] else { continue }
                if let ix = (0..<n).first(where: { tok[$0] < 0 && SubsM.pairScore(ti[$0], w.key, w.norm) == minScore }) {
                    tok[ix] = q
                    word[q] = ix
                    if minScore == 2 { form.insert(q) }
                }
            }
        }
        // A stretch between two matches where as many tokens as words are left over: each was respelled in place.
        let anchors = [-1] + mono + [n]
        var a = 0
        while a + 1 < anchors.count {
            let i0 = anchors[a] + 1, i1 = anchors[a + 1]
            let j0 = a == 0 ? 0 : monoWord[a - 1] + 1
            let j1 = a + 2 == anchors.count ? mm : monoWord[a]
            var ts: [Int] = [], ws: [Int] = []
            if i0 < i1 { for x in i0..<i1 where tok[x] < 0 { ts.append(x) } }
            if j0 < j1 { for y in j0..<j1 where word[y] < 0 && wi[y] != nil { ws.append(y) } }
            if loose && ts.count > 0 && ts.count == ws.count {
                for (x, ix) in ts.enumerated() {
                    tok[ix] = ws[x]
                    word[ws[x]] = ix
                    weak.insert(ws[x])
                }
            }
            a += 1
        }
        var taken = Set<Int>()
        for q in 0..<mm {
            if !loose || word[q] >= 0 { continue }
            guard let w = wi[q] else { continue }
            if let ix = (0..<n).first(where: {
                tok[$0] < 0 && !taken.contains($0) && !w.norm.isEmpty && !ti[$0].norm.isEmpty && SubsM.pairScore(ti[$0], w.key, w.norm) == 1
            }) {
                taken.insert(ix)
                near[q] = ix
            }
        }
        return SubsAlignment(exact: false, tok: tok, word: word, near: near, weak: weak, form: form)
    }

    // MARK: said, analyse

    static func saidNow(_ m: SubsM, words: [SubsWord], bleeped: Set<Int>, cutCovers: ((Double, Double) -> Bool)?) -> SubsSaid {
        var keys = Set<String>(), norms: [String] = [], normSet = Set<String>(), heard = Set<String>()
        for k in bleeped.sorted() {
            guard k >= 0 && k < words.count else { continue }
            let w = words[k]
            keys.insert(m.keyOf(w.text))
            let n = m.normWord(w.text)
            if !n.isEmpty && !normSet.contains(n) { normSet.insert(n); norms.append(n) }
        }
        for (k, w) in words.enumerated() {
            if bleeped.contains(k) { continue }
            if let c = cutCovers {
                let (a, b) = Subs.wordSpan(w)
                if c(a, b) { continue }
            }
            heard.insert(m.normWord(w.text))
        }
        return SubsSaid(keys: keys, norms: norms, heard: heard)
    }

    /// The `Said` of the recording for the (covered) bleeped set; with the legacy one when a word's text is normalised differently.
    static func said(words: [SubsWord], bleeped: Set<Int>, cutCovers: ((Double, Double) -> Bool)? = nil) -> SubsSaid {
        let s = saidNow(.current, words: words, bleeped: bleeped, cutCovers: cutCovers)
        if words.contains(where: { SubsM.current.normWord($0.text) != SubsM.old.normWord($0.text) }) {
            s.legacy = saidNow(.old, words: words, bleeped: bleeped, cutCovers: cutCovers)
        }
        return s
    }

    private static let quoteAny: Set<Unicode.Scalar> = Set("\"\u{05F4}\u{201C}\u{201D}'\u{05F3}\u{2018}\u{2019}\u{201E}\u{00AB}\u{00BB}([{<\u{2039}\u{201A}`\u{00B4}\u{2032}\u{201B}\u{FF02}\u{FF07}".unicodeScalars)

    /// The analysis as it is, and again in develop's quote rule: what either masks is masked, and either's warning is the warning.
    static func analyseBoth(_ cue: SubsCue, _ ctx: SubsMaskContext) -> SubsAnalysis {
        let r = analyseNow(.current, cue, ctx.words, ctx.bleeped, ctx.orphans, ctx.said)
        guard let sd = ctx.said, !sd.keys.isEmpty else { return r }
        if sd.legacy == nil {
            let nfc = cue.text.precomposedStringWithCanonicalMapping
            if !nfc.unicodeScalars.contains(where: { quoteAny.contains($0) }) { return r }
        }
        let l = analyseNow(.old, cue, ctx.words, ctx.bleeped, ctx.orphans, sd.legacy ?? sd)
        return SubsAnalysis(tokens: r.tokens, masked: r.masked.union(l.masked), warn: r.warn || l.warn)
    }

    static func analyse(_ cue: SubsCue, _ ctx: SubsMaskContext) -> SubsAnalysis {
        if ctx.bleeped.isEmpty { return SubsAnalysis(tokens: tokensOf(cue.text), masked: [], warn: false) }
        return analyseBoth(cue, ctx)
    }

    /// The context for a RAW set of bleeped words (the covered ones are added here).
    static func context(words: [SubsWord], bleeped raw: Set<Int>, orphans: [Int]?,
                        cutCovers: ((Double, Double) -> Bool)? = nil) -> SubsMaskContext {
        let covered = Subs.withCovered(words, raw)
        let said = covered.isEmpty ? nil : Self.said(words: words, bleeped: covered, cutCovers: cutCovers)
        return SubsMaskContext(words: words, bleeped: covered, orphans: orphans ?? [], said: said)
    }

    static func analyseNow(_ m: SubsM, _ cue: SubsCue, _ words: [SubsWord], _ bleeped: Set<Int>, _ orphans: [Int],
                           _ sd: SubsSaid?) -> SubsAnalysis {
        let tokens = tokensOf(cue.text)
        var masked = Set<Int>()
        func has(_ k: Int) -> Bool { k >= 0 && k < words.count }
        let wi = cue.words
        let mine = wi.filter { bleeped.contains($0) && has($0) }
        let orph = orphans.filter { k in
            has(k) && !wi.contains(k) && words[k].start >= cue.start - 0.01 && words[k].start < cue.end + 0.01
        }
        // A bleeped word that no subtitle holds, said in none of this one's words and outside its time.
        let far = orphans.filter { has($0) && !wi.contains($0) && !orph.contains($0) }
        // A subtitle with no word of its own (made by hand, or imported): any bleeped word of the video may have been typed into it.
        let any: [Int] = wi.contains(where: has) ? [] : bleeped.filter(has).sorted()
        let allKeys = sd?.keys ?? Set<String>()
        let allNorm = sd?.norms ?? []
        let ns: [String] = allKeys.isEmpty ? [] : tokens.map { m.normWord($0.t) }
        var typed = false
        if !allKeys.isEmpty {
            for (p, x) in tokens.enumerated() {
                if m.hitN(ns[p], x.t, allKeys) || allNorm.contains(where: { m.looksLikeN(ns[p], $0) }) { typed = true; break }
            }
        }
        if mine.isEmpty && orph.isEmpty && far.isEmpty && any.isEmpty && !typed {
            return SubsAnalysis(tokens: tokens, masked: masked, warn: false)
        }
        let heardSet = sd?.heard ?? Set<String>()
        func heard(_ t: String) -> Bool { m.isHeard(m.normWord(t), heardSet, allKeys) }
        var warn = false
        let tokStrings = tokens.map { $0.t }

        if !mine.isEmpty {
            let al = alignCue(m, tokens: tokStrings, of: wi, words: words)
            if al.exact {
                for (p, k) in wi.enumerated() where bleeped.contains(k) { masked.insert(p) }
            } else {
                let keys = Set(mine.map { m.keyOf(words[$0].text) })
                for (p, x) in tokens.enumerated() where m.hit(x.t, keys) { masked.insert(p) }
                var inPlace = tokens.count == wi.count
                if inPlace {
                    for (i, q) in al.tok.enumerated() where q != i { inPlace = false; break }
                }
                if inPlace {
                    for q in al.weak where !bleeped.contains(wi[q]) { inPlace = false; break }
                }
                for (q, k) in wi.enumerated() {
                    if !bleeped.contains(k) || !has(k) { continue }
                    if al.word[q] >= 0 {
                        masked.insert(al.word[q])
                        if al.weak.contains(q) && !inPlace { warn = true }
                        if al.form.contains(q) && al.word.contains(where: { $0 < 0 }) { warn = true }
                    } else {
                        warn = true
                        let w = m.normWord(words[k].text)
                        for (p, x) in tokens.enumerated() where al.tok[p] < 0 && m.looksLike(x.t, w) { masked.insert(p) }
                    }
                }
                if tokens.count != wi.count {
                    for key in keys {
                        let said = (wi + orph).filter { has($0) && m.keyOf(words[$0].text) == key }.count
                        let single: Set<String> = [key]
                        let found = tokens.filter { m.hit($0.t, single) }.count
                        if found < said { warn = true }
                    }
                }
                let bn2 = mine.map { m.normWord(words[$0].text) }.filter { !$0.isEmpty }
                var saidSet = Set<String>()
                for k in wi where has(k) { for f in SubsM.forms(m.normWord(words[k].text)) { saidSet.insert(f) } }
                for x in tokens {
                    let parts = SubsM.splitDash(m.normWord(x.t)).map { m.normWord($0) }.filter { !$0.isEmpty }
                    if parts.count > 1 && parts.contains(where: { p in
                        !SubsM.forms(p).contains(where: { saidSet.contains($0) }) && !saidSet.contains(p) && bn2.contains(where: { m.looksLike(p, $0) })
                    }) { warn = true }
                }
                let bn = bn2
                for (p, x) in tokens.enumerated() {
                    if !masked.contains(p) && !(al.tok[p] >= 0 && !al.weak.contains(al.tok[p])) && bn.contains(where: { m.looksLike(x.t, $0) }) { warn = true }
                }
            }
        }
        if !far.isEmpty {
            let keys = Set(far.map { m.keyOf(words[$0].text) })
            let al: SubsAlignment? = wi.isEmpty ? nil : alignCue(m, tokens: tokStrings, of: wi, words: words)
            for (p, x) in tokens.enumerated() {
                if (al == nil || al!.tok[p] < 0 || al!.weak.contains(al!.tok[p])) && m.hit(x.t, keys) { masked.insert(p) }
            }
            let fn = far.map { m.normWord(words[$0].text) }.filter { !$0.isEmpty }
            for (p, x) in tokens.enumerated() {
                if !masked.contains(p) && (al == nil || al!.tok[p] < 0 || al!.weak.contains(al!.tok[p])) && !heard(x.t)
                    && fn.contains(where: { m.looksLike(x.t, $0) }) { warn = true }
            }
        }
        if !any.isEmpty {
            let keys = Set(any.map { m.keyOf(words[$0].text) })
            for (p, x) in tokens.enumerated() where m.hit(x.t, keys) { masked.insert(p) }
            let bn = any.map { m.normWord(words[$0].text) }.filter { !$0.isEmpty }
            for (p, x) in tokens.enumerated() {
                if !masked.contains(p) && !heard(x.t) && bn.contains(where: { m.looksLike(x.t, $0) }) { warn = true }
            }
        }
        if !orph.isEmpty {
            let keys = Set(orph.map { m.keyOf(words[$0].text) })
            for x in tokens.enumerated() where m.hit(x.element.t, keys) { masked.insert(x.offset) }
            func noHit(_ k: Int) -> Bool {
                let one: Set<String> = [m.keyOf(words[k].text)]
                return !tokens.contains(where: { m.hit($0.t, one) })
            }
            if orph.contains(where: noHit) { warn = true }
        }
        if typed && any.isEmpty {
            let al: SubsAlignment? = wi.contains(where: has) ? alignCue(m, tokens: tokStrings, of: wi, words: words) : nil
            for (p, x) in tokens.enumerated() {
                if masked.contains(p) { continue }
                // The text of the unbleeped word of its own that the token goes with strongly (none: it is new, or only near).
                var own: String? = nil
                if let a = al, a.tok[p] >= 0, !a.weak.contains(a.tok[p]), !bleeped.contains(wi[a.tok[p]]), has(wi[a.tok[p]]) {
                    own = m.keyOf(words[wi[a.tok[p]]].text)
                }
                if own == nil {
                    if m.hitN(ns[p], x.t, allKeys) {
                        masked.insert(p)
                    } else if !m.isHeard(ns[p], heardSet, allKeys) && allNorm.contains(where: { m.looksLikeN(ns[p], $0) }) {
                        warn = true
                    }
                } else {
                    // A token that is joined (hyphen, maqaf) holds, besides its own word, a part of another: judged the same way.
                    for raw in SubsM.splitDash(ns[p]) {
                        let part = m.normWord(raw)
                        if part.isEmpty { continue }
                        let fs = SubsM.forms(part)
                        if part == own { continue }
                        if fs.contains(where: { allKeys.contains($0) }) {
                            masked.insert(p)
                        } else if !m.isHeard(part, heardSet, allKeys) && allNorm.contains(where: { m.partLooksLike(part, $0) }) {
                            warn = true
                        }
                    }
                }
            }
        }
        if tokens.isEmpty { warn = false }
        return SubsAnalysis(tokens: tokens, masked: masked, warn: warn)
    }

    // MARK: masking

    /// A text token with its bleeped part as ****, the punctuation around it kept (always 4 stars).
    static func maskToken(_ tok: String) -> String {
        let s = tok.subsScalars
        var a = 0
        while a < s.count && !s[a].subsIsWordPart { a += 1 }
        var b = s.count
        while b > a && !s[b - 1].subsIsWordPart { b -= 1 }
        let hasLetter = s.contains { $0.subsIsLetter || $0.subsIsNumber }
        if !hasLetter { return "****" }
        return String(subsSlice: s[0..<a]) + "****" + String(subsSlice: s[b...])
    }

    /// The cue's text with its bleeped words as ****, the punctuation around them kept.
    static func maskCue(_ cue: SubsCue, _ ctx: SubsMaskContext) -> String {
        if ctx.bleeped.isEmpty { return cue.text }
        let a = analyse(cue, ctx)
        if a.masked.isEmpty { return cue.text }
        return replaceTokens(cue.text, masked: a.masked)
    }

    static func replaceTokens(_ text: String, masked: Set<Int>) -> String {
        let u = Array(text.utf16)
        var out: [UInt16] = []
        var i = 0, p = -1
        while i < u.count {
            if isJSSpace(u[i]) { out.append(u[i]); i += 1; continue }
            let s = i
            while i < u.count && !isJSSpace(u[i]) { i += 1 }
            p += 1
            if masked.contains(p) {
                out.append(contentsOf: Array(maskToken(String(decoding: u[s..<i], as: UTF16.self)).utf16))
            } else {
                out.append(contentsOf: u[s..<i])
            }
        }
        return String(decoding: out, as: UTF16.self)
    }

    /// `maskCue` for a raw bleeped set (tests, one-off calls).
    static func maskCue(_ cue: SubsCue, words: [SubsWord], bleeped: Set<Int>, orphans: [Int]? = nil,
                        cutCovers: ((Double, Double) -> Bool)? = nil) -> String {
        if bleeped.isEmpty { return cue.text }
        return maskCue(cue, context(words: words, bleeped: bleeped, orphans: orphans, cutCovers: cutCovers))
    }

    /// Whether a bleeped word of the cue is in none of its tokens and the text no longer fits its words: the subtitle may show it.
    static func maskWarning(_ cue: SubsCue, words: [SubsWord], bleeped: Set<Int>, orphans: [Int]? = nil,
                            cutCovers: ((Double, Double) -> Bool)? = nil) -> Bool {
        if bleeped.isEmpty { return false }
        return analyse(cue, context(words: words, bleeped: bleeped, orphans: orphans, cutCovers: cutCovers)).warn
    }

    /// The bleeped words that no subtitle holds (a subtitle was deleted).
    static func orphansOf(_ cues: [SubsCue], _ bleeped: Set<Int>) -> [Int] {
        if bleeped.isEmpty { return [] }
        var owned = Set<Int>()
        for c in cues { for k in c.words { owned.insert(k) } }
        return bleeped.sorted().filter { !owned.contains($0) }
    }

    /// The words with no subtitle yet that start inside [start, end] (what a subtitle made by hand there holds).
    static func unownedIn(_ cues: [SubsCue], _ words: [SubsWord], start: Double, end: Double) -> [Int] {
        var owned = Set<Int>()
        for c in cues { for k in c.words { owned.insert(k) } }
        var out: [Int] = []
        for (k, w) in words.enumerated() where !owned.contains(k) && !Subs.isNoise(w.text) && w.start >= start - 0.01 && w.start < end {
            out.append(k)
        }
        return out
    }

    static func hasBleeped(_ cue: SubsCue, _ bleeped: Set<Int>) -> Bool {
        !bleeped.isEmpty && cue.words.contains { bleeped.contains($0) }
    }

    // MARK: split, merge, retime

    /// Which part (0 until bounds.count - 1) each word of `wi` goes to when the text is cut at the token `bounds`.
    static func splitWi(tokens: [SubsToken], wi: [Int], words: [SubsWord], bounds: [Int]) -> [[Int]] {
        let m = SubsM.current
        let k = bounds.count - 1
        var out = [[Int]](repeating: [], count: max(0, k))
        if k <= 0 { return out }
        func partOf(_ i: Int) -> Int {
            var p = 0
            while p + 1 < k && bounds[p + 1] <= i { p += 1 }
            return p
        }
        func has(_ j: Int) -> Bool { j >= 0 && j < words.count }
        let al: SubsAlignment? = (!wi.isEmpty && wi.allSatisfy(has)) ? alignCue(m, tokens: tokens.map { $0.t }, of: wi, words: words, loose: true) : nil
        var cursor = 0, side = 0
        for (q, j) in wi.enumerated() {
            var at = -1
            if let a = al { at = a.word[q] >= 0 ? a.word[q] : (a.near[q] ?? -1) }
            if at >= 0 {
                side = partOf(at)
                cursor = at + 1
            } else if al == nil && tokens.count == wi.count {
                side = partOf(q)
            } else {
                let key: String? = has(j) ? m.keyOf(words[j].text) : nil
                var i = cursor
                while key != nil && i < tokens.count && m.keyOf(tokens[i].t) != key! { i += 1 }
                if key != nil && i < tokens.count {
                    cursor = i + 1
                    side = partOf(i)
                }
            }
            out[side].append(j)
        }
        return out
    }

    /// The cue in two at character `at` of its text (moved to the nearest gap between words). Nil when it can't be split
    /// (a cue under 0.4 s, one word), or when what a half masks is less than the whole did (given `bleeped`). `newID` is the second half's id.
    static func splitCue(_ cue: SubsCue, at: Int, words: [SubsWord], bleeped: Set<Int>? = nil, orphans: [Int]? = nil, newID: Int,
                         cutCovers: ((Double, Double) -> Bool)? = nil) -> (SubsCue, SubsCue)? {
        let tokens = tokensOf(cue.text)
        if tokens.count < 2 { return nil }
        if cue.end - cue.start < 0.4 - 1e-6 { return nil }
        var n1 = tokens.filter { $0.i < at }.count
        if n1 >= 1 {
            let last = tokens[n1 - 1]
            if at < last.i + last.t.utf16.count && Double(at - last.i) <= Double(last.t.utf16.count) / 2 { n1 -= 1 }
        }
        if n1 <= 0 || n1 >= tokens.count { return nil }
        let textA = jsTrim(slice(cue.text, 0, tokens[n1].i)), textB = jsTrim(slice(cue.text, tokens[n1].i))
        let wi = cue.words
        let parts = splitWi(tokens: tokens, wi: wi, words: words, bounds: [0, n1, tokens.count])
        let w1 = parts[0], w2 = parts[1]
        let len = cue.end - cue.start
        let next = w2.compactMap { k -> Double? in
            k >= 0 && k < words.count ? words[k].start : nil
        }.first(where: { $0 > cue.start && $0 < cue.end })
        let ratio = Double(textA.utf16.count) / Double(max(1, textA.utf16.count + textB.utf16.count))
        var t = next ?? cue.start + len * ratio
        t = min(cue.end - 0.2, max(cue.start + 0.2, t))
        var first = cue
        first.end = t
        first.text = textA
        first.tr = nil
        first.trm = nil
        first.wi = w1
        var second = cue
        second.id = newID
        second.start = t
        second.text = textB
        second.tr = nil
        second.trm = nil
        second.wi = w2
        if let b = bleeped, !b.isEmpty {
            let ctx = context(words: words, bleeped: b, orphans: orphans, cutCovers: cutCovers)
            let was = analyse(cue, ctx), a = analyse(first, ctx), bb = analyse(second, ctx)
            // A subtitle that may already show a bleeped word is fixed first.
            if was.warn || a.warn || bb.warn { return nil }
            for p in was.masked {
                let ok = p < n1 ? a.masked.contains(p) : bb.masked.contains(p - n1)
                if !ok { return nil }
            }
        }
        return (first, second)
    }

    /// The cue split at the playhead `time`: before the first word that starts at or after it.
    static func splitCueAtTime(_ cue: SubsCue, time: Double, words: [SubsWord], bleeped: Set<Int>? = nil, orphans: [Int]? = nil, newID: Int,
                               cutCovers: ((Double, Double) -> Bool)? = nil) -> (SubsCue, SubsCue)? {
        let tokens = tokensOf(cue.text)
        if tokens.count < 2 { return nil }
        let wi = cue.words
        var k: Int
        if wi.count == tokens.count && wi.allSatisfy({ $0 >= 0 && $0 < words.count }) {
            k = wi.filter { words[$0].start < time - 0.02 }.count
        } else {
            let frac = min(1.0, max(0.0, (time - cue.start) / max(0.001, cue.end - cue.start)))
            k = Int((Double(tokens.count) * frac).rounded())
        }
        k = min(tokens.count - 1, max(1, k))
        return splitCue(cue, at: tokens[k].i, words: words, bleeped: bleeped, orphans: orphans, newID: newID, cutCovers: cutCovers)
    }

    static func jsTrim(_ s: String) -> String { SubsM.jsTrim(s) }

    /// The shortest a subtitle can be made by hand (100 ms).
    static let minCue = 0.1

    /// The cue with its edge moved to `at` (clamped to the video and the neighbours lo, hi); its words are kept.
    static func retimeCue(_ c: SubsCue, start: Bool, at: Double, lo: Double, hi: Double) -> SubsCue {
        var o = c
        if start { o.start = max(lo, min(c.end - minCue, at)) } else { o.end = min(hi, max(c.start + minCue, at)) }
        return o
    }

    /// The room the cue has to move its edges in: the end of the one before it and the start of the one after.
    static func cueRoom(_ cues: [SubsCue], _ c: SubsCue, duration: Double) -> (Double, Double) {
        var lo = 0.0, hi = duration
        for x in cues where x.id != c.id {
            if x.end <= c.start + 0.001 { lo = max(lo, x.end) } else if x.start >= c.end - 0.001 { hi = min(hi, x.start) }
        }
        return (lo, hi)
    }

    /// The cue and the one after it as one: the text and the words of both.
    static func mergeCues(_ a: SubsCue, _ b: SubsCue) -> SubsCue {
        var out = a
        let hasTr = !(a.tr ?? "").isEmpty || !(b.tr ?? "").isEmpty
        out.end = b.end
        out.text = jsTrim(a.text + " " + b.text)
        out.wi = a.words + b.words
        if hasTr {
            let t = jsTrim([a.tr ?? "", b.tr ?? ""].joined(separator: " "))
            out.tr = t
            out.trm = jsTrim([a.trm ?? a.text, b.trm ?? b.text].joined(separator: " "))
        } else {
            out.tr = nil
            out.trm = nil
        }
        return out
    }
}
