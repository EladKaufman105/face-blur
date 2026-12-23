// The template: a named set of choices for face blur, subtitles, voice, cuts, background, stabilizing and the export,
// with a switch per category (a category that is nil is not in the template: it changes nothing).
// Ported from web/src/lib/template.ts (the Android app's Template.kt is the other reference). The JSON is the SAME
// on all three platforms (TemplateCodec.swift), so a template made on Android or the web loads here and the other way.
import Foundation

enum TemplateCategory: String, CaseIterable {
    case blur, subs, voice, cuts, background, stabilize, export
}

/// Where a template comes from: the user's own, or a built-in look.
enum TemplateGroup: String {
    case user = "USER"
    case look = "LOOK"
}

/// Which subtitles are burned in (the app's SubLang).
enum TemplateBurn: String, CaseIterable {
    case none = "NONE"
    case original = "ORIGINAL"
    case translated = "TRANSLATED"
    case both = "BOTH"
}

enum TemplateQuality: String, CaseIterable {
    case original, high, saver
}

enum TemplateVideoCodec: String, CaseIterable {
    case same, avc, hevc
}

/// Face blur. A nil field is left as it is; `none`: no face blur at all.
struct TemplateBlur: Equatable {
    var none: Bool?
    var mode: BlurMode?
    var strength: Double?
    var padding: Double?
    var sensitive: Bool?
    /// Fast detection (`sensitive` wins).
    var fast: Bool?
    /// Selfie detection (`sensitive` and `fast` win). Older versions don't know it: normal detection there, never weaker.
    var selfie: Bool?
    /// 0...1, on steps of 5 % (rounded UP when read: a value between steps never ends up less sensitive).
    var sensitivity: Double?

    init(none: Bool? = nil, mode: BlurMode? = nil, strength: Double? = nil, padding: Double? = nil, sensitive: Bool? = nil,
         fast: Bool? = nil, selfie: Bool? = nil, sensitivity: Double? = nil) {
        self.none = none
        self.mode = mode
        self.strength = strength
        self.padding = padding
        self.sensitive = sensitive
        self.fast = fast
        self.selfie = selfie
        self.sensitivity = sensitivity
    }

    /// The detection mode this part sets, or nil when it leaves the mode as it is (none of the three keys given).
    var detect: DetectMode? {
        if sensitive == nil && fast == nil && selfie == nil { return nil }
        if sensitive == true { return .extended }
        if fast == true { return .fast }
        if selfie == true { return .selfie }
        return .normal
    }
}

/// A subtitle style as a template keeps it (web SubStyle: also an imported font's name, the speakers' colors, the bleep mask).
struct TemplateSubStyle: Equatable {
    var font = "heebo"
    var customFont: String?
    var size = 1.0
    var color = "#ffffff"
    var accent = "#ffe135"
    var outline = 0.16
    var outlineColor = "#000000"
    var shadow = true
    var glow = false
    var box = false
    var boxColor = "#000000b8"
    var effect = "none"
    var position = 0.86
    var weight = 0.0
    var round: Double?
    var speakerColors: [String]?
    var maskBleeped: Bool?
    /// "src", "tr" or "both": not stored in a template (the burned-in language says it).
    var show: String? = "src"

    init() {}

    static let standard = TemplateSubStyle()
}

/// Subtitles. A nil field is left as it is.
struct TemplateSubs: Equatable {
    var create: Bool?
    /// "HEBREW" or "MULTILINGUAL" (the Android app's speech model; the web and iOS choose by language).
    var model: String?
    /// "he", "en", "ar", "fa" or "auto".
    var language: String?
    var translate: Bool?
    var style: TemplateSubStyle?
    var splitWords: Int?
    var splitChars: Int?
    var burn: TemplateBurn?
    var saveSrt: Bool?

    init() {}
}

struct TemplateVoice: Equatable {
    var voice: SoundVoiceFx = .none
    /// 0 off ... 3 strong.
    var denoise = 0
    var enhance = false
    var loud = false

    init(voice: SoundVoiceFx = .none, denoise: Int = 0, enhance: Bool = false, loud: Bool = false) {
        self.voice = voice
        self.denoise = denoise
        self.enhance = enhance
        self.loud = loud
    }
}

struct TemplateCuts: Equatable {
    var silences = false
    var minPauseMs = 800
    var fillers = false

    init(silences: Bool = false, minPauseMs: Int = 800, fillers: Bool = false) {
        self.silences = silences
        self.minPauseMs = minPauseMs
        self.fillers = fillers
    }
}

/// What is behind the people (web Background). `image` is the picture itself as a data URL (the web's `imageData`):
/// a template made on Android keeps its picture in a file the other platforms never see, and then the fill is "none".
struct TemplateBackground: Equatable {
    var key: PictureBgKey = .person
    var fill: PictureBgFill = .none
    var color = "#0f1115"
    var tolerance = 0.5
    var image: String?

    init() {}

    static let none = TemplateBackground()
}

