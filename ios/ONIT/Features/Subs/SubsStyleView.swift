// The Style panel, as Android's (SubtitleStylePanel.kt): the ready-made looks drawn on cards, then "manual tuning" with
// the font (imported ones too), the effect, the colors and the size and position. Every control is one undo step (a
// slider: one step per drag). The picture shows the result: the burn-in is the preview.
import SwiftUI
import Combine
import UniformTypeIdentifiers

struct SubsStyleView: View {
    /// What the panel styles: the project's subtitles, or a template's style (the template editor).
    private enum Target {
        case project(EditorModel, SubsSession)
        case value(Binding<SubsStyle>)
    }
    private let target: Target
    /// Only to redraw when the project changes.
    @ObservedObject private var observed: SubsStyleObserved
    @State private var fine = false
    @State private var fonts: [String] = []
    @State private var picking = false
    @State private var message: String?

    init(model: EditorModel, session: SubsSession) {
        target = .project(model, session)
        observed = SubsStyleObserved(model)
    }

    init(style: Binding<SubsStyle>) {
        target = .value(style)
        observed = SubsStyleObserved(nil)
    }

    private var style: SubsStyle {
        switch target {
        case .project(let m, _): return m.edit.subsValue.style
        case .value(let b): return b.wrappedValue
        }
    }

    private func set(_ label: String, _ change: @escaping (inout SubsStyle) -> Void) {
        switch target {
        case .project(let m, let session): session.setStyle(m, label, change)
        case .value(let b):
            var s = b.wrappedValue
            change(&s)
            b.wrappedValue = s
        }
    }

    /// A slider of one number of the style: one undo step per drag in the project.
    @ViewBuilder
    private func styleSlider(_ label: String, value: Double, range: ClosedRange<Double>,
                             _ change: @escaping (inout SubsStyle, Double) -> Void) -> some View {
        switch target {
        case .project(let m, _):
            GestureSlider(model: m, label: label, value: value, range: range) { e, v in
                SubsStyleView.live(&e) { change(&$0, v) }
            }
        case .value:
            OnitSlider(value: Binding(get: { value }, set: { v in set(label) { change(&$0, v) } }), range: range)
                .accessibilityLabel(label)
        }
    }

    private static func live(_ e: inout EditModel, _ change: (inout SubsStyle) -> Void) {
        var s = e.subs ?? SubsEdit()
        change(&s.style)
        s.touch()
        e.subs = s
    }

    private let columns = [GridItem(.adaptive(minimum: 100), spacing: 8)]

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            presets
            Button {
                fine.toggle()
            } label: {
                HStack {
                    Text(L.s("כוונון ידני")).font(.allo(15, .semibold))
                    Spacer()
                    OnitIcon(fine ? .keyboardArrowUp : .keyboardArrowDown).foregroundColor(Pal.muted)
                }
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityAddTraits(fine ? [.isSelected] : [])
            .accessibilityIdentifier("subs-fine")
            if fine {
                caption(L.s("גופן"))
                fontSection
                caption(L.s("אפקט"))
                effects
                caption(L.s("צבע"))
                colors
                if case .project(let m, let session) = target { SubsSpeakColorsCard(model: m, session: session) }
                caption(L.s("גודל ומיקום"))
                layout
            }
        }
        .onAppear { fonts = SubsFontStore.list() }
        .sheet(isPresented: $picking) {
            SubsFontPicker { url in addFont(url) }
                .ignoresSafeArea()
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("subs-style")
    }

    private func caption(_ text: String) -> some View {
        Text(text).font(.allo(13, .semibold)).foregroundColor(Pal.muted)
    }

    /// A card that can be picked: a ring in the brand color on the chosen one.
    private func selectable<Content: View>(_ on: Bool, label: String, identifier: String, action: @escaping () -> Void,
                                           @ViewBuilder content: () -> Content) -> some View {
        Button(action: action) {
            content()
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .strokeBorder(on ? Pal.primary : Pal.outlineSoft, lineWidth: on ? 2.5 : 1))
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
        .accessibilityAddTraits(on ? [.isSelected] : [])
        .accessibilityIdentifier(identifier)
    }

