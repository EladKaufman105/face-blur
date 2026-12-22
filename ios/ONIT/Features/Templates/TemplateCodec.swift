// The template's JSON, in the Android app's shape (web/src/lib/template.ts `templateToJson` / `templateFromJson`, exactly):
// enum names in capitals, colors as signed ARGB numbers, a subtitle style and a watermark as JSON STRINGS. What only the
// web has (a logo or background picture as a data URL, the style's bleep mask) goes in extra keys the app ignores.
import Foundation

enum TemplateCodec {
    // MARK: Small helpers (the web's)

    /// Math.round.
    static func jsRound(_ v: Double) -> Double { return (v + 0.5).rounded(.down) }

    /// '#rrggbb' or '#rrggbbaa' as a signed ARGB number.
    static func colorToInt(_ hex: String) -> Int {
        var h = hex
        if h.hasPrefix("#") { h.removeFirst() }
        let chars = Array(h)
        func part(_ a: Int, _ b: Int) -> UInt32? {
            if chars.count <= a { return nil }
            let s = String(chars[a..<min(b, chars.count)])
            return UInt32(s, radix: 16)
        }
        let rgb = part(0, 6) ?? 0
        let a: UInt32 = chars.count >= 8 ? (part(6, 8) ?? 0) : 255
        let u = (a << 24) | rgb
        return Int(Int32(bitPattern: u))
    }

    /// A signed ARGB number as '#rrggbb' ('#rrggbbaa' when not opaque).
    static func intToColor(_ n: Double) -> String {
        guard n.isFinite, abs(n) < 1e15 else { return "#000000" }
        let u = UInt32(truncatingIfNeeded: Int64(n))
        let a = u >> 24
        let rgb = String(u & 0xFFFFFF, radix: 16)
        let pad = String(repeating: "0", count: max(0, 6 - rgb.count)) + rgb
        if a == 255 { return "#" + pad }
        let aa = String(a, radix: 16)
        return "#" + pad + (aa.count < 2 ? "0" + aa : aa)
    }

    /// 'wordBox' -> 'WORD_BOX'.
    static func snake(_ s: String) -> String {
        var out = ""
        for ch in s {
            if ch.isUppercase { out += "_" }
            out += String(ch)
        }
        return out.uppercased()
    }

    /// 'WORD_BOX' -> 'wordBox'.
    static func camel(_ s: String) -> String {
        let lower = s.lowercased()
        var out = ""
        var up = false
        for ch in lower {
            if ch == "_" { up = true; continue }
            out += up ? String(ch).uppercased() : String(ch)
            up = false
        }
        return out
    }

    static let rounds: [Double] = [0, 25, 50, 75, 100]

    /// Allo's roundness on its steps (the nearest; the first of two equal).
    static func snapRound(_ r: Double) -> Double {
        var best = rounds[0]
        for b in rounds where abs(b - r) < abs(best - r) { best = b }
        return best
    }

    static let positionNames = ["TOP_LEFT", "TOP_CENTER", "TOP_RIGHT", "CENTER_LEFT", "CENTER", "CENTER_RIGHT", "BOTTOM_LEFT", "BOTTOM_CENTER", "BOTTOM_RIGHT"]
    static let positions: [PictureWmPosition] = [.tl, .tc, .tr, .cl, .c, .cr, .bl, .bc, .br]

    static let effectIDs: [String] = SubsPresets.effects.map { $0.id }
    static let fontIDs: [String] = SubsFonts.all.map { $0.id }

    /// The sensitivity: within 0...1, up to the next 5 % step (web sensitivity.roundUp).
    static func roundUpSensitivity(_ v: Double) -> Double {
        let k = min(1, max(0, v.isFinite ? v : 0))
        let steps = 20.0
        return max(0, (k * steps - 1e-3).rounded(.up) / steps)
    }

    // MARK: Style

    static func styleToJSON(_ s: TemplateSubStyle) -> String {
        var p: [(String, TemplateJSON)] = [
            ("font", .string(s.font.uppercased())), ("size", .number(s.size)), ("text", .num(colorToInt(s.color))),
            ("accent", .num(colorToInt(s.accent))), ("outline", .number(s.outline)), ("outlineColor", .num(colorToInt(s.outlineColor))),
            ("shadow", .bool(s.shadow)), ("glow", .bool(s.glow)), ("box", .bool(s.box)), ("boxColor", .num(colorToInt(s.boxColor))),
            ("effect", .string(snake(s.effect))), ("position", .number(s.position)),
        ]
        if let c = s.customFont, !c.isEmpty { p.append(("customFont", .string(c))) }
        if let sp = s.speakerColors { p.append(("speakers", .array(sp.map { .num(colorToInt($0)) }))) }
        if s.weight > 0 { p.append(("weight", .number(s.weight))) }
        if let r = s.round, r != 50 { p.append(("round", .number(r))) }
        if let m = s.maskBleeped { p.append(("maskBleeped", .bool(m))) }
        return TemplateJSON.obj(p).serialized()
    }

