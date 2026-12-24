// The time estimate on the setup screen: web/src/lib/batch.ts `videoMs` with the web's starting speeds. This device does
// not learn its speeds yet (the web's batchspeed.ts is not ported), so the text says "about".
import Foundation

enum BatchTime {
    struct Speeds {
        var analysis = 1.2
        var render = 0.7
        var subs = 0.8
    }

    private static func clamp(_ v: Double, _ a: Double, _ b: Double) -> Double { return min(b, max(a, v)) }

    /// Estimated working time of one video of `ms` milliseconds, in ms.
    static func videoMs(_ ms: Double, _ s: TemplateSettings, _ sp: Speeds = Speeds()) -> Double {
        let analysis = ms * clamp(sp.analysis, 0.1, 20)
        let first = s.blurOff ? ms * 0.02 : analysis
        let render = (s.blurOff ? ms * 0.6 : analysis) * clamp(sp.render, 0.2, 5)
        var extra = 0.0
        if s.createSubs { extra += ms * clamp(sp.subs, 0.05, 10) }
        if s.loud || s.denoise > 0 || s.enhance || s.voice != .none { extra += ms * 0.05 }
        if s.cutSilences { extra += ms * 0.03 }
        if s.background.fill != .none && s.background.key == .person { extra += (s.blurOff ? ms : analysis) * 0.5 }
        if s.stabilize > 0 && s.blurOff { extra += ms * 0.4 }
        return first + render + extra + 4000
    }

    /// How long the videos of `durations` (seconds) take, in ms.
    static func totalMs(_ durations: [Double], _ s: TemplateSettings) -> Double {
        return durations.reduce(0) { $0 + videoMs($1 * 1000, s) }
    }

    /// "About 3 minutes" (web `estimateText`).
    static func text(_ ms: Double) -> String {
        let min = max(1, Int((ms / 60000).rounded(.up)))
        if min < 60 { return min == 1 ? L.s("כדקה") : L.s("כ-%d דקות", min) }
        return L.s("כ-%@ שעות", String(format: "%d:%02d", min / 60, min % 60))
    }
}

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
