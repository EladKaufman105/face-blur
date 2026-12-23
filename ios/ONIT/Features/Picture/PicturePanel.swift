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
        VStack(spacing: 12) {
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
            OnitMenuItem(title: L.s("מהגלריה"), symbol: "photo.on.rectangle") { pick { photos = true } }
            OnitMenuItem(title: L.s("מהקבצים"), symbol: "folder") { pick { files = true } }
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

    var body: some View {
        Group {
            if let n = name, let cg = PictureStore.cgImage(n) {
                Image(decorative: cg, scale: 1)
                    .resizable()
                    .scaledToFit()
            } else {
                Image(systemName: "photo").foregroundColor(Pal.muted)
            }
        }
        .frame(width: 56, height: 44)
        .background(Pal.surface3, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
    }
}

// MARK: Background

struct PictureBackgroundCard: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: PictureSession

    static let colors = ["#00b140", "#0f1115", "#ffffff", "#ff4d6d", "#ffc53d", "#3ddcff", "#8b6cff"]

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
                    ColorPicker(L.s("צבע אחר"), selection: Binding<Color>(
                        get: { PictureColor.color(bg.color) },
                        set: { c in
                            let h = PictureColor.hex(c)
                            if h != bg.color { set(L.s("צבע")) { $0.color = h } }
                        }), supportsOpacity: false)
                        .labelsHidden()
                        .frame(width: 38, height: 38)
                }
                .accessibilityIdentifier("picture-bg-colors")
            }
            if bg.fill == .image {
                HStack(spacing: 10) {
                    if bg.image != nil {
                        PictureThumb(name: bg.image)
                    }
                    PictureImageMenu(onData: importBackground) {
                        Text(bg.image == nil ? L.s("תמונה") : L.s("החלף תמונה"))
                            .font(.allo(14, .medium))
                            .foregroundColor(Pal.text)
                            .padding(.horizontal, 14)
                            .frame(minHeight: 40)
                            .background(Pal.surface3, in: Capsule())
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
            HStack(spacing: 10) {
                OnitProgressBar(value: session.progress)
                Text("\(min(99, Int((session.progress * 100).rounded())))%")
                    .font(.allo(14, .semibold))
                    .monospacedDigit()
                    .environment(\.layoutDirection, .leftToRight)
                Button(L.s("ביטול")) { session.cancel() }
                    .buttonStyle(SoftButtonStyle())
                    .accessibilityIdentifier("picture-people-cancel")
            }
        } else if !masksReady {
            Text(L.s("קודם מזהים את האנשים בכל פריים: מעבר אחד על הסרטון, על המכשיר."))
                .font(.allo(13))
                .foregroundColor(Pal.muted)
            if let t = issueText {
                Text(t)
                    .font(.allo(13, .medium))
                    .foregroundColor(Pal.danger)
            }
            Button(L.s("זהה אנשים")) { session.findPeople() }
                .buttonStyle(SoftButtonStyle())
                .accessibilityIdentifier("picture-find-people")
        } else {
            HStack {
                Text(L.s("האנשים זוהו בכל הסרטון"))
                    .font(.allo(13, .medium))
                    .foregroundColor(Pal.primary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Button(L.s("זהה שוב")) { session.findPeople() }
                    .buttonStyle(SoftButtonStyle())
                    .accessibilityIdentifier("picture-find-people-again")
            }
        }
    }
}

// MARK: Format

struct PictureFrameCard: View {
    @ObservedObject var model: EditorModel

    private var aspect: PictureAspect { model.edit.pic.aspect }
    private var hasFaces: Bool { !model.edit.faces.tracks.isEmpty }

    private func label(_ a: PictureAspect) -> String {
        a == .original ? L.s("מקור") : "\u{2066}\(a.rawValue)\u{2069}"
    }

    var body: some View {
        PanelCard {
            Text(L.s("פורמט"))
                .font(.allo(16, .semibold, relativeTo: .headline))
            OnitSegmented(items: PictureAspect.allCases.map { ($0, label($0)) }, selected: aspect, identifier: "picture-aspect") { a in
                model.mutatePicture(L.s("פורמט")) { $0.aspect = a }
            }
            Text(aspect == .original ? L.s("הסרטון יישמר בצורה המקורית שלו.")
                 : hasFaces ? L.s("המסגרת עוקבת אחרי הפנים, כמו צלם. רואים אותה על הסרטון.")
                 : L.s("בלי פנים שזוהו המסגרת נשארת באמצע. אפשר לזהות פנים בקבוצת הפנים."))
                .font(.allo(13))
                .foregroundColor(Pal.muted)
        }
        .accessibilityIdentifier("picture-frame")
    }
}

// MARK: Watermark

struct PictureWatermarkCard: View {
    @ObservedObject var model: EditorModel
    @State private var text = ""
    @FocusState private var typing: Bool

    static let colors = ["#ffffff", "#ffe135", "#ffb020", "#ff2d55", "#ff6fb5", "#9b5cff", "#4d8dff", "#3df2ff", "#34e07a", "#000000"]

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

    private struct LookItem: Identifiable {
        var id: PictureWmLook
        var label: String
    }

    private func looks() -> [LookItem] {
        [LookItem(id: .plain, label: L.s("רגיל")), LookItem(id: .shadow, label: L.s("צל")),
         LookItem(id: .outline, label: L.s("קו מתאר")), LookItem(id: .box, label: L.s("רקע\u{200F}"))]
    }

    var body: some View {
        PanelCard {
            Text(L.s("סימן מים"))
                .font(.allo(16, .semibold, relativeTo: .headline))
            OnitSegmented(items: [(false, L.s("טקסט")), (true, L.s("לוגו"))], selected: wm.image != nil,
                          identifier: "picture-mark-mode", ids: ["picture-mark-text-mode", "picture-mark-logo-mode"],
                          isOff: { logo in logo && wm.image == nil && PictureStore.lastLogo == nil }) { logo in
                if !logo {
                    set(L.s("טקסט")) { $0.image = nil }
                } else if wm.image == nil, let last = PictureStore.lastLogo {
                    set(L.s("לוגו")) { $0.image = last }
                }
            }
            if wm.image == nil {
                textFields
            } else {
                HStack(spacing: 10) {
                    PictureThumb(name: wm.image)
                    Spacer()
                }
            }
            PictureImageMenu(onData: importLogo) {
                Text(wm.image == nil ? L.s("לוגו") + "…" : L.s("החלף תמונה"))
                    .font(.allo(14, .medium))
                    .foregroundColor(Pal.text)
                    .padding(.horizontal, 14)
                    .frame(minHeight: 40)
                    .background(Pal.surface3, in: Capsule())
            }
            .accessibilityIdentifier("picture-mark-image")
            markStyleRow(side: true)
            HStack(spacing: 10) {
                Text(L.s("גודל")).font(.allo(14)).lineLimit(1).minimumScaleFactor(0.7).frame(width: 64, alignment: .leading)
                GestureSlider(model: model, label: L.s("גודל"), value: wm.size, range: 0.5...3) { e, v in
                    var p = e.picture ?? PictureEdit()
                    p.watermark.size = v
                    e.picture = p
                }
                .accessibilityIdentifier("picture-mark-size")
            }
            HStack(spacing: 10) {
                Text(L.s("שקיפות")).font(.allo(14)).lineLimit(1).minimumScaleFactor(0.7).frame(width: 64, alignment: .leading)
                GestureSlider(model: model, label: L.s("שקיפות"), value: wm.opacity, range: 0.2...1) { e, v in
                    var p = e.picture ?? PictureEdit()
                    p.watermark.opacity = v
                    e.picture = p
                }
                .accessibilityIdentifier("picture-mark-opacity")
            }
        }
        .onAppear { text = wm.text }
        .onChange(of: wm.text) { new in
            // Undo and redo change the text from outside: the field follows (not while it is being typed in).
            if !typing && new != text { text = new }
        }
        .accessibilityIdentifier("picture-watermark")
    }

    /// The position grid with the look and colour choices: side by side when they fit, else one under the other.
    @ViewBuilder
    private func markStyleRow(side: Bool) -> some View {
        if side {
            HStack(alignment: .top, spacing: 14) {
                positions
                if wm.image == nil { lookAndColors }
            }
        } else {
            VStack(alignment: .leading, spacing: 10) {
                positions
                if wm.image == nil { lookAndColors }
            }
        }
    }

    private var lookAndColors: some View {
        VStack(alignment: .leading, spacing: 8) {
            FlowChips {
                ForEach(looks()) { l in
                    OnitChip(title: l.label, on: wm.look == l.id) { set(L.s("סימן מים")) { $0.look = l.id } }
                }
            }
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 38), spacing: 2)], alignment: .leading, spacing: 2) {
                ForEach(Self.colors, id: \.self) { c in
                    PictureSwatch(hex: c, selected: wm.color.lowercased() == c) {
                        set(L.s("סימן מים")) { $0.color = c }
                    }
                }
            }
        }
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
                                .frame(width: 34, height: 30)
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
        .overlay(RoundedRectangle(cornerRadius: 8, style: .continuous).strokeBorder(Pal.outline, lineWidth: 1))
        // Left and right as on the video, in any language.
        .environment(\.layoutDirection, .leftToRight)
        .accessibilityIdentifier("picture-mark-positions")
    }

    @ViewBuilder
    private var textFields: some View {
        TextField(L.s("למשל @שם_הערוץ"), text: $text)
            .focused($typing)
            .onitField(focused: typing)
            .submitLabel(.done)
            .accessibilityIdentifier("picture-mark-text")
            .onChange(of: typing) { on in
                // The whole typing of one visit is ONE undo step.
                if on { model.beginGesture(L.s("סימן מים")) } else { model.endGesture() }
            }
            .onChange(of: text) { new in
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
        Text(L.s("פונט")).font(.allo(14, .semibold))
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 96), spacing: 6)], alignment: .leading, spacing: 6) {
            ForEach(PictureFonts.all, id: \.id) { f in
                Button { set(L.s("פונט")) { $0.font = f.id; $0.weight = 0 } } label: {
                    Text(f.id == "system" ? L.s("של המכשיר") : f.label)
                        .font(Font(PictureFonts.ctFont(id: f.id, weight: 0, size: 15)))
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                        .frame(maxWidth: .infinity, minHeight: 36)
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
        if let f = PictureFonts.entry(wm.font), let lo = f.min, let hi = f.max {
            HStack(spacing: 10) {
                Text(L.s("עובי")).font(.allo(14)).lineLimit(1).minimumScaleFactor(0.7).frame(width: 64, alignment: .leading)
                GestureSlider(model: model, label: L.s("עובי"),
                              value: Double(PictureFonts.effectiveWeight(id: wm.font, weight: wm.weight)),
                              range: Double(lo)...Double(hi)) { e, v in
                    var p = e.picture ?? PictureEdit()
                    p.watermark.weight = Int(v.rounded())
                    e.picture = p
                }
            }
        }
    }
}