    /// A style from a JSON string (or an object); nil if it is neither.
    static func styleFromJSON(_ raw: TemplateJSON) -> TemplateSubStyle? {
        var value = raw
        if case .string(let s) = raw {
            guard let parsed = TemplateJSON.parse(s) else { return nil }
            value = parsed
        }
        guard let o = value.object else { return nil }
        var st = TemplateSubStyle()
        if let f = o["font"]?.stringValue?.lowercased(), fontIDs.contains(f) { st.font = f }
        if let c = o["customFont"]?.stringValue { st.customFont = c }
        if let v = o["size"]?.numberValue { st.size = v }
        if let v = o["text"]?.numberValue { st.color = intToColor(v) }
        if let v = o["accent"]?.numberValue { st.accent = intToColor(v) }
        if let v = o["outline"]?.numberValue { st.outline = v }
        if let v = o["outlineColor"]?.numberValue { st.outlineColor = intToColor(v) }
        if let v = o["shadow"]?.boolValue { st.shadow = v }
        if let v = o["glow"]?.boolValue { st.glow = v }
        if let v = o["box"]?.boolValue { st.box = v }
        if let v = o["boxColor"]?.numberValue { st.boxColor = intToColor(v) }
        if let e = o["effect"]?.stringValue {
            let c = camel(e)
            if effectIDs.contains(c) { st.effect = c }
        }
        if let v = o["position"]?.numberValue { st.position = min(0.95, max(0.05, v)) }
        if let v = o["weight"]?.numberValue { st.weight = v }
        if let v = o["round"]?.numberValue { st.round = snapRound(v) }
        if let arr = o["speakers"]?.arrayValue, !arr.isEmpty {
            let nums = arr.compactMap { $0.numberValue }
            if nums.count == arr.count { st.speakerColors = nums.map { intToColor($0) } }
        }
        if let v = o["maskBleeped"]?.boolValue { st.maskBleeped = v }
        return st
    }

    // MARK: Watermark

    static func watermarkToJSON(_ w: TemplateWatermark) -> String {
        let k = positions.firstIndex(of: w.position) ?? 8
        var p: [(String, TemplateJSON)] = [
            ("text", .string(w.text)), ("image", .bool(w.image != nil)), ("corner", .string(positionNames[k])), ("size", .number(w.size)),
            ("opacity", .number(w.opacity)), ("stamp", .num(0)), ("font", .string(w.font.uppercased())), ("color", .num(colorToInt(w.color))),
            ("look", .string(w.look.rawValue.uppercased())), ("weight", .number(w.weight)), ("round", .number(w.round ?? 50)),
        ]
        if let img = w.image { p.append(("imageData", .string(img))) }
        return TemplateJSON.obj(p).serialized()
    }

    static func watermarkFromJSON(_ raw: TemplateJSON) -> TemplateWatermark? {
        var value = raw
        if case .string(let s) = raw {
            guard let parsed = TemplateJSON.parse(s) else { return nil }
            value = parsed
        }
        guard let o = value.object else { return nil }
        var w = TemplateWatermark()
        w.text = o["text"]?.stringValue ?? ""
        w.image = o["imageData"]?.stringValue
        if let corner = o["corner"]?.stringValue, let k = positionNames.firstIndex(of: corner) { w.position = positions[k] }
        w.size = o["size"]?.numberValue ?? 1
        w.opacity = o["opacity"]?.numberValue ?? 0.8
        if let c = o["color"]?.numberValue { w.color = String(intToColor(c).prefix(7)) }
        let look = o["look"]?.stringValue?.lowercased() ?? "shadow"
        w.look = PictureWmLook(rawValue: look) ?? .shadow
        let font = o["font"]?.stringValue?.lowercased() ?? "rubik"
        w.font = fontIDs.contains(font) ? font : "rubik"
        w.weight = o["weight"]?.numberValue ?? 0
        w.round = o["round"]?.numberValue
        return w
    }

    // MARK: Template -> JSON

