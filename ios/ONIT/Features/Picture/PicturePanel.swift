// The Picture group's panel: its three tabs, "רקע" (background), "פורמט" (format) and "סימן מים" (watermark), as
// web/src/ui/PictureTab.tsx and EditorTabs.tsx WatermarkTab. Every choice is ONE undo step (`model.mutate`, or a slider's
// whole drag through GestureSlider).
import SwiftUI
import PhotosUI
import UniformTypeIdentifiers
import UIKit

struct PicturePanel: View {
    @ObservedObject var model: EditorModel
    let tab: EditorTab

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            switch tab {
            case .frame:
                PictureFrameCard(model: model)
            case .mark:
                PictureWatermarkCard(model: model)
            default:
                PictureBackgroundCard(model: model, session: PictureSession.of(model))
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("picture-panel")
    }
}

// MARK: Shared bits

extension EditorModel {
    /// One undo step that changes the picture settings.
    func mutatePicture(_ label: String, _ change: @escaping (inout PictureEdit) -> Void) {
        mutate(label) { e in
            var p = e.picture ?? PictureEdit()
            change(&p)
            e.picture = p
        }
    }
}

enum PictureColor {
    static func color(_ hex: String) -> Color {
        let (r, g, b) = PictureWatermarkLayout.rgb(hex)
        return Color(.sRGB, red: r, green: g, blue: b, opacity: 1)
    }

    static func hex(_ color: Color) -> String {
        let ui = UIColor(color)
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        ui.getRed(&r, green: &g, blue: &b, alpha: &a)
        func c(_ v: CGFloat) -> Int { max(0, min(255, Int((v * 255).rounded()))) }
        return String(format: "#%02x%02x%02x", c(r), c(g), c(b))
    }
}

/// A round colour choice.
struct PictureSwatch: View {
    let hex: String
    let selected: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            OnitSwatch(color: PictureColor.color(hex), selected: selected)
                .frame(width: 38, height: 38)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(hex)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

/// "From Photos" / "From Files" for a picture; hands over the file's bytes.
struct PictureImageMenu<Content: View>: View {
    let onData: (Data) -> Void
    let label: Content
    @State private var photos = false
    @State private var files = false
    @State private var item: PhotosPickerItem?

    init(onData: @escaping (Data) -> Void, @ViewBuilder label: () -> Content) {
        self.onData = onData
        self.label = label()
    }

    var body: some View {
        OnitMenu { pick in
            OnitMenuItem(title: L.s("מהגלריה"), glyph: .background) { pick { photos = true } }
            OnitMenuItem(title: L.s("מהקבצים"), glyph: .folder) { pick { files = true } }
        } label: {
            label
        }
        .photosPicker(isPresented: $photos, selection: $item, matching: .images)
        .onChange(of: item) { picked in
            guard let picked = picked else { return }
            Task {
                let data = try? await picked.loadTransferable(type: Data.self)
                await MainActor.run {
                    item = nil
                    if let d = data { onData(d) }
                }
            }
        }
        .fileImporter(isPresented: $files, allowedContentTypes: [.image]) { result in
            guard case .success(let url) = result else { return }
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            if let d = try? Data(contentsOf: url) { onData(d) }
        }
    }
}

struct PictureThumb: View {
    let name: String?
    var size = CGSize(width: 56, height: 44)

    var body: some View {
        Group {
            if let n = name, let cg = PictureStore.cgImage(n) {
                Image(decorative: cg, scale: 1)
                    .resizable()
                    .scaledToFit()
            } else {
                OnitIcon(.background).foregroundColor(Pal.muted)
            }
        }
        .frame(width: size.width, height: size.height)
        .background(Color(red: 0.227, green: 0.247, blue: 0.294), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
    }
}

// MARK: Background

struct PictureBackgroundCard: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: PictureSession

    /// The screens' green and the dark, then the subtitles' colours (Android).
    static let colors = ["#00b140", "#0f1115"] + PictureWatermarkCard.colors

