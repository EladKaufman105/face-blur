// String lookup by Hebrew text, the way the web does it (web/src/i18n.ts: the Hebrew is the key, the English the
// value). `L.s("בחר סרטון")` is Hebrew in Hebrew and the English value in English.
//
// Where the English lives: every feature has its OWN table, a static dictionary in its own file
// (ShellStrings.swift, Features/Faces/FacesStrings.swift ...). A table is added to the ONE list below, a line
// each. The older enum API (`K`, `settings.t(.key)`) keeps working, and its pairs are found by `L.s` too.
//
// A Hebrew key that has no English falls back to the Hebrew (never a crash). StringsTests checks every table
// (no empty values, same %-placeholders, no key with two different English texts) and scans the Swift sources
// for the Hebrew keys passed to `L.s` that no table has.
import Foundation

extension L {
    /// All feature tables. One line per feature; the order does not matter.
    static let tables: [[String: String]] = [
        ShellStrings.en,
        SettingsStrings.en,
        FacesStrings.en,
        SubsStrings.en,
        SoundStrings.en,
        PictureStrings.en,
        CutStrings.en,
        TemplateStrings.en,
        BatchStrings.en,
        LicencesStrings.en,
        AndroidStrings.en,
        ExportStrings.en,
    ]

    /// Hebrew -> English over every table and the enum's pairs.
    static let english: [String: String] = {
        var out: [String: String] = [:]
        for (_, pair) in table {
            out[pair.he] = pair.en
        }
        for t in tables {
            for (he, en) in t { out[he] = en }
        }
        return out
    }()

    static func s(_ he: String, in lang: AppLanguage) -> String {
        if lang == .he { return he }
        return english[he] ?? he
    }

    /// The text for the current language.
    static func s(_ he: String) -> String {
        s(he, in: current)
    }

    /// The text for the current language with `%d` / `%@` filled in.
    static func s(_ he: String, _ args: CVarArg...) -> String {
        String(format: s(he, in: current), locale: current.locale, arguments: args)
    }
}
