// The speech model of a batch (the time estimate is in BatchMath.swift).
import Foundation

/// The speech model a template's subtitles need (the batch never downloads by itself).
enum BatchSpeech {
    static func variant(for s: TemplateSettings) -> SubsVariant? {
        guard TemplateApply.subtitlesWanted(s) else { return nil }
        let code = SubsLang.speechCode(TemplateSettings.languageCode(s.language))
        let family: SubsModelFamily = code == SubsLang.hebrew ? .hebrew : .multilingual
        var tier = SubsTierRules.defaultTier(family)
        if let raw = UserDefaults.standard.string(forKey: "subs.tier.\(family.rawValue)"), let t = SubsTier(rawValue: raw),
           SubsVariant.of(family, t) != nil {
            tier = t
        }
        return SubsVariant.of(family, tier)
    }

    /// nil: nothing to download (no subtitles, or the model is there). (The store's `refresh()` is the caller's: not from a view's body.)
    static func missing(for s: TemplateSettings) -> SubsVariant? {
        guard let v = variant(for: s) else { return nil }
        return SubsModelStore.shared.isReady(v) ? nil : v
    }

    /// MB, rounded up.
    static func megabytes(_ v: SubsVariant) -> Int {
        return Int((Double(SubsModelStore.shared.expectedSize(v)) / 1_000_000).rounded(.up))
    }
}
