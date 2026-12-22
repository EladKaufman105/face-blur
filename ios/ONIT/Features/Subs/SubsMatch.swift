// How a word is compared: the port of web/src/lib/subtitles.ts' normWord, forms, hit, looksLike, near and the edit
// distance. PRIVACY: this decides which tokens of an edited subtitle are the bleeped words, so it is a literal port
// (same order of steps, same limits), checked against shared/vectors/subs/*.json.
//
// Lengths, indices and slices are in UTF-16 units, exactly where the web uses `.length`, `[i]` and `.slice` (a letter
// outside the BMP, such as 𠀋, is 2 there). Only where the web spreads a string (`[...s]`: the edit distance and the
// length difference) are Unicode scalars counted, never grapheme clusters (niqqud and harakat are separate scalars
// and separate units). `legacy` is the web's `legacyMode`: develop's rule for the quote after the prefix letters (see
// `SubsAlign.analyseBoth`, which runs the analysis in both modes).
import Foundation

extension Unicode.Scalar {
    /// \p{L}
    var subsIsLetter: Bool {
        switch properties.generalCategory {
        case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter: return true
        default: return false
        }
    }

    /// \p{N}
    var subsIsNumber: Bool {
        switch properties.generalCategory {
        case .decimalNumber, .letterNumber, .otherNumber: return true
        default: return false
        }
    }

    /// \p{M}
    var subsIsMark: Bool {
        switch properties.generalCategory {
        case .nonspacingMark, .spacingMark, .enclosingMark: return true
        default: return false
        }
    }

    /// [\p{L}\p{N}\p{M}]
    var subsIsWordPart: Bool { subsIsLetter || subsIsNumber || subsIsMark }
}

extension String {
    var subsScalars: [Unicode.Scalar] { Array(unicodeScalars) }

    init(subsScalars s: [Unicode.Scalar]) {
        var v = String.UnicodeScalarView()
        v.append(contentsOf: s)
        self.init(v)
    }

    init<S: Sequence>(subsSlice s: S) where S.Element == Unicode.Scalar {
        var v = String.UnicodeScalarView()
        v.append(contentsOf: s)
        self.init(v)
    }
}

struct SubsM {
    let legacy: Bool

    static let current = SubsM(legacy: false)
    static let old = SubsM(legacy: true)

    // MARK: normWord

    private static let prefixLetters: Set<Unicode.Scalar> = ["ו", "ב", "כ", "ל", "מ", "ש", "ה"]
    static let hebrewPrefix = "ובכלמשה"

    private static func isInvisible(_ u: Unicode.Scalar) -> Bool {
        let v = u.value
        return v == 0xAD || (v >= 0x200B && v <= 0x200F) || (v >= 0x202A && v <= 0x202E) || (v >= 0x2060 && v <= 0x2064) || v == 0xFEFF
    }

    private static func isDiacritic(_ u: Unicode.Scalar) -> Bool {
        let v = u.value
        return (v >= 0x0591 && v <= 0x05BD) || v == 0x05BF || v == 0x05C1 || v == 0x05C2 || v == 0x05C4 || v == 0x05C5 || v == 0x05C7
            || (v >= 0x064B && v <= 0x065F) || v == 0x0670 || v == 0x0640
    }

    /// Quote marks the current rule drops after the prefix letters.
    private static let quoteMarks: Set<Unicode.Scalar> = {
        let s = "\"\u{05F4}\u{201C}\u{201D}'\u{05F3}\u{2018}\u{2019}\u{201E}\u{00AB}\u{00BB}([{<\u{2039}\u{201A}`\u{00B4}\u{2032}\u{201B}\u{FF02}\u{FF07}"
        return Set(s.unicodeScalars)
    }()

    /// develop's rule: one mark of these.
    private static let legacyQuoteMarks: Set<Unicode.Scalar> = {
        let s = "\"\u{05F4}\u{201C}\u{201D}'\u{05F3}\u{2018}\u{2019}\u{201E}\u{00AB}\u{00BB}("
        return Set(s.unicodeScalars)
    }()

