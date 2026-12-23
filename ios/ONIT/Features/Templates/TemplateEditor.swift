// The template editor (web TemplateEditor.tsx): every property of a built-in or own template, a switch per category
// (a category that is off changes nothing when the template is applied), and a small preview. Leaving with changes asks.
// Laid out as the Android app's TemplateEditor.kt.
// Not editable here: the subtitle style's details, the watermark's picture and the background picture (they are kept as they are).
import SwiftUI
import PhotosUI

struct TemplateEditorView: View {
    @State private var base: Template
    let isNew: Bool
    @State private var draft: Template
    /// The parts switched off while editing, to bring back with their values when switched on again.
    @State private var stash: Template
    @State private var nameText: String
    @State private var askLeave = false
    @State private var askRestore = false
    @State private var saveFailed = false
    @State private var picked: PhotosPickerItem?
    @FocusState private var typing: Bool
    @FocusState private var typingMark: Bool
    @ObservedObject private var store = TemplateStore.shared
    @Environment(\.dismiss) private var dismiss

    init(template: Template, isNew: Bool = false) {
        self.isNew = isNew
        _base = State(initialValue: template)
        _draft = State(initialValue: template)
        _stash = State(initialValue: template)
        _nameText = State(initialValue: TemplateText.label(template))
    }