    private func name(_ text: String) -> some View {
        Text(text).font(.allo(12, .medium)).lineLimit(1)
    }

    // MARK: presets

    private var presets: some View {
        LazyVGrid(columns: columns, spacing: 8) {
            ForEach(Array(SubsPresets.all.indices), id: \.self) { i in
                let p = SubsPresets.all[i]
                VStack(spacing: 3) {
                    selectable(matches(p.style), label: L.s(p.name), identifier: "subs-preset-\(i)", action: {
                        let cur = style
                        set(L.s("סגנון")) { $0 = SubsPresets.applying(p.style, over: cur) }
                    }) {
                        SubsStylePreview(style: p.style, height: 160)
                    }
                    name(L.s(p.name))
                }
            }
        }
    }

    private func matches(_ p: SubsStyle) -> Bool {
        var a = style, b = p
        a.maskBleeped = true; b.maskBleeped = true
        a.show = .src; b.show = .src
        a.speakerColors = nil; b.speakerColors = nil
        return a == b
    }

    // MARK: font

    private var fontSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Button {
                picking = true
            } label: {
                Label(L.s("ייבוא גופן מהמכשיר (TTF / OTF)"), onit: .add)
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(SoftButtonStyle())
            .accessibilityIdentifier("subs-font-import")
            if let m = message {
                Text(m).font(.allo(12, .medium)).foregroundColor(Pal.primary)
            }
            if !fonts.isEmpty {
                caption(L.s("הגופנים שלי"))
                LazyVGrid(columns: columns, spacing: 8) {
                    ForEach(fonts, id: \.self) { file in
                        fontCell(custom: file)
                    }
                }
                caption(L.s("גופנים מובנים"))
            }
            LazyVGrid(columns: columns, spacing: 8) {
                ForEach(Array(SubsFonts.all.indices), id: \.self) { i in
                    fontCell(SubsFonts.all[i])
                }
            }
            if style.customFont == nil, let f = SubsFonts.info(style.font), f.weight > 0 {
                slider(L.s("עובי"), value: "\(SubsFonts.weight(style))") {
                    styleSlider(L.s("עובי"), value: Double(SubsFonts.weight(style)), range: Double(f.min)...Double(f.max)) {
                        $0.weight = Int(($1 / 50).rounded()) * 50
                    }
                    .accessibilityIdentifier("subs-weight")
                }
                if SubsFonts.isRounded(f.id) {
                    let round = style.round ?? SubsFonts.roundDefault
                    slider(L.s("עיגול"), value: "\u{2066}\(round)%\u{2069}") {
                        styleSlider(L.s("עיגול"), value: Double(round), range: 0...100) { $0.round = Int(($1 / 5).rounded()) * 5 }
                        .accessibilityIdentifier("subs-round")
                    }
                }
            }
        }
    }

    private func fontSample(_ sample: SubsStyle, _ title: String) -> some View {
        VStack(spacing: 2) {
            Text("אבג Abc").font(Font(SubsFonts.font(sample, size: 20))).lineLimit(1)
            Text(title).font(.allo(11)).foregroundColor(Pal.muted).lineLimit(1)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 8)
        .padding(.horizontal, 4)
        .background(Pal.surface2)
    }

    private func fontCell(_ f: SubsFontInfo) -> some View {
        let title = f.id == "system" ? L.s("של המכשיר") : f.label
        var sample = SubsStyle()
        sample.font = f.id
        return selectable(style.customFont == nil && style.font == f.id, label: title, identifier: "subs-font-\(f.id)", action: {
            set(L.s("גופן")) { $0.font = f.id; $0.customFont = nil; $0.weight = 0 }
        }) {
            fontSample(sample, title)
        }
    }

    private func fontCell(custom file: String) -> some View {
        var sample = SubsStyle()
        sample.customFont = file
        return ZStack(alignment: .topTrailing) {
            selectable(style.customFont == file, label: SubsFontStore.label(file), identifier: "subs-myfont-\(file)", action: {
                set(L.s("גופן")) { $0.customFont = file }
            }) {
                fontSample(sample, SubsFontStore.label(file))
            }
            Button {
                SubsFontStore.delete(file)
                fonts = SubsFontStore.list()
                if style.customFont == file { set(L.s("גופן")) { $0.customFont = nil } }
            } label: {
                OnitIcon(.close, size: 14)
                    .frame(width: 24, height: 24)
                    .background(Pal.surface3, in: Circle())
            }
            .buttonStyle(.plain)
            .padding(2)
            .accessibilityLabel(L.s("מחק"))
        }
    }

    private func addFont(_ url: URL) {
        guard let file = SubsFontStore.add(url) else {
            message = L.s("לא הצלחתי לייבא: צריך קובץ גופן TTF או OTF.")
            return
        }
        fonts = SubsFontStore.list()
        message = SubsFontStore.hasHebrew(file) ? L.s("הגופן נוסף.")
            : L.s("הגופן נוסף, אבל אין בו אותיות עבריות: טקסט בעברית יוצג בגופן אחר.")
        set(L.s("גופן")) { $0.customFont = file }
    }

    // MARK: effect

    /// The cards play their effect over and over.
    private var effects: some View {
        SwiftUI.TimelineView(.periodic(from: .now, by: 1.0 / 12)) { tick in
            let loop = tick.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 2.6)
            LazyVGrid(columns: columns, spacing: 8) {
                ForEach(Array(SubsPresets.effects.indices), id: \.self) { i in
                    effectCard(SubsPresets.effects[i], time: loop)
                }
            }
        }
    }

    private func effectCard(_ e: (id: String, name: String), time: Double) -> some View {
        var sample = style
        sample.effect = e.id
        return VStack(spacing: 3) {
            selectable(style.effect == e.id, label: L.s(e.name), identifier: "subs-effect-\(e.id)", action: {
                set(L.s("אפקט")) { $0.effect = e.id }
            }) {
                SubsStylePreview(style: sample, height: 150, time: time)
            }
            name(L.s(e.name))
        }
    }

    // MARK: colors

    private var colors: some View {
        VStack(alignment: .leading, spacing: 10) {
            colorRow(L.s("צבע הטקסט"), current: style.color, id: "color") { c in set(L.s("צבע הטקסט")) { $0.color = c } }
            if style.effect == "highlight" || style.effect == "wordBox" {
                colorRow(L.s("צבע ההדגשה"), current: style.accent, id: "accent") { c in set(L.s("צבע ההדגשה")) { $0.accent = c } }
            }
            caption(L.s("קו מתאר"))
            OnitSegmented(items: [(0.0, L.s("בלי")), (0.08, L.s("דק")), (0.16, L.s("בינוני")), (0.24, L.s("עבה"))],
                          selected: SubsStyleView.nearestOutline(style.outline), identifier: "subs-outline") { v in
                set(L.s("קו מתאר")) { $0.outline = v }
            }
            FlowChips {
                OnitChip(title: L.s("צל"), on: style.shadow, identifier: "subs-shadow") { let on = !style.shadow; set(L.s("צל")) { $0.shadow = on } }
                OnitChip(title: L.s("רקע"), on: style.box, identifier: "subs-box") { let on = !style.box; set(L.s("רקע")) { $0.box = on } }
                OnitChip(title: L.s("זוהר"), on: style.glow, identifier: "subs-glow") { let on = !style.glow; set(L.s("זוהר")) { $0.glow = on } }
            }
            if style.box {
                // The box stays a little see-through.
                colorRow(L.s("צבע הרקע"), current: String(style.boxColor.prefix(7)).lowercased(), id: "box") { c in
                    set(L.s("צבע הרקע")) { $0.boxColor = c + "d0" }
                }
            }
        }
    }

    static func nearestOutline(_ v: Double) -> Double {
        [0.0, 0.08, 0.16, 0.24].min { abs($0 - v) < abs($1 - v) } ?? 0.16
    }

    private func colorRow(_ title: String, current: String, id: String, pick: @escaping (String) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            caption(title)
            LazyVGrid(columns: Array(repeating: GridItem(.flexible()), count: 5), spacing: 8) {
                ForEach(SubsPresets.colors, id: \.self) { hex in
                    Button(action: { pick(hex) }) {
                        OnitSwatch(color: Color(SubsDraw.color(hex)), selected: current.lowercased() == hex)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(hex)
                    .accessibilityAddTraits(current.lowercased() == hex ? [.isSelected] : [])
                    .accessibilityIdentifier("subs-\(id)-\(hex.dropFirst())")
                }
            }
        }
    }

    // MARK: size and position

    private func slider<Content: View>(_ title: String, value: String? = nil, @ViewBuilder _ content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                caption(title)
                Spacer()
                if let v = value { Text(v).font(.allo(13, .medium)).monospacedDigit() }
            }
            content()
        }
    }

    private var layout: some View {
        VStack(alignment: .leading, spacing: 8) {
            slider(L.s("גודל"), value: "\u{2066}\(Int((style.size * 100).rounded()))%\u{2069}") {
                styleSlider(L.s("גודל"), value: style.size, range: 0.6...2.2) { $0.size = $1 }
                .accessibilityIdentifier("subs-size")
            }
            caption(L.s("מיקום"))
            OnitSegmented(items: [(0.15, L.s("למעלה")), (0.5, L.s("באמצע")), (0.7, L.s("שליש תחתון")), (0.86, L.s("למטה"))],
                          selected: [0.15, 0.5, 0.7, 0.86].first { abs($0 - style.position) < 0.01 } ?? -1,
                          identifier: "subs-place") { v in
                set(L.s("מיקום")) { $0.position = v }
            }
            slider(L.s("גובה מדויק")) {
                styleSlider(L.s("מיקום"), value: style.position, range: 0.08...0.95) { $0.position = min(0.95, max(0.05, $1)) }
                .accessibilityIdentifier("subs-position")
            }
        }
    }
}

