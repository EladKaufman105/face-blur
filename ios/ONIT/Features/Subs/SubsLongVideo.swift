// When a subtitle run is long enough to warn about and when it is refused (Android `LongVideoPolicy`), and which model the
// panel starts on (Android `HebrewOffer`). Pure but for the learned speed kept in UserDefaults.
import Foundation

enum SubsLongVideo {
    static let warnMin = 10
    static let maxAudioHours = 4
    static let maxEstimateHours = 5
    static let overhead = 1.03
    static let decodePerSec = 0.02

    enum Verdict: Equatable {
        case go
        /// Long: ask first.
        case warn(audioSec: Int, estimateSec: Int)
        /// The sound is longer than the limit.
        case tooLong(audioSec: Int, limitSec: Int)
        /// The run would take longer than the limit on this device.
        case tooSlow(audioSec: Int, limitSec: Int)

        var isRefused: Bool {
            switch self {
            case .tooLong, .tooSlow: return true
            case .go, .warn: return false
            }
        }
    }

    /// Seconds the whole run takes, at `speed` seconds of work per second of sound.
    static func estimateSec(audioSec: Int, speed: Double) -> Int {
        Int((Double(audioSec) * speed * overhead + Double(audioSec) * decodePerSec).rounded())
    }

    static func minutes(_ sec: Int) -> Int { max(1, (sec + 30) / 60) }

    static func check(audioSec: Int, speed: Double) -> Verdict {
        let est = estimateSec(audioSec: audioSec, speed: speed)
        if audioSec > maxAudioHours * 3600 { return .tooLong(audioSec: audioSec, limitSec: maxAudioHours * 3600) }
        if est > maxEstimateHours * 3600 {
            let per = Double(est) / Double(max(1, audioSec))
            return .tooSlow(audioSec: audioSec, limitSec: Int(Double(maxEstimateHours * 3600) / per))
        }
        return est >= warnMin * 60 ? .warn(audioSec: audioSec, estimateSec: est) : .go
    }

    /// "5 h 10 min", "3 h", "40 min" (rounded to the minute).
    static func durText(_ sec: Int) -> String {
        let total = (sec + 30) / 60
        let h = total / 60, m = total % 60
        if h == 0 { return L.s("%d דק׳", m) }
        return m == 0 ? L.s("%d ש׳", h) : L.s("%d ש׳ ו-%d דק׳", h, m)
    }

    /// Why a run is refused (nil: it is not).
    static func refusal(_ v: Verdict) -> String? {
        switch v {
        case .tooLong(let audio, let limit):
            return L.s("הסרטון הוא %@. המקסימום ליצירת כתוביות הוא כ-%@.", durText(audio), durText(limit))
        case .tooSlow(let audio, let limit):
            return L.s("הסרטון הוא %@. במכשיר הזה אפשר ליצור כתוביות לכ-%@ לכל היותר.", durText(audio), durText(limit))
        case .go, .warn:
            return nil
        }
    }

    // MARK: speed

    /// Android's guess until a run has measured its own, times the file's size factor (on i8mm, Accurate reads faster:
    /// Android's `TierRules.I8MM_ACCURATE_FACTOR`).
    static func guessedSpeed(_ tier: SubsTier, i8mm: Bool = false) -> Double {
        switch tier {
        case .standard: return 0.6
        case .accurate: return 0.6 * (i8mm ? 0.48 : 1.3)
        case .fast: return 0.6 * 0.35
        }
    }

    private static func key(_ v: SubsVariant) -> String { "subs.speed." + v.fileName }

    static func learnedSpeed(_ v: SubsVariant) -> Double? {
        let s = UserDefaults.standard.double(forKey: key(v))
        return s > 0 ? s : nil
    }

    static func speed(_ v: SubsVariant) -> Double { learnedSpeed(v) ?? guessedSpeed(v.tier, i8mm: SubsCpu.i8mm) }

    static func learn(_ v: SubsVariant, seconds: Double, audioSec: Double) {
        guard audioSec > 20, seconds > 1 else { return }
        UserDefaults.standard.set(min(20, max(0.02, seconds / audioSec)), forKey: key(v))
    }
}

/// Which model the panel starts on, and when the Hebrew model is offered (Android `HebrewOffer`).
enum SubsHebrewOffer {
    static let snoozeDays = 14

    /// Hebrew picked, or "automatic" in the Hebrew app.
    static func resolvesToHebrew(_ pick: String, appIsHebrew: Bool) -> Bool {
        pick == SubsLang.hebrew || (pick == SubsLang.auto && appIsHebrew)
    }

    /// Arabic or Persian picked: speech the Hebrew model does not write (it writes Hebrew, and English when asked).
    static func needsMultilingual(_ pick: String) -> Bool {
        pick != SubsLang.auto && pick != SubsLang.hebrew && pick != SubsLang.english
    }

    static func defaultFamily(hebrewReady: Bool, multilingualReady: Bool, remembered: SubsModelFamily?, hebrewSpeech: Bool) -> SubsModelFamily {
        if remembered == .multilingual && multilingualReady && !hebrewSpeech { return .multilingual }
        if hebrewReady { return .hebrew }
        return multilingualReady ? .multilingual : .hebrew
    }

    static func shouldShow(hebrewSpeech: Bool, hebrewReady: Bool, hebrewSelected: Bool, inProgress: Bool,
                           snoozedUntil: Double, now: Double) -> Bool {
        if !hebrewSpeech || hebrewReady || hebrewSelected { return false }
        return inProgress || snoozedUntil <= now
    }
}
