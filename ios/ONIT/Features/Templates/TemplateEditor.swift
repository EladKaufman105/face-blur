// The template editor (web TemplateEditor.tsx): every property of a built-in or own template, a switch per category
// (a category that is off changes nothing when the template is applied), and a small preview. Leaving with changes asks.
// Laid out as the Android app's TemplateEditor.kt.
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
    @State private var styleOpen = false
    @State private var picking = false
    @FocusState private var typing: Bool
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
                        OnitIcon(.moreVert)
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
        .photosPicker(isPresented: $picking, selection: $picked, matching: .images)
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
        let typed = String(nameText.trimmingCharacters(in: .whitespacesAndNewlines).prefix(60))
        // A built-in keeps its Hebrew name (shown translated) unless the person typed another.
        if !(builtIn && typed == TemplateText.label(draft)) { t.name = typed }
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
                case .blur:
                    draft.blur = on ? (stash.blur ?? TemplateBlur(none: false, mode: .blur, strength: 0.6, padding: 1.6, sensitive: false)) : nil
                case .subs: draft.subs = on ? (stash.subs ?? TemplateEditorView.newSubs()) : nil
                case .voice: draft.voice = on ? (stash.voice ?? TemplateVoice()) : nil
                case .cuts: draft.cuts = on ? (stash.cuts ?? TemplateCuts(silences: true)) : nil
                case .background:
                    var bg = TemplateBackground()
                    bg.fill = .blur
                    draft.background = on ? (stash.background ?? bg) : nil
                case .stabilize: draft.stabilize = on ? (stash.stabilize ?? 2) : nil
                case .export: draft.export = on ? (stash.export ?? TemplateEditorView.newExport()) : nil
                }
            }
        )
    }

    static func newSubs() -> TemplateSubs {
        var p = TemplateSubs()
        p.create = false
        p.translate = false
        p.burn = .original
        p.saveSrt = true
        p.splitWords = 0
        p.splitChars = 0
        return p
    }

    static func newExport() -> TemplateExport {
        var e = TemplateExport()
        e.aspect = .original
        e.shortSide = 0
        e.fps = 0
        e.quality = .original
        e.codec = .same
        return e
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

    private func glyph(_ c: TemplateCategory) -> OnitGlyph {
        switch c {
        case .blur: return .face
        case .subs: return .subtitles
        case .voice: return .voice
        case .cuts: return .cut
        case .background: return .background
        case .stabilize: return .steady
        case .export: return .exportIcon
        }
    }

    private func head(_ c: TemplateCategory) -> some View {
        Toggle(isOn: include(c)) {
            HStack(spacing: 12) {
                OnitIcon(glyph(c), size: 22).foregroundColor(Pal.primary).accessibilityHidden(true)
                Text(TemplateText.what(c)).font(.allo(15, .semibold))
            }
        }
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

    /// The model the controls show: the template's, else the one a run takes for its language (with both installed; no
    /// language: the app's, as in a batch).
    private func shownModel(_ s: TemplateSubs) -> String {
        if let m = s.model { return m }
        let code = s.language ?? (L.current == .he ? SubsLang.hebrew : SubsLang.auto)
        let family = SubsTemplateSpeech.choose(model: nil, code: code, hebrewReady: true, multilingualReady: true).family
        return family == .hebrew ? "HEBREW" : "MULTILINGUAL"
    }

    /// nil: "by the model". The Hebrew model speaks Hebrew only.
    static func languageChoices(model: String) -> [(String?, String)] {
        var list: [(String?, String)] = [(nil, L.s("לפי המודל")), ("he", L.s("עברית"))]
        if model == "MULTILINGUAL" {
            list += [("ar", L.s("ערבית")), ("en", L.s("אנגלית")), ("fa", L.s("פרסית")), ("auto", L.s("זיהוי אוטומטי"))]
        }
        return list
    }

    private var styleBinding: Binding<SubsStyle> {
        return Binding<SubsStyle>(
            get: { (draft.subs?.style ?? .standard).subsStyle(over: SubsStyle(), show: .src) },
            set: { v in
                let old = draft.subs?.style ?? .standard
                var n = TemplateSubStyle(v)
                // What the panel doesn't edit stays the template's.
                n.speakerColors = old.speakerColors
                n.maskBleeped = old.maskBleeped
                n.show = old.show
                draft.subs?.style = n
            }
        )
    }

    @ViewBuilder
    private var subsSection: some View {
        PanelCard {
            head(.subs)
            if let s = draft.subs {
                flag(L.s("ליצור כתוביות אוטומטית"), "template-subs-create", L.s("זיהוי הדיבור במכשיר, לכל סרטון"), get: { s.create ?? false }, set: { draft.subs?.create = $0 })
                if s.create == true {
                    choice(L.s("מודל זיהוי דיבור"), "template-subs-model", [("HEBREW", L.s("עברית (ivrit.ai)")), ("MULTILINGUAL", L.s("רב-לשוני"))], shownModel(s)) {
                        draft.subs?.model = $0
                        draft.subs?.language = nil
                    }
                    choice(L.s("שפת הדיבור"), "template-subs-language", TemplateEditorView.languageChoices(model: shownModel(s)), s.language, chips: true) {
                        draft.subs?.language = $0
                    }
                    Toggle(isOn: Binding<Bool>(get: { s.translate ?? false }, set: { on in
                        draft.subs?.translate = on
                        // Without a translation there is none to show (web TemplateEditor).
                        if !on && (s.burn == .translated || s.burn == .both) { draft.subs?.burn = .original }
                    })) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(L.s("הוסף תרגום"))
                            note(SubsTranslateJob.platformSupported ? L.s("עברית, אנגלית, ערבית ופרסית, במכשיר") : L.s("תרגום זמין מ-iOS 18"))
                        }
                    }
                    .accessibilityIdentifier("template-subs-translate")
                }
                Button {
                    styleOpen.toggle()
                } label: {
                    HStack {
                        Text(L.s("עיצוב הכתוביות")).font(.allo(15, .semibold))
                        Spacer()
                        OnitIcon(styleOpen ? .keyboardArrowUp : .keyboardArrowDown).foregroundColor(Pal.muted)
                    }
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("template-subs-style")
                if styleOpen { SubsStyleView(style: styleBinding) }
                SubsSplitRuleControls(words: s.splitWords ?? 0, chars: s.splitChars ?? 0) {
                    draft.subs?.splitWords = $0
                    draft.subs?.splitChars = $1
                }
                exportOfSubs(s)
            }
        }
    }

    /// Android `SubtitleExportOptions` with the .srt switch.
    @ViewBuilder
    private func exportOfSubs(_ s: TemplateSubs) -> some View {
        let burn = s.burn ?? .original
        VStack(alignment: .leading, spacing: 6) {
            if s.translate == true {
                choice(L.s("כתוביות בסרטון המיוצא"), "template-subs-burn",
                       [(TemplateBurn.original, L.s("כמו שנאמר")), (.translated, L.s("תרגום")), (.both, L.s("שתיהן")), (.none, L.s("בלי"))],
                       burn) { draft.subs?.burn = $0 }
            } else {
                choice(L.s("כתוביות בסרטון המיוצא"), "template-subs-burn",
                       [(TemplateBurn.original, L.s("לצרוב בסרטון")), (.none, L.s("לא לצרוב"))],
                       burn == .none ? .none : .original) { draft.subs?.burn = $0 }
            }
            note(burn == .none ? L.s("הכתוביות לא ייצרבו בסרטון.") : L.s("הכתוביות ייצרבו בתמונה ויופיעו בכל נגן."))
        }
        // Kept for templates shared with Android: on iPhone the .srt files are saved from the export's screen,
        // so Android's "In Download/ONIT" line is not shown.
        flag(L.s("שמור גם קובצי SRT"), "template-subs-srt", get: { s.saveSrt ?? true }, set: { draft.subs?.saveSrt = $0 })
    }

    private func fillChoices() -> [(PictureBgFill, String)] {
        return [(PictureBgFill.none, L.s("ללא")), (PictureBgFill.blur, L.s("טשטוש")), (PictureBgFill.color, L.s("צבע")), (PictureBgFill.image, L.s("תמונה"))]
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
                    if fill == .image && b.image == nil {
                        picking = true
                        return
                    }
                    draft.background?.fill = fill
                }
                if b.fill == .color {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(["#00b140", "#0f1115"] + SubsPresets.colors, id: \.self) { hex in
                                PictureSwatch(hex: hex, selected: b.color.lowercased() == hex) { draft.background?.color = hex }
                            }
                        }
                    }
                    .accessibilityIdentifier("template-bg-color")
                }
                if b.fill == .image {
                    Button(b.image == nil ? L.s("בחר תמונה") : L.s("החלף תמונה")) { picking = true }
                        .buttonStyle(SoftButtonStyle())
                        .accessibilityIdentifier("template-bg-image")
                }
                if b.fill != .none && b.key == .person {
                    note(L.s("הרקע מוחלף אחרי שהאנשים בסרטון מזוהים (שלב נוסף בעיבוד)."))
                }
            }
        }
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
                choice(L.s("רזולוציה"), "template-export-resolution", [(0, L.s("מקור")), (1080, "1080p"), (720, "720p"), (480, "480p")], e.shortSide ?? 0, chips: true) { draft.export?.shortSide = $0 }
                choice(L.s("קצב פריימים"), "template-export-fps", [(0, L.s("מקור")), (60, "\u{2066}60 fps\u{2069}"), (30, "\u{2066}30 fps\u{2069}"), (24, "\u{2066}24 fps\u{2069}")], e.fps ?? 0, chips: true) { draft.export?.fps = $0 }
                choice(L.s("איכות וגודל קובץ"), "template-export-quality",
                       [(TemplateQuality.original, L.s("כמו המקור")), (.high, L.s("גבוהה")), (.saver, L.s("חיסכון"))],
                       e.quality ?? .original) { draft.export?.quality = $0 }
                note(TemplateEditorView.qualityNote(e))
                choice(L.s("קידוד"), "template-export-codec", [(TemplateVideoCodec.same, L.s("כמו המקור")), (TemplateVideoCodec.avc, "H.264"), (TemplateVideoCodec.hevc, "HEVC")], e.codec ?? .same) { draft.export?.codec = $0 }
                flag(L.s("סימן מים"), "template-export-watermark", L.s("כבוי: סימן המים נשאר כמו שהוא"), get: { e.watermark != nil }, set: { on in
                    draft.export?.watermark = on ? (stash.export?.watermark ?? TemplateWatermark()) : nil
                })
                if e.watermark != nil {
                    TemplateWatermarkControls(mark: Binding<TemplateWatermark>(get: { draft.export?.watermark ?? TemplateWatermark() },
                                                                              set: { draft.export?.watermark = $0 }))
                        .id(draft.id)
                }
            }
        }
    }

    /// What the chosen quality does (Android `qualityNoteText`, without the video's numbers).
    static func qualityNote(_ e: TemplateExport) -> String {
        let scaled = (e.shortSide ?? 0) > 0 || (e.fps ?? 0) > 0 || (e.aspect ?? .original) != .original
        let what: String
        switch e.quality ?? .original {
        case .original:
            what = scaled ? L.s("קצב המקור, מוקטן לפי הגודל ומספר הפריימים.") : L.s("דוחס בקצב של המקור, כך שהאיכות כמעט זהה.")
        case .high: what = L.s("אם הסרטון המקורי כבד, הוא נדחס יותר והקובץ קטן יותר.")
        case .saver: what = L.s("חצי מהקצב של \"גבוהה\": פרטים קטנים ותנועה מהירה עלולים להיראות פחות חדים.")
        }
        return what + " " + L.s("הרזולוציה לא משתנה כאן, היא נבחרת למעלה.")
    }
}
