// The template editor (web TemplateEditor.tsx): every property of a built-in or own template, a switch per category
// (a category that is off changes nothing when the template is applied), and a small preview. Leaving with changes asks.
// Not editable here: the subtitle style's details, the watermark's picture and the background picture (they are kept as they are).
import SwiftUI

struct TemplateEditorView: View {
    let original: Template
    @State private var draft: Template
    @State private var askLeave = false
    @FocusState private var typing: Bool
    @ObservedObject private var store = TemplateStore.shared
    @Environment(\.dismiss) private var dismiss

    init(template: Template) {
        original = template
        _draft = State(initialValue: template)
    }

    private var changed: Bool { return draft != original }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                PanelCard {
                    TextField(L.s("שם התבנית"), text: Binding<String>(get: { draft.name }, set: { draft.name = $0 }))
                        .focused($typing)
                        .onitField(focused: typing)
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
            .padding(16)
        }
        .background(Pal.bg.ignoresSafeArea())
        .font(.allo(16))
        .foregroundColor(Pal.text)
        .toggleStyle(OnitSwitchStyle())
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
        .onitDialog(L.s("לצאת בלי לשמור?"), isPresented: $askLeave, message: L.s("השינויים בתבנית לא יישמרו."),
                    buttons: [OnitDialogButton(title: L.s("המשך לערוך"), role: .cancel),
                              OnitDialogButton(title: L.s("צא בלי לשמור"), role: .destructive) { dismiss() }])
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
            OnitSlider(value: Binding<Double>(get: get, set: set), range: range, step: step)
                .accessibilityLabel(title)
                .accessibilityIdentifier(id)
        }
    }

    /// A titled choice: a segmented row for up to four options, else chips (Android).
    private func choice<T: Hashable>(_ title: String, _ id: String, _ items: [(T, String)], _ selected: T, _ set: @escaping (T) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).font(.allo(13)).foregroundColor(Pal.muted)
            if items.count <= 4 {
                OnitSegmented(items: items, selected: selected, identifier: id, choose: set)
            } else {
                FlowChips {
                    ForEach(items.indices, id: \.self) { i in
                        OnitChip(title: items[i].1, on: items[i].0 == selected, identifier: "\(id)-\(i)") { set(items[i].0) }
                    }
                }
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier(id)
            }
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
        PanelCard {
            head(.blur)
            if let b = draft.blur {
                flag(L.s("בלי טשטוש פנים"), "template-blur-none", get: { b.none ?? false }, set: { v in
                    draft.blur?.none = v ? true : nil
                })
                if b.none != true {
                    choice(L.s("מראה"), "template-blur-mode", BlurMode.allCases.map { ($0, modeName($0)) }, b.mode ?? .blur) { draft.blur?.mode = $0 }
                    slider(L.s("עוצמה"), "template-blur-strength", 0.1...1, step: 0.05, get: { b.strength ?? 0.6 }, set: { draft.blur?.strength = $0 })
                    slider(L.s("שטח סביב הפנים"), "template-blur-padding", 1...2.5, step: 0.1, get: { b.padding ?? 1.6 }, set: { draft.blur?.padding = $0 })
                    choice(L.s("אופן זיהוי הפנים"), "template-blur-detect", DetectMode.allCases.map { ($0, FacesDetectText.modeName($0)) }, detectBinding.wrappedValue) { detectBinding.wrappedValue = $0 }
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
        PanelCard {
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
                choice(L.s("שפה"), "template-subs-language", languageChoices(), s.language ?? "auto") { draft.subs?.language = $0 }
                choice(L.s("כתוביות בסרטון"), "template-subs-burn", burnChoices(s), s.burn ?? .original) { draft.subs?.burn = $0 }
                flag(L.s("שמור גם קובץ כתוביות SRT"), "template-subs-srt", get: { s.saveSrt ?? true }, set: { draft.subs?.saveSrt = $0 })
            }
        }
    }

    /// With a translation (or in a file that already says so): what the video shows of it.
    private func burnChoices(_ s: TemplateSubs) -> [(TemplateBurn, String)] {
        var list: [(TemplateBurn, String)] = [(TemplateBurn.none, L.s("בלי כתוביות")), (TemplateBurn.original, L.s("מקור"))]
        if (s.create == true && s.translate == true) || s.burn == .translated || s.burn == .both {
            list.append((TemplateBurn.translated, L.s("תרגום")))
            list.append((TemplateBurn.both, L.s("שניהם")))
        }
        return list
    }

    private func languageChoices() -> [(String, String)] {
        var list: [(String, String)] = [("auto", L.s("אוטומטי"))]
        for code in ["he", "en", "ar", "fa"] {
            list.append((code, L.s(TemplateEditorView.languageLabel(code))))
        }
        return list
    }

    private func fillChoices(image: Bool) -> [(PictureBgFill, String)] {
        var list: [(PictureBgFill, String)] = [(PictureBgFill.none, L.s("ללא")), (PictureBgFill.blur, L.s("טשטוש")), (PictureBgFill.color, L.s("צבע"))]
        if image { list.append((PictureBgFill.image, L.s("תמונה"))) }
        return list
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
        PanelCard {
            head(.voice)
            if let v = draft.voice {
                choice(L.s("שינוי קול"), "template-voice-fx", SoundVoice.presets.map { ($0.id, L.s($0.label)) }, v.voice) { draft.voice?.voice = $0 }
                choice(L.s("הסרת רעשי רקע"), "template-voice-denoise", [(0, L.s("כבוי")), (1, L.s("קל")), (2, L.s("בינוני")), (3, L.s("חזק"))], v.denoise) { draft.voice?.denoise = $0 }
                flag(L.s("שיפור דיבור"), "template-voice-enhance", get: { v.enhance }, set: { draft.voice?.enhance = $0 })
                flag(L.s("עוצמת קול לרשתות חברתיות"), "template-voice-loud", get: { v.loud }, set: { draft.voice?.loud = $0 })
            }
        }
    }

    // MARK: Cuts

    @ViewBuilder
    private var cutsSection: some View {
        PanelCard {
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
        PanelCard {
            head(.background)
            if let b = draft.background {
                choice(L.s("מה מאחור"), "template-bg-fill", fillChoices(image: b.image != nil), b.fill) { draft.background?.fill = $0 }
                choice(L.s("מה מוחלף"), "template-bg-key", [(PictureBgKey.person, L.s("אנשים")), (PictureBgKey.green, L.s("מסך ירוק")), (PictureBgKey.blue, L.s("מסך כחול"))], b.key) { draft.background?.key = $0 }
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
        PanelCard {
            head(.stabilize)
            if let level = draft.stabilize {
                choice(L.s("ייצוב"), "template-stabilize-level", [(0, L.s("כבוי")), (1, L.s("קל")), (2, L.s("בינוני")), (3, L.s("חזק"))], level) { draft.stabilize = $0 }
            }
        }
    }

    // MARK: Export

    @ViewBuilder
    private var exportSection: some View {
        PanelCard {
            head(.export)
            if let e = draft.export {
                choice(L.s("פורמט"), "template-export-aspect", PictureAspect.allCases.map { ($0, $0 == .original ? L.s("מקור") : "\u{2066}\($0.rawValue)\u{2069}") }, e.aspect ?? .original) { draft.export?.aspect = $0 }
                choice(L.s("רזולוציה"), "template-export-resolution", [(0, L.s("מקור")), (1080, "1080p"), (720, "720p")], e.shortSide ?? 0) { draft.export?.shortSide = $0 == 0 ? nil : $0 }
                choice(L.s("קידוד"), "template-export-codec", [(TemplateVideoCodec.same, L.s("מקור")), (TemplateVideoCodec.avc, "H.264"), (TemplateVideoCodec.hevc, "HEVC")], e.codec ?? .same) { draft.export?.codec = $0 }
                Text(L.s("קצב פריימים ואיכות נשמרים בתבנית, אבל באייפון הם לא משנים את הייצוא."))
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
            }
        }
    }
}