    private func stripPrefixQuote(_ s: [Unicode.Scalar]) -> [Unicode.Scalar] {
        let n = s.count
        if legacy {
            // /^([ובכלמשה]{1,4})["״“”'׳‘’„«»(](?=[א-ת])/
            var k = min(4, n)
            while k >= 1 {
                var ok = k < n
                if ok { for i in 0..<k where !SubsM.prefixLetters.contains(s[i]) { ok = false; break } }
                if ok, SubsM.legacyQuoteMarks.contains(s[k]), k + 1 < n, s[k + 1].value >= 0x05D0, s[k + 1].value <= 0x05EA {
                    var out = s
                    out.remove(at: k)
                    return out
                }
                k -= 1
            }
            return s
        }
        // /^([ובכלמשה]{1,5})[quotes]{1,3}(?=\p{L})(?![sS]$)/u  ->  $1
        var k = min(5, n)
        while k >= 1 {
            var ok = k < n
            if ok { for i in 0..<k where !SubsM.prefixLetters.contains(s[i]) { ok = false; break } }
            if ok {
                var q = 0
                while k + q < n, q < 4, SubsM.quoteMarks.contains(s[k + q]) { q += 1 }
                if q >= 1, q <= 3, k + q < n, s[k + q].subsIsLetter {
                    let next = s[k + q]
                    let lastS = (next == "s" || next == "S") && k + q + 1 == n
                    if !lastS {
                        var out = s
                        out.removeSubrange(k..<(k + q))
                        return out
                    }
                }
            }
            k -= 1
        }
        return s
    }

    private static let memoLock = NSLock()
    private static var memo: [String: String] = [:]
    private static var memoLegacy: [String: String] = [:]

    func normWordOf(_ w: String) -> String {
        var s = w.precomposedStringWithCanonicalMapping.subsScalars
        s = s.filter { !SubsM.isInvisible($0) && !SubsM.isDiacritic($0) }
        var a = 0
        var b = s.count
        while a < b && !s[a].subsIsWordPart { a += 1 }
        while b > a && !s[b - 1].subsIsWordPart { b -= 1 }
        s = Array(s[a..<b])
        s = stripPrefixQuote(s)
        return String(subsScalars: s).lowercased()
    }

    /// A word as compared: NFC, no zero-width marks, no Hebrew points or Arabic diacritics, the punctuation around
    /// it gone, lower case.
    func normWord(_ w: String) -> String {
        if w.utf16.count > 64 { return normWordOf(w) }
        SubsM.memoLock.lock()
        let hit = legacy ? SubsM.memoLegacy[w] : SubsM.memo[w]
        SubsM.memoLock.unlock()
        if let h = hit { return h }
        let r = normWordOf(w)
        SubsM.memoLock.lock()
        if legacy {
            if SubsM.memoLegacy.count > 20000 { SubsM.memoLegacy.removeAll() }
            SubsM.memoLegacy[w] = r
        } else {
            if SubsM.memo.count > 20000 { SubsM.memo.removeAll() }
            SubsM.memo[w] = r
        }
        SubsM.memoLock.unlock()
        return r
    }

    // MARK: helpers on normalized words

    /// JS `s.length`.
    static func len(_ s: String) -> Int { s.utf16.count }

    /// JS `s.slice(from)`, for a cut that falls between two letters (the prefix letters are all in the BMP).
    static func tail(_ u: [UInt16], from: Int) -> String { String(decoding: u[from...], as: UTF16.self) }

    static func isPrefixUnit(_ u: UInt16) -> Bool {
        guard let c = Unicode.Scalar(u) else { return false }
        return prefixLetters.contains(c)
    }

    static func isHebrewStart(_ s: String) -> Bool {
        guard let f = s.unicodeScalars.first else { return false }
        return f.value >= 0x0590 && f.value <= 0x05FF
    }

    static func isPrefixLetter(_ u: Unicode.Scalar) -> Bool { prefixLetters.contains(u) }

    /// JS `s.split(/[-־]+/)`: the pieces between runs of hyphens and maqafs, the empty ones at the edges kept.
    static func splitDash(_ s: String) -> [String] {
        var out: [String] = []
        var cur: [Unicode.Scalar] = []
        var inRun = false
        for u in s.unicodeScalars {
            if u == "-" || u == "\u{05BE}" {
                if !inRun { out.append(String(subsScalars: cur)); cur = []; inRun = true }
            } else {
                inRun = false
                cur.append(u)
            }
        }
        out.append(String(subsScalars: cur))
        return out
    }

    static func hasDash(_ s: String) -> Bool { s.unicodeScalars.contains { $0 == "-" || $0 == "\u{05BE}" } }

    /// The forms of a token that count as a bleeped word: itself, and without one or two Hebrew prefix letters.
    static func forms(_ norm: String) -> [String] {
        var out = [norm]
        let s = Array(norm.utf16)
        if isHebrewStart(norm) {
            if s.count > 2 && isPrefixUnit(s[0]) { out.append(tail(s, from: 1)) }
            if s.count > 3 && isPrefixUnit(s[0]) && isPrefixUnit(s[1]) { out.append(tail(s, from: 2)) }
        }
        return out
    }