    private var changed: Bool { return draft != base || nameText != TemplateText.label(base) }
    private var blank: Bool { return nameText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    private var builtIn: Bool { return draft.group == .look }

    var body: some View {
        VStack(spacing: 0) {
            TemplatePreviewView(template: draft)
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    TextField(L.s("שם התבנית"), text: $nameText)
                        .focused($typing)
                        .onitField(focused: typing)
                        // A built-in keeps its name (the store writes it so).
                        .disabled(builtIn)
                        .accessibilityIdentifier("template-editor-name")
                    if builtIn {
                        note(store.isEdited(draft.id)
                             ? L.s("תבנית מובנית, ערוכה: השינויים שלך מחליפים אותה בכל מקום. \"שחזר את המקור\" בתפריט מחזיר את המקורית.")
                             : L.s("תבנית מובנית: אחרי השמירה, הגרסה שלך מחליפה אותה בכל מקום. אפשר תמיד לשחזר את המקור."))
                    }
                    note(L.s("קטגוריה שכבויה לא משנה כלום: ההגדרות הנוכחיות נשארות."))
                    blurSection
                    subsSection
                    voiceSection
                    cutsSection
                    backgroundSection
                    stabilizeSection
                    exportSection
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 16)
            }
        }
        .background(Pal.bg.ignoresSafeArea())
        .font(.allo(16))
        .foregroundColor(Pal.text)
        .toggleStyle(OnitSwitchStyle())
        .navigationTitle(isNew ? L.s("תבנית חדשה") : L.s("עריכת תבנית"))
        .navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(true)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button(L.s("סגור")) {
                    if changed { askLeave = true } else { dismiss() }
                }
                .accessibilityIdentifier("template-editor-back")
            }
            ToolbarItemGroup(placement: .confirmationAction) {
                if builtIn {
                    Menu {
                        Button(L.s("שחזר את המקור")) { askRestore = true }
                            .disabled(!store.isEdited(draft.id))
                    } label: {
                        Image(systemName: "ellipsis")
                    }
                    .accessibilityLabel(L.s("אפשרויות"))
                }
                Button(L.s("שמור")) { save() }
                    .disabled(!(changed || isNew) || blank)
                    .accessibilityIdentifier("template-editor-save")
            }
        }
        .onitDialog(L.s("לשמור את השינויים?"), isPresented: $askLeave, message: L.s("עשית שינויים בתבנית שלא נשמרו."),
                    buttons: [OnitDialogButton(title: L.s("המשך לערוך"), role: .cancel),
                              OnitDialogButton(title: L.s("בטל שינויים"), role: .destructive) { dismiss() },
                              OnitDialogButton(title: L.s("שמור")) { if !blank { save() } }])
        .onitDialog(L.s("לשחזר את התבנית המקורית?"), isPresented: $askRestore,
                    message: L.s("השינויים שעשית ב\"%@\" יימחקו, והתבנית תחזור למה שהגיע עם האפליקציה.", TemplateText.label(draft)),
                    buttons: [OnitDialogButton(title: L.s("ביטול"), role: .cancel),
                              OnitDialogButton(title: L.s("שחזר"), role: .destructive) { restore() }])
        .onitDialog(L.s("התבנית לא נשמרה"), isPresented: $saveFailed, message: L.s("לא הצלחנו לשמור את התבנית. נסה שוב."),
                    buttons: [OnitDialogButton(title: L.s("סגור"), role: .cancel)])
        .interactiveDismissDisabled(changed)
        .accessibilityIdentifier("template-editor")
        .onChange(of: picked) { item in
            guard let item = item else { return }
            picked = nil
            Task { await usePicture(item) }
        }
    }

    private func note(_ text: String) -> some View {
        Text(text).font(.allo(12)).foregroundColor(Pal.muted)
    }

    private func save() {
        var t = draft
        if !builtIn { t.name = String(nameText.trimmingCharacters(in: .whitespacesAndNewlines).prefix(60)) }
        store.save(t)
        if store.saveFailed { saveFailed = true } else { dismiss() }
    }

    private func restore() {
        store.restore(draft.id)
        guard let back = store.find(draft.id) else { return }
        draft = back
        base = back
        stash = back
        nameText = TemplateText.label(back)
    }

    /// The picked background picture, kept in the template as a data URL.
    @MainActor
    private func usePicture(_ item: PhotosPickerItem) async {
        guard let data = try? await item.loadTransferable(type: Data.self), let image = UIImage(data: data) else { return }
        let scale = min(1, 1920 / max(image.size.width, image.size.height))
        let size = CGSize(width: image.size.width * scale, height: image.size.height * scale)
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 1
        let small = UIGraphicsImageRenderer(size: size, format: format).image { _ in image.draw(in: CGRect(origin: .zero, size: size)) }
        guard let jpeg = small.jpegData(compressionQuality: 0.85) else { return }
        draft.background?.image = "data:image/jpeg;base64," + jpeg.base64EncodedString()
        draft.background?.fill = .image
    }

    // MARK: Switches

    private func include(_ c: TemplateCategory) -> Binding<Bool> {
        return Binding<Bool>(
            get: { draft.includes(c) },
            set: { on in
                if !on { remember() }
                switch c {
                case .blur: draft.blur = on ? (stash.blur ?? TemplateBlur()) : nil
                case .subs: draft.subs = on ? (stash.subs ?? TemplateSubs()) : nil
                case .voice: draft.voice = on ? (stash.voice ?? TemplateVoice()) : nil
                case .cuts: draft.cuts = on ? (stash.cuts ?? TemplateCuts(silences: true)) : nil
                case .background:
                    var bg = TemplateBackground()
                    bg.fill = .blur
                    draft.background = on ? (stash.background ?? bg) : nil
                case .stabilize: draft.stabilize = on ? (stash.stabilize ?? 2) : nil
                case .export: draft.export = on ? (stash.export ?? TemplateExport()) : nil
                }
            }
        )
    }

    private func remember() {
        stash.blur = draft.blur ?? stash.blur
        stash.subs = draft.subs ?? stash.subs
        stash.voice = draft.voice ?? stash.voice
        stash.cuts = draft.cuts ?? stash.cuts
        stash.background = draft.background ?? stash.background
        stash.stabilize = draft.stabilize ?? stash.stabilize
        stash.export = draft.export ?? stash.export
    }

    private func head(_ c: TemplateCategory) -> some View {
        Toggle(TemplateText.what(c), isOn: include(c))
            .font(.allo(15, .semibold))
            .accessibilityIdentifier("template-include-\(c.rawValue)")
    }

    private func flag(_ title: String, _ id: String, _ helper: String? = nil, get: @escaping () -> Bool, set: @escaping (Bool) -> Void) -> some View {
        Toggle(isOn: Binding<Bool>(get: get, set: set)) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                if let h = helper { note(h) }
            }
        }
        .accessibilityIdentifier(id)
    }

    private func slider(_ title: String, _ id: String, _ range: ClosedRange<Double>, step: Double, get: @escaping () -> Double, set: @escaping (Double) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).font(.allo(13)).foregroundColor(Pal.muted)
            OnitSlider(value: Binding<Double>(get: get, set: set), range: range, step: step)
                .accessibilityLabel(title)
                .accessibilityIdentifier(id)
        }
    }

    /// A titled choice: a segmented row, or chips where Android uses chips.
    private func choice<T: Hashable>(_ title: String, _ id: String, _ items: [(T, String)], _ selected: T, chips: Bool = false,
                                     _ set: @escaping (T) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).font(.allo(13)).foregroundColor(Pal.muted)
            if !chips {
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
                flag(L.s("טשטוש פנים"), "template-blur-none", L.s("כבוי: הפנים לא מטושטשות (רק עיבוד אחר)"),
                     get: { !(b.none ?? false) }, set: { draft.blur?.none = $0 ? nil : true })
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
                flag(L.s("ליצור כתוביות אוטומטית"), "template-subs-create", L.s("זיהוי הדיבור במכשיר, לכל סרטון"), get: { s.create ?? false }, set: { draft.subs?.create = $0 })
                if s.create == true {
                    choice(L.s("שפת הדיבור"), "template-subs-language", languageChoices(), s.language ?? "auto", chips: true) { draft.subs?.language = $0 }
                    Toggle(isOn: Binding<Bool>(get: { s.translate ?? false }, set: { on in
                        draft.subs?.translate = on
                        // Without a translation there is none to show (web TemplateEditor).
                        if !on && (s.burn == .translated || s.burn == .both) { draft.subs?.burn = .original }
                    })) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(L.s("הוסף תרגום"))
                            note(SubsTranslateJob.platformSupported ? L.s("אוטומטי: לאנגלית, ודיבור באנגלית לעברית.") : L.s("תרגום זמין מ-iOS 18"))
                        }
                    }
                    .accessibilityIdentifier("template-subs-translate")
                }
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

    private func fillChoices() -> [(PictureBgFill, String)] {
        return [(PictureBgFill.none, L.s("ללא")), (PictureBgFill.blur, L.s("טשטוש")), (PictureBgFill.color, L.s("צבע")), (PictureBgFill.image, L.s("תמונה"))]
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
                choice(L.s("שינוי קול"), "template-voice-fx", SoundVoice.presets.map { ($0.id, L.s($0.label)) }, v.voice, chips: true) { draft.voice?.voice = $0 }
                choice(L.s("ניקוי קול"), "template-voice-denoise", [(0, L.s("כבוי")), (1, L.s("קל")), (2, L.s("בינוני")), (3, L.s("חזק"))], v.denoise) { draft.voice?.denoise = $0 }
                flag(L.s("שיפור קול"), "template-voice-enhance", get: { v.enhance }, set: { draft.voice?.enhance = $0 })
                flag(L.s("עוצמה לרשתות"), "template-voice-loud", L.s("כמו שטיקטוק, אינסטגרם ויוטיוב מצפים"), get: { v.loud }, set: { draft.voice?.loud = $0 })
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
                    FlowChips {
                        ForEach([500, 800, 1200], id: \.self) { ms in
                            OnitChip(title: L.s("שתיקה מעל") + " \u{2066}" + String(format: "%.1f", Double(ms) / 1000) + "\u{2069}" + L.s(" שנ׳"),
                                     on: c.minPauseMs == ms, identifier: "template-cuts-pause-\(ms)") { draft.cuts?.minPauseMs = ms }
                        }
                    }
                }
                flag(L.s("הסר \"אממ\" ו\"אה\""), "template-cuts-fillers", L.s("דורש כתוביות עם זמני מילים"), get: { c.fillers }, set: { draft.cuts?.fillers = $0 })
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
                choice(L.s("מה נשאר בתמונה"), "template-bg-key", [(PictureBgKey.person, L.s("אנשים")), (PictureBgKey.green, L.s("מסך ירוק")), (PictureBgKey.blue, L.s("מסך כחול"))], b.key) { draft.background?.key = $0 }
                if b.key != .person {
                    slider(L.s("רגישות"), "template-bg-tolerance", 0...1, step: 0.05, get: { b.tolerance }, set: { draft.background?.tolerance = $0 })
                    HStack {
                        note(L.s("צמוד"))
                        Spacer()
                        note(L.s("רחב"))
                    }
                }
                choice(L.s("מה מאחור"), "template-bg-fill", fillChoices(), b.fill) { fill in
                    if fill == .image && b.image == nil { return }
                    draft.background?.fill = fill
                }
                if b.fill == .color {
                    ColorPicker(L.s("צבע"), selection: Binding<Color>(
                        get: { TemplateColor.color(b.color) },
                        set: { draft.background?.color = TemplateEditorView.hex($0) }
                    ))
                    .accessibilityIdentifier("template-bg-color")
                }
                PhotosPicker(selection: $picked, matching: .images) {
                    Text(b.image == nil ? L.s("בחר תמונה") : L.s("החלף תמונה"))
                }
                .buttonStyle(SoftButtonStyle())
                .accessibilityIdentifier("template-bg-image")
                if b.fill != .none && b.key == .person {
                    note(L.s("הרקע מוחלף אחרי שהאנשים בסרטון מזוהים (שלב נוסף בעיבוד)."))
                }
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
                note(L.s("קל: רעידות קטנות, כמעט בלי חיתוך. חזק: הליכה וצילום ביד, עם יותר חיתוך של השוליים."))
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
                choice(L.s("רזולוציה"), "template-export-resolution", [(0, L.s("מקור")), (1080, "1080p"), (720, "720p"), (480, "480p")], e.shortSide ?? 0, chips: true) { draft.export?.shortSide = $0 == 0 ? nil : $0 }
                choice(L.s("קצב פריימים"), "template-export-fps", [(0, L.s("מקור")), (60, "\u{2066}60 fps\u{2069}"), (30, "\u{2066}30 fps\u{2069}"), (24, "\u{2066}24 fps\u{2069}")], e.fps ?? 0, chips: true) { draft.export?.fps = $0 }
                choice(L.s("קידוד"), "template-export-codec", [(TemplateVideoCodec.same, L.s("כמו המקור")), (TemplateVideoCodec.avc, "H.264"), (TemplateVideoCodec.hevc, "HEVC")], e.codec ?? .same) { draft.export?.codec = $0 }
                flag(L.s("סימן מים"), "template-export-watermark", L.s("כבוי: סימן המים נשאר כמו שהוא"), get: { e.watermark != nil }, set: { on in
                    draft.export?.watermark = on ? (stash.export?.watermark ?? TemplateWatermark()) : nil
                })
                if let wm = e.watermark { watermarkControls(wm) }
            }
        }
    }

    /// The watermark's text and look (a logo is kept as it is).
    @ViewBuilder
    private func watermarkControls(_ wm: TemplateWatermark) -> some View {
        if wm.image == nil {
            TextField(L.s("טקסט"), text: Binding<String>(get: { wm.text }, set: { draft.export?.watermark?.text = $0 }))
                .focused($typingMark)
                .onitField(focused: typingMark)
                .accessibilityIdentifier("template-wm-text")
        }
        slider(L.s("גודל"), "template-wm-size", 0.5...3, step: 0.1, get: { wm.size }, set: { draft.export?.watermark?.size = $0 })
        slider(L.s("שקיפות"), "template-wm-opacity", 0.2...1, step: 0.05, get: { wm.opacity }, set: { draft.export?.watermark?.opacity = $0 })
    }
}
