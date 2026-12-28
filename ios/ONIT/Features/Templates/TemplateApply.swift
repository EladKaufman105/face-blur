// Mapping a template's settings onto the iOS edit: the pure part. Each property goes to the sub-struct of the feature
// that owns it (faces look, subtitles style, sound, picture, cut), the same fields a user's tap would set. What needs
// background work (detection, subtitles, cuts, people, stabilizing) is started by TemplateRunner through the features'
// own sessions. Nothing here removes a face blur: a template with face blur off leaves the faces alone.
import Foundation

/// A picture a template carries as a data URL (web `imageData`) and the file the iOS app keeps it in (PictureStore).
enum TemplateImages {
    static func dataURL(file: String?, png: Bool) -> String? {
        guard let f = file, let data = try? Data(contentsOf: PictureStore.url(f)), !data.isEmpty else { return nil }
        return "data:image/" + (png ? "png" : "jpeg") + ";base64," + data.base64EncodedString()
    }

    static func data(of dataURL: String) -> Data? {
        guard let comma = dataURL.firstIndex(of: ",") else { return nil }
        return Data(base64Encoded: String(dataURL[dataURL.index(after: comma)...]), options: [.ignoreUnknownCharacters])
    }
}

extension TemplateSubStyle {
    /// The style as the template keeps it (the speakers' colors are the project's).
    init(_ s: SubsStyle) {
        self.init()
        font = s.font
        customFont = s.customFont
        size = s.size
        color = s.color
        accent = s.accent
        outline = s.outline
        outlineColor = s.outlineColor
        shadow = s.shadow
        glow = s.glow
        box = s.box
        boxColor = s.boxColor
        effect = s.effect
        position = s.position
        weight = Double(s.weight)
        round = s.round.map { Double($0) }
        maskBleeped = nil
        show = s.show.rawValue
    }

    /// The style as the project holds it: the template's design over the project's own bleep mask and shown language.
    func subsStyle(over cur: SubsStyle, show: SubsShow) -> SubsStyle {
        var o = cur
        o.font = SubsFonts.info(font) != nil ? font : "heebo"
        o.customFont = customFont
        o.size = size
        o.color = color
        o.accent = accent
        o.outline = outline
        o.outlineColor = outlineColor
        o.shadow = shadow
        o.glow = glow
        o.box = box
        o.boxColor = boxColor
        o.effect = effect
        o.position = min(0.95, max(0.05, position))
        o.weight = Int(weight)
        o.round = round.map { Int($0) }
        if let m = maskBleeped { o.maskBleeped = m }
        o.show = show
        return o
    }
}

enum TemplateApply {
    /// What could not be carried over (a note for the person), in Hebrew.
    struct Outcome {
        var notes: [String] = []
    }

    /// Whether the file a template would run for the family is on the phone (the small Fast file is never run by one), as the store last saw it. It does not look at the files: view
    /// bodies ask this, and a refresh there draws them again (the callers that act refresh first).
    static func speechReady(_ family: SubsModelFamily) -> Bool {
        let store = SubsModelStore.shared
        return store.isReady(SubsTemplateSpeech.variant(family, store: store))
    }

    static func detectChoice(_ s: TemplateSettings) -> FacesDetectChoice {
        return FacesDetectChoice(mode: s.detect, sensitivity: Int((s.sensitivity * 100).rounded()))
    }

    static func shownLanguage(_ b: TemplateBurn) -> SubsShow {
        switch b {
        case .translated: return .tr
        case .both: return .both
        default: return .src
        }
    }

    /// Whether subtitles are made.
    static func subtitlesWanted(_ s: TemplateSettings) -> Bool {
        return s.createSubs && s.burn != .none
    }

    /// The instant part: every property that needs no background work, in ONE change of the edit.
    /// `included`: the categories to map (the editor's sheet: only what the template includes); nil: all (a batch).
    static func apply(_ s: TemplateSettings, included: Set<TemplateCategory>?, to e: inout EditModel, export prefs: inout ExportPrefs) -> Outcome {
        var out = Outcome()
        func on(_ c: TemplateCategory) -> Bool { return included == nil || included!.contains(c) }

        // Face blur: the look only. The detection is started by the runner. Face blur OFF leaves the faces alone.
        if on(.blur) && !s.blurOff && s.blurLook {
            e.faces.look = Look(mode: s.blurMode, strength: Float(s.blurStrength), padding: Float(s.blurPadding))
        }
        if on(.subs) {
            if s.createSubs || e.subs != nil {
                var sub = e.subs ?? SubsEdit()
                // What the video shows follows the burned-in language (web `styleOf`); without a translation the text shows.
                sub.style = s.subStyle.subsStyle(over: sub.style, show: shownLanguage(s.burn))
                e.subs = sub
            }
        }
        // (The template keeps it with the subtitles; the export writes the .srt files by itself.)
        if on(.subs) { prefs.saveSrt = s.saveSrt }
        if on(.voice) {
            var snd = e.soundValue
            snd.voice = s.voice
            snd.denoise = min(3, max(0, s.denoise))
            snd.enhance = s.enhance
            snd.loud = s.loud
            e.soundValue = snd
        }
        if on(.background) || on(.export) {
            var p = e.picture ?? PictureEdit()
            if on(.background) {
                var bg = p.background
                bg.key = s.background.key
                bg.fill = s.background.fill
                bg.color = s.background.color
                bg.tolerance = s.background.tolerance
                if s.background.fill == .image {
                    if let url = s.background.image, let d = TemplateImages.data(of: url), let name = PictureStore.importBackground(data: d) {
                        bg.image = name
                    } else {
                        bg.fill = .none
                        out.notes.append(L.s("תמונת הרקע של התבנית לא נמצאה. הרקע לא ישתנה."))
                    }
                }
                p.background = bg
            }
            if on(.export) {
                p.aspect = s.aspect
                // (A template whose export part has no watermark leaves it as it is: the settings then hold the base's own.)
                p.watermark = pictureWatermark(s.watermark, current: p.watermark)
            }
            e.picture = p
        }
        if on(.stabilize) {
            var c = e.cut ?? CutEdit()
            c.steady = min(3, max(0, s.stabilize))
            e.cut = c
        }
        if on(.export) {
            switch s.shortSide {
            case 0: prefs.resolution = .original
            case 2160...: prefs.resolution = .p2160
            case 1440...: prefs.resolution = .p1440
            case 1080...: prefs.resolution = .p1080
            case 720...: prefs.resolution = .p720
            default: prefs.resolution = .p480
            }
            prefs.fps = max(0, s.fps)
            prefs.quality = ExportQuality(rawValue: s.quality.rawValue) ?? .original
            switch s.codec {
            case .same: prefs.codec = .same
            case .avc: prefs.codec = .h264
            case .hevc: prefs.codec = .hevc
            }
        }
        return out
    }