    private var bg: PictureBackground { model.edit.pic.background }
    private var masksReady: Bool { PictureMaskStore.ready(model.edit) }

    private func set(_ label: String, _ change: @escaping (inout PictureBackground) -> Void) {
        model.mutatePicture(label) { p in change(&p.background) }
    }

    private func importBackground(_ data: Data) {
        guard let name = PictureStore.importBackground(data: data) else {
            model.notice = L.s("משהו השתבש")
            return
        }
        set(L.s("תמונה")) { $0.fill = .image; $0.image = name }
    }

    private var issueText: String? {
        guard let i = session.issue else { return nil }
        switch i {
        case .modelMissing: return L.s("מודל זיהוי האנשים חסר באפליקציה. התקן את האפליקציה מחדש.")
        case .cannotOpen: return L.s("לא ניתן לפתוח את הסרטון")
        case .interrupted: return L.s("זיהוי האנשים נעצר ברקע")
        case .other(let s): return s.isEmpty ? L.s("משהו השתבש") : s
        }
    }

    var body: some View {
        PanelCard {
            Text(L.s("מה נשאר בתמונה"))
                .font(.allo(14, .semibold))
            OnitSegmented(items: [(PictureBgKey.person, L.s("אנשים")), (.green, L.s("מסך ירוק")), (.blue, L.s("מסך כחול"))],
                           selected: bg.key, identifier: "picture-bg-key") { k in
                set(L.s("מה נשאר בתמונה")) { $0.key = k }
            }
            if bg.key == .person {
                peopleBlock
            } else {
                HStack(spacing: 10) {
                    Text(L.s("רגישות"))
                        .font(.allo(14))
                    GestureSlider(model: model, label: L.s("רגישות"), value: bg.tolerance, range: 0...1) { e, v in
                        var p = e.picture ?? PictureEdit()
                        p.background.tolerance = v
                        e.picture = p
                    }
                    .accessibilityIdentifier("picture-bg-tolerance")
                }
            }
            Text(L.s("מה מאחור"))
                .font(.allo(14, .semibold))
            OnitSegmented(items: [(PictureBgFill.none, L.s("ללא")), (.blur, L.s("טשטוש")), (.color, L.s("צבע")), (.image, L.s("תמונה"))],
                           selected: bg.fill, identifier: "picture-bg-fill") { f in
                set(L.s("מה מאחור")) { $0.fill = f }
            }
            if bg.fill == .color {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 38), spacing: 4)], alignment: .leading, spacing: 4) {
                    ForEach(Self.colors, id: \.self) { c in
                        PictureSwatch(hex: c, selected: bg.color.lowercased() == c) {
                            set(L.s("צבע")) { $0.color = c }
                        }
                    }
                }
                .accessibilityIdentifier("picture-bg-colors")
            }
            if bg.fill == .image {
                HStack(spacing: 12) {
                    PictureThumb(name: bg.image, size: CGSize(width: 72, height: 48))
                    PictureImageMenu(onData: importBackground) {
                        PictureOutlinedLabel(title: bg.image == nil ? L.s("בחר תמונה") : L.s("החלף תמונה"))
                    }
                    .accessibilityIdentifier("picture-bg-image")
                    Spacer(minLength: 0)
                }
            }
            if bg.key == .person && bg.active && !masksReady && !session.isRunning {
                Text(L.s("הרקע יוחלף אחרי שהאנשים יזוהו."))
                    .font(.allo(13))
                    .foregroundColor(Pal.danger)
            }
        }
        .accessibilityIdentifier("picture-background")
    }

    @ViewBuilder
    private var peopleBlock: some View {
        if session.isRunning {
            // The strip under the video draws the progress and has its Cancel.
            CutTaskPointer()
        } else if !masksReady {
            Text(L.s("קודם מזהים את האנשים בכל פריים: מעבר אחד על הסרטון, על המכשיר."))
                .font(.allo(13))
                .foregroundColor(Pal.muted)
            if let t = issueText {
                Text(t)
                    .font(.allo(13, .medium))
                    .foregroundColor(Pal.danger)
            }
            Button { session.findPeople() } label: {
                Label(L.s("זהה אנשים"), onit: .person)
            }
                .buttonStyle(SoftButtonStyle())
                .disabled(model.faces.isRunning)
                .accessibilityIdentifier("picture-find-people")
        } else {
            HStack {
                Text(L.s("האנשים זוהו בכל הסרטון"))
                    .font(.allo(13, .medium))
                    .foregroundColor(Pal.primary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Button(L.s("זהה שוב")) { session.findPeople() }
                    .buttonStyle(OnitTextButtonStyle())
                    .disabled(model.faces.isRunning)
                    .accessibilityIdentifier("picture-find-people-again")
            }
        }
    }
}

