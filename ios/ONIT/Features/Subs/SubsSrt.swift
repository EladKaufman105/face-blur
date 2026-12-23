// SRT import and export, and the language of a text: web/src/lib/subtitles.ts (parseSrt, toSrt), Android A/subs/Srt.kt
// (file naming by language) and A/subs/SubLanguages.kt (scriptLang, speech languages).
import Foundation

enum SubsLang {
    static let hebrew = "he", english = "en", arabic = "ar", persian = "fa", auto = "auto"

    /// (code for the model, label), as the web's LANGUAGES: automatic, Hebrew, Arabic, English, Persian.
    static let speech: [(code: String, label: String)] = [
        (auto, "אוטומטי"), (hebrew, "עברית"), (arabic, "ערבית"), (english, "אנגלית"), (persian, "פרסית"),
    ]

    static func speechCode(_ pick: String?) -> String {
        if let p = pick, speech.contains(where: { $0.code == p }) { return p }
        return auto
    }

    static func isRtl(_ lang: String) -> Bool { lang == hebrew || lang == arabic || lang == persian }

    private static func isHebrewLetter(_ u: Unicode.Scalar) -> Bool { u.value >= 0x05D0 && u.value <= 0x05EA }

    private static let arabicRanges: [ClosedRange<UInt32>] = [
        0x0620...0x064A, 0x066E...0x06D3, 0x06FA...0x06FF, 0x0750...0x077F, 0x08A0...0x08FF, 0xFB50...0xFBB1, 0xFBD3...0xFD3D,
        0xFD50...0xFD8F, 0xFD92...0xFDC7, 0xFDF0...0xFDFB, 0xFE70...0xFE74, 0xFE76...0xFEFC,
    ]

    private static func isArabicLetter(_ u: Unicode.Scalar) -> Bool {
        u.subsIsLetter && arabicRanges.contains { $0.contains(u.value) }
    }

    private static func isLatinLetter(_ u: Unicode.Scalar) -> Bool {
        (u.value >= 0x61 && u.value <= 0x7A) || (u.value >= 0x41 && u.value <= 0x5A)
    }

    private static let persianLetters = Set("پچژگکی".unicodeScalars)

    /// "he", "ar", "fa" or "en" by which script most of the letters are in (Arabic script with any Persian-only letter
    /// is Persian); "" for text without letters of these scripts.
    static func scriptLang(_ text: String) -> String {
        var heb = 0, ara = 0, lat = 0
        var fa = false
        for u in text.unicodeScalars {
            if isHebrewLetter(u) { heb += 1 } else if isArabicLetter(u) { ara += 1; if persianLetters.contains(u) { fa = true } } else if isLatinLetter(u) { lat += 1 }
        }
        if heb == 0 && ara == 0 && lat == 0 { return "" }
        if heb >= ara && heb >= lat { return hebrew }
        if ara >= lat { return fa ? persian : arabic }
        return english
    }

    /// Whether the text starts with a right-to-left letter (the first letter decides).
    static func isRtlText(_ text: String) -> Bool {
        for u in text.unicodeScalars {
            if isHebrewLetter(u) || isArabicLetter(u) { return true }
            if isLatinLetter(u) { return false }
        }
        return false
    }

    /// The speech language to tell the model: Hebrew model -> "he"; multilingual -> the pick.
    static func whisperCode(_ code: String) -> String { speechCode(code) }
}

enum SubsSrt {
    private static func ms(_ t: Double) -> Int { max(0, Int((t * 1000).rounded())) }

    static func time(_ t: Double) -> String {
        let v = ms(t)
        let h = v / 3_600_000, m = (v / 60_000) % 60, s = (v / 1000) % 60
        return String(format: "%02d:%02d:%02d,%03d", h, m, s, v % 1000)
    }

    /// SubRip text of the cues (as the web's toSrt; the cues are numbered in the order given).
    static func format(_ cues: [SubsCue]) -> String {
        cues.enumerated().map { (i, c) in "\(i + 1)\n\(time(c.start)) --> \(time(c.end))\n\(c.text)\n" }.joined(separator: "\n")
    }