    /// [forms] with up to five prefix letters off, for the exact text of a bleeped word.
    static func hitForms(_ norm: String) -> [String] {
        var out = forms(norm)
        let s = Array(norm.utf16)
        if isHebrewStart(norm) {
            var k = 2
            while k < 5 && s.count > k + 2 && (0...k).allSatisfy({ isPrefixUnit(s[$0]) }) {
                k += 1
                out.append(tail(s, from: k))
            }
        }
        return out
    }

    /// What a token must match to count as a bleeped word of [text]: its normalized text (a word with no letters: itself).
    func keyOf(_ text: String) -> String {
        let n = normWord(text)
        return n.isEmpty ? "raw:" + SubsM.jsTrim(text) : n
    }

    /// Whether [token] is a bleeped word with the [keys]. A token joined with a hyphen or a maqaf counts by each part.
    func hit(_ token: String, _ keys: Set<String>) -> Bool {
        hitN(normWord(token), token, keys)
    }

    func hitN(_ n: String, _ token: String, _ keys: Set<String>) -> Bool {
        if n.isEmpty { return keys.contains("raw:" + SubsM.jsTrim(token)) }
        var parts = [n]
        for p in SubsM.splitDash(n) {
            let q = normWord(p)
            if !q.isEmpty { parts.append(q) }
        }
        for p in parts {
            for f in SubsM.hitForms(p) where keys.contains(f) { return true }
        }
        return false
    }

    /// JS `trim()`.
    static func jsTrim(_ s: String) -> String {
        let u = Array(s.utf16)
        var a = 0, b = u.count
        while a < b && SubsAlign.isJSSpace(u[a]) { a += 1 }
        while b > a && SubsAlign.isJSSpace(u[b - 1]) { b -= 1 }
        return String(decoding: u[a..<b], as: UTF16.self)
    }

    // MARK: near, looks like, edit distance

    /// Whether [a] looks like a respelling of [b]: not the same, and they start alike (3 letters, or the shorter one whole).
    static func near(_ a: String, _ b: String) -> Bool {
        // UTF-16 units compared as numbers (a cut between the halves of a pair is never turned into a string).
        let x = Array(a.utf16), y = Array(b.utf16)
        if x.isEmpty || y.isEmpty || x == y { return false }
        let n = min(3, x.count, y.count)
        return Array(x[0..<n]) == Array(y[0..<n])
    }

    /// A respelling that counts for alignment: near, and not for the shortest words.
    static func alignNear(_ a: String, _ b: String) -> Bool {
        min(len(a), len(b)) >= 3 && near(a, b)
    }

    private static let fin: [Unicode.Scalar: Unicode.Scalar] = ["ך": "כ", "ם": "מ", "ן": "נ", "ף": "פ", "ץ": "צ"]

    static func fold(_ s: String) -> String {
        if !s.unicodeScalars.contains(where: { fin[$0] != nil }) { return s }
        return String(subsScalars: s.unicodeScalars.map { fin[$0] ?? $0 })
    }