// MARK: Format

struct PictureFrameCard: View {
    @ObservedObject var model: EditorModel

    private var aspect: PictureAspect { model.edit.pic.aspect }

    private func label(_ a: PictureAspect) -> String {
        a == .original ? L.s("מקור") : "\u{2066}\(a.rawValue)\u{2069}"
    }

    var body: some View {
        PanelCard {
            OnitSegmented(items: PictureAspect.allCases.map { ($0, label($0)) }, selected: aspect, identifier: "picture-aspect") { a in
                model.mutatePicture(L.s("פורמט")) { $0.aspect = a }
            }
            Text(aspect == .original ? L.s("הסרטון יישמר בצורה המקורית שלו.")
                 : L.s("המסגרת עוקבת אחרי הפנים, כמו צלם. רואים אותה על הסרטון."))
                .font(.allo(12))
                .foregroundColor(Pal.muted)
        }
        .accessibilityIdentifier("picture-frame")
    }
}

/// The outlined button's face, for a menu's label.
struct PictureOutlinedLabel: View {
    let title: String

    var body: some View {
        Text(title)
            .font(.allo(14, .semibold))
            .foregroundColor(Pal.primary)
            .padding(.horizontal, 16)
            .frame(minHeight: 40)
            .overlay(Capsule().strokeBorder(Pal.outline, lineWidth: 1))
            .contentShape(Capsule())
    }
}

// MARK: Watermark

struct PictureWatermarkCard: View {
    @ObservedObject var model: EditorModel
    @State private var text = ""
    @FocusState private var typing: Bool
    /// None, text or logo: what is chosen here (a logo is chosen before its picture is).
    @State private var kind = 0

    static let colors = ["#ffffff", "#ffe135", "#ffb020", "#ff2d55", "#ff6fb5", "#9b5cff", "#4d8dff", "#3df2ff", "#34e07a", "#000000"]

    private static func kindOf(_ w: PictureWatermark) -> Int {
        return w.image != nil ? 2 : (w.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? 0 : 1)
    }

    private func choose(_ k: Int) {
        kind = k
        typing = false
        switch k {
        case 0:
            text = ""
            set(L.s("סימן מים")) { $0.text = ""; $0.image = nil }
        case 1:
            let t = text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "@" : text
            text = t
            set(L.s("טקסט")) { $0.image = nil; $0.text = t }
        default:
            if wm.image == nil, let last = PictureStore.lastLogo { set(L.s("לוגו")) { $0.image = last } }
        }
    }

    private var wm: PictureWatermark { model.edit.pic.watermark }

    private func set(_ label: String, _ change: @escaping (inout PictureWatermark) -> Void) {
        model.mutatePicture(label) { p in change(&p.watermark) }
    }

    private func importLogo(_ data: Data) {
        guard let name = PictureStore.importLogo(data: data) else {
            model.notice = L.s("משהו השתבש")
            return
        }
        set(L.s("לוגו")) { $0.image = name }
    }

