// Translating the subtitles: what is sent, what is kept, and when a translation may show. Pure logic, behind the protocol
// `SubsTranslating` (Apple's on-device Translation framework in the app: SubsTranslateApple.swift; a fake in the tests).
// Ported from web/src/lib/translate.ts (guessLang, autoTarget), web/src/lib/subtitles.ts (shownText, trVisible, mergeCues) and
// web/src/ui/EditorTabs.tsx (TranslateCard.go), Android A/subs/SubLanguages.kt (`target`) and A/edit/EditModel.kt (`translationShown`).
//
// PRIVACY (docs/parity.md, "translation of a subtitle with bleeped words"):
//  - the text handed to the translator is the MASKED text of the whole line, as the video shows it, ALWAYS (also when the
//    project shows bleeped words as said: stricter than the web). A line the mask cannot vouch for (`SubsDerived.warned`) is not
//    translated at all;
//  - that masked text is kept with the translation (`SubsCue.trm`); the translation shows only while it is exactly what the line
//    shows now (`trVisible`). One typed by hand, an old one, or one over text that was edited or bleeped since is hidden (kept,
//    not deleted), in the preview, the burned-in video and the SRT files.
import Foundation

enum SubsTranslateStage: Equatable {
    case download
    case translate
}

/// Translates texts between two languages (codes "he", "en", "ar", "fa"). Every text is non-blank and in the same language.
protocol SubsTranslating {
    func translate(_ texts: [String], from: String, to: String, progress: @escaping (SubsTranslateStage, Double) -> Void) async throws -> [String]
}

enum SubsTranslateError: Error, Equatable {
    /// This iOS has no on-device translation (before iOS 18).
    case needsNewerOS
    /// The pair (even through English) is not one the device translates.
    case unavailable
    /// No screen that the system's translation needs took the request.
    case interrupted
    case failed(String)
}

/// What the device says about a language pair.
enum SubsPairStatus: Equatable {
    case installed, supported, unsupported, unknown
}

struct SubsTranslateInput: Equatable {
    let id: Int
    let text: String
}

struct SubsTranslation: Equatable {
    let tr: String
    /// The masked text it was made from.
    let source: String
}

enum SubsTranslate {
    /// The languages translation works between, in the web's order (`LANG_NAMES`).
    static let languages: [(code: String, name: String)] = [("he", "עברית"), ("en", "אנגלית"), ("ar", "ערבית"), ("fa", "פרסית")]
    static var codes: [String] { languages.map { $0.code } }

    // MARK: languages

    /// The language of `text` from its letters (web `guessLang`): Hebrew, Persian, Arabic, else English.
    static func guessLang(_ text: String) -> String {
        let persian: Set<UInt32> = [0x067E, 0x0686, 0x0698, 0x06AF, 0x06A9, 0x06CC] // پ چ ژ گ ک ی
        var hasArabic = false, hasPersian = false
        for u in text.unicodeScalars {
            if u.value >= 0x0590 && u.value <= 0x05FF { return "he" }
            if persian.contains(u.value) { hasPersian = true }
            if u.value >= 0x0600 && u.value <= 0x06FF { hasArabic = true }
        }
        return hasPersian ? "fa" : (hasArabic ? "ar" : "en")
    }

    /// Where "automatic" goes (web `autoTarget`): English, and English to Hebrew.
    static func autoTarget(_ from: String) -> String { from == "en" ? "he" : "en" }

    /// The language the subtitles are in: the one the speech was recognized in when it is one of the four, else from the letters.
    static func sourceLanguage(_ s: SubsEdit) -> String {
        if codes.contains(s.language) { return s.language }
        return guessLang(s.cues.map { $0.text }.joined(separator: " "))
    }

    /// What the subtitles are translated into: `pick` (one of the four, not the source), else automatic.
    static func target(from: String, pick: String?) -> String {
        if let p = pick, codes.contains(p), p != from { return p }
        return autoTarget(from)
    }

    /// The steps from `from` to `to`: none when they are the same, one when the device translates the pair, two through English
    /// when it does not but does both halves (as Android's ML Kit does); nil when it cannot. An unknown status counts as possible.
    static func route(from: String, to: String, status: (String, String) -> SubsPairStatus) -> [(String, String)]? {
        if from == to { return [] }
        if status(from, to) != .unsupported { return [(from, to)] }
        if from != "en" && to != "en" && status(from, "en") != .unsupported && status("en", to) != .unsupported {
            return [(from, "en"), ("en", to)]
        }
        return nil
    }

    // MARK: what is sent

    /// The lines to translate, in time order, each as the video shows it (masked), and the lines left out because the mask cannot
    /// vouch for their text (a bleeped word may still be in it). Nothing but masked text ever leaves this function.
    static func inputs(_ s: SubsEdit, cutRanges: [TimeSpan]) -> (items: [SubsTranslateInput], skipped: [Int]) {
        let d = SubsDerived.of(s, cutRanges: cutRanges)
        var items: [SubsTranslateInput] = []
        var skipped: [Int] = []
        let ordered = s.cues.enumerated().sorted { $0.element.start != $1.element.start ? $0.element.start < $1.element.start : $0.offset < $1.offset }
        for (_, c) in ordered {
            if d.warned.contains(c.id) { skipped.append(c.id); continue }
            items.append(SubsTranslateInput(id: c.id, text: d.masked[c.id] ?? c.text))
        }
        return (items, skipped)
    }