    static func editDistance(_ a: String, _ b: String) -> Int {
        let x = a.subsScalars, y = b.subsScalars
        var prev2: [Int] = []
        var prev = Array(0...y.count)
        if x.isEmpty { return y.count }
        for i in 1...x.count {
            var cur = [i]
            if y.count >= 1 {
                for j in 1...y.count {
                    var v = min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (x[i - 1] == y[j - 1] ? 0 : 1))
                    if i > 1 && j > 1 && x[i - 1] == y[j - 2] && x[i - 2] == y[j - 1] { v = min(v, prev2[j - 2] + 1) }
                    cur.append(v)
                }
            }
            prev2 = prev
            prev = cur
        }
        return prev[y.count]
    }

    static func partLooksLike0(_ p0: String, _ w0: String, tight: Bool = false) -> Bool {
        let p = fold(p0), w = fold(w0)
        if near(p, w) && (len(w) > 1 || len(p) <= 2) { return true }
        if len(p) < 2 || len(w) < 2 { return false }
        let lim = (len(w) >= 4 && !tight) ? 2 : 1
        // `[...p].length`: code points, not UTF-16 units (and the edit distance is by code point too).
        return abs(p.unicodeScalars.count - w.unicodeScalars.count) <= lim && editDistance(p, w) <= lim
    }

    /// [forms], without the prefix-less ones under 3 letters.
    static func longForms(_ norm: String) -> [String] {
        var fs = forms(norm)
        let s = Array(norm.utf16)
        if s.count > 4 && isHebrewStart(norm) && (0...2).allSatisfy({ isPrefixUnit(s[$0]) }) {
            fs.append(tail(s, from: 3))
            if s.count > 6 && isPrefixUnit(s[3]) {
                fs.append(tail(s, from: 4))
                if s.count > 7 && isPrefixUnit(s[4]) { fs.append(tail(s, from: 5)) }
            }
        }
        if fs.count == 1 { return fs }
        return fs.enumerated().filter { $0.offset == 0 || len($0.element) >= 3 }.map { $0.element }
    }

    static func formsLookLike(_ ps: [String], _ ws: [String]) -> Bool {
        for (i, a) in ps.enumerated() {
            for (j, b) in ws.enumerated() where partLooksLike0(a, b, tight: i > 0 || j > 0) { return true }
        }
        return false
    }

    private static let possessiveMarks: Set<Unicode.Scalar> = Set("'\u{2019}\u{2018}`\u{00B4}\u{2032}\u{201B}\u{FF02}\u{FF07}".unicodeScalars)
    private static let possessiveMarksLegacy: Set<Unicode.Scalar> = Set("'\u{2019}".unicodeScalars)

    /// [p] without a possessive "'s" at its end (the same string when it has none).
    func withoutPossessive(_ p: String) -> String {
        let s = p.subsScalars
        guard s.count >= 2, s[s.count - 1] == "s" else { return p }
        let marks = legacy ? SubsM.possessiveMarksLegacy : SubsM.possessiveMarks
        guard marks.contains(s[s.count - 2]) else { return p }
        return String(subsSlice: s[0..<(s.count - 2)])
    }

    func partLooksLike(_ p: String, _ w: String) -> Bool {
        let wf = SubsM.longForms(w)
        if SubsM.formsLookLike(SubsM.longForms(p), wf) { return true }
        let q = withoutPossessive(p)
        return q != p && (q == w || SubsM.formsLookLike(SubsM.longForms(q), wf))
    }

    func looksLikeN(_ n: String, _ w: String) -> Bool {
        if w.isEmpty { return false }
        var parts = [n]
        if SubsM.hasDash(n) { parts += SubsM.splitDash(n).map { normWord($0) } }
        return parts.contains { partLooksLike($0, w) }
    }

    func looksLike(_ token: String, _ w: String) -> Bool { looksLikeN(normWord(token), w) }

    func heardAs(_ x: String, _ heard: Set<String>, _ keys: Set<String>) -> Bool {
        if heard.contains(x) { return true }
        let fs = SubsM.forms(x)
        return !fs.contains(where: { keys.contains($0) }) && fs.contains(where: { heard.contains($0) })
    }

    /// Whether the normalized token or part [n] is a word heard as is: itself, without a Hebrew prefix, or without a possessive.
    func isHeard(_ n: String, _ heard: Set<String>, _ keys: Set<String>) -> Bool {
        if heard.isEmpty { return false }
        let q = withoutPossessive(n)
        return heardAs(n, heard, keys) || (q != n && heardAs(q, heard, keys))
    }

    // MARK: alignment helpers

    struct TokenInfo {
        var key: String
        var forms: Set<String>
        var norm: String
        var parts: [String]
    }

    /// What a token is as compared; its forms are the ones `hit` accepts.
    func tokenInfo(_ token: String) -> TokenInfo {
        let norm = normWord(token)
        var fs = Set<String>()
        if norm.isEmpty {
            fs.insert("raw:" + SubsM.jsTrim(token))
        } else {
            var ps = [norm]
            for p in SubsM.splitDash(norm) {
                let q = normWord(p)
                if !q.isEmpty { ps.append(q) }
            }
            for p in ps { for f in SubsM.forms(p) { fs.insert(f) } }
        }
        let parts = SubsM.splitDash(norm).map { normWord($0) }.filter { !$0.isEmpty && $0 != norm }
        return TokenInfo(key: keyOf(token), forms: fs, norm: norm, parts: parts)
    }

    /// How a token's text goes with a word's text: 3 the same, 2 a prefix or maqaf form of it, 1 a near respelling, 0 not at all.
    static func pairScore(_ t: TokenInfo, _ wKey: String, _ wNorm: String) -> Int {
        if t.key == wKey { return 3 }
        if t.forms.contains(wKey) { return 2 }
        if wNorm.isEmpty { return 0 }
        for p in [t.norm] + t.parts where !p.isEmpty && alignNear(p, wNorm) { return 1 }
        return 0
    }
}