    private static let timesRe = try! NSRegularExpression(pattern: "(\\d+):(\\d+):(\\d+)[,.](\\d+)\\s*-->\\s*(\\d+):(\\d+):(\\d+)[,.](\\d+)")
    private static let blockRe = try! NSRegularExpression(pattern: "\\n\\s*\\n")
    private static let tagRe = try! NSRegularExpression(pattern: "<[^>]+>")

    private static func seconds(_ h: String, _ m: String, _ s: String, _ f: String) -> Double? {
        guard let hh = Double(h), let mm = Double(m), let ss = Double(s) else { return nil }
        var frac = f
        while frac.count < 3 { frac += "0" }
        guard let ff = Double(String(frac.prefix(3))) else { return nil }
        if hh > 99_999 || mm > 99_999_999 || ss > 99_999_999_999 { return nil }
        return hh * 3600 + mm * 60 + ss + ff / 1000
    }

    /// Subtitles from SRT text (times in seconds; HTML-like tags dropped; lines joined with a space), sorted by start.
    /// Ids start at `firstID`. A subtitle imported from a file has no words.
    static func parse(_ text: String, firstID: Int) -> [SubsCue] {
        var s = text
        if s.hasPrefix("\u{FEFF}") { s.removeFirst() }
        s = s.replacingOccurrences(of: "\r", with: "")
        let ns = s as NSString
        // Split at blank lines.
        var blocks: [String] = []
        var last = 0
        for m in blockRe.matches(in: s, range: NSRange(location: 0, length: ns.length)) {
            blocks.append(ns.substring(with: NSRange(location: last, length: m.range.location - last)))
            last = m.range.location + m.range.length
        }
        blocks.append(ns.substring(from: last))
        var out: [SubsCue] = []
        var id = firstID
        for block in blocks {
            let lines = block.split(separator: "\n", omittingEmptySubsequences: false).map(String.init).filter { !SubsM.jsTrim($0).isEmpty }
            guard let k = lines.firstIndex(where: { $0.contains("-->") }) else { continue }
            let line = lines[k] as NSString
            guard let m = timesRe.firstMatch(in: lines[k], range: NSRange(location: 0, length: line.length)) else { continue }
            func g(_ i: Int) -> String { line.substring(with: m.range(at: i)) }
            let rest = lines[(k + 1)...].joined(separator: "\n")
            let bodyNS = rest as NSString
            let stripped = tagRe.stringByReplacingMatches(in: rest, range: NSRange(location: 0, length: bodyNS.length), withTemplate: "")
            let body = SubsM.jsTrim(stripped)
            if body.isEmpty { continue }
            guard let a = seconds(g(1), g(2), g(3), g(4)), let b = seconds(g(5), g(6), g(7), g(8)) else { continue }
            if b > a {
                out.append(SubsCue(id: id, start: a, end: b, text: body.replacingOccurrences(of: "\n", with: " ")))
                id += 1
            }
        }
        return out.sorted { $0.start < $1.start }
    }

    /// The language in the file's name: the script most of the subtitles' text is in; else `fallback`.
    static func tag(_ cues: [SubsCue], fallback: String = "he") -> String {
        var counts: [String: Int] = [:]
        var order: [String] = []
        for c in cues.sorted(by: { $0.start < $1.start }) {
            let l = SubsLang.scriptLang(c.text)
            if l.isEmpty { continue }
            if counts[l] == nil { order.append(l) }
            counts[l, default: 0] += 1
        }
        var best: String? = nil
        for l in order where best == nil || counts[l]! > counts[best!]! { best = l }
        return best ?? fallback
    }

    /// "<video name>.<language>.srt" (Android); the unmasked copy for editing is "<video name>-unmasked.<language>.srt".
    static func fileName(base: String, cues: [SubsCue], unmasked: Bool = false) -> String {
        "\(base)\(unmasked ? "-unmasked" : "").\(tag(cues)).srt"
    }
}
