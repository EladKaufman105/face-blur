// Everything a template can set, as plain values: what a video is processed with (web/src/lib/template.ts
// `TemplateSettings`, `currentSettings`, `applyTemplate`, `templateOf`, `blankTemplate`). A template is laid over the
// settings as they stand: what it includes is replaced, the rest stays. Pure, and tested against the web's output.
// TemplateApply.swift maps these settings onto the EditModel.
import Foundation

struct TemplateSettings: Equatable {
    var blurOff = false
    /// The template has a face blur part that sets the look: only then is the faces' look written (a template without one leaves the faces exactly as they are).
    var blurLook = false
    var blurMode: BlurMode = .blur
    var blurStrength = 0.6
    var blurPadding = 1.6
    var sensitive = false
    var fast = false
    var selfie = false
    /// 0...1: more faces blurred, never fewer.
    var sensitivity = 0.0
    var createSubs = false
    /// The speech's language as Whisper names it ("hebrew", "english", "arabic", "persian"); nil: it finds it.
    var language: String? = nil
    /// The speech model the template (or the project) names: "HEBREW" or "MULTILINGUAL"; nil: by the language.
    var speechModel: String?
    /// A template that names a model and no language: the model's own ("he" or "auto").
    var speechModelLanguage: String?
    var translate = false
    var subStyle = TemplateSubStyle.standard
    var splitWords = 0
    var splitChars = 0
    var burn: TemplateBurn = .original
    var saveSrt = true
    var voice: SoundVoiceFx = .none
    var denoise = 0
    var enhance = false
    var loud = false
    var cutSilences = false
    var minPauseMs = 800
    var cutFillers = false
    var background = TemplateBackground.none
    var stabilize = 0
    var aspect: PictureAspect = .original
    var shortSide = 0
    var fps = 0
    var quality: TemplateQuality = .original
    var codec: TemplateVideoCodec = .same
    var watermark = TemplateWatermark.none

    init() {}

    /// Settings with no template and no saved choices: the neutral values (web `currentSettings` with the defaults).
    static func neutral(hebrewUI: Bool) -> TemplateSettings {
        var s = TemplateSettings()
        s.language = hebrewUI ? "hebrew" : nil
        return s
    }

    /// Something is done to the video besides the face blur (so a video without faces is still worth saving).
    var hasProcessing: Bool {
        return createSubs || voice != .none || denoise > 0 || enhance || loud || cutSilences || cutFillers || background.fill != .none || stabilize > 0
    }

    /// The detection mode (extended wins over fast, over selfie).
    var detect: DetectMode {
        if sensitive { return .extended }
        if fast { return .fast }
        if selfie { return .selfie }
        return .normal
    }

    /// The people background is wanted (it needs the people found first).
    var needsPeople: Bool { return background.fill != .none && background.key == .person }

    /// The export does something to the file besides copying it (web batch `worthSaving`).
    var worthSaving: Bool {
        return hasProcessing || aspect != .original || shortSide > 0 || fps > 0 || quality != .original || codec != .same || watermark.isOn
    }

    // MARK: Language names

    static let languageOf: [String: String?] = ["he": "hebrew", "en": "english", "ar": "arabic", "fa": "persian", "auto": nil]
    static let codeOf: [String: String] = ["hebrew": "he", "english": "en", "arabic": "ar", "persian": "fa"]

    /// The app's language code of Whisper's name (nil: it finds it -> "auto").
    static func languageCode(_ whisper: String?) -> String {
        guard let w = whisper else { return "auto" }
        return codeOf[w] ?? "auto"
    }

    /// Whisper's name of the app's language code.
    static func languageName(_ code: String) -> String? {
        if let v = languageOf[code] { return v }
        return nil
    }

    // MARK: Template over settings

    /// Lays `t` over `base`: what the template includes is replaced, the rest stays.
    static func apply(_ t: Template, to base: TemplateSettings) -> TemplateSettings {
        var s = base
        if let b = t.blur {
            s.blurOff = b.none ?? s.blurOff
            s.blurLook = b.none != true
            s.blurMode = b.mode ?? s.blurMode
            s.blurStrength = b.strength ?? s.blurStrength
            s.blurPadding = b.padding ?? s.blurPadding
            // The detection mode, when the part sets it (any key): extended wins over fast, over selfie.
            if b.sensitive != nil || b.fast != nil || b.selfie != nil {
                s.sensitive = b.sensitive == true
                s.fast = b.sensitive != true && b.fast == true
                s.selfie = b.sensitive != true && b.fast != true && b.selfie == true
            }
            if let v = b.sensitivity { s.sensitivity = min(1, max(0, v)) }
        }
        if let p = t.subs {
            s.createSubs = p.create ?? s.createSubs
            if let m = p.model { s.speechModel = m }
            if let l = p.language {
                s.language = languageName(l)
                s.speechModelLanguage = nil
                // A language without a model: the model goes by the language, not by what the project had.
                if p.model == nil { s.speechModel = nil }
            } else if let m = p.model {
                s.speechModelLanguage = m == "HEBREW" ? SubsLang.hebrew : SubsLang.auto
            }
            s.translate = p.translate ?? s.translate
            if var st = p.style {
                st.show = s.subStyle.show
                s.subStyle = st
            }
            s.splitWords = p.splitWords ?? s.splitWords
            s.splitChars = p.splitChars ?? s.splitChars
            s.burn = p.burn ?? s.burn
            s.saveSrt = p.saveSrt ?? s.saveSrt
        }
        if let v = t.voice {
            s.voice = v.voice
            s.denoise = v.denoise
            s.enhance = v.enhance
            s.loud = v.loud
        }
        if let c = t.cuts {
            s.cutSilences = c.silences
            s.minPauseMs = c.minPauseMs
            s.cutFillers = c.fillers
        }
        if let b = t.background { s.background = b }
        if let st = t.stabilize { s.stabilize = min(3, max(0, st)) }
        if let e = t.export {
            s.aspect = e.aspect ?? s.aspect
            s.shortSide = e.shortSide ?? s.shortSide
            s.fps = e.fps ?? s.fps
            s.quality = e.quality ?? s.quality
            s.codec = e.codec ?? s.codec
            s.watermark = e.watermark ?? s.watermark
        }
        return s
    }