    /// What the web's card would send for the same lines (the web's own rule: masked only while the mask is on). Only for the
    /// parity test; the app uses `inputs`.
    static func webInputs(_ s: SubsEdit, maskOn: Bool, cutRanges: [TimeSpan] = []) -> [String] {
        let orph = SubsAlign.orphansOf(s.cues, s.bleepedSet)
        let ordered = s.cues.enumerated().sorted { $0.element.start != $1.element.start ? $0.element.start < $1.element.start : $0.offset < $1.offset }
        return ordered.map { maskOn ? SubsAlign.maskCue($0.element, words: s.words, bleeped: s.bleepedSet, orphans: orph,
                                                      cutCovers: SubsCutMap.coversFunction(cutRanges)) : $0.element.text }
    }

    // MARK: running

    /// Translates every item through `steps` (a blank text stays blank and is never sent). The result is in the items' order.
    static func translate(_ items: [SubsTranslateInput], steps: [(String, String)], translator: SubsTranslating,
                          progress: @escaping (SubsTranslateStage, Double) -> Void) async throws -> [SubsTranslation] {
        let live = items.indices.filter { !SubsM.jsTrim(items[$0].text).isEmpty }
        var current = live.map { items[$0].text }
        if !current.isEmpty {
            for (n, step) in steps.enumerated() {
                if Task.isCancelled { throw CancellationError() }
                let part = Double(n), whole = Double(steps.count)
                let out = try await translator.translate(current, from: step.0, to: step.1) { stage, p in
                    progress(stage, (part + min(1, max(0, p))) / whole)
                }
                guard out.count == current.count else { throw SubsTranslateError.failed("count") }
                current = out
            }
        }
        var result = items.map { SubsTranslation(tr: "", source: $0.text) }
        for (k, i) in live.enumerated() { result[i] = SubsTranslation(tr: current[k], source: items[i].text) }
        return result
    }

    /// Puts the translations in the subtitles (the ones that still exist). The line shows both texts when nothing was shown yet.
    static func apply(_ results: [Int: SubsTranslation], to s: inout SubsEdit) {
        for i in s.cues.indices {
            if let r = results[s.cues[i].id] {
                s.cues[i].tr = r.tr
                s.cues[i].trm = r.source
            }
        }
        if s.style.show == .src { s.style.show = .both }
        s.touch()
    }

    // MARK: what shows

    /// Whether `c`'s translation may show next to `masked` (what the line shows now): it was made from exactly that text
    /// (web `trVisible`).
    /// Stricter than the web: a line with no text can't be checked against its bleeped words, so while the project has any
    /// (`bleeps`) its translation is hidden.
    static func trVisible(_ c: SubsCue, masked: String, bleeps: Bool = true) -> Bool {
        if bleeps && SubsM.jsTrim(c.text).isEmpty && !SubsM.jsTrim(c.tr ?? "").isEmpty { return false }
        return c.tr == nil || c.tr == "" || (c.trm ?? c.text) == masked
    }

    /// What the video shows of `c` (`text`: its text with the bleeped words masked): the text, the translation or both
    /// (web `shownText`).
    static func shownText(_ c: SubsCue, text: String, show: SubsShow?, maskOn: Bool, bleeps: Bool = true) -> String {
        let tr = SubsM.jsTrim(c.tr ?? "")
        guard !tr.isEmpty, let show = show, show != .src else { return text }
        if maskOn && !trVisible(c, masked: text, bleeps: bleeps) { return text }
        return show == .tr ? tr : text + "\n" + tr
    }

    /// The translation of an exported line (its text is already the masked, cut one) when it may show, trimmed; else nil.
    static func visibleTranslation(_ c: SubsCue, maskOn: Bool, bleeps: Bool = true) -> String? {
        let tr = SubsM.jsTrim(c.tr ?? "")
        if tr.isEmpty { return nil }
        if maskOn && !trVisible(c, masked: c.text, bleeps: bleeps) { return nil }
        return tr
    }

    /// The line has a translation that the video does not show because it may carry a bleeped word (the editor says so).
    static func hidden(_ s: SubsEdit, _ c: SubsCue, cutRanges: [TimeSpan]) -> Bool {
        guard s.style.maskBleeped, !(c.tr ?? "").isEmpty else { return false }
        let d = SubsDerived.of(s, cutRanges: cutRanges)
        return !trVisible(c, masked: d.masked[c.id] ?? c.text, bleeps: !s.bleeped.isEmpty)
    }

    /// What "add / complete the translation" translates (Android `translationJobs`): the lines with no translation yet, and
    /// those whose translation is hidden over a bleeped word (they are made again from the masked text). A line that has
    /// a translation that shows is left as it is.
    static func todo(_ s: SubsEdit, cutRanges: [TimeSpan]) -> (missing: Set<Int>, again: Set<Int>) {
        var missing = Set<Int>(), again = Set<Int>()
        for c in s.cues where !SubsM.jsTrim(c.text).isEmpty {
            if SubsM.jsTrim(c.tr ?? "").isEmpty { missing.insert(c.id) } else if hidden(s, c, cutRanges: cutRanges) { again.insert(c.id) }
        }
        return (missing, again)
    }

    /// Whether any line has a translation (maybe empty, waiting to be typed).
    static func has(_ s: SubsEdit) -> Bool { s.cues.contains { $0.tr != nil } }
}
