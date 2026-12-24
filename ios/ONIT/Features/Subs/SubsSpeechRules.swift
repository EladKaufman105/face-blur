// Which speech model file a run uses (Android `TierDefault` in subs/SpeechTiers.kt, and `fitSpeechModel` in
// template/Template.kt with the base model of `MainViewModel.settingsOf`). Pure: what is installed, the RAM and the CPU
// are given.
import Foundation

enum SubsCpu {
    /// The phone has the Arm i8mm instructions (Armv8.6: A15 and newer).
    static let i8mm: Bool = {
        var value: Int32 = 0
        var size = MemoryLayout<Int32>.size
        return sysctlbyname("hw.optional.arm.FEAT_I8MM", &value, &size, nil, 0) == 0 && value != 0
    }()
}

enum SubsTierDefault {
    static let accurateDefaultMinRAM: UInt64 = 5 * 1024 * 1024 * 1024

    /// The Hebrew Accurate file is the default on phones with 5 GiB of RAM or more and i8mm; Standard everywhere else.
    static func defaultTier(_ family: SubsModelFamily, totalRAM: UInt64, i8mm: Bool) -> SubsTier {
        family == .hebrew && i8mm && totalRAM >= accurateDefaultMinRAM ? .accurate : .standard
    }

    /// `variant` runs; `offerFaster`: the file to offer to download (the default is Accurate, only another tier is there).
    struct Pick: Equatable {
        let variant: SubsVariant
        var offerFaster: SubsVariant?
    }

    private static func standard(_ family: SubsModelFamily) -> SubsVariant { SubsVariant.of(family, .standard)! }

    /// What the subtitle panel starts on. `userTier`: the tier the user picked (nil: never). `offered`: what the phone can hold.
    static func pick(_ family: SubsModelFamily, userTier: SubsTier?, totalRAM: UInt64, i8mm: Bool,
                     offered: [SubsVariant], isReady: (SubsVariant) -> Bool) -> Pick {
        if let t = userTier {
            if let v = SubsVariant.of(family, t), offered.contains(v) { return Pick(variant: v) }
            return Pick(variant: standard(family))
        }
        let tier = defaultTier(family, totalRAM: totalRAM, i8mm: i8mm)
        guard let wanted = SubsVariant.of(family, tier), offered.contains(wanted) else { return Pick(variant: standard(family)) }
        if isReady(wanted) { return Pick(variant: wanted) }
        // The default is not on the phone but another offered tier is: run on it; the faster one is offered.
        let installed = [SubsVariant.of(family, .standard), SubsVariant.of(family, .accurate)].compactMap { $0 }
            .first { offered.contains($0) && isReady($0) }
        if let v = installed { return Pick(variant: v, offerFaster: wanted.tier == .accurate ? wanted : nil) }
        return Pick(variant: wanted)
    }

    /// The file a template or a batch run uses: the default rule (never the user's saved tier), an installed file first;
    /// with none installed, Standard (the caller asks for its download).
    static func forBatch(_ family: SubsModelFamily, totalRAM: UInt64, i8mm: Bool, isReady: (SubsVariant) -> Bool) -> SubsVariant {
        // An Accurate file is never run on a phone too small for it, installed or not.
        func ok(_ v: SubsVariant) -> Bool {
            isReady(v) && SubsTierRules.canHold(v, totalRAM: totalRAM, freeBytes: 0, installed: true)
        }
        let tier = defaultTier(family, totalRAM: totalRAM, i8mm: i8mm)
        if let v = SubsVariant.of(family, tier), ok(v) { return v }
        let other = [SubsVariant.of(family, .standard), SubsVariant.of(family, .accurate)].compactMap { $0 }.first(where: ok)
        return other ?? standard(family)
    }

    /// A family counts as on the phone when any of its files is.
    static func anyReady(_ family: SubsModelFamily, isReady: (SubsVariant) -> Bool) -> Bool {
        SubsVariant.all.contains { $0.family == family && isReady($0) }
    }
}

/// The model and the language a template's (or a batch's) subtitles are made with.
enum SubsTemplateSpeech {
    struct Choice: Equatable {
        var family: SubsModelFamily
        /// The language the run decodes ("auto", "he", ...).
        var lang: String
    }

    /// `model`: the template's "HEBREW" / "MULTILINGUAL", or nil. `code`: its language ("auto" when it has none).
    static func choose(model: String?, code: String, appIsHebrew: Bool, hebrewReady: Bool, multilingualReady: Bool) -> Choice {
        var family: SubsModelFamily
        // A language the Hebrew model can't write wins over a template that names that model.
        if model == "HEBREW" && !SubsHebrewOffer.needsMultilingual(code) {
            family = .hebrew
        } else if model == "MULTILINGUAL" {
            family = .multilingual
        } else if SubsHebrewOffer.needsMultilingual(code) || (code == SubsLang.english && multilingualReady) {
            family = .multilingual
        } else if code == SubsLang.hebrew || SubsHebrewOffer.resolvesToHebrew(code, appIsHebrew: appIsHebrew) {
            // Android's base model: the Hebrew one, unless only the multilingual one is there.
            family = hebrewReady || !multilingualReady ? .hebrew : .multilingual
        } else {
            family = multilingualReady || !hebrewReady ? .multilingual : .hebrew
        }
        // `fitSpeechModel`: the model that is there, when it can do the job, instead of a download.
        if family == .hebrew && !hebrewReady && multilingualReady {
            family = .multilingual
        } else if family == .multilingual && !multilingualReady && hebrewReady
                    && SubsHebrewOffer.resolvesToHebrew(code, appIsHebrew: appIsHebrew) {
            family = .hebrew
        }
        if family == .hebrew { return Choice(family: family, lang: code == SubsLang.english ? code : SubsLang.hebrew) }
        // Hebrew was meant: the multilingual model is told so.
        return Choice(family: family, lang: model == "HEBREW" && code == SubsLang.auto ? SubsLang.hebrew : code)
    }
}

extension SubsTemplateSpeech {
    /// The choice for a template's settings, with what is installed.
    static func of(_ s: TemplateSettings, store: SubsModelStore, appIsHebrew: Bool = L.current == .he) -> Choice {
        // A template that names a model but no language speaks the model's (Android `applyTo`).
        let code = s.speechModelLanguage ?? SubsLang.speechCode(TemplateSettings.languageCode(s.language))
        func ready(_ f: SubsModelFamily) -> Bool { SubsTierDefault.anyReady(f) { store.isReady($0) } }
        return choose(model: s.speechModel, code: code, appIsHebrew: appIsHebrew,
                      hebrewReady: ready(.hebrew), multilingualReady: ready(.multilingual))
    }

    static func variant(_ family: SubsModelFamily, store: SubsModelStore) -> SubsVariant {
        SubsTierDefault.forBatch(family, totalRAM: SubsTierRules.totalRAM, i8mm: SubsCpu.i8mm) { store.isReady($0) }
    }
}