    static let aspectOut: [PictureAspect: String] = [.original: "ORIGINAL", .vertical: "VERTICAL", .square: "SQUARE", .portrait: "PORTRAIT"]
    static let aspectIn: [String: PictureAspect] = ["ORIGINAL": .original, "VERTICAL": .vertical, "SQUARE": .square, "PORTRAIT": .portrait]
    static let codecOut: [TemplateVideoCodec: String] = [.same: "SAME", .avc: "H264", .hevc: "HEVC"]
    static let codecIn: [String: TemplateVideoCodec] = ["SAME": .same, "H264": .avc, "HEVC": .hevc]
    static let modeOut: [BlurMode: String] = [.blur: "BLUR", .pixelate: "PIXELATE", .solid: "SOLID"]
    static let modeIn: [String: BlurMode] = ["BLUR": .blur, "PIXELATE": .pixelate, "SOLID": .solid, "COVER": .solid]

    static func toJSON(_ t: Template) -> TemplateJSON {
        var o: [(String, TemplateJSON)] = [("v", .num(1)), ("id", .string(t.id)), ("name", .string(t.name)), ("group", .string(t.group.rawValue))]
        if let b = t.blur {
            var j: [(String, TemplateJSON)] = []
            if let v = b.none { j.append(("none", .bool(v))) }
            if let v = b.mode { j.append(("mode", .string(modeOut[v] ?? "BLUR"))) }
            if let v = b.strength { j.append(("strength", .number(v))) }
            if let v = b.padding { j.append(("padding", .number(v))) }
            if let v = b.sensitive { j.append(("sensitive", .bool(v))) }
            if let v = b.fast { j.append(("fast", .bool(v))) }
            if let v = b.selfie { j.append(("selfie", .bool(v))) }
            if let v = b.sensitivity { j.append(("sensitivity", .number(v))) }
            o.append(("blur", TemplateJSON.obj(j)))
        }
        if let s = t.subs {
            var j: [(String, TemplateJSON)] = []
            if let v = s.create { j.append(("create", .bool(v))) }
            if let v = s.model { j.append(("model", .string(v))) }
            if let v = s.language { j.append(("language", .string(v))) }
            if let v = s.translate { j.append(("translate", .bool(v))) }
            if let v = s.style { j.append(("style", .string(styleToJSON(v)))) }
            if let v = s.splitWords { j.append(("splitWords", .num(v))) }
            if let v = s.splitChars { j.append(("splitChars", .num(v))) }
            if let v = s.burn { j.append(("burn", .string(v.rawValue))) }
            if let v = s.saveSrt { j.append(("saveSrt", .bool(v))) }
            o.append(("subs", TemplateJSON.obj(j)))
        }
        if let v = t.voice {
            o.append(("voice", TemplateJSON.obj([("voice", .string(v.voice.rawValue.uppercased())), ("tone", .bool(true)), ("mask", .bool(true)),
                                                 ("denoiseLevel", .num(v.denoise)), ("enhance", .bool(v.enhance)), ("loud", .bool(v.loud)), ("gainDb", .num(0))])))
        }
        if let c = t.cuts {
            o.append(("cuts", TemplateJSON.obj([("silences", .bool(c.silences)), ("minPauseMs", .num(c.minPauseMs)), ("fillers", .bool(c.fillers))])))
        }
        if let b = t.background {
            var j: [(String, TemplateJSON)] = [("fill", .string(b.fill.rawValue.uppercased())), ("key", .string(b.key.rawValue.uppercased())),
                                               ("color", .num(colorToInt(b.color))), ("image", .string("")), ("tolerance", .number(b.tolerance))]
            if let img = b.image, !img.isEmpty { j.append(("imageData", .string(img))) }
            o.append(("background", TemplateJSON.obj(j)))
        }
        if let s = t.stabilize { o.append(("stabilize", .num(s))) }
        if let e = t.export {
            var j: [(String, TemplateJSON)] = []
            if let v = e.aspect { j.append(("aspect", .string(aspectOut[v] ?? "ORIGINAL"))) }
            if let v = e.shortSide { j.append(("shortSide", .num(v))) }
            if let v = e.fps { j.append(("fps", .num(v))) }
            if let v = e.quality { j.append(("quality", .string(v.rawValue.uppercased()))) }
            if let v = e.codec { j.append(("codec", .string(codecOut[v] ?? "SAME"))) }
            if let v = e.watermark { j.append(("watermark", .string(watermarkToJSON(v)))) }
            o.append(("export", TemplateJSON.obj(j)))
        }
        return TemplateJSON.obj(o)
    }

    /// The file's text.
    static func encode(_ t: Template) -> String { return toJSON(t).serialized() }

    // MARK: JSON -> Template