/// The watermark as a template keeps it (web Watermark). `image` is a logo as a data URL.
struct TemplateWatermark: Equatable {
    var text = ""
    var image: String?
    var position: PictureWmPosition = .br
    var size = 1.0
    var opacity = 0.8
    var color = "#ffffff"
    var look: PictureWmLook = .shadow
    var font = "rubik"
    var weight = 0.0
    var round: Double?

    init() {}

    static let none = TemplateWatermark()

    var isOn: Bool { image != nil || !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
}

/// Frame shape, resolution, frame rate, quality, codec and the watermark. A nil field is left as it is.
struct TemplateExport: Equatable {
    var aspect: PictureAspect?
    var shortSide: Int?
    var fps: Int?
    var quality: TemplateQuality?
    var codec: TemplateVideoCodec?
    var watermark: TemplateWatermark?

    init() {}
}

struct Template: Equatable, Identifiable {
    var id: String
    var name: String
    var group: TemplateGroup = .user
    var builtIn = false
    var blur: TemplateBlur?
    var subs: TemplateSubs?
    var voice: TemplateVoice?
    var cuts: TemplateCuts?
    var background: TemplateBackground?
    var stabilize: Int?
    var export: TemplateExport?

    init(id: String, name: String) {
        self.id = id
        self.name = name
    }

    func includes(_ c: TemplateCategory) -> Bool {
        switch c {
        case .blur: return blur != nil
        case .subs: return subs != nil
        case .voice: return voice != nil
        case .cuts: return cuts != nil
        case .background: return background != nil
        case .stabilize: return stabilize != nil
        case .export: return export != nil
        }
    }

    /// The categories it includes, in the web's order.
    var categories: [TemplateCategory] { return TemplateCategory.allCases.filter { includes($0) } }

    /// The template without the categories not in `keep`.
    func only(_ keep: Set<TemplateCategory>) -> Template {
        var o = self
        if !keep.contains(.blur) { o.blur = nil }
        if !keep.contains(.subs) { o.subs = nil }
        if !keep.contains(.voice) { o.voice = nil }
        if !keep.contains(.cuts) { o.cuts = nil }
        if !keep.contains(.background) { o.background = nil }
        if !keep.contains(.stabilize) { o.stabilize = nil }
        if !keep.contains(.export) { o.export = nil }
        return o
    }

    /// Applying it turns face blur on (a part that says "no face blur" does not).
    var blursFaces: Bool { return blur != nil && blur?.none != true }

    /// A copy under a new id and name, as the user's own.
    func copy(id: String, name: String) -> Template {
        var c = self
        c.id = id
        c.name = name
        c.group = .user
        c.builtIn = false
        return c
    }
}

// MARK: Built-in looks

enum TemplateBuiltIn {
    private static func look(_ id: String, _ name: String, mode: BlurMode, strength: Double, splitChars: Int = 0,
                             _ style: (inout TemplateSubStyle) -> Void) -> Template {
        var t = Template(id: id, name: name)
        t.group = .look
        t.builtIn = true
        var b = TemplateBlur()
        b.mode = mode
        b.strength = strength
        t.blur = b
        var st = TemplateSubStyle.standard
        style(&st)
        var s = TemplateSubs()
        s.create = true
        s.burn = .original
        s.style = st
        s.splitWords = 0
        s.splitChars = splitChars
        // (The language isn't set: the user's own chosen one is used.)
        t.subs = s
        return t
    }

    /// The design presets that ship with the app, as the other platforms'. Names are Hebrew (English in TemplateStrings).
    static let all: [Template] = [
        look("look.clean", "נקי", mode: .blur, strength: 0.6) { s in
            s.font = "heebo"; s.size = 1; s.outline = 0.06; s.shadow = true; s.effect = "fade"; s.position = 0.82
        },
        look("look.bold", "בולט", mode: .blur, strength: 0.85) { s in
            s.font = "rubik"; s.size = 1.15; s.outline = 0.14; s.effect = "highlight"; s.position = 0.7
        },
        look("look.news", "חדשות", mode: .pixelate, strength: 0.7) { s in
            s.font = "assistant"; s.size = 1; s.outline = 0; s.shadow = false; s.box = true; s.boxColor = "#000000cc"; s.effect = "none"; s.position = 0.84
        },
        look("look.minimal", "מינימלי", mode: .blur, strength: 0.5, splitChars: 32) { s in
            s.font = "assistant"; s.size = 0.8; s.outline = 0.04; s.shadow = false; s.effect = "fade"; s.position = 0.9
        },
    ]

    static func byID(_ id: String) -> Template? { return all.first { $0.id == id } }
}

extension Template {
    /// Makes subtitles and translates them.
    var translates: Bool { return subs?.create == true && subs?.translate == true }

    /// The template for one run: `on` false leaves its translation out (the picker's switch).
    func translating(_ on: Bool) -> Template {
        if on || !translates { return self }
        var t = self
        t.subs?.translate = false
        return t
    }
}