private final class SubsStyleObserved: ObservableObject {
    private var bag: AnyCancellable?
    init(_ model: EditorModel?) {
        bag = model?.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
    }
}

/// A look drawn on a small dark card, the way it will look, by the renderer that burns it in.
struct SubsStylePreview: View {
    let style: SubsStyle
    /// The drawn picture's height; its width is 240.
    let height: Int
    /// Seconds into the sample line (0.2 ... 2.2).
    var time: Double = 1.1

    var body: some View {
        ZStack {
            LinearGradient(colors: [Color(red: 0.224, green: 0.251, blue: 0.31), Color(red: 0.118, green: 0.133, blue: 0.169)],
                           startPoint: .topLeading, endPoint: .bottomTrailing)
            if let image = picture {
                Image(decorative: image, scale: 1).resizable().scaledToFit()
            }
        }
        .aspectRatio(240 / CGFloat(height), contentMode: .fit)
        .environment(\.layoutDirection, .leftToRight)
    }

    private var picture: CGImage? {
        var s = style
        // The card is small: the text is scaled up to fill it, centered.
        s.size = min(1.6, max(0.8, s.size)) * 2.6
        s.position = 0.5
        let cue = SubsCue(id: 0, start: 0.2, end: 2.2, text: "ככה ייראו הכתוביות")
        return SubsRender.cgImage(cue: cue, words: [], style: s, t: time, width: 240, height: height)
    }
}

/// The system's file picker, for a font file.
struct SubsFontPicker: UIViewControllerRepresentable {
    let picked: (URL) -> Void

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        let picked: (URL) -> Void
        init(_ picked: @escaping (URL) -> Void) { self.picked = picked }
        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            if let url = urls.first { picked(url) }
        }
    }

    func makeCoordinator() -> Coordinator { Coordinator(picked) }

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.font], asCopy: true)
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}
}