    private static func int(_ v: TemplateJSON?) -> Int? {
        guard let d = v?.numberValue, d.isFinite, abs(d) < 1e15 else { return nil }
        return Int(jsRound(d))
    }

    private static func float(_ v: TemplateJSON?) -> Double? {
        guard let d = v?.numberValue, d.isFinite else { return nil }
        return d
    }

    /// A template from its JSON; nil if it isn't one.
    static func fromJSON(_ json: TemplateJSON) -> Template? {
        guard let o = json.object, let id = o["id"]?.stringValue, !id.isEmpty else { return nil }
        var t = Template(id: id, name: o["name"]?.stringValue ?? "")
        t.group = o["group"]?.stringValue == "LOOK" ? .look : .user
        t.builtIn = false
        if let b = o["blur"]?.object {
            var p = TemplateBlur()
            p.none = b["none"]?.boolValue
            if let m = b["mode"]?.stringValue { p.mode = modeIn[m] }
            p.strength = float(b["strength"])
            p.padding = float(b["padding"])
            p.sensitive = b["sensitive"]?.boolValue
            p.fast = b["fast"]?.boolValue
            p.selfie = b["selfie"]?.boolValue
            if let s = float(b["sensitivity"]) { p.sensitivity = roundUpSensitivity(s) }
            t.blur = p
        }
        if let s = o["subs"]?.object {
            var p = TemplateSubs()
            p.create = s["create"]?.boolValue
            if let m = s["model"]?.stringValue, m == "HEBREW" || m == "MULTILINGUAL" { p.model = m }
            p.language = s["language"]?.stringValue
            p.translate = s["translate"]?.boolValue
            if let st = s["style"] { p.style = styleFromJSON(st) }
            p.splitWords = int(s["splitWords"])
            p.splitChars = int(s["splitChars"])
            if let b = s["burn"]?.stringValue { p.burn = TemplateBurn(rawValue: b) }
            p.saveSrt = s["saveSrt"]?.boolValue
            t.subs = p
        }
        if let v = o["voice"]?.object {
            // An id this version doesn't know could be a voice that hides the speaker: never read as "no change" (stricter than the web).
            var fx = SoundVoiceFx.none
            if let name = v["voice"]?.stringValue {
                fx = SoundVoiceFx(rawValue: name.lowercased()) ?? .mute
            }
            let dn = int(v["denoiseLevel"]) ?? ((v["denoise"]?.truthy ?? false) ? 2 : 0)
            t.voice = TemplateVoice(voice: fx, denoise: min(3, max(0, dn)), enhance: v["enhance"]?.truthy ?? false, loud: v["loud"]?.truthy ?? false)
        }
        if let c = o["cuts"]?.object {
            t.cuts = TemplateCuts(silences: c["silences"]?.truthy ?? false, minPauseMs: int(c["minPauseMs"]) ?? 800, fillers: c["fillers"]?.truthy ?? false)
        }
        if let b = o["background"]?.object {
            var bg = TemplateBackground()
            let fill = (b["fill"]?.stringValue ?? "NONE").lowercased()
            let key = (b["key"]?.stringValue ?? "PERSON").lowercased()
            bg.fill = PictureBgFill(rawValue: fill) ?? .none
            bg.key = PictureBgKey(rawValue: key) ?? .person
            if let c = b["color"]?.numberValue { bg.color = String(intToColor(c).prefix(7)) }
            bg.tolerance = float(b["tolerance"]) ?? 0.5
            bg.image = b["imageData"]?.stringValue
            // A picture that only the app has is gone here.
            if bg.fill == .image && bg.image == nil { bg.fill = .none }
            t.background = bg
        }
        if let st = int(o["stabilize"]) { t.stabilize = min(3, max(0, st)) }
        if let e = o["export"]?.object {
            var p = TemplateExport()
            if let a = e["aspect"]?.stringValue { p.aspect = aspectIn[a] }
            p.shortSide = int(e["shortSide"])
            p.fps = int(e["fps"])
            if let q = e["quality"]?.stringValue { p.quality = TemplateQuality(rawValue: q.lowercased()) }
            if let c = e["codec"]?.stringValue { p.codec = codecIn[c] }
            if let w = e["watermark"] { p.watermark = watermarkFromJSON(w) }
            t.export = p
        }
        return t
    }

    static func decode(_ data: Data) -> Template? {
        guard let j = TemplateJSON.parse(data) else { return nil }
        return fromJSON(j)
    }

    static func decode(_ text: String) -> Template? {
        guard let j = TemplateJSON.parse(text) else { return nil }
        return fromJSON(j)
    }
}
