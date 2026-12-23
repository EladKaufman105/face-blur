// The template editor (web TemplateEditor.tsx): every property of a built-in or own template, a switch per category
// (a category that is off changes nothing when the template is applied), and a small preview. Leaving with changes asks.
// Not editable here: the subtitle style's details, the watermark's picture and the background picture (they are kept as they are).
import SwiftUI

struct TemplateEditorView: View {
    let original: Template
    @State private var draft: Template
    @State private var askLeave = false
    @ObservedObject private var store = TemplateStore.shared
    @Environment(\.dismiss) private var dismiss

    init(template: Template) {
        original = template
        _draft = State(initialValue: template)
    }

    private var changed: Bool { return draft != original }

    var body: some View {
        Form {
            Section {
                TextField(L.s("שם התבנית"), text: Binding<String>(get: { draft.name }, set: { draft.name = $0 }))
                    .disabled(draft.group == .look)
                    .accessibilityIdentifier("template-editor-name")
                TemplatePreviewView(template: draft)
            }
            blurSection
            subsSection
            voiceSection
            cutsSection
            backgroundSection
            stabilizeSection
            exportSection
        }
        .navigationTitle(draft.group == .look ? TemplateText.label(draft) : L.s("עריכת תבנית"))
        .navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(true)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button(L.s("חזרה")) {
                    if changed { askLeave = true } else { dismiss() }
                }
                .accessibilityIdentifier("template-editor-back")
            }
            ToolbarItem(placement: .confirmationAction) {
                Button(L.s("שמור")) {
                    store.save(draft)
                    dismiss()
                }
                .disabled(!changed || draft.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                .accessibilityIdentifier("template-editor-save")
            }
        }
        .alert(L.s("לצאת בלי לשמור?"), isPresented: $askLeave) {
            Button(L.s("צא בלי לשמור"), role: .destructive) { dismiss() }
            Button(L.s("המשך לערוך"), role: .cancel) {}
        } message: {
            Text(L.s("השינויים בתבנית לא יישמרו."))
        }
        .interactiveDismissDisabled(changed)
        .accessibilityIdentifier("template-editor")
    }

    // MARK: Switches

    private func include(_ c: TemplateCategory) -> Binding<Bool> {
        return Binding<Bool>(
            get: { draft.includes(c) },
            set: { on in
                switch c {
                case .blur: draft.blur = on ? (original.blur ?? TemplateBlur()) : nil
                case .subs: draft.subs = on ? (original.subs ?? TemplateSubs()) : nil
                case .voice: draft.voice = on ? (original.voice ?? TemplateVoice()) : nil
                case .cuts: draft.cuts = on ? (original.cuts ?? TemplateCuts()) : nil
                case .background: draft.background = on ? (original.background ?? TemplateBackground()) : nil
                case .stabilize: draft.stabilize = on ? (original.stabilize ?? 1) : nil
                case .export: draft.export = on ? (original.export ?? TemplateExport()) : nil
                }
            }
        )
    }

    private func head(_ c: TemplateCategory) -> some View {
        Toggle(TemplateText.what(c), isOn: include(c))
            .font(.allo(15, .semibold))
            .accessibilityIdentifier("template-include-\(c.rawValue)")
    }

    private func flag(_ title: String, _ id: String, get: @escaping () -> Bool, set: @escaping (Bool) -> Void) -> some View {
        Toggle(title, isOn: Binding<Bool>(get: get, set: set)).accessibilityIdentifier(id)
    }

    private func slider(_ title: String, _ id: String, _ range: ClosedRange<Double>, step: Double, get: @escaping () -> Double, set: @escaping (Double) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).font(.allo(13)).foregroundColor(Pal.muted)
            Slider(value: Binding<Double>(get: get, set: set), in: range, step: step)
                .accessibilityLabel(title)
                .accessibilityIdentifier(id)
        }
    }

    // MARK: Face blur

    private func modeName(_ m: BlurMode) -> String {
        switch m {
        case .blur: return L.s("טשטוש")
        case .pixelate: return L.s("פיקסלים")
        case .solid: return L.s("כיסוי")
        }
    }

    private var detectBinding: Binding<DetectMode> {
        return Binding<DetectMode>(
            get: { draft.blur?.detect ?? .normal },
            set: { m in
                var b = draft.blur ?? TemplateBlur()
                b.sensitive = m == .extended
                b.fast = m == .fast
                b.selfie = m == .selfie
                draft.blur = b
            }
        )
    }

    @ViewBuilder
    private var blurSection: some View {
        Section {
            head(.blur)
            if let b = draft.blur {
                flag(L.s("בלי טשטוש פנים"), "template-blur-none", get: { b.none ?? false }, set: { v in
                    draft.blur?.none = v ? true : nil
                })
                if b.none != true {
                    Picker(L.s("מראה"), selection: Binding<BlurMode>(get: { b.mode ?? .blur }, set: { draft.blur?.mode = $0 })) {
                        ForEach(BlurMode.allCases, id: \.self) { Text(modeName($0)).tag($0) }
                    }
                    .pickerStyle(.segmented)
                    .accessibilityIdentifier("template-blur-mode")
                    slider(L.s("עוצמה"), "template-blur-strength", 0.1...1, step: 0.05, get: { b.strength ?? 0.6 }, set: { draft.blur?.strength = $0 })
                    slider(L.s("שטח סביב הפנים"), "template-blur-padding", 1...2.5, step: 0.1, get: { b.padding ?? 1.6 }, set: { draft.blur?.padding = $0 })
                    Picker(L.s("אופן זיהוי הפנים"), selection: detectBinding) {
                        ForEach(DetectMode.allCases, id: \.self) { Text(FacesDetectText.modeName($0)).tag($0) }
                    }
                    .accessibilityIdentifier("template-blur-detect")
                    slider(L.s("רגישות"), "template-blur-sensitivity", 0...1, step: 0.05, get: { b.sensitivity ?? 0 }, set: { draft.blur?.sensitivity = $0 })
                } else {
                    Text(L.s("הפנים לא יטושטשו, וטשטוש שכבר יש בסרטון לא יוסר."))
                        .font(.allo(12))
                        .foregroundColor(Pal.danger)
                }
            }
        }
    }

    // MARK: Subtitles

    @ViewBuilder
    private var subsSection: some View {
        Section {
            head(.subs)
            if let s = draft.subs {
                flag(L.s("צור כתוביות"), "template-subs-create", get: { s.create ?? false }, set: { draft.subs?.create = $0 })
                if s.create == true {
                    Toggle(isOn: Binding<Bool>(get: { s.translate ?? false }, set: { on in
                        draft.subs?.translate = on
                        // Without a translation there is none to show (web TemplateEditor).
                        if !on && (s.burn == .translated || s.burn == .both) { draft.subs?.burn = .original }
                    })) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(L.s("הוסף תרגום"))
                            Text(SubsTranslateJob.platformSupported ? L.s("אוטומטי: לאנגלית, ודיבור באנגלית לעברית.") : L.s("תרגום זמין מ-iOS 18"))
                                .font(.allo(12)).foregroundColor(Pal.muted)
                        }
                    }
                    .accessibilityIdentifier("template-subs-translate")
                }
                Picker(L.s("שפה"), selection: Binding<String>(get: { s.language ?? "auto" }, set: { draft.subs?.language = $0 })) {
                    Text(L.s("אוטומטי")).tag("auto")
                    ForEach(["he", "en", "ar", "fa"], id: \.self) { code in
                        Text(L.s(TemplateEditorView.languageLabel(code))).tag(code)
                    }
                }
                .accessibilityIdentifier("template-subs-language")
                Picker(L.s("כתוביות בסרטון"), selection: Binding<TemplateBurn>(get: { s.burn ?? .original }, set: { draft.subs?.burn = $0 })) {
                    Text(L.s("בלי כתוביות")).tag(TemplateBurn.none)
                    Text(L.s("מקור")).tag(TemplateBurn.original)
                    // With a translation (or in a file that already says so): what the video shows of it.
                    if (s.create == true && s.translate == true) || s.burn == .translated || s.burn == .both {
                        Text(L.s("תרגום")).tag(TemplateBurn.translated)
                        Text(L.s("שניהם")).tag(TemplateBurn.both)
                    }
                }
                .accessibilityIdentifier("template-subs-burn")
                flag(L.s("שמור גם קובץ כתוביות SRT"), "template-subs-srt", get: { s.saveSrt ?? true }, set: { draft.subs?.saveSrt = $0 })
            }
        }
    }

    static func languageLabel(_ code: String) -> String {
        switch code {
        case "he": return "עברית"
        case "en": return "אנגלית"
        case "ar": return "ערבית"
        default: return "פרסית"
        }
    }

    // MARK: Voice

    @ViewBuilder
    private var voiceSection: some View {
        Section {
            head(.voice)
            if let v = draft.voice {
                Picker(L.s("שינוי קול"), selection: Binding<SoundVoiceFx>(get: { v.voice }, set: { draft.voice?.voice = $0 })) {
                    ForEach(SoundVoice.presets, id: \.id) { p in Text(L.s(p.label)).tag(p.id) }
                }
                .accessibilityIdentifier("template-voice-fx")
                Picker(L.s("הסרת רעשי רקע"), selection: Binding<Int>(get: { v.denoise }, set: { draft.voice?.denoise = $0 })) {
                    Text(L.s("כבוי")).tag(0)
                    Text(L.s("קל")).tag(1)
                    Text(L.s("בינוני")).tag(2)
                    Text(L.s("חזק")).tag(3)
                }
                .pickerStyle(.segmented)
                .accessibilityIdentifier("template-voice-denoise")
                flag(L.s("שיפור דיבור"), "template-voice-enhance", get: { v.enhance }, set: { draft.voice?.enhance = $0 })
                flag(L.s("עוצמת קול לרשתות חברתיות"), "template-voice-loud", get: { v.loud }, set: { draft.voice?.loud = $0 })
            }
        }
    }

    // MARK: Cuts

    @ViewBuilder
    private var cutsSection: some View {
        Section {
            head(.cuts)
            if let c = draft.cuts {
                flag(L.s("הסר שתיקות"), "template-cuts-silences", get: { c.silences }, set: { draft.cuts?.silences = $0 })
                if c.silences {
                    slider(L.s("שתיקה מעל"), "template-cuts-pause", 300...2000, step: 100, get: { Double(c.minPauseMs) }, set: { draft.cuts?.minPauseMs = Int($0) })
                    Text(L.s("%d אלפיות שנייה", c.minPauseMs)).font(.allo(12)).foregroundColor(Pal.muted)
                }
                flag(L.s("הסר \"אממ\" ו\"אה\""), "template-cuts-fillers", get: { c.fillers }, set: { draft.cuts?.fillers = $0 })
                if c.fillers && !(draft.subs?.create ?? false) {
                    Text(L.s("מילות מילוי נמצאות לפי הכתוביות: בלי כתוביות בתבנית הן לא יוסרו."))
                        .font(.allo(12))
                        .foregroundColor(Pal.amber)
                }
            }
        }
    }

    // MARK: Background

    @ViewBuilder
    private var backgroundSection: some View {
        Section {
            head(.background)
            if let b = draft.background {
                Picker(L.s("מה מאחור"), selection: Binding<PictureBgFill>(get: { b.fill }, set: { draft.background?.fill = $0 })) {
                    Text(L.s("ללא")).tag(PictureBgFill.none)
                    Text(L.s("טשטוש")).tag(PictureBgFill.blur)
                    Text(L.s("צבע")).tag(PictureBgFill.color)
                    if b.image != nil { Text(L.s("תמונה")).tag(PictureBgFill.image) }
                }
                .accessibilityIdentifier("template-bg-fill")
                Picker(L.s("מה מוחלף"), selection: Binding<PictureBgKey>(get: { b.key }, set: { draft.background?.key = $0 })) {
                    Text(L.s("אנשים")).tag(PictureBgKey.person)
                    Text(L.s("מסך ירוק")).tag(PictureBgKey.green)
                    Text(L.s("מסך כחול")).tag(PictureBgKey.blue)
                }
                .accessibilityIdentifier("template-bg-key")
                if b.fill == .color {
                    ColorPicker(L.s("צבע"), selection: Binding<Color>(
                        get: { TemplateColor.color(b.color) },
                        set: { draft.background?.color = TemplateEditorView.hex($0) }
                    ))
                    .accessibilityIdentifier("template-bg-color")
                }
                slider(L.s("רגישות"), "template-bg-tolerance", 0...1, step: 0.05, get: { b.tolerance }, set: { draft.background?.tolerance = $0 })
            }
        }
    }

    static func hex(_ c: Color) -> String {
        let u = UIColor(c)
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        u.getRed(&r, green: &g, blue: &b, alpha: &a)
        return String(format: "#%02x%02x%02x", Int((r * 255).rounded()), Int((g * 255).rounded()), Int((b * 255).rounded()))
    }

    // MARK: Stabilize

    @ViewBuilder
    private var stabilizeSection: some View {
        Section {
            head(.stabilize)
            if let level = draft.stabilize {
                Picker(L.s("ייצוב"), selection: Binding<Int>(get: { level }, set: { draft.stabilize = $0 })) {
                    Text(L.s("כבוי")).tag(0)
                    Text(L.s("קל")).tag(1)
                    Text(L.s("בינוני")).tag(2)
                    Text(L.s("חזק")).tag(3)
                }
                .pickerStyle(.segmented)
                .accessibilityIdentifier("template-stabilize-level")
            }
        }
    }

    // MARK: Export

    @ViewBuilder
    private var exportSection: some View {
        Section {
            head(.export)
            if let e = draft.export {
                Picker(L.s("פורמט"), selection: Binding<PictureAspect>(get: { e.aspect ?? .original }, set: { draft.export?.aspect = $0 })) {
                    ForEach(PictureAspect.allCases, id: \.self) { Text($0 == .original ? L.s("מקור") : $0.rawValue).tag($0) }
                }
                .accessibilityIdentifier("template-export-aspect")
                Picker(L.s("רזולוציה"), selection: Binding<Int>(get: { e.shortSide ?? 0 }, set: { draft.export?.shortSide = $0 == 0 ? nil : $0 })) {
                    Text(L.s("מקור")).tag(0)
                    Text("1080p").tag(1080)
                    Text("720p").tag(720)
                }
                .accessibilityIdentifier("template-export-resolution")
                Picker(L.s("קידוד"), selection: Binding<TemplateVideoCodec>(get: { e.codec ?? .same }, set: { draft.export?.codec = $0 })) {
                    Text(L.s("מקור")).tag(TemplateVideoCodec.same)
                    Text("H.264").tag(TemplateVideoCodec.avc)
                    Text("HEVC").tag(TemplateVideoCodec.hevc)
                }
                .accessibilityIdentifier("template-export-codec")
                Text(L.s("קצב פריימים ואיכות נשמרים בתבנית, אבל באייפון הם לא משנים את הייצוא."))
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
            }
        }
    }
}