    private func axis(_ title: String, value: Double, range: ClosedRange<Double>, shown: String, id: String,
                      apply: @escaping (inout PictureWatermark, Double) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).font(.allo(14, .semibold))
            HStack(spacing: 6) {
                GestureSlider(model: model, label: title, value: value, range: range) { e, v in
                    var p = e.picture ?? PictureEdit()
                    apply(&p.watermark, v)
                    e.picture = p
                }
                .accessibilityIdentifier(id)
                Text(shown)
                    .font(.allo(12))
                    .monospacedDigit()
                    .foregroundColor(Pal.muted)
                    .frame(width: 44)
            }
        }
    }

    private func valueSlider(_ title: String, value: Double, range: ClosedRange<Double>, id: String,
                             apply: @escaping (inout PictureWatermark, Double) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).font(.allo(14, .semibold))
            HStack(spacing: 6) {
                GestureSlider(model: model, label: title, value: value, range: range) { e, v in
                    var p = e.picture ?? PictureEdit()
                    apply(&p.watermark, v)
                    e.picture = p
                }
                .accessibilityIdentifier(id)
                Text("\(Int((value * 100).rounded()))%")
                    .font(.allo(12))
                    .monospacedDigit()
                    .foregroundColor(Pal.muted)
                    .environment(\.layoutDirection, .leftToRight)
                    .frame(width: 44)
            }
        }
    }

    var body: some View {
        PanelCard {
            OnitSegmented(items: [(0, L.s("בלי")), (1, L.s("טקסט")), (2, L.s("לוגו"))], selected: kind,
                          identifier: "picture-mark-mode",
                          ids: ["picture-mark-none-mode", "picture-mark-text-mode", "picture-mark-logo-mode"]) { choose($0) }
            if kind == 1 { textField }
            if kind == 2 {
                HStack(spacing: 12) {
                    PictureThumb(name: wm.image, size: CGSize(width: 56, height: 56))
                    PictureImageMenu(onData: importLogo) {
                        PictureOutlinedLabel(title: wm.image == nil ? L.s("בחר תמונה") : L.s("החלף תמונה"))
                    }
                    .accessibilityIdentifier("picture-mark-image")
                    Spacer(minLength: 0)
                }
            }
            if kind != 0 {
                HStack(alignment: .top, spacing: 14) {
                    VStack(spacing: 4) {
                        valueSlider(L.s("גודל"), value: wm.size, range: 0.5...3, id: "picture-mark-size") { $0.size = $1 }
                        valueSlider(L.s("שקיפות"), value: wm.opacity, range: 0.15...1, id: "picture-mark-opacity") { $0.opacity = $1 }
                    }
                    VStack(spacing: 4) {
                        Text(L.s("מיקום")).font(.allo(14, .semibold))
                        positions
                    }
                }
            }
            if kind == 1 {
                fontRows
                Text(L.s("צבע")).font(.allo(14, .semibold))
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 38), spacing: 2)], alignment: .leading, spacing: 2) {
                    ForEach(Self.colors, id: \.self) { c in
                        PictureSwatch(hex: c, selected: wm.color.lowercased() == c) {
                            set(L.s("סימן מים")) { $0.color = c }
                        }
                    }
                }
                Text(L.s("בולטות")).font(.allo(14, .semibold))
                OnitSegmented(items: [(PictureWmLook.plain, L.s("רגיל")), (.shadow, L.s("צל")),
                                      (.outline, L.s("קו מתאר")), (.box, L.s("רקע\u{200F}"))],
                              selected: wm.look, identifier: "picture-mark-look") { l in
                    set(L.s("סימן מים")) { $0.look = l }
                }
            }
        }
        .onAppear {
            text = wm.text
            kind = Self.kindOf(wm)
        }
        .onChange(of: wm.text) { new in
            // Undo and redo change the text from outside: the field follows (not while it is being typed in).
            if !typing && new != text {
                text = new
                kind = Self.kindOf(wm)
            }
        }
        .onChange(of: wm.image) { new in
            if !typing && (new != nil || kind == 2) { kind = new != nil ? 2 : Self.kindOf(wm) }
        }
        .accessibilityIdentifier("picture-watermark")
    }

    private var positions: some View {
        VStack(spacing: 0) {
            ForEach(0..<3, id: \.self) { row in
                HStack(spacing: 0) {
                    ForEach(0..<3, id: \.self) { col in
                        let p = PictureWatermarkLayout.positions[row * 3 + col]
                        Button { set(L.s("סימן מים")) { $0.position = p } } label: {
                            // A dot per spot (Android `PositionGrid`), the chosen one bigger.
                            Circle()
                                .fill(wm.position == p ? Pal.primary : Pal.muted.opacity(0.45))
                                .frame(width: wm.position == p ? 14 : 8, height: wm.position == p ? 14 : 8)
                                .frame(width: 33, height: 23)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(p.rawValue)
                        .accessibilityAddTraits(wm.position == p ? .isSelected : [])
                    }
                }
            }
        }
        .padding(4)
        .background(Pal.surface3, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).strokeBorder(Pal.outlineSoft, lineWidth: 1))
        // Left and right as on the video, in any language.
        .environment(\.layoutDirection, .leftToRight)
        .accessibilityIdentifier("picture-mark-positions")
    }

    private var textField: some View {
        TextField(L.s("הטקסט"), text: $text)
            .focused($typing)
            .onitField(focused: typing)
            .submitLabel(.done)
            .accessibilityIdentifier("picture-mark-text")
            .onChange(of: typing) { on in
                // The whole typing of one visit is ONE undo step.
                if on { model.beginGesture(L.s("סימן מים")) } else { model.endGesture() }
            }
            .onChange(of: text) { new in
                if new.count > 40 { text = String(new.prefix(40)); return }
                guard new != wm.text else { return }
                if typing {
                    model.mutateLive { e in
                        var p = e.picture ?? PictureEdit()
                        p.watermark.text = new
                        e.picture = p
                    }
                } else {
                    set(L.s("סימן מים")) { $0.text = new }
                }
            }
    }

    @ViewBuilder
    private var fontRows: some View {
        Text(L.s("פונט")).font(.allo(14, .semibold))
        // Each font written in itself, with its name under it.
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 84), spacing: 8)], alignment: .leading, spacing: 8) {
            ForEach(PictureFonts.all, id: \.id) { f in
                Button { set(L.s("פונט")) { $0.font = f.id; $0.weight = 0 } } label: {
                    VStack(spacing: 0) {
                        Text("אבג Ab")
                            .font(Font(PictureFonts.ctFont(id: f.id, weight: 0, size: 18)))
                            .lineLimit(1)
                            .minimumScaleFactor(0.7)
                        Text(f.id == "system" ? L.s("של המכשיר") : f.label)
                            .font(.allo(11))
                            .foregroundColor(Pal.muted)
                            .lineLimit(1)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 8)
                    .padding(.horizontal, 4)
                    .foregroundColor(Pal.text)
                    .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .strokeBorder(wm.font == f.id ? Pal.primary : Pal.outlineSoft, lineWidth: wm.font == f.id ? 2.5 : 1))
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(wm.font == f.id ? .isSelected : [])
                .accessibilityIdentifier("picture-mark-font-\(f.id)")
            }
        }
        // A variable font's own controls (A/ui/FontAxes.kt): weight in steps of 50, and Allo's roundness in steps of 5.
        if let f = PictureFonts.entry(wm.font), let lo = f.min, let hi = f.max {
            let weight = PictureFonts.effectiveWeight(id: wm.font, weight: wm.weight)
            axis(L.s("עובי"), value: Double(weight), range: Double(lo)...Double(hi), shown: "\(weight)",
                 id: "picture-mark-weight") { wm, v in wm.weight = Int((v / 50).rounded()) * 50 }
            if PictureFonts.isRounded(wm.font) {
                let round = PictureFonts.effectiveRound(wm.round)
                axis(L.s("עיגול"), value: Double(round), range: 0...100, shown: "\u{2066}\(round)%\u{2069}",
                     id: "picture-mark-round") { wm, v in wm.round = Int((v / 5).rounded()) * 5 }
            }
        }
    }
}