    static func pictureWatermark(_ w: TemplateWatermark, current: PictureWatermark) -> PictureWatermark {
        var o = PictureWatermark()
        o.text = w.text
        if let url = w.image, let d = TemplateImages.data(of: url) { o.image = PictureStore.importLogo(data: d) }
        o.position = w.position
        o.size = w.size
        o.opacity = w.opacity
        o.color = w.color
        o.look = w.look
        o.font = SubsFonts.info(w.font) != nil ? w.font : "rubik"
        o.weight = Int(w.weight)
        return o
    }

    // MARK: The project's settings, as a template would hold them ("Save as template")

    /// The settings the project has now (the base for applying a template in the editor, and what "Save as template" keeps).
    /// `pictures: false` leaves the background's and the logo's files unread (for a view's body).
    static func current(of edit: EditModel, export prefs: ExportPrefs, hebrewUI: Bool, pictures: Bool = true,
                        ready: (SubsModelFamily) -> Bool = TemplateApply.speechReady) -> TemplateSettings {
        var s = TemplateSettings.neutral(hebrewUI: hebrewUI)
        s.blurOff = !edit.faces.blurOn
        s.blurMode = edit.faces.look.mode
        s.blurStrength = Double(edit.faces.look.strength)
        s.blurPadding = Double(edit.faces.look.padding)
        let d = edit.faces.detect
        s.sensitive = d.mode == .extended
        s.fast = d.mode == .fast
        s.selfie = d.mode == .selfie
        s.sensitivity = Double(d.sensitivity) / 100
        s.createSubs = edit.subs != nil && !(edit.subs?.cues.isEmpty ?? true)
        // The language the subtitles were made with; with none yet, the panel's last pick.
        var code = SubsLang.speechCode(edit.subs?.language)
        if code == SubsLang.auto { code = SubsLang.speechCode(UserDefaults.standard.string(forKey: "subs.lang")) }
        s.language = TemplateSettings.languageName(code)
        // Android `settingsOf`: the Hebrew model, unless only the multilingual one is here (or it can't write the language).
        let hebrew = !SubsHebrewOffer.needsMultilingual(code) && (ready(.hebrew) || !ready(.multilingual))
        s.speechModel = hebrew ? "HEBREW" : "MULTILINGUAL"
        // Android: a project with cuts saves "remove pauses" (and the filler words, when there are subtitles).
        s.cutSilences = !edit.cutRanges.isEmpty
        s.cutFillers = !edit.cutRanges.isEmpty && !(edit.subs?.cues.isEmpty ?? true)
        s.translate = UserDefaults.standard.bool(forKey: "subs.translateOnCreate")
        // Android `ctrl.split`: how the project's lines are cut.
        s.splitWords = edit.subs?.splitWords ?? 0
        s.splitChars = edit.subs?.splitChars ?? 0
        if let sub = edit.subs {
            s.subStyle = TemplateSubStyle(sub.style)
            switch sub.style.show {
            case .src: s.burn = .original
            case .tr: s.burn = .translated
            case .both: s.burn = .both
            }
        }
        let snd = edit.soundValue
        s.voice = snd.voice
        s.denoise = snd.denoise
        s.enhance = snd.enhance
        s.loud = snd.loud
        s.stabilize = edit.steadyLevel
        let pic = edit.pic
        s.background.key = pic.background.key
        s.background.fill = pic.background.fill
        s.background.color = pic.background.color
        s.background.tolerance = pic.background.tolerance
        s.background.image = pictures ? TemplateImages.dataURL(file: pic.background.image, png: false) : nil
        if s.background.fill == .image && s.background.image == nil { s.background.fill = .none }
        s.aspect = pic.aspect
        var w = TemplateWatermark()
        w.text = pic.watermark.text
        w.image = pictures ? TemplateImages.dataURL(file: pic.watermark.image, png: true) : nil
        w.position = pic.watermark.position
        w.size = pic.watermark.size
        w.opacity = pic.watermark.opacity
        w.color = pic.watermark.color
        w.look = pic.watermark.look
        w.font = pic.watermark.font
        w.weight = Double(pic.watermark.weight)
        s.watermark = w
        s.shortSide = prefs.resolution.shortSide
        s.fps = prefs.fps
        s.quality = TemplateQuality(rawValue: prefs.quality.rawValue) ?? .original
        switch prefs.codec {
        case .same: s.codec = .same
        case .h264: s.codec = .avc
        case .hevc: s.codec = .hevc
        }
        s.saveSrt = prefs.saveSrt
        return s
    }
}