    // MARK: Settings to template ("Save as template")

    /// The template made of these settings, with only the `keep` categories.
    func template(id: String, name: String, keep: Set<TemplateCategory>) -> Template {
        var t = Template(id: id, name: name)
        var b = TemplateBlur()
        b.none = blurOff
        b.mode = blurMode
        b.strength = blurStrength
        b.padding = blurPadding
        b.sensitive = sensitive
        b.fast = fast && !sensitive
        if selfie && !sensitive && !fast { b.selfie = true }
        b.sensitivity = sensitivity
        t.blur = b
        var p = TemplateSubs()
        p.create = createSubs
        p.model = speechModel
        p.language = TemplateSettings.languageCode(language)
        p.translate = translate
        var st = subStyle
        st.show = nil
        p.style = st
        p.splitWords = splitWords
        p.splitChars = splitChars
        p.burn = burn
        p.saveSrt = saveSrt
        t.subs = p
        t.voice = TemplateVoice(voice: voice, denoise: denoise, enhance: enhance, loud: loud)
        t.cuts = TemplateCuts(silences: cutSilences, minPauseMs: minPauseMs, fillers: cutFillers)
        t.background = background
        t.stabilize = stabilize
        var e = TemplateExport()
        e.aspect = aspect
        e.shortSide = shortSide
        e.fps = fps
        e.quality = quality
        e.codec = codec
        e.watermark = watermark
        t.export = e
        return t.only(keep)
    }

    /// A template with every category at the neutral values (a new one to edit).
    static func blank(id: String, name: String) -> Template {
        return neutral(hebrewUI: true).template(id: id, name: name, keep: Set(TemplateCategory.allCases))
    }

    /// "New template" in the manager (Android `blankTemplate`): face blur and subtitles, with the Hebrew model.
    static func newTemplate(id: String, name: String) -> Template {
        var t = blank(id: id, name: name).only([.blur, .subs])
        t.subs?.model = "HEBREW"
        return t
    }

    // MARK: A readable form for tests

    /// The settings as JSON, in the shape of the fixture script's `settingsJson` (web/ios/scripts/make_fixtures_template.mjs).
    func json() -> TemplateJSON {
        let o: [(String, TemplateJSON)] = [
            ("blurOff", .bool(blurOff)), ("look", TemplateJSON.obj([("mode", .string(blurMode.rawValue)), ("strength", .number(blurStrength)), ("padding", .number(blurPadding))])),
            ("sensitive", .bool(sensitive)), ("fast", .bool(fast)), ("selfie", .bool(selfie)), ("sensitivity", .number(sensitivity)),
            ("createSubs", .bool(createSubs)), ("language", language.map { TemplateJSON.string($0) } ?? .null), ("translate", .bool(translate)),
            ("subStyle", .string(TemplateCodec.styleToJSON(subStyle))), ("show", .string(subStyle.show ?? "")),
            ("split", TemplateJSON.obj([("words", .num(splitWords)), ("chars", .num(splitChars))])), ("burn", .string(burn.rawValue)), ("saveSrt", .bool(saveSrt)),
            ("voice", .string(voice.rawValue)), ("denoise", .num(denoise)), ("enhance", .bool(enhance)), ("loud", .bool(loud)),
            ("cutSilences", .bool(cutSilences)), ("minPauseMs", .num(minPauseMs)), ("cutFillers", .bool(cutFillers)),
            ("background", TemplateJSON.obj([("fill", .string(background.fill.rawValue)), ("key", .string(background.key.rawValue)), ("color", .string(background.color)),
                                             ("tolerance", .number(background.tolerance)), ("image", background.image.map { TemplateJSON.string($0) } ?? .null)])),
            ("stabilize", .num(stabilize)), ("aspect", .string(aspect.rawValue)), ("shortSide", .num(shortSide)), ("fps", .num(fps)),
            ("quality", .string(quality.rawValue)), ("codec", .string(codec.rawValue)), ("watermark", .string(TemplateCodec.watermarkToJSON(watermark))),
        ]
        return TemplateJSON.obj(o)
    }
}
